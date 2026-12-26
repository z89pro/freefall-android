package dev.freefall.android.capture

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.HandlerThread
import android.util.DisplayMetrics
import android.view.WindowManager
import dev.freefall.android.core.AgentSettings
import dev.freefall.android.core.CapturedFrame
import dev.freefall.android.core.DisplaySnapshot
import dev.freefall.android.core.FrameChangeGate
import dev.freefall.android.core.ScreenCaptureBackend
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android [ScreenCaptureBackend] backed by MediaProjection + VirtualDisplay + ImageReader.
 *
 * Follows Android 14+ single-use projection requirements: registers [MediaProjection.Callback]
 * before creating the virtual display, tears down cleanly on revocation, downscales using
 * [FrameChangeGate.wholeFactorDownscale], gates unchanged frames, and encodes JPEG payloads.
 */
class MediaProjectionCaptureBackend(
    context: Context,
    private val clockSec: () -> Double = { System.nanoTime() / 1_000_000_000.0 },
    private val onProjectionStopped: ((String) -> Unit)? = null,
) : ScreenCaptureBackend {

    private val appContext = context.applicationContext
    private val projectionManager =
        appContext.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
    private val windowManager =
        appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private val capturing = AtomicBoolean(false)

    @Volatile
    private var mediaProjection: MediaProjection? = null

    @Volatile
    private var virtualDisplay: VirtualDisplay? = null

    @Volatile
    private var imageReader: ImageReader? = null

    @Volatile
    private var captureThread: HandlerThread? = null

    @Volatile
    private var captureHandler: Handler? = null

    @Volatile
    private var activeGate: FrameChangeGate = FrameChangeGate()

    @Volatile
    private var activeSettings: AgentSettings = AgentSettings()

    @Volatile
    private var grant: ScreenCaptureService.Companion.ProjectionGrant? = null

    private var argbScratch: IntArray = IntArray(0)
    private var downscaleFactor: Int = 1

    override val isCapturing: Boolean
        get() = capturing.get()

    /** Stores a fresh single-use MediaProjection consent result from ActivityResultLauncher. */
    fun setProjectionGrant(resultCode: Int, data: Intent) {
        grant = ScreenCaptureService.Companion.ProjectionGrant(resultCode, data)
    }

    fun hasProjectionGrant(): Boolean = grant != null || ScreenCaptureService.peekPendingProjection() != null

    override fun displayInfo(): DisplaySnapshot {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        val width = metrics.widthPixels.coerceAtLeast(1)
        val height = metrics.heightPixels.coerceAtLeast(1)
        val density = metrics.density.toDouble().takeIf { it > 0.0 } ?: 1.0
        return DisplaySnapshot(
            id = 1L,
            widthPx = width,
            heightPx = height,
            density = density,
        )
    }

    override suspend fun start(settings: AgentSettings, onFrame: (CapturedFrame) -> Unit) {
        stop()
        val sanitized = settings.sanitized()
        activeSettings = sanitized
        activeGate = FrameChangeGate(
            threshold = sanitized.frameDiffThreshold,
            minIntervalMs = sanitized.minFrameIntervalMs,
        )

        val currentGrant = grant ?: ScreenCaptureService.consumePendingProjection()
            ?: return
        grant = null

        val projection = try {
            projectionManager.getMediaProjection(currentGrant.resultCode, currentGrant.data)
        } catch (_: Exception) {
            onProjectionStopped?.invoke("MediaProjection could not be started")
            return
        } ?: return

        val thread = HandlerThread("FreefallCapture").also { it.start() }
        val handler = Handler(thread.looper)
        captureThread = thread
        captureHandler = handler
        mediaProjection = projection

        // Android 14+ requires registering a callback BEFORE creating the VirtualDisplay.
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                val wasActive = capturing.getAndSet(false)
                releaseResources(stopProjection = false)
                if (wasActive) {
                    onProjectionStopped?.invoke("Screen sharing permission ended")
                }
            }
        }, handler)

        val display = displayInfo()
        val dims = FrameChangeGate.wholeFactorDownscale(
            srcWidth = display.widthPx,
            srcHeight = display.heightPx,
            maxWidth = sanitized.maxFrameWidth,
        )
        downscaleFactor = dims.downscaleFactor

        val reader = ImageReader.newInstance(
            dims.width,
            dims.height,
            PixelFormat.RGBA_8888,
            2,
        )
        imageReader = reader
        capturing.set(true)

        reader.setOnImageAvailableListener({ ir ->
            if (!capturing.get()) return@setOnImageAvailableListener
            processLatestImage(ir, dims.width, dims.height, sanitized.jpegQuality, onFrame)
        }, handler)

        try {
            val densityDpi = (display.density * 160.0).toInt().coerceAtLeast(120)
            virtualDisplay = projection.createVirtualDisplay(
                "FreefallScreenCapture",
                dims.width,
                dims.height,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler,
            )
        } catch (_: Exception) {
            stop()
            onProjectionStopped?.invoke("Could not create virtual display for capture")
        }
    }

    override fun stop() {
        val wasActive = capturing.getAndSet(false)
        releaseResources(stopProjection = true)
        if (wasActive) {
            activeGate.reset()
        }
    }

    private fun processLatestImage(
        reader: ImageReader,
        width: Int,
        height: Int,
        jpegQuality: Int,
        onFrame: (CapturedFrame) -> Unit,
    ) {
        var image: Image? = null
        var bitmap: Bitmap? = null
        try {
            image = reader.acquireLatestImage() ?: return
            val plane = image.planes.firstOrNull() ?: return
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = (rowStride - pixelStride * width).coerceAtLeast(0)
            val bitmapWidth = width + if (pixelStride > 0) rowPadding / pixelStride else 0

            val rawBitmap = Bitmap.createBitmap(
                bitmapWidth.coerceAtLeast(width),
                height,
                Bitmap.Config.ARGB_8888,
            )
            rawBitmap.copyPixelsFromBuffer(buffer)
            bitmap = if (rawBitmap.width != width) {
                val cropped = Bitmap.createBitmap(rawBitmap, 0, 0, width, height)
                rawBitmap.recycle()
                cropped
            } else {
                rawBitmap
            }

            val pixelCount = width * height
            if (argbScratch.size != pixelCount) {
                argbScratch = IntArray(pixelCount)
            }
            bitmap.getPixels(argbScratch, 0, width, 0, 0, width, height)

            val stride = LUMA_SAMPLE_STRIDE
            val (luma, sampleW, sampleH) = FrameChangeGate.sampleLumaFromArgb(
                argbPixels = argbScratch,
                width = width,
                height = height,
                stride = stride,
            )
            val nowMs = System.currentTimeMillis()
            val decision = activeGate.evaluate(luma, sampleW, sampleH, nowMs)
            if (!decision.shouldSend) return

            val out = ByteArrayOutputStream(pixelCount / 6)
            val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, out)
            if (!ok) return

            val scaledRect = decision.changedRect?.let { rect ->
                if (rect.size == 4) {
                    val x = (rect[0] * stride).coerceIn(0, width)
                    val y = (rect[1] * stride).coerceIn(0, height)
                    val w = (rect[2] * stride).coerceAtMost(width - x).coerceAtLeast(0)
                    val h = (rect[3] * stride).coerceAtMost(height - y).coerceAtLeast(0)
                    listOf(x, y, w, h)
                } else {
                    emptyList()
                }
            }

            onFrame(
                CapturedFrame(
                    jpeg = out.toByteArray(),
                    width = width,
                    height = height,
                    capturedAtSec = clockSec(),
                    changedRect = scaledRect,
                ),
            )
        } catch (_: Exception) {
            // Skip transient surface resize/teardown frames cleanly.
        } finally {
            bitmap?.recycle()
            try {
                image?.close()
            } catch (_: Exception) {
                // Best-effort close.
            }
        }
    }

    private fun releaseResources(stopProjection: Boolean) {
        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        }
        virtualDisplay = null

        try {
            imageReader?.setOnImageAvailableListener(null, null)
            imageReader?.close()
        } catch (_: Exception) {
        }
        imageReader = null

        val proj = mediaProjection
        mediaProjection = null
        if (stopProjection && proj != null) {
            try {
                proj.stop()
            } catch (_: Exception) {
            }
        }

        val thread = captureThread
        captureThread = null
        captureHandler = null
        if (thread != null) {
            thread.quitSafely()
        }
    }

    companion object {
        private const val LUMA_SAMPLE_STRIDE = 8
    }
}
