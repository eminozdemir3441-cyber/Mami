package com.autocolor.assistant

import android.graphics.Color
import kotlin.math.abs

/** Tolerans 0..100. RGB modunda öklid mesafesi, HSV modunda ton/doygunluk/parlaklık farkı. */
class ColorMatcher(target: Int, tolerance: Int, private val hsv: Boolean) {
    private val tr = Color.red(target)
    private val tg = Color.green(target)
    private val tb = Color.blue(target)
    private val rgbThr2: Int
    private val th = FloatArray(3)
    private val tmp = FloatArray(3)
    private val hueTol: Float
    private val svTol: Float
    private val ignoreHue: Boolean

    init {
        val t = tolerance.coerceIn(0, 100)
        val thr = t * 4.4167f
        rgbThr2 = (thr * thr).toInt()
        Color.colorToHSV(target, th)
        hueTol = 3f + t * 0.8f
        svTol = 0.03f + t * 0.006f
        ignoreHue = th[1] < 0.12f || th[2] < 0.12f
    }

    fun matches(c: Int): Boolean {
        if (!hsv) {
            val dr = Color.red(c) - tr
            val dg = Color.green(c) - tg
            val db = Color.blue(c) - tb
            return dr * dr + dg * dg + db * db <= rgbThr2
        }
        Color.colorToHSV(c, tmp)
        if (abs(tmp[1] - th[1]) > svTol || abs(tmp[2] - th[2]) > svTol) return false
        if (ignoreHue) return true
        var dh = abs(tmp[0] - th[0])
        if (dh > 180f) dh = 360f - dh
        return dh <= hueTol
    }
}
