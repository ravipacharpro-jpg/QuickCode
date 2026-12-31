package dev.quickcode.mobile.data.studio

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dev.quickcode.mobile.data.runtime.NativeProcess
import dev.quickcode.mobile.data.runtime.RuntimeBootstrapInstaller
import java.io.File
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class WorkspaceFileEntry(
    val relativePath: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
)

internal data class WorkspaceGitStatus(
    val initialized: Boolean = false,
    val branch: String = "",
    val remoteUrl: String = "",
    val userName: String = "",
    val userEmail: String = "",
    val hasToken: Boolean = false,
    val busy: Boolean = false,
    val porcelain: List<String> = emptyList(),
    val logLines: List<String> = emptyList(),
    val lastOutput: String = "",
)

/**
 * Path-traversal-safe File Manager / Editor inside PRoot `/root/workspace`
 * plus real `/usr/bin/git` CLI operations executed inside Ubuntu PRoot.
 */
internal class WorkspaceStudioEngine(
    private val context: Context,
    private val installer: RuntimeBootstrapInstaller,
) {
    private val prefs by lazy {
        context.applicationContext.getSharedPreferences("quickcode_git_creds", Context.MODE_PRIVATE)
    }
    val rootDir: File get() = installer.layout.workspaceDir.apply { mkdirs() }

    private fun resolveSafe(relPath: String): File {
        val base = rootDir.canonicalFile
        val clean = relPath.trim().trimStart('/')
        val target = (if (clean.isEmpty()) base else File(base, clean)).canonicalFile
        if (target != base && !target.path.startsWith(base.path + File.separator)) {
            throw IOException("Blocked path escape: $relPath")
        }
        return target
    }

    fun listEntries(relDir: String = ""): List<WorkspaceFileEntry> {
        val dir = resolveSafe(relDir)
        if (!dir.isDirectory) return emptyList()
        val basePath = rootDir.canonicalPath
        return dir.listFiles().orEmpty()
            .filter { it.name != ".git" }
            .sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
            .map { f ->
                val rel = f.canonicalPath.removePrefix(basePath).trimStart(File.separatorChar)
                WorkspaceFileEntry(
                    relativePath = rel,
                    name = f.name,
                    isDirectory = f.isDirectory,
                    sizeBytes = if (f.isFile) f.length() else 0L,
                )
            }
    }

    fun readFile(relPath: String): Result<String> = runCatching {
        val f = resolveSafe(relPath)
        require(f.isFile) { "Not a file: $relPath" }
        require(f.length() <= 512 * 1024) { "File too large (>512 KB)" }
        f.readText(Charsets.UTF_8)
    }

    fun writeFile(relPath: String, content: String): Result<Unit> = runCatching {
        val f = resolveSafe(relPath)
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, ".${f.name}.tmp")
        tmp.writeText(content, Charsets.UTF_8)
        if (!tmp.renameTo(f)) {
            f.writeText(content, Charsets.UTF_8)
            tmp.delete()
        }
    }

    fun deleteEntry(relPath: String): Result<Unit> = runCatching {
        val f = resolveSafe(relPath)
        require(f != rootDir.canonicalFile) { "Cannot delete workspace root" }
        check(f.deleteRecursively()) { "Failed to delete $relPath" }
    }

    fun createFolder(relPath: String): Result<Unit> = runCatching {
        val clean = relPath.trim().trim('/')
        require(clean.isNotEmpty()) { "Folder name is required" }
        val f = resolveSafe(clean)
        require(f != rootDir.canonicalFile) { "Folder name is required" }
        if (!f.exists()) {
            check(f.mkdirs()) { "Failed to create folder: $clean" }
        } else {
            require(f.isDirectory) { "Path already exists as a file: $clean" }
        }
    }

    suspend fun inspectGit(): WorkspaceGitStatus = withContext(Dispatchers.IO) {
        val hasTok = savedToken().isNotBlank()
        val savedName = prefs.getString("git_user_name", "")?.trim().orEmpty()
        val savedEmail = prefs.getString("git_user_email", "")?.trim().orEmpty()
        if (!installer.isInstalled()) {
            return@withContext WorkspaceGitStatus(
                userName = savedName,
                userEmail = savedEmail,
                hasToken = hasTok,
                lastOutput = "Ubuntu runtime not ready",
            )
        }
        if (!File(rootDir, ".git").isDirectory) {
            return@withContext WorkspaceGitStatus(
                initialized = false,
                userName = savedName,
                userEmail = savedEmail,
                hasToken = hasTok,
                lastOutput = "Workspace is not a Git repository yet",
            )
        }
        val revRes = runGit("symbolic-ref", "--short", "HEAD")
        val branch = if (revRes.first == 0 && revRes.second.isNotBlank()) {
            revRes.second.trim()
        } else {
            val headRes = runGit("rev-parse", "--short", "HEAD")
            if (headRes.first == 0) headRes.second.trim() else "main"
        }
        val remoteRes = runGit("remote", "get-url", "origin")
        val remote = if (remoteRes.first == 0) scrubToken(remoteRes.second.trim()) else ""
        val statusRes = runGit("status", "--porcelain")
        val status = if (statusRes.first == 0) statusRes.second.lines().filter { it.isNotBlank() } else emptyList()
        val logRes = runGit("log", "--oneline", "-n", "12")
        val log = if (logRes.first == 0) logRes.second.lines().filter { it.isNotBlank() } else emptyList()
        val nameRes = runGit("config", "--get", "user.name")
        val emailRes = runGit("config", "--get", "user.email")
        val resolvedName = nameRes.second.takeIf { nameRes.first == 0 && it.isNotBlank() } ?: savedName
        val resolvedEmail = emailRes.second.takeIf { emailRes.first == 0 && it.isNotBlank() } ?: savedEmail
        WorkspaceGitStatus(
            initialized = true,
            branch = branch,
            remoteUrl = remote,
            userName = resolvedName,
            userEmail = resolvedEmail,
            hasToken = hasTok,
            porcelain = status,
            logLines = log,
            lastOutput = "git $branch (${status.size} changed)",
        )
    }

    suspend fun gitConfigureGitHub(
        remoteUrl: String,
        userName: String,
        userEmail: String,
        token: String,
    ): WorkspaceGitStatus = withContext(Dispatchers.IO) {
        if (!File(rootDir, ".git").isDirectory && remoteUrl.isNotBlank()) {
            runGit("init", "-b", "main")
        }
        val cleanName = userName.trim()
        val cleanEmail = userEmail.trim()
        if (cleanName.isNotEmpty()) {
            prefs.edit().putString("git_user_name", cleanName).apply()
            if (File(rootDir, ".git").isDirectory) runGit("config", "user.name", cleanName)
        }
        if (cleanEmail.isNotEmpty()) {
            prefs.edit().putString("git_user_email", cleanEmail).apply()
            if (File(rootDir, ".git").isDirectory) runGit("config", "user.email", cleanEmail)
        }
        if (token.isNotBlank()) {
            saveToken(token.trim())
        }
        val cleanUrl = remoteUrl.trim()
        var msg = "GitHub settings saved"
        if (cleanUrl.isNotBlank()) {
            val hasOrigin = runGit("remote", "get-url", "origin").first == 0
            val res = if (hasOrigin) runGit("remote", "set-url", "origin", cleanUrl) else runGit("remote", "add", "origin", cleanUrl)
            msg = if (res.first == 0) "Connected origin: $cleanUrl" else scrubToken(res.second.ifBlank { "Remote config failed" })
        }
        inspectGit().copy(lastOutput = msg)
    }

    suspend fun gitClone(repoUrl: String, targetDir: String = ""): WorkspaceGitStatus = withContext(Dispatchers.IO) {
        val cleanUrl = repoUrl.trim()
        if (!cleanUrl.startsWith("https://") && !cleanUrl.startsWith("http://") && !cleanUrl.startsWith("ssh://") && !cleanUrl.startsWith("git@")) {
            return@withContext inspectGit().copy(lastOutput = "Invalid repo URL (expected https://...)")
        }
        val rawFolder = targetDir.trim().trim('/').ifBlank {
            cleanUrl.substringAfterLast('/').substringBefore('?').removeSuffix(".git")
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .ifBlank { "cloned-repo" }
        }
        val dest = runCatching { resolveSafe(rawFolder) }.getOrElse {
            return@withContext inspectGit().copy(lastOutput = "Invalid clone folder: ${it.message}")
        }
        if (dest.exists() && !dest.listFiles().isNullOrEmpty()) {
            return@withContext inspectGit().copy(lastOutput = "Folder '$rawFolder' already exists and is not empty")
        }
        val res = runGitWithAuth("clone", cleanUrl, "/root/workspace/$rawFolder")
        val msg = if (res.first == 0) {
            "Cloned into /root/workspace/$rawFolder"
        } else {
            scrubToken(res.second.ifBlank { "Clone failed (${res.first})" })
        }
        inspectGit().copy(lastOutput = msg)
    }

    suspend fun gitPull(): WorkspaceGitStatus = withContext(Dispatchers.IO) {
        val status = inspectGit()
        if (!status.initialized) return@withContext status.copy(lastOutput = "Initialize git repository first")
        val branch = status.branch.ifBlank { "main" }
        val res = runGitWithAuth("pull", "origin", branch)
        inspectGit().copy(lastOutput = scrubToken(res.second.ifBlank { if (res.first == 0) "Pulled $branch" else "Pull failed (${res.first})" }))
    }

    suspend fun gitPush(): WorkspaceGitStatus = withContext(Dispatchers.IO) {
        val status = inspectGit()
        if (!status.initialized) return@withContext status.copy(lastOutput = "Initialize git repository first")
        val branch = status.branch.ifBlank { "main" }
        val res = runGitWithAuth("push", "-u", "origin", branch)
        inspectGit().copy(lastOutput = scrubToken(res.second.ifBlank { if (res.first == 0) "Pushed to $branch" else "Push failed (${res.first})" }))
    }

    private fun getOrCreateAesKey(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey) ?: run {
            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            gen.init(spec)
            gen.generateKey()
        }
    }.getOrNull()

    private fun saveToken(rawToken: String) {
        val key = getOrCreateAesKey()
        if (key != null) {
            val encrypted = runCatching {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, key)
                val ivB64 = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
                val ctB64 = Base64.encodeToString(cipher.doFinal(rawToken.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
                "enc:$ivB64:$ctB64"
            }.getOrNull()
            if (encrypted != null) {
                prefs.edit().putString("github_pat_enc", encrypted).remove("github_pat").apply()
                return
            }
        }
        prefs.edit().putString("github_pat", rawToken).apply()
    }

    private fun savedToken(): String {
        val enc = prefs.getString("github_pat_enc", "")?.trim().orEmpty()
        if (enc.startsWith("enc:")) {
            val parts = enc.removePrefix("enc:").split(":", limit = 2)
            if (parts.size == 2) {
                val key = getOrCreateAesKey()
                if (key != null) {
                    val plain = runCatching {
                        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
                        val ct = Base64.decode(parts[1], Base64.NO_WRAP)
                        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                        String(cipher.doFinal(ct), Charsets.UTF_8).trim()
                    }.getOrNull()
                    if (!plain.isNullOrEmpty()) return plain
                }
            }
        }
        val legacy = prefs.getString("github_pat", "")?.trim().orEmpty()
        if (legacy.isNotEmpty()) {
            saveToken(legacy)
        }
        return legacy
    }

    private companion object {
        const val KEY_ALIAS = "quickcode_git_key"
    }

    private fun scrubToken(raw: String): String {
        val pat = savedToken()
        return if (pat.isNotEmpty()) raw.replace(pat, "••••") else raw
    }

    private fun runGitWithAuth(vararg args: String): Pair<Int, String> {
        val pat = savedToken()
        if (pat.isBlank()) return runGit(*args)
        val basic = Base64.encodeToString("x-access-token:$pat".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val authArgs = buildList {
            add("-c"); add("http.https://github.com/.extraheader=AUTHORIZATION: basic $basic")
            addAll(args)
        }
        return runGit(*authArgs.toTypedArray())
    }

    suspend fun gitInit(): WorkspaceGitStatus = withContext(Dispatchers.IO) {
        val initRes = runGit("init", "-b", "main")
        runGit("config", "user.name", "QuickCode")
        runGit("config", "user.email", "quickcode@local")
        inspectGit().copy(lastOutput = initRes.second.ifBlank { "Initialized Git repository on main" })
    }

    suspend fun gitCommitAll(message: String): WorkspaceGitStatus = withContext(Dispatchers.IO) {
        val cleanMsg = message.trim().ifBlank { "Update from QuickCode Studio" }
        val addRes = runGit("add", "-A")
        if (addRes.first != 0) {
            return@withContext inspectGit().copy(lastOutput = addRes.second.ifBlank { "git add failed (${addRes.first})" })
        }
        val commitRes = runGit("commit", "-m", cleanMsg)
        inspectGit().copy(lastOutput = commitRes.second.ifBlank { "Commit exit=${commitRes.first}" })
    }

    suspend fun gitDiff(): String = withContext(Dispatchers.IO) {
        val unstaged = runGit("diff").second
        val staged = runGit("diff", "--cached").second
        listOf(unstaged, staged).filter { it.isNotBlank() }.joinToString("\n").ifBlank { "(No uncommitted diff)" }
    }

    private fun runGit(vararg args: String): Pair<Int, String> {
        val stubPort = installer.dnsCoordinator.ensureStarted()
        val cmd = buildList {
            add("/usr/bin/git")
            add("-C"); add("/root/workspace")
            add("-c"); add("safe.directory=/root/workspace")
            addAll(args)
        }
        val proc = NativeProcess.start(
            installer.layout.prootCommand(cmd, guestEnv = mapOf("GIT_TERMINAL_PROMPT" to "0")),
            installer.layout.hostEnvironment(stubPort),
            installer.layout.runtimeRoot.absolutePath,
        )
        return try {
            val out = proc.output.bufferedReader().use { it.readText() }
            val code = proc.waitFor()
            code to out.trim()
        } finally {
            proc.destroy()
        }
    }
}
