package dev.quickcode.mobile.data.browser

import android.annotation.SuppressLint
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Base64
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

internal data class BrowserUiState(
    val currentUrl: String = "https://example.com",
    val title: String = "QuickCode Browser",
    val loading: Boolean = false,
    val cdpSocketName: String = "webview_devtools_remote_${Process.myPid()}",
    val cdpTargetsCount: Int = 0,
    val lastOutput: String = "Attach or open the Browser tab to inspect DevTools CDP.",
)

/**
 * Built-in Chromium WebView + real DevTools Protocol (CDP) bridge over Android's abstract
 * `webview_devtools_remote_<pid>` Unix domain socket.
 */
internal class WebViewCdpEngine {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(BrowserUiState())
    val state: StateFlow<BrowserUiState> = _state.asStateFlow()

    @Volatile private var attachedWebView: WebView? = null

    @Volatile private var debuggingEnabled = false

    private fun ensureDebuggingEnabled() {
        if (!debuggingEnabled) {
            debuggingEnabled = true
            runCatching { WebView.setWebContentsDebuggingEnabled(true) }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun configureAndAttach(webView: WebView) {
        ensureDebuggingEnabled()
        if (attachedWebView === webView) return
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                _state.value = _state.value.copy(
                    currentUrl = url.orEmpty(),
                    loading = true,
                )
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                _state.value = _state.value.copy(
                    currentUrl = url.orEmpty(),
                    title = view?.title.orEmpty().ifBlank { url.orEmpty() },
                    loading = false,
                )
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request == null || request.isForMainFrame) {
                    _state.value = _state.value.copy(
                        loading = false,
                        lastOutput = "Load error (${error?.errorCode ?: -1}): ${error?.description ?: "failed"}",
                    )
                }
            }

            override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
                if (request == null || request.isForMainFrame) {
                    _state.value = _state.value.copy(
                        loading = false,
                        lastOutput = "HTTP ${errorResponse?.statusCode ?: 0}: ${errorResponse?.reasonPhrase ?: "error"}",
                    )
                }
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (!title.isNullOrBlank()) {
                    _state.value = _state.value.copy(title = title)
                }
            }
        }
        attachedWebView = webView
        webView.loadUrl(_state.value.currentUrl)
    }

    fun navigate(rawUrl: String) {
        val url = if (rawUrl.contains("://")) rawUrl.trim() else "https://${rawUrl.trim()}"
        val wv = attachedWebView
        if (wv == null) {
            _state.value = _state.value.copy(
                currentUrl = url,
                loading = false,
                lastOutput = "No attached WebView; use CDP or VirtualDisplay.",
            )
            return
        }
        _state.value = _state.value.copy(currentUrl = url, loading = true)
        mainHandler.post { wv.loadUrl(url) }
    }

    suspend fun listTargets(): JSONArray = withContext(Dispatchers.IO) {
        val arr = CdpProtocolClient.listTargets()
        _state.value = _state.value.copy(cdpTargetsCount = arr.length())
        arr
    }

    suspend fun evaluate(expression: String): Result<String> = withContext(Dispatchers.IO) {
        callFirstPageMethod(
            method = "Runtime.evaluate",
            params = JSONObject()
                .put("expression", expression)
                .put("returnByValue", true)
                .put("awaitPromise", true),
        ).map { resp ->
            val formatted = resp.optJSONObject("result")?.toString(2) ?: resp.toString(2)
            _state.value = _state.value.copy(lastOutput = formatted)
            formatted
        }
    }

    suspend fun domSnapshot(): Result<String> = evaluate(
        "JSON.stringify({title:document.title,url:location.href,links:document.links.length,inputs:document.querySelectorAll('input,textarea,button').length,text:document.body.innerText.slice(0,500)})",
    )

    suspend fun navigateCdp(url: String): Result<String> = withContext(Dispatchers.IO) {
        val normalized = if (url.contains("://")) url.trim() else "https://${url.trim()}"
        mainHandler.post { attachedWebView?.loadUrl(normalized) }
        callFirstPageMethod("Page.navigate", JSONObject().put("url", normalized)).map { it.toString(2) }
    }

    suspend fun captureScreenshotBase64(): Result<String> = withContext(Dispatchers.IO) {
        val cdpRes = runCatching {
            val targets = listTargets()
            val curUrl = _state.value.currentUrl
            val pageId = (0 until targets.length())
                .map { targets.getJSONObject(it) }
                .firstOrNull { it.optString("type") == "page" && it.optString("url") == curUrl }
                ?.optString("id")
                ?: (0 until targets.length())
                    .map { targets.getJSONObject(it) }
                    .firstOrNull { it.optString("type") == "page" }
                    ?.optString("id")
                ?: ""
            require(pageId.isNotBlank()) { "No WebView CDP target open" }
            val session = CdpProtocolClient.connect(pageId)
            try {
                runCatching { session.command("Page.enable") }
                session.command("Page.captureScreenshot", JSONObject().put("format", "png"))
            } finally {
                session.close()
            }
        }
        val cdpData = cdpRes.getOrNull()?.optString("data", "").orEmpty()
        if (cdpData.isNotEmpty()) {
            _state.value = _state.value.copy(lastOutput = "Captured PNG screenshot via CDP (${cdpData.length} base64 chars)")
            return@withContext Result.success(cdpData)
        }
        val fallback = captureWebViewCanvasBase64()
        if (fallback != null) {
            _state.value = _state.value.copy(lastOutput = "Captured PNG screenshot via WebView surface (${fallback.length} base64 chars)")
            return@withContext Result.success(fallback)
        }
        cdpRes.map { "" }
    }

    private fun captureWebViewCanvasBase64(): String? {
        val wv = attachedWebView ?: return null
        val latch = java.util.concurrent.CountDownLatch(1)
        var encoded: String? = null
        mainHandler.post {
            runCatching {
                val w = wv.width.coerceAtLeast(720)
                val h = wv.height.coerceAtLeast(900)
                val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
                val canvas = android.graphics.Canvas(bmp)
                wv.draw(canvas)
                val out = java.io.ByteArrayOutputStream()
                bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 85, out)
                bmp.recycle()
                encoded = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            }
            latch.countDown()
        }
        latch.await(2, java.util.concurrent.TimeUnit.SECONDS)
        return encoded
    }

    private suspend fun callFirstPageMethod(method: String, params: JSONObject): Result<JSONObject> = runCatching {
        val targets = listTargets()
        val pageId = (0 until targets.length())
            .map { targets.getJSONObject(it) }
            .firstOrNull { it.optString("type") == "page" }
            ?.optString("id")
            ?: (if (targets.length() > 0) targets.getJSONObject(0).optString("id") else "")
        require(pageId.isNotBlank()) { "No WebView CDP target open on ${CdpProtocolClient.socketName()}" }
        val session = CdpProtocolClient.connect(pageId)
        try {
            session.command(method, params)
        } finally {
            session.close()
        }
    }
}

/**
 * Pure Kotlin Chrome DevTools Protocol client speaking HTTP + RFC6455 WebSocket
 * over Android's abstract local socket `webview_devtools_remote_<pid>`.
 */
internal class CdpProtocolClient private constructor(
    private val socket: LocalSocket,
) {
    private val input = BufferedInputStream(socket.inputStream, 64 * 1024)
    private val output: OutputStream = socket.outputStream
    private val nextId = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JSONObject>>()
    @Volatile private var closed = false

    init {
        thread(isDaemon = true, name = "QuickCode-CdpReader") {
            readLoop()
        }
    }

    suspend fun command(method: String, params: JSONObject = JSONObject()): JSONObject {
        val id = nextId.getAndIncrement()
        val deferred = CompletableDeferred<JSONObject>()
        pending[id] = deferred
        val frame = JSONObject().put("id", id).put("method", method).put("params", params).toString()
        synchronized(output) {
            writeWsTextFrame(output, frame)
            output.flush()
        }
        return withTimeoutOrNull(12_000L) { deferred.await() }
            ?: run {
                pending.remove(id)
                error("CDP timeout calling $method")
            }
    }

    fun close() {
        closed = true
        pending.values.forEach { it.cancel() }
        pending.clear()
        runCatching { socket.close() }
    }

    private fun readLoop() {
        try {
            while (!closed) {
                val msg = readWsTextFrame(input) ?: break
                val json = runCatching { JSONObject(msg) }.getOrNull() ?: continue
                if (json.has("id")) {
                    val id = json.optInt("id")
                    val d = pending.remove(id) ?: continue
                    if (json.has("error")) {
                        d.completeExceptionally(IllegalStateException(json.getJSONObject("error").optString("message", "CDP error")))
                    } else {
                        d.complete(json.optJSONObject("result") ?: JSONObject())
                    }
                }
            }
        } catch (_: Throwable) {
        } finally {
            close()
        }
    }

    companion object {
        fun socketName(): String = "webview_devtools_remote_${Process.myPid()}"

        private fun openAbstractSocket(): LocalSocket = LocalSocket().apply {
            connect(LocalSocketAddress(socketName(), LocalSocketAddress.Namespace.ABSTRACT))
            soTimeout = 5000
        }

        fun listTargets(): JSONArray {
            openAbstractSocket().use { sock ->
                val out = sock.outputStream
                out.write("GET /json/list HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n".toByteArray())
                out.flush()
                val inp = BufferedInputStream(sock.inputStream)
                val head = readHttpHeader(inp)
                require(head.startsWith("HTTP/1.1 200")) { "CDP /json/list returned: ${head.lineSequence().firstOrNull()}" }
                val body = readHttpBody(inp, head)
                return JSONArray(String(body, Charsets.UTF_8))
            }
        }

        fun connect(targetId: String): CdpProtocolClient {
            val sock = openAbstractSocket()
            val keyBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val secKey = Base64.encodeToString(keyBytes, Base64.NO_WRAP)
            val req = buildString {
                append("GET /devtools/page/$targetId HTTP/1.1\r\n")
                append("Host: localhost\r\n")
                append("Upgrade: websocket\r\n")
                append("Connection: Upgrade\r\n")
                append("Sec-WebSocket-Key: $secKey\r\n")
                append("Sec-WebSocket-Version: 13\r\n\r\n")
            }
            sock.outputStream.write(req.toByteArray())
            sock.outputStream.flush()
            sock.soTimeout = 0
            val head = readHttpHeader(BufferedInputStream(sock.inputStream))
            require(head.startsWith("HTTP/1.1 101")) { "CDP WebSocket upgrade failed: ${head.lineSequence().firstOrNull()}" }
            return CdpProtocolClient(sock)
        }

        internal fun writeWsTextFrame(out: OutputStream, text: String) {
            val payload = text.toByteArray(Charsets.UTF_8)
            val mask = ByteArray(4).also { SecureRandom().nextBytes(it) }
            out.write(0x81) // FIN + text opcode
            when {
                payload.size < 126 -> out.write(0x80 or payload.size)
                payload.size <= 65535 -> {
                    out.write(0x80 or 126)
                    out.write((payload.size ushr 8) and 0xFF)
                    out.write(payload.size and 0xFF)
                }
                else -> {
                    out.write(0x80 or 127)
                    out.write(ByteBuffer.allocate(8).putLong(payload.size.toLong()).array())
                }
            }
            out.write(mask)
            val masked = ByteArray(payload.size)
            for (i in payload.indices) masked[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
            out.write(masked)
        }

        internal fun readWsTextFrame(inp: InputStream): String? {
            while (true) {
                val b1 = inp.read()
                if (b1 < 0) return null
                val b2 = inp.read()
                if (b2 < 0) return null
                val opcode = b1 and 0x0F
                var len = (b2 and 0x7F).toLong()
                if (len == 126L) {
                    len = ((inp.read() and 0xFF) shl 8 or (inp.read() and 0xFF)).toLong()
                } else if (len == 127L) {
                    val buf = ByteArray(8)
                    readExact(inp, buf)
                    len = ByteBuffer.wrap(buf).long
                }
                val masked = (b2 and 0x80) != 0
                val mask = if (masked) ByteArray(4).also { readExact(inp, it) } else null
                val payload = ByteArray(len.toInt())
                readExact(inp, payload)
                if (mask != null) {
                    for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
                }
                when (opcode) {
                    0x8 -> return null // close
                    0x9, 0xA -> continue // ping/pong
                    else -> return String(payload, Charsets.UTF_8)
                }
            }
        }

        private fun readExact(inp: InputStream, dst: ByteArray) {
            var off = 0
            while (off < dst.size) {
                val n = inp.read(dst, off, dst.size - off)
                if (n < 0) throw EOFException("Unexpected EOF on CDP stream")
                off += n
            }
        }

        private fun readHttpHeader(inp: InputStream): String {
            val baos = ByteArrayOutputStream()
            var state = 0
            while (true) {
                val b = inp.read()
                if (b < 0) throw EOFException("Closed before HTTP header end")
                baos.write(b)
                state = when {
                    (state == 0 || state == 2) && b == '\r'.code -> state + 1
                    state == 1 && b == '\n'.code -> 2
                    state == 3 && b == '\n'.code -> break
                    else -> 0
                }
            }
            return baos.toString("ISO-8859-1")
        }

        private fun readHttpBody(inp: InputStream, headers: String): ByteArray {
            val clLine = headers.lineSequence().firstOrNull { it.lowercase().startsWith("content-length:") }
            if (clLine != null) {
                val len = clLine.substringAfter(":").trim().toInt()
                return ByteArray(len).also { readExact(inp, it) }
            }
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val n = inp.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }
}
