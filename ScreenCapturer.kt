package com.autocolor.assistant

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import kotlinx.coroutines.delay

/** MediaProjection ile en son kareyi tutar; istenince Bitmap'e çevirir. */
class ScreenCapturer(private val ctx: Context, private val projection: MediaProjection) {

    private val thread = HandlerThread("autocolor-capture").apply { start() }
    private val handler = Handler(thread.looper)
    private val lock = Any()
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var latest: Image? = null
    private var width = 0
    private var height = 0
    private var dpi = 0

    fun start() {
        val m = ScreenUtil.metrics(ctx)
        width = m.widthPixels; height = m.heightPixels; dpi = m.densityDpi
        val r = newReader(width, height)
        display = projection.createVirtualDisplay(
            "AutoColorCapture", width, height, dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            r.surface, null, handler
        )
    }

    private fun newReader(w: Int, h: Int): ImageReader {
        val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
        r.setOnImageAvailableListener({ rd ->
            try {
                val img = rd.acquireLatestImage() ?: return@setOnImageAvailableListener
                synchronized(lock) {
                    latest?.close()
                    latest = img
                }
            } catch (_: Exception) {
            }
        }, handler)
        reader = r
        return r
    }

    /** Ekran döndüyse yakalamayı yeni boyuta uyarlar. */
    private fun ensureSize() {
        val m = ScreenUtil.metrics(ctx)
        if (m.widthPixels == width && m.heightPixels == height) return
        synchronized(lock) { latest?.close(); latest = null }
        width = m.widthPixels; height = m.heightPixels; dpi = m.densityDpi
        val old = reader
        val nr = newReader(width, height)
        display?.resize(width, height, dpi)
        display?.surface = nr.surface
        old?.close()
    }

    suspend fun grabFrame(timeoutMs: Long = 1500): Bitmap? {
        ensureSize()
        val end = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            synchronized(lock) {
                val img = latest
                if (img != null) return toBitmap(img)
            }
            if (SystemClock.elapsedRealtime() > end) return null
            delay(50)
        }
    }

    private fun toBitmap(img: Image): Bitmap {
        val plane = img.planes[0]
        val buf = plane.buffer
        val pixelStride = plane.pixelStride
        val rowPadding = plane.rowStride - pixelStride * img.width
        val full = Bitmap.createBitmap(img.width + rowPadding / pixelStride, img.height, Bitmap.Config.ARGB_8888)
        buf.rewind()
        full.copyPixelsFromBuffer(buf)
        if (rowPadding == 0) return full
        val cropped = Bitmap.createBitmap(full, 0, 0, img.width, img.height)
        full.recycle()
        return cropped
    }

    fun release() {
        synchronized(lock) { latest?.close(); latest = null }
        try { display?.release() } catch (_: Exception) {}
        try { reader?.close() } catch (_: Exception) {}
        display = null; reader = null
        thread.quitSafely()
    }
}
