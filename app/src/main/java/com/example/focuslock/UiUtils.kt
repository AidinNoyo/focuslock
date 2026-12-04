package com.example.focuslock

import android.content.Context
import android.os.Build
import android.view.View
import android.view.WindowInsets

object UiUtils {
    fun dpToPx(context: Context, dp: Int): Int {
        return (dp * context.resources.displayMetrics.density).toInt()
    }

    fun applySystemBarInsets(
        view: View,
        extraHorizDp: Int = 16,
        extraTopDp: Int = 10,
        extraBottomDp: Int = 12
    ) {
        val h = dpToPx(view.context, extraHorizDp)
        val t = dpToPx(view.context, extraTopDp)
        val b = dpToPx(view.context, extraBottomDp)

        view.setOnApplyWindowInsetsListener { v, insets ->
            val left: Int
            val top: Int
            val right: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )
                left = bars.left
                top = bars.top
                right = bars.right
                bottom = bars.bottom
            } else {
                @Suppress("DEPRECATION")
                left = insets.systemWindowInsetLeft
                @Suppress("DEPRECATION")
                top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                right = insets.systemWindowInsetRight
                @Suppress("DEPRECATION")
                bottom = insets.systemWindowInsetBottom
            }
            v.setPadding(left + h, top + t, right + h, bottom + b)
            insets
        }
        view.requestApplyInsets()
    }
}
