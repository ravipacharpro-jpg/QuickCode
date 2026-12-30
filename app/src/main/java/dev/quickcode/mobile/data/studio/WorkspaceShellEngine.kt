package dev.quickcode.mobile.data.studio

import android.content.Context
import dev.quickcode.mobile.domain.SetupItem
import java.io.File
import java.util.concurrent.TimeUnit
import org.json.JSONObject

/**
 * Owns QuickCode's local app-private workspace files, shell runner,
 * and manifest-verified component inventory (`assets/runtime/manifest.json`).
 */
class WorkspaceShellEngine(private val context: Context) {
    private val app = context.applicationContext
    val workspaceDir: File = File(app.filesDir, "workspaces/default").apply { mkdirs() }
    val runtimeRoot: File = File(app.filesDir, "quickcode-runtime").apply { mkdirs() }

    fun ensureStarterFiles() {
        val welcome = File(workspaceDir, "hello_quickcode.sh")
        if (!welcome.exists()) {
            welcome.writeText("#!/system/bin/sh\necho \"Hello from QuickCode workspace!\"\nuname -a\n")
        }
    }

    fun listFiles(): List<String> {
        ensureStarterFiles()
        return workspaceDir.listFiles()?.map { it.name }?.sorted().orEmpty()
    }

    fun saveFile(name: String, content: String): String {
        val clean = name.trim().replace("/", "_")
        require(clean.isNotEmpty()) { "File name cannot be empty" }
        val target = File(workspaceDir, clean)
        target.writeText(content)
        return "Saved ${target.name} (${content.length} chars)"
    }

    fun runShell(command: String): String {
        val cmd = command.trim()
        if (cmd.isEmpty()) return "Empty command"
        return runCatching {
            val proc = ProcessBuilder("/system/bin/sh", "-c", cmd)
                .directory(workspaceDir)
                .redirectErrorStream(true)
                .start()
            val finished = proc.waitFor(10, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return "Command timed out after 10s"
            }
            val output = proc.inputStream.bufferedReader().readText().trim()
            val code = proc.exitValue()
            if (output.isEmpty()) "(exit $code)" else "$output\n(exit $code)"
        }.getOrElse { "Shell error: ${it.message}" }
    }

    fun inspectManifest(): List<SetupItem> {
        return runCatching {
            val raw = app.assets.open("runtime/manifest.json").bufferedReader().use { it.readText() }
            val json = JSONObject(raw)
            val arr = json.getJSONArray("components")
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val marker = obj.optString("marker_file")
                    val installed = marker.isNotEmpty() && File(runtimeRoot, marker).exists()
                    add(
                        SetupItem(
                            id = obj.getString("id"),
                            name = obj.getString("display_name"),
                            installed = installed,
                            required = obj.optBoolean("required", false),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}
