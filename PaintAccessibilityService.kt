package com.autocolor.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

class PaintAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: PaintAccessibilityService? = null
    }

    @Volatile
    private var lastEventPackage: String? = null
    private var picker: PickerOverlay? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            lastEventPackage = e.packageName?.toString()
        }
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        dismissPicker()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    /** Şu an ön plandaki pencerenin paket adı (bildirim paneli açıksa com.android.systemui döner). */
    @Suppress("DEPRECATION")
    fun activePackage(): String? {
        val root = try { rootInActiveWindow } catch (e: Exception) { null }
        val pkg = root?.packageName?.toString()
        if (Build.VERSION.SDK_INT < 33) {
            try { root?.recycle() } catch (_: Exception) {}
        }
        return pkg ?: lastEventPackage
    }

    suspend fun tap(x: Float, y: Float, durationMs: Long = 45): Boolean {
        val p = Path().apply { moveTo(clampX(x), clampY(y)) }
        return dispatch(p, durationMs)
    }

    suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
        val p = Path().apply {
            moveTo(clampX(x1), clampY(y1))
            lineTo(clampX(x2), clampY(y2))
        }
        return dispatch(p, durationMs)
    }

    private fun clampX(x: Float): Float = x.coerceIn(1f, ScreenUtil.metrics(this).widthPixels - 1f)
    private fun clampY(y: Float): Float = y.coerceIn(1f, ScreenUtil.metrics(this).heightPixels - 1f)

    private suspend fun dispatch(path: Path, durationMs: Long): Boolean =
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<Boolean> { cont ->
                val g = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs.coerceAtLeast(1L)))
                    .build()
                val started = dispatchGesture(g, object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                }, null)
                if (!started && cont.isActive) cont.resume(false)
            }
        }

    fun showPicker(bmp: Bitmap, prefs: AppPrefs) {
        dismissPicker()
        val o = PickerOverlay(this, bmp, prefs) { picker = null }
        picker = o
        o.show()
    }

    fun dismissPicker() {
        picker?.dismiss()
        picker = null
    }
}
