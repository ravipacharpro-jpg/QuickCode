package dev.quickcode.mobile.ui.screens

import android.annotation.SuppressLint
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.quickcode.mobile.domain.QuickCodeIntent
import dev.quickcode.mobile.domain.QuickCodeSnapshot
import dev.quickcode.mobile.ui.theme.QuickCodeColors

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun StudioScreen(
    state: QuickCodeSnapshot,
    dispatch: (QuickCodeIntent) -> Unit,
) {
    var shellCmd by remember { mutableStateOf("ls -la && uname -a") }
    var fileName by remember { mutableStateOf("notes.md") }
    var fileBody by remember { mutableStateOf("# QuickCode Note\nReady for local automation.") }
    var urlInput by remember(state.browserUrl) { mutableStateOf(state.browserUrl) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Local Shell Runner
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = QuickCodeColors.SurfaceCard),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Local Shell Terminal", fontWeight = FontWeight.Bold, color = QuickCodeColors.InkPrimary)
                OutlinedTextField(value = shellCmd, onValueChange = { shellCmd = it }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Button(onClick = { dispatch(QuickCodeIntent.RunShellCommand(shellCmd)) }) {
                    Text("Run Command")
                }
                Text(state.shellOutput, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = QuickCodeColors.Emerald)
            }
        }

        // Workspace File Creator
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = QuickCodeColors.SurfaceCard),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Workspace Files (${state.workspaceFiles.joinToString(", ")})", fontWeight = FontWeight.Bold, color = QuickCodeColors.InkPrimary, fontSize = 13.sp)
                OutlinedTextField(value = fileName, onValueChange = { fileName = it }, label = { Text("File name") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = fileBody, onValueChange = { fileBody = it }, label = { Text("Content") }, modifier = Modifier.fillMaxWidth())
                Button(onClick = { dispatch(QuickCodeIntent.CreateWorkspaceNote(fileName, fileBody)) }) {
                    Text("Save File")
                }
            }
        }

        // In-App WebView Browser + JS Eval
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = QuickCodeColors.SurfaceCard),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Built-In Browser + JS Bridge", fontWeight = FontWeight.Bold, color = QuickCodeColors.InkPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = urlInput, onValueChange = { urlInput = it }, modifier = Modifier.weight(1f), singleLine = true)
                    Button(onClick = {
                        dispatch(QuickCodeIntent.UpdateBrowserUrl(urlInput))
                        webViewRef?.loadUrl(urlInput)
                    }) { Text("Go") }
                }
                OutlinedButton(onClick = {
                    webViewRef?.evaluateJavascript("document.title + ' | links=' + document.links.length") { res ->
                        dispatch(QuickCodeIntent.RecordBrowserEval(res ?: "null"))
                    }
                }) { Text("Inspect Page via JS") }
                if (state.browserResult.isNotEmpty()) {
                    Text("JS Eval: ${state.browserResult}", fontSize = 11.sp, color = QuickCodeColors.Cyan)
                }
                AndroidView(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(260.dp),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            webViewClient = WebViewClient()
                            loadUrl(state.browserUrl)
                            webViewRef = this
                        }
                    },
                )
            }
        }
    }
}
