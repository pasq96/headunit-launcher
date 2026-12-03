package com.pasq96.headunit.radio

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.pasq96.headunit.R

/** Traffic-announcement banner over any app (plain views, main thread only); [show] is idempotent. */
internal object TaOverlay {
    private var view: LinearLayout? = null

    private fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    fun show(ctx: Context, onCancel: () -> Unit) {
        if (view != null) return
        val wm = ctx.getSystemService(WindowManager::class.java) ?: return
        val warn = Color.parseColor("#FF5252")
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 20), dp(ctx, 12), dp(ctx, 12), dp(ctx, 12))
            background = GradientDrawable().apply { setColor(Color.parseColor("#F2151B23")); setStroke(dp(ctx, 2), warn); cornerRadius = dp(ctx, 18).toFloat() }
        }
        row.addView(TextView(ctx).apply {
            text = ctx.getString(R.string.radio_traffic); textSize = 20f; setTextColor(Color.WHITE); setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(TextView(ctx).apply {
            text = ctx.getString(R.string.radio_traffic_cancel); textSize = 18f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; setTypeface(typeface, Typeface.BOLD)
            background = GradientDrawable().apply { setColor(warn); cornerRadius = dp(ctx, 14).toFloat() }
            setPadding(dp(ctx, 24), 0, dp(ctx, 24), 0)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 56))
            setOnClickListener { onCancel() }
        })
        val lp = WindowManager.LayoutParams(
            dp(ctx, 560), ViewGroup.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT,
        )
        lp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        lp.y = dp(ctx, 24)
        if (runCatching { wm.addView(row, lp) }.isSuccess) view = row
    }

    fun hide(ctx: Context) {
        val v = view ?: return
        view = null
        runCatching { ctx.getSystemService(WindowManager::class.java)?.removeView(v) }
    }
}
