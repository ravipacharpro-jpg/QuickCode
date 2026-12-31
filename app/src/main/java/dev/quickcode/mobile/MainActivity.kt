package dev.quickcode.mobile

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import dev.quickcode.mobile.data.gateway.QuickCodeGateway
import dev.quickcode.mobile.domain.AttachmentKind
import dev.quickcode.mobile.domain.QuickCodeIntent
import dev.quickcode.mobile.domain.QuickCodeTab
import dev.quickcode.mobile.ui.QuickCodeRoot
import dev.quickcode.mobile.ui.theme.QuickCodeTheme
import java.io.File

class MainActivity : ComponentActivity() {
    private val gateway: QuickCodeGateway by lazy { (application as QuickCodeApp).gateway }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { syncPermissionState() }

    private val attachLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) attachUri(uri)
    }

    private val photoPickerLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri: Uri? ->
        if (uri != null) attachUri(uri, mimeHint = "image/*")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        requestMissingPermissions()
        syncPermissionState()
        handleIncomingIntent(intent)
        setContent {
            QuickCodeTheme {
                QuickCodeRoot(
                    gateway = gateway,
                    onRequestPermissions = ::requestMissingPermissions,
                    onPickPhoto = {
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                    onPickFile = { attachLauncher.launch(arrayOf("*/*")) },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        syncPermissionState()
        gateway.onAppResumed()
    }

    override fun onPause() {
        gateway.onAppPaused()
        super.onPause()
    }

    private fun requestMissingPermissions() {
        val needed = buildList {
            if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                add(Manifest.permission.RECORD_AUDIO)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun syncPermissionState() {
        val micOk = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val notifOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        gateway.dispatch(QuickCodeIntent.UpdatePermissions(micGranted = micOk, notificationsGranted = notifOk))
    }

    private fun handleIncomingIntent(incoming: Intent?) {
        if (incoming == null || incoming.action != Intent.ACTION_SEND) return
        val mime = incoming.type.orEmpty()
        val sharedText = incoming.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        if (sharedText.isNotEmpty()) {
            gateway.dispatch(QuickCodeIntent.AddAttachment("Shared Text", sharedText, AttachmentKind.SHARED_TEXT))
            gateway.dispatch(QuickCodeIntent.SelectTab(QuickCodeTab.VOICE))
            return
        }
        @Suppress("DEPRECATION")
        val streamUri: Uri? = incoming.getParcelableExtra(Intent.EXTRA_STREAM)
        if (streamUri != null) {
            attachUri(streamUri, mimeHint = mime)
            gateway.dispatch(QuickCodeIntent.SelectTab(QuickCodeTab.VOICE))
        }
    }

    private fun attachUri(uri: Uri, mimeHint: String = "") {
        val mime = mimeHint.ifBlank { contentResolver.getType(uri).orEmpty() }
        val displayName = queryDisplayName(uri).ifBlank { uri.lastPathSegment?.substringAfterLast('/') ?: "attachment" }
        val kind = if (mime.startsWith("image/", ignoreCase = true)) AttachmentKind.IMAGE else AttachmentKind.FILE
        val stagedPath = stageAttachmentToWorkspace(uri, displayName)
        val snippet = if (!mime.startsWith("image/", ignoreCase = true)) {
            val preview = runCatching {
                contentResolver.openInputStream(uri)?.bufferedReader()?.use { r ->
                    val buf = CharArray(3072)
                    val n = r.read(buf)
                    if (n > 0) String(buf, 0, n) else ""
                }.orEmpty()
            }.getOrDefault("")
            buildString {
                if (stagedPath != null) append("Workspace path: $stagedPath\n")
                append(preview.ifBlank { uri.toString() })
            }
        } else {
            if (stagedPath != null) {
                "Workspace image path: $stagedPath (Android URI: $uri)"
            } else {
                "Image attachment: $displayName ($uri)"
            }
        }
        gateway.dispatch(QuickCodeIntent.AddAttachment(displayName, snippet, kind))
    }

    private fun stageAttachmentToWorkspace(uri: Uri, displayName: String): String? = runCatching {
        val attachDir = File(filesDir, "runtime/workspace/.quickcode_attachments").apply { mkdirs() }
        val safeName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifBlank { "file" }
        val outFile = File(attachDir, "${System.currentTimeMillis()}_$safeName")
        contentResolver.openInputStream(uri)?.use { input ->
            outFile.outputStream().use { output ->
                val buf = ByteArray(16 * 1024)
                var total = 0L
                val maxBytes = 8L * 1024 * 1024
                while (total < maxBytes) {
                    val n = input.read(buf)
                    if (n < 0) break
                    output.write(buf, 0, n)
                    total += n
                }
            }
        } ?: return null
        "/root/workspace/.quickcode_attachments/${outFile.name}"
    }.getOrNull()

    private fun queryDisplayName(uri: Uri): String = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0).orEmpty() else ""
        }.orEmpty()
    }.getOrDefault("")
}
