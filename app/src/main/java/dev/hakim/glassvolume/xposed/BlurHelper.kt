package dev.hakim.glassvolume.xposed

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowManager

/**
 * Applies live background blur when supported by Samsung One UI / Android 13+,
 * and automatically falls back to a dense frosted glass tint if blur is refused.
 */
object BlurHelper {

    fun applyWindowBlur(
        window: Window,
        radiusPx: Int,
        fallbackBackground: View? = null,
        opacityPercent: Int = 78,
        cornerRadiusPx: Float = 0f
    ): Boolean {
        val wm = window.windowManager
        val blurSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { wm.isCrossWindowBlurEnabled }.getOrDefault(false)

        if (blurSupported && radiusPx > 0) {
            return runCatching {
                window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                val attrs = window.attributes
                attrs.blurBehindRadius = radiusPx
                window.attributes = attrs
                window.setBackgroundBlurRadius(radiusPx)
                true
            }.getOrElse {
                applyFrostedFallback(fallbackBackground, opacityPercent, cornerRadiusPx)
                false
            }
        }

        applyFrostedFallback(fallbackBackground, opacityPercent, cornerRadiusPx)
        return false
    }

    private fun applyFrostedFallback(view: View?, opacityPercent: Int, cornerRadiusPx: Float) {
        view ?: return
        val alpha = (opacityPercent.coerceIn(45, 96) * 2.55f).toInt().coerceIn(115, 245)
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = cornerRadiusPx
            setColor(Color.argb(alpha, 26, 23, 38))
            setStroke(2, Color.argb(72, 255, 255, 255))
        }
    }

    fun isCrossWindowBlurAvailable(window: Window?): Boolean {
        window ?: return false
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { window.windowManager.isCrossWindowBlurEnabled }.getOrDefault(false)
    }
}
