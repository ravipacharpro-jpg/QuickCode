package dev.quickcode.mobile.data.runtime

import android.content.Context
import android.os.Build
import android.system.Os
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.json.JSONObject

internal sealed interface BootstrapState {
    data object Checking : BootstrapState
    data class Downloading(val receivedBytes: Long, val totalBytes: Long, val message: String) : BootstrapState
    data class Installing(val message: String, val done: Long = 0L, val total: Long = 0L) : BootstrapState
    data class Ready(val releaseName: String, val agentdInstalled: Boolean) : BootstrapState
    data class Failed(val message: String, val recoverable: Boolean = true) : BootstrapState
}

/**
 * Zero-manual Auto-Bootstrap for QuickCode's Ubuntu 24.04.5 ARM64 PRoot runtime:
 * Downloads rootfs tarball, verifies SHA-256, unpacks directly via Commons Compress,
 * configures guest DNS & CA certificates, provisions xz-utils/ca-certificates/git,
 * extracts bundled quickcode-agentd, and validates PRoot execution.
 */
internal class RuntimeBootstrapInstaller(
    context: Context,
    val layout: ProotLayout = ProotLayout(context),
    val dnsCoordinator: GuestDnsCoordinator = GuestDnsCoordinator(context, layout.rootfs),
) {
    private val appContext = context.applicationContext

    fun isInstalled(): Boolean = layout.isInstalled && layout.guestAgentdFile.isFile

    fun installOrRepair(): Flow<BootstrapState> = flow {
        emit(BootstrapState.Checking)
        dnsCoordinator.ensureStarted()

        val spec = runCatching { RuntimeManifestParser.readAsset(appContext) }.getOrElse { err ->
            emit(BootstrapState.Failed("Invalid runtime manifest: ${err.message}", recoverable = false))
            return@flow
        }

        if (!Build.SUPPORTED_ABIS.contains(spec.arch)) {
            emit(BootstrapState.Failed("Requires ${spec.arch}; device reports ${Build.SUPPORTED_ABIS.joinToString()}", recoverable = false))
            return@flow
        }
        if (!layout.binariesPresent) {
            emit(BootstrapState.Failed("PRoot native binaries missing from APK", recoverable = false))
            return@flow
        }

        if (isInstalled()) {
            dnsCoordinator.syncResolvConf()
            configureGuestFiles()
            ensureBundledAgentd()
            val markerRel = runCatching {
                JSONObject(layout.installMarker.readText()).optString("release", "")
            }.getOrNull()
            if (!markerRel.isNullOrBlank() && File(layout.rootfs, "usr/bin/git").exists()) {
                emit(BootstrapState.Ready(markerRel, layout.guestAgentdFile.isFile))
                return@flow
            }
            if (!File(layout.rootfs, "usr/bin/git").exists()) {
                emit(BootstrapState.Installing("Completing tools & certificates"))
                ensureGuestEssentials()
            }
            val rel = runCatching { probeRelease() }.getOrNull()
            if (!rel.isNullOrBlank()) {
                emit(BootstrapState.Ready(rel, layout.guestAgentdFile.isFile))
                return@flow
            }
        }

        val freeBytes = layout.runtimeRoot.apply { mkdirs() }.usableSpace
        if (freeBytes > 0 && freeBytes < spec.rootfs.minimumFreeBytes) {
            emit(BootstrapState.Failed("Low storage: need ${spec.rootfs.minimumFreeBytes / (1024 * 1024)} MB free", recoverable = true))
            return@flow
        }

        val archive = File(appContext.cacheDir, "${spec.rootfs.id}.tar.gz")
        try {
            if (!verifySha256(archive, spec.rootfs.sha256)) {
                archive.delete()
                downloadPinned(spec.rootfs.url, spec.rootfs.sha256, archive) { got, total ->
                    emit(BootstrapState.Downloading(got, total, "Downloading ${spec.rootfs.base}"))
                }
            }

            emit(BootstrapState.Installing("Extracting ${spec.rootfs.base}", 0, spec.rootfs.entries))
            unpackRootfs(archive, spec.rootfs.entries) { count ->
                emit(BootstrapState.Installing("Extracting ${spec.rootfs.base}", count, spec.rootfs.entries))
            }

            emit(BootstrapState.Installing("Configuring guest DNS & certificates"))
            configureGuestFiles()
            dnsCoordinator.syncResolvConf()
            ensureBundledAgentd()

            emit(BootstrapState.Installing("Verifying PRoot Ubuntu execution"))
            val release = probeRelease() ?: run {
                emit(BootstrapState.Failed("PRoot verification failed: could not execute /bin/sh inside rootfs"))
                return@flow
            }

            // Ensure xz-utils + ca-certificates + git are present for dsh/Node 26 & CLI installers.
            emit(BootstrapState.Installing("Installing ca-certificates, xz-utils & git"))
            ensureGuestEssentials()

            layout.installMarker.writeText(
                JSONObject()
                    .put("id", spec.rootfs.id)
                    .put("base", spec.rootfs.base)
                    .put("sha256", spec.rootfs.sha256)
                    .put("release", release)
                    .put("installedAt", System.currentTimeMillis())
                    .toString(),
            )
            archive.delete()
            emit(BootstrapState.Ready(release, layout.guestAgentdFile.isFile))
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            emit(BootstrapState.Failed(t.message ?: "Bootstrap failed", recoverable = true))
        }
    }.flowOn(Dispatchers.IO)

    fun ensureBundledAgentd() {
        val bundledSha = runCatching {
            layout.openAsset("runtime/quickcode-agentd.sha256").bufferedReader().readText().trim().lowercase()
        }.getOrNull().orEmpty()

        val dest = layout.guestAgentdFile
        if (dest.isFile && bundledSha.length == 64 && verifySha256(dest, bundledSha)) {
            dest.setExecutable(true, false)
            return
        }
        dest.parentFile?.mkdirs()
        val tmp = File(dest.parentFile, ".quickcode-agentd.tmp")
        layout.openAsset("runtime/quickcode-agentd").use { input ->
            FileOutputStream(tmp).use { output -> input.copyTo(output) }
        }
        tmp.setExecutable(true, false)
        if (!tmp.renameTo(dest)) {
            tmp.copyTo(dest, overwrite = true)
            tmp.delete()
            dest.setExecutable(true, false)
        }
    }

    private suspend fun downloadPinned(
        urlStr: String,
        expectedSha: String,
        dest: File,
        onProgress: suspend (Long, Long) -> Unit,
    ) {
        val part = File(dest.parentFile, "${dest.name}.part")
        val existing = if (part.isFile) part.length() else 0L
        var attempt = 0
        var lastErr: Throwable? = null
        while (attempt < 3) {
            attempt++
            try {
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20_000
                    readTimeout = 45_000
                    instanceFollowRedirects = true
                    if (existing > 0 && attempt == 1) {
                        setRequestProperty("Range", "bytes=$existing-")
                    }
                }
                val code = conn.responseCode
                val append = code == HttpURLConnection.HTTP_PARTIAL && existing > 0
                if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
                    throw IOException("HTTP $code downloading $urlStr")
                }
                val total = if (append) existing + conn.contentLengthLong else conn.contentLengthLong
                var received = if (append) existing else 0L
                conn.inputStream.use { input ->
                    FileOutputStream(part, append).use { output ->
                        val buf = ByteArray(128 * 1024)
                        var lastEmit = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            received += n
                            val now = System.currentTimeMillis()
                            if (now - lastEmit >= 250L) {
                                lastEmit = now
                                onProgress(received, total)
                            }
                        }
                    }
                }
                onProgress(received, total)
                if (!verifySha256(part, expectedSha)) {
                    part.delete()
                    throw IOException("SHA-256 verification failed for ${dest.name}")
                }
                if (dest.exists()) dest.delete()
                if (!part.renameTo(dest)) {
                    part.copyTo(dest, overwrite = true)
                    part.delete()
                }
                return
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                lastErr = t
            }
        }
        throw IOException("Download failed after retries: ${lastErr?.message}", lastErr)
    }

    private suspend fun unpackRootfs(
        archive: File,
        expectedEntries: Long,
        onEntry: suspend (Long) -> Unit,
    ) {
        layout.rootfs.deleteRecursively()
        layout.rootfs.mkdirs()
        val rootCanonical = layout.rootfs.canonicalFile
        val deferredLinks = mutableListOf<Pair<File, String>>()
        var count = 0L
        var lastEmit = 0L

        TarArchiveInputStream(GzipCompressorInputStream(BufferedInputStream(FileInputStream(archive), 128 * 1024))).use { tar ->
            var entry: TarArchiveEntry? = tar.nextEntry
            val buf = ByteArray(64 * 1024)
            while (entry != null) {
                val rel = entry.name.trimStart('.', '/')
                if (rel.isNotEmpty()) {
                    val target = File(rootCanonical, rel).canonicalFile
                    if (!target.path.startsWith(rootCanonical.path)) {
                        throw IOException("Blocked archive path traversal: ${entry.name}")
                    }
                    when {
                        entry.isDirectory -> {
                            target.mkdirs()
                        }
                        entry.isSymbolicLink -> {
                            target.parentFile?.mkdirs()
                            target.delete()
                            runCatching { Os.symlink(entry.linkName, target.absolutePath) }
                        }
                        entry.isLink -> {
                            deferredLinks += target to entry.linkName.trimStart('.', '/')
                        }
                        entry.isFile -> {
                            target.parentFile?.mkdirs()
                            if (target.exists()) target.delete()
                            FileOutputStream(target).use { out ->
                                while (true) {
                                    val n = tar.read(buf)
                                    if (n < 0) break
                                    out.write(buf, 0, n)
                                }
                            }
                            if ((entry.mode and 0b001_001_001) != 0) {
                                target.setExecutable(true, false)
                            }
                        }
                    }
                }
                count++
                val now = System.currentTimeMillis()
                if (now - lastEmit >= 250L) {
                    lastEmit = now
                    onEntry(count.coerceAtMost(expectedEntries.coerceAtLeast(count)))
                }
                entry = tar.nextEntry
            }
        }

        deferredLinks.forEach { (linkFile, rawTarget) ->
            val target = File(rootCanonical, rawTarget).canonicalFile
            if (target.exists() && target.path.startsWith(rootCanonical.path)) {
                linkFile.parentFile?.mkdirs()
                runCatching { Files.createLink(linkFile.toPath(), target.toPath()) }.onFailure {
                    if (target.isFile) target.copyTo(linkFile, overwrite = true)
                }
            }
        }

        if (!File(layout.rootfs, "bin/sh").exists() || !File(layout.rootfs, "usr/bin/apt").exists()) {
            throw IOException("Unpacked rootfs missing /bin/sh or /usr/bin/apt")
        }
        onEntry(count)
    }

    private fun configureGuestFiles() {
        File(layout.rootfs, "root/workspace").mkdirs()
        File(layout.rootfs, "root/.local/bin").mkdirs()
        File(layout.rootfs, "tmp").mkdirs()
        File(layout.rootfs, "etc/hosts").writeText("127.0.0.1 localhost\n::1 localhost\n")
        File(layout.rootfs, "etc/dpkg/dpkg.cfg.d").apply { mkdirs() }
            .resolve("quickcode-unsafe-io")
            .writeText("force-unsafe-io\n")
        File(layout.rootfs, "etc/gitconfig").writeText("[core]\n\tcreateObject = rename\n")
        installAndroidCertsFallback()
    }

    private fun installAndroidCertsFallback() {
        val certOut = File(layout.rootfs, "etc/ssl/certs/ca-certificates.crt")
        if (certOut.isFile && certOut.length() > 4096) return
        certOut.parentFile?.mkdirs()
        val certDirs = listOf(
            File("/apex/com.android.conscrypt/cacerts"),
            File("/system/etc/security/cacerts"),
        )
        val pemBuilder = StringBuilder()
        certDirs.firstOrNull { it.isDirectory }?.listFiles()?.forEach { f ->
            if (f.isFile) {
                val txt = runCatching { f.readText() }.getOrNull() ?: return@forEach
                val idx = txt.indexOf("-----BEGIN CERTIFICATE-----")
                val endIdx = txt.indexOf("-----END CERTIFICATE-----")
                if (idx >= 0 && endIdx > idx) {
                    pemBuilder.append(txt.substring(idx, endIdx + "-----END CERTIFICATE-----".length)).append('\n')
                }
            }
        }
        if (pemBuilder.isNotEmpty()) {
            certOut.writeText(pemBuilder.toString())
        }
    }

    private fun ensureGuestEssentials() {
        val res = runGuestSync(
            listOf(
                "/bin/sh",
                "-c",
                "export DEBIAN_FRONTEND=noninteractive; " +
                    "if ! command -v xz >/dev/null 2>&1 || ! command -v git >/dev/null 2>&1 || [ ! -s /etc/ssl/certs/ca-certificates.crt ]; then " +
                    "dpkg --configure -a || true; " +
                    "apt-get update -qq && apt-get install -y -qq --no-install-recommends ca-certificates xz-utils git curl; " +
                    "fi",
            ),
        )
        if (res.first != 0) {
            android.util.Log.w("QuickCodeBootstrap", "ensureGuestEssentials exit=${res.first}: ${res.second.takeLast(500)}")
        }
    }

    private fun probeRelease(): String? {
        val res = runGuestSync(listOf("/bin/sh", "-c", ". /etc/os-release 2>/dev/null; echo \"\${PRETTY_NAME:-Ubuntu}\""))
        if (res.first != 0) return null
        return res.second.trim().lineSequence().lastOrNull()?.takeIf { it.isNotBlank() }
    }

    private fun runGuestSync(cmd: List<String>): Pair<Int, String> {
        val stubPort = dnsCoordinator.ensureStarted()
        val argv = layout.prootCommand(cmd)
        val proc = NativeProcess.start(argv, layout.hostEnvironment(stubPort), appContext.filesDir.absolutePath)
        return try {
            val out = proc.output.bufferedReader().use { it.readText() }
            val code = proc.waitFor()
            code to out
        } finally {
            proc.destroy()
        }
    }

    private fun verifySha256(file: File, expectedHex: String): Boolean {
        if (!file.isFile || expectedHex.length != 64) return false
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(128 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        val actual = md.digest().joinToString("") { "%02x".format(it) }
        return actual.equals(expectedHex, ignoreCase = true)
    }
}
