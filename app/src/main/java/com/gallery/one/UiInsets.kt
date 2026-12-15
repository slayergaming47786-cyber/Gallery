package com.gallery.one

import android.app.Activity
import android.graphics.Outline
import android.os.Build
import android.view.View
import android.view.ViewOutlineProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

object UiInsets {

    fun applyEdgeToEdge(activity: Activity, topView: View?, bottomView: View?) {
        WindowCompat.setDecorFitsSystemWindows(activity.window, false)
        val topBase = topView?.paddingTop ?: 0
        val bottomBase = bottomView?.paddingBottom ?: 0
        val root = activity.findViewById<View>(android.R.id.content)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            topView?.setPadding(
                topView.paddingLeft,
                topBase + sys.top,
                topView.paddingRight,
                topView.paddingBottom
            )
            bottomView?.setPadding(
                bottomView.paddingLeft,
                bottomView.paddingTop,
                bottomView.paddingRight,
                bottomBase + sys.bottom
            )
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    fun clipRounded(view: View, radiusDp: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return
        val radiusPx = radiusDp * view.resources.displayMetrics.density
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setRoundRect(0, 0, v.width, v.height, radiusPx)
            }
        }
        view.clipToOutline = true
    }
}
