package dev.quickcode.mobile.data.runtime

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.util.Log
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.Executors

/**
 * Coordinates guest DNS resolution inside PRoot across Wi-Fi / 5G / VPN switches.
 * Binds a lightweight UDP stub forwarder on 127.0.0.1 and keeps <rootfs>/etc/resolv.conf updated.
 */
internal class GuestDnsCoordinator(context: Context, private val rootfsDir: File) {
    private val appContext = context.applicationContext
    private val cm = appContext.getSystemService(ConnectivityManager::class.java)
    private val startLock = Any()

    @Volatile private var started = false
    @Volatile private var upstreamDns: List<InetAddress> = listOf(InetAddress.getByName("1.1.1.1"), InetAddress.getByName("8.8.8.8"))
    @Volatile private var proxyPort: Int = 0
    @Volatile private var socket: DatagramSocket? = null
    @Volatile private var callbackRegistered = false
    private val executor = Executors.newFixedThreadPool(4) { r ->
        Thread(r, "QuickCode-DNS").apply { isDaemon = true }
    }

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            refreshNetwork(network)
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            updateFromLinkProperties(linkProperties)
        }

        override fun onLost(network: Network) {
            cm?.activeNetwork?.let(::refreshNetwork)
        }
    }

    fun ensureStarted(): Int {
        synchronized(startLock) {
            if (started) return proxyPort
            runCatching { cm?.activeNetwork?.let(::refreshNetwork) }
            runCatching {
                val sock = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
                socket = sock
                proxyPort = sock.localPort
                executor.execute { serveLoop(sock) }
            }.onFailure {
                Log.w(TAG, "Failed to bind guest DNS stub proxy", it)
            }
            runCatching {
                cm?.registerDefaultNetworkCallback(callback)
                callbackRegistered = true
            }
            started = true
            syncResolvConf()
            return proxyPort
        }
    }

    fun stop() {
        synchronized(startLock) {
            started = false
            if (callbackRegistered) {
                runCatching { cm?.unregisterNetworkCallback(callback) }
                callbackRegistered = false
            }
            runCatching { socket?.close() }
            socket = null
            proxyPort = 0
        }
    }

    fun dnsStubPort(): Int = proxyPort

    fun syncResolvConf() {
        if (!rootfsDir.isDirectory) return
        val etc = File(rootfsDir, "etc").apply { mkdirs() }
        val resolv = File(etc, "resolv.conf")
        val servers = buildList {
            if (proxyPort > 0) add("127.0.0.1")
            upstreamDns.take(3).forEach { addr ->
                val ip = addr.hostAddress ?: return@forEach
                if (!ip.contains(":")) add(ip)
            }
            if (isEmpty()) {
                add("1.1.1.1")
                add("8.8.8.8")
            }
        }
        val content = buildString {
            appendLine("# Managed by QuickCode")
            servers.distinct().forEach { appendLine("nameserver $it") }
            appendLine("options ndots:0")
        }
        runCatching {
            val tmp = File(etc, ".resolv.conf.tmp")
            tmp.writeText(content)
            if (!tmp.renameTo(resolv)) {
                resolv.writeText(content)
                tmp.delete()
            }
        }
    }

    private fun refreshNetwork(network: Network) {
        val lp = runCatching { cm?.getLinkProperties(network) }.getOrNull() ?: return
        updateFromLinkProperties(lp)
    }

    private fun updateFromLinkProperties(lp: LinkProperties) {
        val filtered = lp.dnsServers.filter { it.hostAddress?.contains(":") == false }
        if (filtered.isNotEmpty()) {
            upstreamDns = filtered
        }
        syncResolvConf()
    }

    private fun serveLoop(sock: DatagramSocket) {
        val buf = ByteArray(4096)
        while (!sock.isClosed) {
            val packet = DatagramPacket(buf, buf.size)
            runCatching { sock.receive(packet) }.onFailure { return }
            val queryData = packet.data.copyOf(packet.length)
            val replyTo = packet.socketAddress
            executor.execute { forwardQuery(sock, queryData, replyTo) }
        }
    }

    private fun forwardQuery(localSock: DatagramSocket, queryData: ByteArray, replyTo: java.net.SocketAddress) {
        val targets = upstreamDns.ifEmpty { listOf(InetAddress.getByName("1.1.1.1")) }
        for (target in targets) {
            val ok = runCatching {
                DatagramSocket().use { upstream ->
                    upstream.soTimeout = 2500
                    upstream.send(DatagramPacket(queryData, queryData.size, InetSocketAddress(target, 53)))
                    val replyBuf = ByteArray(4096)
                    val replyPkt = DatagramPacket(replyBuf, replyBuf.size)
                    upstream.receive(replyPkt)
                    localSock.send(DatagramPacket(replyPkt.data, replyPkt.length, replyTo))
                }
                true
            }.getOrDefault(false)
            if (ok) return
        }
    }

    private companion object {
        const val TAG = "QuickCodeDns"
    }
}
