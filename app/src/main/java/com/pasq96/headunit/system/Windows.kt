package com.pasq96.headunit.system

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.view.WindowManager

/** Helpers shared by the plain-view overlay windows and by everything that brings one of our activities up. */

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

/** Layout of an application overlay window. */
fun overlayParams(width: Int, height: Int, flags: Int, gravity: Int = 0): WindowManager.LayoutParams =
    WindowManager.LayoutParams(width, height, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT)
        .also { it.gravity = gravity }

/** Intent that reaches activity [A] from any context, reusing the instance already on top. */
inline fun <reified A : Activity> Context.activityIntent(): Intent =
    Intent(this, A::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
