package com.autocolor.assistant

import android.content.Context
import android.util.DisplayMetrics
import android.view.WindowManager

object ScreenUtil {
    @Suppress("DEPRECATION")
    fun metrics(ctx: Context): DisplayMetrics {
        val dm = DisplayMetrics()
        val wm = ctx.applicationContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        wm.defaultDisplay.getRealMetrics(dm)
        return dm
    }
}
