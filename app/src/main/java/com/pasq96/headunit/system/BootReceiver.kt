package com.pasq96.headunit.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.pasq96.headunit.OverlayService

/**
 * Brings the overlay service back after boot and after an app update. The launcher activity (HOME) starts by itself and owns
 * the boot-resume logic (autoStart / autoPlay run once there), so nothing but the service is started here: no double launch.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == Intent.ACTION_BOOT_COMPLETED || i.action == Intent.ACTION_MY_PACKAGE_REPLACED) OverlayService.sync(c.applicationContext)
    }
}
