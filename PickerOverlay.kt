package com.autocolor.assistant

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Dondurulmuş ekran görüntüsü üzerinde damlalık (renk seçme) ve tarama alanı (ROI) seçimi. */
class FrameView(ctx: Context, private val bmp: Bitmap) : View(ctx) {
    enum class Mode { PICK, ROI }

    var mode = Mode.PICK
    var picked: Int? = null
    var roi: Rect? = null
    var onPick: ((Int) -> Unit)? = null

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dst = Rect()
    private val dim = Paint().apply { color = 0x99000000.toInt() }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 5f; color = Color.CYAN
    }
    private val ringW = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 5f; color = Color.WHITE
    }
    private val ringB = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2f; color = Color.BLACK
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

    private var px = -1f
    private var py = -1f
    private var dsx = 0f
    private var dsy = 0f
    private var dcx = 0f
    private var dcy = 0f
    private var dragging = false

    private fun sx() = bmp.width.toFloat() / width
    private fun sy() = bmp.height.toFloat() / height

    private fun sample(x: Int, y: Int): Int {
        var r = 0; var g = 0; var b = 0; var n = 0
        for (dy in -1..1) for (dx in -1..1) {
            val xx = (x + dx).coerceIn(0, bmp.width - 1)
            val yy = (y + dy).coerceIn(0, bmp.height - 1)
            val c = bmp.getPixel(xx, yy)
            r += Color.red(c); g += Color.green(c); b += Color.blue(c); n++
        }
        return Color.rgb(r / n, g / n, b / n)
    }

    private fun roiOnScreen(): Rect? {
        if (dragging) {
            return Rect(
                min(dsx, dcx).toInt(), min(dsy, dcy).toInt(),
                max(dsx, dcx).toInt(), max(dsy, dcy).toInt()
            )
        }
        val r = roi ?: return null
        val kx = sx(); val ky = sy()
        return Rect((r.left / kx).toInt(), (r.top / ky).toInt(), (r.right / kx).toInt(), (r.bottom / ky).toInt())
    }

    override fun onDraw(c: Canvas) {
        dst.set(0, 0, width, height)
        c.drawBitmap(bmp, null, dst, paint)
        val r = roiOnScreen()
        if (r != null) {
            val w = width.toFloat(); val h = height.toFloat()
            c.drawRect(0f, 0f, w, r.top.toFloat(), dim)
            c.drawRect(0f, r.bottom.toFloat(), w, h, dim)
            c.drawRect(0f, r.top.toFloat(), r.left.toFloat(), r.bottom.toFloat(), dim)
            c.drawRect(r.right.toFloat(), r.top.toFloat(), w, r.bottom.toFloat(), dim)
            c.drawRect(r, stroke)
        }
        if (mode == Mode.PICK && px >= 0f) {
            c.drawCircle(px, py, 26f, ringW)
            c.drawCircle(px, py, 26f, ringB)
            picked?.let {
                fill.color = it
                val sy = max(70f, py - 140f)
                c.drawCircle(px, sy, 52f, fill)
                c.drawCircle(px, sy, 52f, ringW)
            }
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (mode) {
            Mode.PICK -> {
                if (e.action == MotionEvent.ACTION_DOWN || e.action == MotionEvent.ACTION_MOVE || e.action == MotionEvent.ACTION_UP) {
                    px = e.x; py = e.y
                    val c = sample((e.x * sx()).toInt(), (e.y * sy()).toInt())
                    picked = c
                    onPick?.invoke(c)
                    invalidate()
                }
            }
            Mode.ROI -> {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        dragging = true
                        dsx = e.x; dsy = e.y; dcx = e.x; dcy = e.y
                    }
                    MotionEvent.ACTION_MOVE -> { dcx = e.x; dcy = e.y }
                    MotionEvent.ACTION_UP -> {
                        dcx = e.x; dcy = e.y
                        dragging = false
                        val l = (min(dsx, dcx) * sx()).toInt().coerceIn(0, bmp.width)
                        val t = (min(dsy, dcy) * sy()).toInt().coerceIn(0, bmp.height)
                        val r = (max(dsx, dcx) * sx()).toInt().coerceIn(0, bmp.width)
                        val b = (max(dsy, dcy) * sy()).toInt().coerceIn(0, bmp.height)
                        if (abs(r - l) > 40 && abs(b - t) > 40) roi = Rect(l, t, r, b)
                    }
                    MotionEvent.ACTION_CANCEL -> dragging = false
                }
                invalidate()
            }
        }
        return true
    }
}

class PickerOverlay(
    private val svc: AccessibilityService,
    private val bmp: Bitmap,
    private val prefs: AppPrefs,
    private val onClosed: () -> Unit
) {
    private val wm = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var root: FrameLayout? = null

    private fun dp(v: Int) = (v * svc.resources.displayMetrics.density).toInt()
    private fun hexOf(c: Int) = String.format("#%06X", c and 0xFFFFFF)

    fun show() {
        val frame = FrameView(svc, bmp)
        frame.roi = prefs.roi

        val hint = TextView(svc).apply {
            setTextColor(Color.WHITE); textSize = 13f
            text = "Damlalık: renk almak için ekrana dokunun veya sürükleyin"
        }
        val swatch = View(svc).apply { setBackgroundColor(prefs.targetColor) }
        val hex = TextView(svc).apply {
            setTextColor(Color.WHITE); textSize = 14f; text = hexOf(prefs.targetColor)
        }
        frame.onPick = { c -> swatch.setBackgroundColor(c); hex.text = hexOf(c) }

        fun btn(label: String, onClick: () -> Unit): Button = Button(svc).apply {
            text = label
            textSize = 11f
            isAllCaps = false
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val row2 = LinearLayout(svc).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(btn("Damlalık") {
            frame.mode = FrameView.Mode.PICK
            hint.text = "Damlalık: renk almak için ekrana dokunun veya sürükleyin"
        })
        row2.addView(btn("Alan") {
            frame.mode = FrameView.Mode.ROI
            hint.text = "Alan: taranacak dikdörtgeni parmağınızla çizin"
            frame.invalidate()
        })
        row2.addView(btn("Tüm ekran") { frame.roi = null; frame.invalidate() })
        row2.addView(btn("Tamam") {
            frame.picked?.let { prefs.targetColor = it or 0xFF000000.toInt() }
            prefs.roi = frame.roi
            Toast.makeText(svc, "Kaydedildi", Toast.LENGTH_SHORT).show()
            dismiss()
        })
        row2.addView(btn("İptal") { dismiss() })

        val row1 = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row1.addView(swatch, LinearLayout.LayoutParams(dp(28), dp(28)))
        row1.addView(hex, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(8) })

        val bar = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xCC000000.toInt())
            setPadding(dp(12), dp(10), dp(12), dp(28))
        }
        bar.addView(hint)
        bar.addView(row1)
        bar.addView(row2)

        val r = FrameLayout(svc)
        r.addView(frame, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        r.addView(bar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM
        ))

        val lp = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        try {
            wm.addView(r, lp)
            root = r
        } catch (e: Exception) {
            Toast.makeText(svc, "Seçici açılamadı: ${e.message}", Toast.LENGTH_LONG).show()
            onClosed()
        }
    }

    fun dismiss() {
        root?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        root = null
        if (!bmp.isRecycled) bmp.recycle()
        onClosed()
    }
}
