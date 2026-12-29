package com.example.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.WindowManager

private const val TAG = "ScreenCaptureController"

sealed interface ScreenCaptureResult {
    data class Captured(val bitmap: Bitmap) : ScreenCaptureResult
    data object ProtectedOrBlank : ScreenCaptureResult
    data class Error(val message: String) : ScreenCaptureResult
}

/**
 * Manages a standard, user-consented Android MediaProjection session.
 * Respects system privacy indicators and FLAG_SECURE (protected windows appear blank).
 */
class ScreenCaptureController(
    private val context: Context,
    private val onSessionStopped: () -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null

    private var mediaProjection: MediaProjection? = null
    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var projectionCallback: MediaProjection.Callback? = null

    val isActive: Boolean
        get() = mediaProjection != null

    private fun readDisplayMetrics(): Triple<Int, Int, Int> {
        val windowManager = context.getSystemService(WindowManager::class.java)
        val displayManager = context.getSystemService(DisplayManager::class.java)
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.getRealMetrics(metrics)
        val width = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && windowManager != null) {
            windowManager.currentWindowMetrics.bounds.width()
        } else {
            metrics.widthPixels
        }.coerceAtLeast(360)
        val height = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && windowManager != null) {
            windowManager.currentWindowMetrics.bounds.height()
        } else {
            metrics.heightPixels
        }.coerceAtLeast(640)
        val density = metrics.densityDpi.takeIf { it > 0 } ?: context.resources.displayMetrics.densityDpi
        return Triple(width, height, density)
    }

    @SuppressLint("WrongConstant")
    fun startSession(resultCode: Int, data: Intent): Boolean {
        stopSession()
        return try {
            val projectionManager = context.getSystemService(MediaProjectionManager::class.java)
                ?: return false
            val projection = projectionManager.getMediaProjection(resultCode, data)
                ?: return false

            val thread = HandlerThread("FloatChatScreenCapture").apply { start() }
            val handler = Handler(thread.looper)
            captureThread = thread
            captureHandler = handler

            val callback = object : MediaProjection.Callback() {
                override fun onStop() {
                    Log.d(TAG, "MediaProjection stopped by user or system.")
                    mainHandler.post {
                        stopSessionInternal(notifyStopped = true)
                    }
                }
            }
            projectionCallback = callback
            projection.registerCallback(callback, handler)

            val (rawW, rawH, density) = readDisplayMetrics()
            // Capture at moderate resolution for fast, low-memory Gemini multimodal inference.
            val scale = if (maxOf(rawW, rawH) > 1280) 1280f / maxOf(rawW, rawH) else 1f
            val captureW = (rawW * scale).toInt().coerceAtLeast(320)
            val captureH = (rawH * scale).toInt().coerceAtLeast(480)

            val reader = ImageReader.newInstance(captureW, captureH, PixelFormat.RGBA_8888, 2)
            val display = projection.createVirtualDisplay(
                "FloatChatScreenReader",
                captureW,
                captureH,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler,
            )

            mediaProjection = projection
            imageReader = reader
            virtualDisplay = display
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start MediaProjection session", e)
            stopSessionInternal(notifyStopped = false)
            false
        }
    }

    fun captureSingleFrame(onResult: (ScreenCaptureResult) -> Unit) {
        val reader = imageReader
        val handler = captureHandler
        if (reader == null || handler == null || mediaProjection == null) {
            onResult(ScreenCaptureResult.Error("Screen reading is not active."))
            return
        }

        handler.postDelayed({
            try {
                // Flush stale buffer if present and read the freshest frame.
                var image = reader.acquireLatestImage()
                if (image == null) {
                    image = reader.acquireNextImage()
                }
                if (image == null) {
                    mainHandler.post {
                        onResult(ScreenCaptureResult.Error("Could not capture the current frame. Try again."))
                    }
                    return@postDelayed
                }

                val bitmap = image.use { img ->
                    val planes = img.planes
                    val buffer = planes[0].buffer
                    val pixelStride = planes[0].pixelStride
                    val rowStride = planes[0].rowStride
                    val rowPadding = rowStride - pixelStride * img.width
                    val paddedWidth = img.width + rowPadding / pixelStride
                    val fullBitmap = Bitmap.createBitmap(paddedWidth, img.height, Bitmap.Config.ARGB_8888)
                    fullBitmap.copyPixelsFromBuffer(buffer)
                    val cropped = Bitmap.createBitmap(fullBitmap, 0, 0, img.width, img.height)
                    if (cropped !== fullBitmap) fullBitmap.recycle()
                    cropped
                }

                val isBlankOrProtected = appearsUniformlyBlack(bitmap)
                mainHandler.post {
                    if (isBlankOrProtected) {
                        bitmap.recycle()
                        onResult(ScreenCaptureResult.ProtectedOrBlank)
                    } else {
                        onResult(ScreenCaptureResult.Captured(bitmap))
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Frame capture error", e)
                mainHandler.post {
                    onResult(ScreenCaptureResult.Error(e.localizedMessage ?: "Frame capture failed."))
                }
            }
        }, 180L)
    }

    private fun appearsUniformlyBlack(bitmap: Bitmap): Boolean {
        val stepX = (bitmap.width / 12).coerceAtLeast(1)
        val stepY = (bitmap.height / 16).coerceAtLeast(1)
        var x = stepX / 2
        while (x < bitmap.width) {
            var y = stepY / 2
            while (y < bitmap.height) {
                val pixel = bitmap.getPixel(x, y)
                val r = (pixel shr 16) and 0xFF
                val g = (pixel shr 8) and 0xFF
                val b = pixel and 0xFF
                if (r > 6 || g > 6 || b > 6) {
                    return false
                }
                y += stepY
            }
            x += stepX
        }
        return true
    }

    fun stopSession() {
        stopSessionInternal(notifyStopped = false)
    }

    private fun stopSessionInternal(notifyStopped: Boolean) {
        val hadProjection = mediaProjection != null
        try {
            virtualDisplay?.release()
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing virtual display", e)
        }
        virtualDisplay = null

        try {
            imageReader?.close()
        } catch (e: Exception) {
            Log.w(TAG, "Error closing image reader", e)
        }
        imageReader = null

        val proj = mediaProjection
        val cb = projectionCallback
        mediaProjection = null
        projectionCallback = null
        if (proj != null) {
            try {
                if (cb != null) proj.unregisterCallback(cb)
                proj.stop()
            } catch (e: Exception) {
                Log.w(TAG, "Error stopping media projection", e)
            }
        }

        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null

        if (notifyStopped && hadProjection) {
            onSessionStopped()
        }
    }
}
