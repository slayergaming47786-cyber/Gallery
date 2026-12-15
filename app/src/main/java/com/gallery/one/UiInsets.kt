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

    fun applyEdgeToEdge(
        activity: Activity,
        topView: View?,
        bottomView: View?,
        contentView: View? = null
    ) {
        WindowCompat.setDecorFitsSystemWindows(activity.window, false)
        val topL = topView?.paddingLeft ?: 0
        val topT = topView?.paddingTop ?: 0
        val topR = topView?.paddingRight ?: 0
        val bottomL = bottomView?.paddingLeft ?: 0
        val bottomR = bottomView?.paddingRight ?: 0
        val bottomB = bottomView?.paddingBottom ?: 0
        val contentL = contentView?.paddingLeft ?: 0
        val contentR = contentView?.paddingRight ?: 0
        val root = activity.findViewById<View>(android.R.id.content)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val mask = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            val sys = insets.getInsets(mask)
            topView?.setPadding(
                topL + sys.left,
                topT + sys.top,
                topR + sys.right,
                topView.paddingBottom
            )
            bottomView?.setPadding(
                bottomL + sys.left,
                bottomView.paddingTop,
                bottomR + sys.right,
                bottomB + sys.bottom
            )
            contentView?.setPadding(
                contentL + sys.left,
                contentView.paddingTop,
                contentR + sys.right,
                contentView.paddingBottom
            )
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    fun isActivityAlive(activity: Activity): Boolean {
        if (activity.isFinishing) return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
            !activity.isDestroyed
        } else {
            true
        }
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
