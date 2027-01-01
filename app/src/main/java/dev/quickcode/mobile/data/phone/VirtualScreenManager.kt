package dev.quickcode.mobile.data.phone

import android.annotation.SuppressLint
import android.app.Presentation
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.view.Display
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class VirtualScreenState(
    val active: Boolean = false,
    val displayId: Int = -1,
    val width: Int = 720,
    val height: Int = 1280,
    val dpi: Int = 320,
    val currentUrl: String = "about:blank",
    val lastSnapshotPath: String = "",
    val frameCount: Long = 0L,
    val statusText: String = "Inactive",
)

/**
 * Off-screen VirtualDisplay (`vscreen`) backed by an ImageReader surface (720x1280 RGBA_8888)
 * with a live Android Presentation hosting an isolated headless WebView surface that renders
 * frames and captures PNG snapshots without touching the user's physical display.
 */
internal class VirtualScreenManager(context: Context) {
    private val appContext = context.applicationContext
    private val displayManager = appContext.getSystemService(DisplayManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()

    private val _state = MutableStateFlow(VirtualScreenState())
    val state: StateFlow<VirtualScreenState> = _state.asStateFlow()

    private var imageThread: HandlerThread? = null
    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var presentation: VScreenPresentation? = null
    private var hiddenWebView: WebView? = null
    private val latestBitmap = AtomicReference<Bitmap?>(null)

    @SuppressLint("SetJavaScriptEnabled")
    fun start(width: Int = 720, height: Int = 1280, dpi: Int = 320, initialUrl: String = "https://example.com"): Result<VirtualScreenState> {
        synchronized(lock) {
            if (_state.value.active && virtualDisplay != null) {
                return Result.success(_state.value)
            }
            return runCatching {
                val ht = HandlerThread("QuickCode-VScreen").apply { start() }
                imageThread = ht
                val imgHandler = Handler(ht.looper)

                val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
                imageReader = reader
                reader.setOnImageAvailableListener({ r -> captureLatestFrame(r, width, height) }, imgHandler)

                val vd = displayManager.createVirtualDisplay(
                    "quickcode-vscreen",
                    width,
                    height,
                    dpi,
                    reader.surface,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION,
                ) ?: error("DisplayManager.createVirtualDisplay returned null")
                virtualDisplay = vd

                val latch = CountDownLatch(1)
                mainHandler.post {
                    runCatching {
                        WebView.setWebContentsDebuggingEnabled(true)
                        val pres = VScreenPresentation(appContext.createDisplayContext(vd.display), vd.display)
                        val wv = WebView(pres.context).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            webViewClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView?, url: String?) {
                                    _state.value = _state.value.copy(
                                        currentUrl = url.orEmpty(),
                                        statusText = "Rendered ${url.orEmpty()} on vscreen #${vd.display.displayId}",
                                    )
                                }
                            }
                            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            loadUrl(initialUrl)
                        }
                        pres.setContentView(wv)
                        pres.show()
                        hiddenWebView = wv
                        presentation = pres
                    }.onFailure {
                        Log.w(TAG, "Presentation attach failed", it)
                    }
                    latch.countDown()
                }
                latch.await(3, TimeUnit.SECONDS)

                val snapshot = VirtualScreenState(
                    active = true,
                    displayId = vd.display.displayId,
                    width = width,
                    height = height,
                    dpi = dpi,
                    currentUrl = initialUrl,
                    statusText = "vscreen displayId=${vd.display.displayId} active (${width}x${height})",
                )
                _state.value = snapshot
                snapshot
            }.onFailure {
                stop()
            }
        }
    }

    fun navigate(url: String) {
        if (!_state.value.active) {
            start(initialUrl = url)
            return
        }
        mainHandler.post {
            hiddenWebView?.loadUrl(url)
            _state.value = _state.value.copy(currentUrl = url, statusText = "Loading $url on vscreen")
        }
    }

    fun tap(x: Float, y: Float) {
        mainHandler.post {
            val wv = hiddenWebView ?: return@post
            val now = android.os.SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
            val up = MotionEvent.obtain(now, now + 40, MotionEvent.ACTION_UP, x, y, 0)
            wv.dispatchTouchEvent(down)
            wv.dispatchTouchEvent(up)
            down.recycle()
            up.recycle()
        }
    }

    fun evaluateScript(expression: String): Result<String> {
        if (!_state.value.active) {
            start()
        }
        val latch = CountDownLatch(1)
        var outText = ""
        mainHandler.post {
            val wv = hiddenWebView
            if (wv == null) {
                latch.countDown()
                return@post
            }
            wv.evaluateJavascript(expression) { res ->
                outText = res.orEmpty()
                latch.countDown()
            }
        }
        return if (latch.await(5, TimeUnit.SECONDS)) {
            Result.success(outText)
        } else {
            Result.failure(IllegalStateException("vscreen eval timed out"))
        }
    }

    fun captureSnapshotFile(): File? {
        val bmp = latestBitmap.get() ?: renderFallbackBitmap()
        val file = File(appContext.cacheDir, "vscreen_latest.png")
        return runCatching {
            FileOutputStream(file).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 90, out)
            }
            _state.value = _state.value.copy(lastSnapshotPath = file.absolutePath)
            file
        }.getOrNull()
    }

    fun captureSnapshotBase64(): String? {
        val bmp = latestBitmap.get() ?: renderFallbackBitmap()
        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 85, baos)
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    fun latestFrameBitmap(): Bitmap? = latestBitmap.get()

    fun stop() {
        synchronized(lock) {
            val latch = CountDownLatch(1)
            mainHandler.post {
                runCatching { hiddenWebView?.destroy() }
                hiddenWebView = null
                runCatching { presentation?.dismiss() }
                presentation = null
                latch.countDown()
            }
            runCatching { latch.await(1500, TimeUnit.MILLISECONDS) }
            runCatching { virtualDisplay?.release() }
            virtualDisplay = null
            runCatching { imageReader?.close() }
            imageReader = null
            runCatching { imageThread?.quitSafely() }
            imageThread = null
            latestBitmap.getAndSet(null)?.recycle()
            _state.value = VirtualScreenState(active = false, statusText = "Inactive")
        }
    }

    private fun captureLatestFrame(reader: ImageReader, width: Int, height: Int) {
        val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return
        try {
            val plane = image.planes.firstOrNull() ?: return
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * width
            val bmp = Bitmap.createBitmap(width + rowPadding / pixelStride, height, Bitmap.Config.ARGB_8888)
            bmp.copyPixelsFromBuffer(plane.buffer)
            val cropped = Bitmap.createBitmap(bmp, 0, 0, width, height)
            if (cropped !== bmp) bmp.recycle()
            latestBitmap.getAndSet(cropped)?.recycle()
            val cur = _state.value
            _state.value = cur.copy(frameCount = cur.frameCount + 1L)
        } catch (_: Throwable) {
        } finally {
            image.close()
        }
    }

    private fun renderFallbackBitmap(): Bitmap {
        val cur = _state.value
        val bmp = Bitmap.createBitmap(cur.width, cur.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.parseColor("#0B1018"))
        val p = Paint().apply {
            color = Color.parseColor("#7AA2F7")
            textSize = 36f
            isAntiAlias = true
        }
        c.drawText("vscreen #${cur.displayId}", 40f, 100f, p)
        c.drawText(cur.currentUrl, 40f, 160f, p)
        return bmp
    }

    private class VScreenPresentation(outerContext: Context, display: Display) : Presentation(outerContext, display)

    private companion object {
        const val TAG = "QuickCodeVScreen"
    }
}
