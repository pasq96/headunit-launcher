package com.pasq96.headunit.phone

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.pasq96.headunit.R

/**
 * Call window drawn over other apps with plain views (no Compose, no lifecycle owner needed in a Service context).
 * Main thread only. Driven by [CallHub]; it decides when the window may show (overlay permission, not reversing).
 */
internal object CallFloat {
    private var root: LinearLayout? = null
    private var shown = false
    private val GREEN = Color.parseColor("#2E9E4F")
    private val RED = Color.parseColor("#D93025")

    private fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    fun update(ctx: Context, ui: CallsUi, show: Boolean, accent: Int) {
        val wm = ctx.getSystemService(WindowManager::class.java) ?: return
        if (!show || ui.calls.isEmpty()) { hide(ctx); return }
        val v = root ?: LinearLayout(ctx).also { root = it }
        render(ctx, v, ui, accent)
        if (!shown) {
            val lp = WindowManager.LayoutParams(
                dp(ctx, 560), ViewGroup.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT,
            )
            lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            lp.y = dp(ctx, 16)
            shown = runCatching { wm.addView(v, lp) }.isSuccess
        }
    }

    fun hide(ctx: Context) {
        val v = root ?: return
        if (shown) runCatching { ctx.getSystemService(WindowManager::class.java)?.removeView(v) }
        shown = false
    }

    private fun render(ctx: Context, v: LinearLayout, ui: CallsUi, accent: Int) {
        val c = ui.calls.firstOrNull { it.ringing } ?: ui.calls.firstOrNull { it.active || it.dialing } ?: ui.calls.first()
        v.removeAllViews()
        v.orientation = LinearLayout.VERTICAL
        v.setPadding(dp(ctx, 20), dp(ctx, 16), dp(ctx, 20), dp(ctx, 16))
        v.background = GradientDrawable().apply { setColor(Color.parseColor("#F2151B23")); cornerRadius = dp(ctx, 20).toFloat() }
        val open = View.OnClickListener { runCatching { ctx.startActivity(Intent(ctx, InCallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)) } }
        v.addView(label(ctx, c.name.ifEmpty { c.number.ifEmpty { ctx.getString(R.string.call_unknown) } }, 24f, Color.WHITE, true).apply { setOnClickListener(open) })
        val status = when {
            c.ringing -> R.string.call_incoming
            c.dialing -> R.string.call_dialing
            c.holding -> R.string.call_hold
            c.conference -> R.string.call_conference
            else -> R.string.call_active
        }
        v.addView(label(ctx, ctx.getString(status), 16f, accent, true).apply { setOnClickListener(open) })
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(ctx, 12), 0, 0) }
        if (c.ringing) {
            row.addView(button(ctx, R.string.call_answer, GREEN) { CallHub.answer(c.id) })
            row.addView(button(ctx, R.string.call_reject, RED) { CallHub.reject(c.id) })
        } else {
            row.addView(button(ctx, R.string.call_mute, if (ui.muted) accent else Color.parseColor("#212A36")) { CallHub.setMuted(!ui.muted) })
            row.addView(button(ctx, R.string.call_end, RED) { CallHub.end(c.id) })
        }
        v.addView(row)
    }

    private fun label(ctx: Context, text: String, size: Float, color: Int, bold: Boolean) = TextView(ctx).apply {
        this.text = text; textSize = size; setTextColor(color); maxLines = 1
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun button(ctx: Context, text: Int, bg: Int, onClick: () -> Unit) = TextView(ctx).apply {
        this.text = ctx.getString(text); textSize = 18f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        background = GradientDrawable().apply { setColor(bg); cornerRadius = dp(ctx, 14).toFloat() }
        layoutParams = LinearLayout.LayoutParams(0, dp(ctx, 56), 1f).apply { marginEnd = dp(ctx, 8) }
        setOnClickListener { onClick() }
    }
}
