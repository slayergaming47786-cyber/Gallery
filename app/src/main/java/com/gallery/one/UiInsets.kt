package com.gallery.one

import android.app.Activity
import android.graphics.Outline
import android.os.Build
import android.view.View
import android.view.ViewOutlineProvider
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.annotation.RequiresApi
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

object UiInsets {

    fun applyEdgeToEdge(
        activity: Activity,
        topView: View?,
        bottomView: View?,
        contentView: View? = null,
        bottomInsetsOnContentWhenFooterHidden: Boolean = false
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
        val contentB = contentView?.paddingBottom ?: 0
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
            val footerVisible = bottomView == null || bottomView.visibility == View.VISIBLE
            val extraContentBottom =
                if (!footerVisible && bottomInsetsOnContentWhenFooterHidden) sys.bottom else 0
            contentView?.setPadding(
                contentL + sys.left,
                contentView.paddingTop,
                contentR + sys.right,
                contentB + extraContentBottom
            )
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    fun registerBackCallback(activity: Activity, onBack: () -> Unit): Any? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        return Api33BackHelper.register(activity, onBack)
    }

    fun unregisterBackCallback(activity: Activity, token: Any?) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        Api33BackHelper.unregister(activity, token)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private object Api33BackHelper {
        fun register(activity: Activity, onBack: () -> Unit): Any {
            val cb = OnBackInvokedCallback { onBack() }
            activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                cb
            )
            return cb
        }

        fun unregister(activity: Activity, token: Any?) {
            val cb = token as? OnBackInvokedCallback ?: return
            activity.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(cb)
        }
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
