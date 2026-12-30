package dev.quickcode.mobile.data.runtime

import android.content.Context
import java.io.File
import java.io.InputStream

/**
 * Physical host-side layout for QuickCode's Ubuntu 24.04.5 ARM64 PRoot runtime.
 */
internal class ProotLayout(context: Context) {
    private val appContext = context.applicationContext
    val nativeLibDir = File(appContext.applicationInfo.nativeLibraryDir)

    val prootBinary = File(nativeLibDir, "libproot.so")
    val prootLoader = File(nativeLibDir, "libprootloader.so")

    val runtimeRoot = File(appContext.filesDir, "runtime")
    val rootfs = File(runtimeRoot, "rootfs")
    val tmpDir = File(runtimeRoot, "tmp")
    val workspaceDir = File(runtimeRoot, "workspace")
    val guestAgentdFile = File(rootfs, "usr/local/bin/quickcode-agentd")
    val installMarker = File(rootfs, ".quickcode-rootfs.json")

    val binariesPresent: Boolean
        get() = prootBinary.isFile && prootLoader.isFile

    val isInstalled: Boolean
        get() = installMarker.isFile && File(rootfs, "bin/sh").exists() && File(rootfs, "usr/bin/apt").exists()

    fun openAsset(path: String): InputStream = appContext.assets.open(path)

    fun hostEnvironment(dnsStubPort: Int): Map<String, String> {
        tmpDir.mkdirs()
        return buildMap {
            put("PROOT_LOADER", prootLoader.absolutePath)
            put("PROOT_TMP_DIR", tmpDir.absolutePath)
            put("PROOT_L2S_DIR", File(runtimeRoot, "l2s").apply { mkdirs() }.absolutePath)
            put("LD_LIBRARY_PATH", nativeLibDir.absolutePath)
            put("PROOT_VERBOSE", "-1")
            if (dnsStubPort > 0) {
                put("PROOT_DNS_STUB_PORT", dnsStubPort.toString())
            }
        }
    }

    fun prootCommand(guestCommand: List<String>, guestEnv: Map<String, String> = emptyMap()): List<String> {
        workspaceDir.mkdirs()
        val envPairs = buildMap {
            put("HOME", "/root")
            put("USER", "root")
            put("TERM", "xterm-256color")
            put("LANG", "C.UTF-8")
            put("PATH", "/root/.local/bin:/root/.opencode/bin:/opt/quickcode/node/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin")
            put("SSL_CERT_FILE", "/etc/ssl/certs/ca-certificates.crt")
            putAll(guestEnv)
        }.entries.map { (k, v) -> "$k=$v" }

        return buildList {
            add(prootBinary.absolutePath)
            add("--kill-on-exit")
            add("--link2symlink")
            add("-0")
            add("-r")
            add(rootfs.absolutePath)
            add("-b")
            add("/dev")
            add("-b")
            add("/proc")
            add("-b")
            add("/sys")
            add("-b")
            add("${workspaceDir.absolutePath}:/root/workspace")
            add("-w")
            add("/root")
            add("/usr/bin/env")
            add("-i")
            addAll(envPairs)
            addAll(guestCommand)
        }
    }
}
