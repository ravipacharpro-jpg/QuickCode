package dev.quickcode.mobile.ui.screens

import android.webkit.WebView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.quickcode.mobile.data.gateway.QuickCodeGateway
import dev.quickcode.mobile.domain.QuickCodeIntent
import dev.quickcode.mobile.domain.QuickCodeSnapshot
import dev.quickcode.mobile.ui.theme.QuickCodeCardDefaults
import dev.quickcode.mobile.ui.theme.QuickCodeColors

@Composable
internal fun BrowserScreen(
    state: QuickCodeSnapshot,
    gateway: QuickCodeGateway,
    dispatch: (QuickCodeIntent) -> Unit,
) {
    var urlInput by remember(state.browser.currentUrl) { mutableStateOf(state.browser.currentUrl) }
    var jsInput by remember { mutableStateOf("document.title") }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            color = QuickCodeColors.SurfaceCard,
            shape = QuickCodeCardDefaults.Shape,
            border = QuickCodeCardDefaults.Border,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Chromium WebView + DevTools CDP",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = QuickCodeColors.InkPrimary,
                    )
                    Text(
                        text = state.browser.cdpSocketName,
                        style = MaterialTheme.typography.labelSmall,
                        color = QuickCodeColors.Cyan,
                        maxLines = 1,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        singleLine = true,
                        label = { Text("URL") },
                    )
                    Button(
                        modifier = Modifier.height(48.dp),
                        onClick = { dispatch(QuickCodeIntent.BrowserNavigate(urlInput)) },
                    ) {
                        Text("Go")
                    }
                }

                if (state.browser.loading) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = QuickCodeColors.Accent,
                        trackColor = QuickCodeColors.SurfaceElevated,
                    )
                }

                OutlinedTextField(
                    value = jsInput,
                    onValueChange = { jsInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    singleLine = true,
                    label = { Text("CDP Runtime.evaluate") },
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        modifier = Modifier.weight(1f).height(42.dp),
                        onClick = { dispatch(QuickCodeIntent.BrowserEvaluate(jsInput)) },
                    ) {
                        Text("Eval", maxLines = 1)
                    }
                    OutlinedButton(
                        modifier = Modifier.weight(1f).height(42.dp),
                        onClick = { dispatch(QuickCodeIntent.BrowserDomSnapshot) },
                    ) {
                        Text("DOM", maxLines = 1)
                    }
                    OutlinedButton(
                        modifier = Modifier.weight(1f).height(42.dp),
                        onClick = { dispatch(QuickCodeIntent.BrowserCdpScreenshot) },
                    ) {
                        Text("Shot", maxLines = 1)
                    }
                }

                Text(
                    text = state.browser.lastOutput.take(260),
                    style = MaterialTheme.typography.bodySmall,
                    color = QuickCodeColors.Accent,
                )
            }
        }

        Surface(
            color = QuickCodeColors.SurfaceCard,
            shape = QuickCodeCardDefaults.Shape,
            border = QuickCodeCardDefaults.Border,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).also { wv ->
                        gateway.browserEngine.configureAndAttach(wv)
                    }
                },
            )
        }
    }
}
