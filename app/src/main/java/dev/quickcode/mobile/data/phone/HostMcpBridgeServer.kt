package dev.quickcode.mobile.data.phone

import android.util.Log
import dev.quickcode.mobile.data.browser.WebViewCdpEngine
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

/**
 * Authenticated loopback HTTP/1.1 reverse-bridge allowing PRoot `quickcode-agentd` MCP tools
 * (`phone_dispatch`, `browser_action`) to invoke real Android Layer-1/2/3 & CDP APIs directly.
 */
internal class HostMcpBridgeServer(
    private val internalPhone: InternalPhoneEngine,
    private val virtualScreen: VirtualScreenManager,
    private val webViewCdp: WebViewCdpEngine,
) {
    val token: String = ByteArray(24).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var workerPool: ExecutorService? = null
    @Volatile var port: Int = 0
        private set

    fun ensureStarted(): Int {
        if (serverSocket != null && port > 0) return port
        val ss = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val idx = AtomicInteger(0)
        val pool = Executors.newFixedThreadPool(8) { r ->
            Thread(r, "QuickCode-Bridge-${idx.incrementAndGet()}").apply { isDaemon = true }
        }
        serverSocket = ss
        workerPool = pool
        port = ss.localPort
        thread(isDaemon = true, name = "QuickCode-HostBridge") {
            while (!ss.isClosed) {
                val sock = runCatching { ss.accept() }.getOrNull() ?: break
                runCatching { pool.execute { handleClient(sock) } }.onFailure { runCatching { sock.close() } }
            }
        }
        return port
    }

    fun stop() {
        runCatching { serverSocket?.close() }
        runCatching { workerPool?.shutdownNow() }
        workerPool = null
        serverSocket = null
        port = 0
    }

    private fun handleClient(sock: Socket) {
        sock.use { s ->
            runCatching {
                s.soTimeout = 10_000
                val inp = BufferedInputStream(s.inputStream)
                val headers = readHeaderBlock(inp) ?: return
                val lines = headers.split("\r\n")
                val requestLine = lines.firstOrNull().orEmpty().split(" ")
                val method = requestLine.getOrNull(0).orEmpty()
                val path = requestLine.getOrNull(1).orEmpty()

                val authHeader = lines.firstOrNull { it.startsWith("Authorization:", ignoreCase = true) }
                    ?.substringAfter(":")?.trim().orEmpty()
                val gotToken = authHeader.removePrefix("Bearer ").trim()
                if (!MessageDigest.isEqual(gotToken.toByteArray(), token.toByteArray())) {
                    writeResponse(s, 401, JSONObject().put("error", "unauthorized").toString())
                    return
                }

                val contentLen = lines.firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
                    ?.substringAfter(":")?.trim()?.toIntOrNull() ?: 0
                if (contentLen < 0 || contentLen > 2 * 1024 * 1024) {
                    writeResponse(s, 413, JSONObject().put("error", "payload too large").toString())
                    return
                }
                val bodyBytes = ByteArray(contentLen)
                var off = 0
                while (off < bodyBytes.size) {
                    val n = inp.read(bodyBytes, off, bodyBytes.size - off)
                    if (n < 0) break
                    off += n
                }
                val body = if (method == "POST" && bodyBytes.isNotEmpty()) {
                    try {
                        JSONObject(String(bodyBytes, Charsets.UTF_8))
                    } catch (_: Throwable) {
                        writeResponse(s, 400, JSONObject().put("error", "invalid json body").toString())
                        return
                    }
                } else {
                    JSONObject()
                }

                val (code, respJson) = when (path) {
                    "/bridge/phone" -> handlePhone(body)
                    "/bridge/browser" -> handleBrowser(body)
                    else -> 404 to JSONObject().put("error", "unknown bridge path $path").toString()
                }
                writeResponse(s, code, respJson)
            }.onFailure {
                Log.w(TAG, "Bridge client error", it)
            }
        }
    }

    private fun handlePhone(args: JSONObject): Pair<Int, String> {
        val layer = args.optString("layer", "internal").lowercase()
        val action = args.optString("action", "telemetry").lowercase()
        return when (layer) {
            "internal" -> when (action) {
                "list_apps" -> 200 to JSONObject().put("ok", true).put("apps", internalPhone.listAppsJson()).toString()
                "open_app" -> {
                    val res = internalPhone.openApp(args.optString("query"))
                    res.fold(
                        onSuccess = { 200 to JSONObject().put("ok", true).put("opened", it.packageName).put("label", it.label).toString() },
                        onFailure = { 400 to JSONObject().put("ok", false).put("error", it.message).toString() },
                    )
                }
                "open_url" -> internalPhone.openUrl(args.optString("query")).fold(
                    onSuccess = { 200 to JSONObject().put("ok", true).put("url", it).toString() },
                    onFailure = { 400 to JSONObject().put("ok", false).put("error", it.message).toString() },
                )
                "web_search" -> internalPhone.webSearch(args.optString("query")).fold(
                    onSuccess = { 200 to JSONObject().put("ok", true).put("searched", it).toString() },
                    onFailure = { 400 to JSONObject().put("ok", false).put("error", it.message).toString() },
                )
                "open_settings" -> internalPhone.openSettingsSection(args.optString("query")).fold(
                    onSuccess = { 200 to JSONObject().put("ok", true).put("settings", it).toString() },
                    onFailure = { 400 to JSONObject().put("ok", false).put("error", it.message).toString() },
                )
                else -> 200 to internalPhone.telemetryJson().put("ok", true).toString()
            }
            "accessibility" -> {
                val svc = QuickCodeAccessibilityService.instance
                    ?: return 503 to JSONObject().put("ok", false).put("error", "AccessibilityService is not enabled. Enable QuickCode Smart Automation in Android Settings.").toString()
                if (action == "read_tree") {
                    val nodes = svc.refreshTreeInternal()
                    val arr = JSONArray()
                    nodes.forEach { n ->
                        arr.put(
                            JSONObject()
                                .put("index", n.index)
                                .put("label", n.label)
                                .put("viewId", n.viewId)
                                .put("bounds", n.bounds)
                                .put("clickable", n.clickable)
                                .put("editable", n.editable)
                                .put("isPassword", n.isPassword),
                        )
                    }
                    200 to JSONObject()
                        .put("ok", true)
                        .put("foregroundPackage", QuickCodeAccessibilityService.state.value.foregroundPackage)
                        .put("handoff", QuickCodeAccessibilityService.state.value.handoffRequired?.reason ?: "")
                        .put("nodes", arr)
                        .toString()
                } else {
                    val idx = if (args.has("index") && !args.isNull("index")) args.optInt("index") else null
                    val res = runBlocking {
                        svc.findActAndProve(
                            action = action,
                            targetIndex = idx,
                            query = args.optString("query").ifBlank { null },
                            text = args.optString("text").ifBlank { null },
                        )
                    }
                    res.fold(
                        onSuccess = { 200 to JSONObject().put("ok", true).put("proof", it).toString() },
                        onFailure = { 409 to JSONObject().put("ok", false).put("error", it.message).toString() },
                    )
                }
            }
            "virtual_screen" -> when (action) {
                "start" -> virtualScreen.start(initialUrl = args.optString("query", "https://example.com")).fold(
                    onSuccess = { 200 to JSONObject().put("ok", true).put("displayId", it.displayId).toString() },
                    onFailure = { 500 to JSONObject().put("ok", false).put("error", it.message).toString() },
                )
                "stop" -> {
                    virtualScreen.stop()
                    200 to JSONObject().put("ok", true).toString()
                }
                "navigate" -> {
                    virtualScreen.navigate(args.optString("query", "https://example.com"))
                    200 to JSONObject().put("ok", true).toString()
                }
                "tap" -> {
                    val parts = args.optString("query").split(',')
                    val x = parts.getOrNull(0)?.trim()?.toFloatOrNull() ?: 360f
                    val y = parts.getOrNull(1)?.trim()?.toFloatOrNull() ?: 640f
                    virtualScreen.tap(x, y)
                    200 to JSONObject().put("ok", true).put("tapped", "$x,$y").toString()
                }
                "eval" -> virtualScreen.evaluateScript(args.optString("expression", args.optString("query", "document.title"))).fold(
                    onSuccess = { 200 to JSONObject().put("ok", true).put("result", it).toString() },
                    onFailure = { 500 to JSONObject().put("ok", false).put("error", it.message).toString() },
                )
                "snapshot" -> {
                    val b64 = virtualScreen.captureSnapshotBase64()
                    200 to JSONObject().put("ok", b64 != null).put("png_base64_len", b64?.length ?: 0).toString()
                }
                else -> 400 to JSONObject().put("error", "unknown virtual_screen action $action").toString()
            }
            else -> 400 to JSONObject().put("error", "unknown phone layer $layer").toString()
        }
    }

    private fun handleBrowser(args: JSONObject): Pair<Int, String> {
        val action = args.optString("action", "targets").lowercase()
        return when (action) {
            "targets" -> runCatching {
                val arr = runBlocking { webViewCdp.listTargets() }
                val vs = virtualScreen.state.value
                200 to JSONObject().put("ok", true).put("targets", arr).put("vscreen_active", vs.active).put("vscreen_url", vs.currentUrl).toString()
            }.getOrElse {
                val vs = virtualScreen.state.value
                200 to JSONObject().put("ok", true).put("targets", JSONArray()).put("vscreen_active", vs.active).put("vscreen_url", vs.currentUrl).toString()
            }
            "navigate" -> {
                val url = args.optString("url", "https://example.com")
                val cdp = runBlocking { webViewCdp.navigateCdp(url) }
                if (cdp.isSuccess) {
                    200 to JSONObject().put("ok", true).put("result", cdp.getOrDefault("")).toString()
                } else {
                    virtualScreen.navigate(url)
                    200 to JSONObject().put("ok", true).put("mode", "vscreen").put("url", url).toString()
                }
            }
            "eval" -> {
                val expr = args.optString("expression", "document.title")
                val cdp = runBlocking { webViewCdp.evaluate(expr) }
                if (cdp.isSuccess) {
                    200 to JSONObject().put("ok", true).put("result", cdp.getOrDefault("")).toString()
                } else {
                    virtualScreen.evaluateScript(expr).fold(
                        onSuccess = { 200 to JSONObject().put("ok", true).put("mode", "vscreen").put("result", it).toString() },
                        onFailure = { 500 to JSONObject().put("ok", false).put("error", it.message).toString() },
                    )
                }
            }
            "dom" -> {
                val domExpr = "JSON.stringify({title:document.title,url:location.href,links:document.links.length,text:document.body?document.body.innerText.slice(0,500):''})"
                val cdp = runBlocking { webViewCdp.domSnapshot() }
                if (cdp.isSuccess) {
                    200 to JSONObject().put("ok", true).put("result", cdp.getOrDefault("")).toString()
                } else {
                    virtualScreen.evaluateScript(domExpr).fold(
                        onSuccess = { 200 to JSONObject().put("ok", true).put("mode", "vscreen").put("result", it).toString() },
                        onFailure = { 500 to JSONObject().put("ok", false).put("error", it.message).toString() },
                    )
                }
            }
            "screenshot" -> {
                val cdp = runBlocking { webViewCdp.captureScreenshotBase64() }
                if (cdp.isSuccess) {
                    200 to JSONObject().put("ok", true).put("png_base64_len", cdp.getOrDefault("").length).toString()
                } else {
                    if (!virtualScreen.state.value.active) virtualScreen.start()
                    val b64 = virtualScreen.captureSnapshotBase64()
                    if (b64 != null) 200 to JSONObject().put("ok", true).put("mode", "vscreen").put("png_base64_len", b64.length).toString()
                    else 500 to JSONObject().put("ok", false).put("error", cdp.exceptionOrNull()?.message ?: "screenshot failed").toString()
                }
            }
            else -> 400 to JSONObject().put("error", "unknown browser action $action").toString()
        }
    }

    private fun readHeaderBlock(inp: BufferedInputStream): String? {
        val baos = ByteArrayOutputStream()
        var state = 0
        while (baos.size() < 16 * 1024) {
            val b = inp.read()
            if (b < 0) return null
            baos.write(b)
            state = when {
                (state == 0 || state == 2) && b == '\r'.code -> state + 1
                state == 1 && b == '\n'.code -> 2
                state == 3 && b == '\n'.code -> break
                else -> 0
            }
        }
        return if (state == 3) baos.toString("ISO-8859-1") else null
    }

    private fun writeResponse(s: Socket, code: Int, jsonBody: String) {
        val bytes = jsonBody.toByteArray(Charsets.UTF_8)
        val status = if (code in 200..299) "OK" else "ERR"
        val hdr = "HTTP/1.1 $code $status\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        s.outputStream.write(hdr.toByteArray(Charsets.ISO_8859_1))
        s.outputStream.write(bytes)
        s.outputStream.flush()
    }

    private companion object {
        const val TAG = "HostMcpBridge"
    }
}
