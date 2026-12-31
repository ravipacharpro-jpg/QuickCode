package dev.quickcode.mobile.ui.screens

import android.webkit.WebView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.quickcode.mobile.data.gateway.QuickCodeGateway
import dev.quickcode.mobile.domain.QuickCodeIntent
import dev.quickcode.mobile.domain.QuickCodeSnapshot
import dev.quickcode.mobile.ui.theme.QuickCodeCardDefaults
import dev.quickcode.mobile.ui.theme.QuickCodeColors
import dev.quickcode.mobile.ui.theme.QuickCodeSpace

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BrowserScreen(
    state: QuickCodeSnapshot,
    gateway: QuickCodeGateway,
    dispatch: (QuickCodeIntent) -> Unit,
) {
    var urlInput by remember(state.browser.currentUrl) { mutableStateOf(state.browser.currentUrl) }
    var jsInput by remember { mutableStateOf("document.title") }
    var showDevSheet by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Slim Safari-style Top Address Bar (secondary DevTools actions live inside ••• sheet)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = urlInput,
                onValueChange = { urlInput = it },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(22.dp),
                placeholder = { Text("Enter URL", maxLines = 1) },
                singleLine = true,
            )
            Surface(
                color = QuickCodeColors.Accent,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.size(46.dp),
            ) {
                IconButton(onClick = { dispatch(QuickCodeIntent.BrowserNavigate(urlInput)) }) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Go", tint = QuickCodeColors.Void)
                }
            }
            Surface(
                color = QuickCodeColors.SurfaceCard,
                border = QuickCodeCardDefaults.Border,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.size(46.dp),
            ) {
                IconButton(onClick = { showDevSheet = true }) {
                    Icon(Icons.Rounded.MoreHoriz, contentDescription = "Browser Tools", tint = QuickCodeColors.InkPrimary)
                }
            }
        }

        if (state.browser.loading) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = QuickCodeColors.Accent,
                trackColor = QuickCodeColors.SurfaceElevated,
            )
        }

        Surface(
            color = QuickCodeColors.SurfaceCard,
            shape = QuickCodeCardDefaults.Shape,
            border = QuickCodeCardDefaults.Border,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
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

    if (showDevSheet) {
        ModalBottomSheet(
            onDismissRequest = { showDevSheet = false },
            containerColor = QuickCodeColors.SurfaceCard,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = QuickCodeSpace.ScreenH, vertical = 8.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Browser Automation (CDP)",
                    style = MaterialTheme.typography.titleMedium,
                    color = QuickCodeColors.InkPrimary,
                )
                Text(
                    text = "${state.browser.title} • ${state.browser.cdpSocketName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = QuickCodeColors.Cyan,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                OutlinedTextField(
                    value = jsInput,
                    onValueChange = { jsInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    singleLine = true,
                    label = { Text("JavaScript expression") },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                        onClick = { dispatch(QuickCodeIntent.BrowserEvaluate(jsInput)) },
                    ) {
                        Text("Eval", maxLines = 1)
                    }
                    OutlinedButton(
                        modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                        onClick = { dispatch(QuickCodeIntent.BrowserDomSnapshot) },
                    ) {
                        Text("DOM", maxLines = 1)
                    }
                    OutlinedButton(
                        modifier = Modifier.weight(1f).height(QuickCodeSpace.CompactControlH),
                        onClick = { dispatch(QuickCodeIntent.BrowserCdpScreenshot) },
                    ) {
                        Text("Shot", maxLines = 1)
                    }
                }
                if (state.browser.lastOutput.isNotBlank()) {
                    Surface(
                        color = QuickCodeColors.Obsidian,
                        border = QuickCodeCardDefaults.Border,
                        shape = QuickCodeCardDefaults.CompactShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = state.browser.lastOutput.take(600),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = QuickCodeColors.Accent,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            }
        }
    }
}
