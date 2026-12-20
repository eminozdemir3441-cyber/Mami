package com.autocolor.assistant

import android.content.Context
import android.graphics.Color
import android.graphics.Rect

data class PaintConfig(
    val targetColor: Int,
    val tolerance: Int,
    val useHsv: Boolean,
    val gridStep: Int,
    val minCells: Int,
    val dragMode: Boolean,
    val brushPx: Int,
    val tapDelayMs: Long,
    val settleMs: Long,
    val maxRetries: Int,
    val maxActions: Int,
    val topInsetPx: Int,
    val roi: Rect?
)

class AppPrefs(context: Context) {
    private val sp = context.applicationContext
        .getSharedPreferences("autocolor_prefs", Context.MODE_PRIVATE)

    var targetColor: Int
        get() = sp.getInt("color", Color.rgb(158, 158, 158))
        set(v) { sp.edit().putInt("color", v).apply() }

    var tolerance: Int
        get() = sp.getInt("tol", 18)
        set(v) { sp.edit().putInt("tol", v).apply() }

    var useHsv: Boolean
        get() = sp.getBoolean("hsv", false)
        set(v) { sp.edit().putBoolean("hsv", v).apply() }

    var gridStep: Int
        get() = sp.getInt("grid", 14)
        set(v) { sp.edit().putInt("grid", v).apply() }

    var minCells: Int
        get() = sp.getInt("mincells", 6)
        set(v) { sp.edit().putInt("mincells", v).apply() }

    var dragMode: Boolean
        get() = sp.getBoolean("drag", false)
        set(v) { sp.edit().putBoolean("drag", v).apply() }

    var brushPx: Int
        get() = sp.getInt("brush", 40)
        set(v) { sp.edit().putInt("brush", v).apply() }

    var tapDelayMs: Int
        get() = sp.getInt("tapdelay", 120)
        set(v) { sp.edit().putInt("tapdelay", v).apply() }

    var settleMs: Int
        get() = sp.getInt("settle", 600)
        set(v) { sp.edit().putInt("settle", v).apply() }

    var maxRetries: Int
        get() = sp.getInt("retries", 2)
        set(v) { sp.edit().putInt("retries", v).apply() }

    var maxActions: Int
        get() = sp.getInt("maxactions", 3000)
        set(v) { sp.edit().putInt("maxactions", v).apply() }

    var topInsetPx: Int
        get() = sp.getInt("topinset", 70)
        set(v) { sp.edit().putInt("topinset", v).apply() }

    var roi: Rect?
        get() = if (sp.getBoolean("roi_set", false))
            Rect(sp.getInt("roi_l", 0), sp.getInt("roi_t", 0), sp.getInt("roi_r", 0), sp.getInt("roi_b", 0))
        else null
        set(v) {
            val e = sp.edit()
            if (v == null) {
                e.putBoolean("roi_set", false)
            } else {
                e.putBoolean("roi_set", true)
                e.putInt("roi_l", v.left).putInt("roi_t", v.top).putInt("roi_r", v.right).putInt("roi_b", v.bottom)
            }
            e.apply()
        }

    fun snapshot() = PaintConfig(
        targetColor = targetColor,
        tolerance = tolerance,
        useHsv = useHsv,
        gridStep = gridStep.coerceAtLeast(4),
        minCells = minCells.coerceAtLeast(1),
        dragMode = dragMode,
        brushPx = brushPx,
        tapDelayMs = tapDelayMs.toLong(),
        settleMs = settleMs.toLong(),
        maxRetries = maxRetries,
        maxActions = maxActions,
        topInsetPx = topInsetPx,
        roi = roi
    )
}
