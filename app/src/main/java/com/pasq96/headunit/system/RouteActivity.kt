package com.pasq96.headunit.system

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import com.pasq96.headunit.HeadUnitApp
import com.pasq96.headunit.MainActivity
import com.pasq96.headunit.ui.NativeApp

/**
 * Public entry points that stand in for the stock apps: VIEW of an audio uri (play it), GET_CONTENT / PICK audio (hand the choice
 * to the system document picker and pass the result on) and com.imotor.settings.SOUND_SETTINGS (open the equalizer).
 * No UI of its own: it routes through the hub, brings the launcher up and finishes.
 */
class RouteActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val hub = (application as HeadUnitApp).hub
        when (intent.action) {
            ACTION_SOUND_SETTINGS -> hub.openNative(NativeApp.EQ)
            Intent.ACTION_VIEW -> intent.data?.let { hub.openAudio(it) } ?: hub.openNative(NativeApp.MUSIC)
            Intent.ACTION_GET_CONTENT, Intent.ACTION_PICK -> { pick(); return }
        }
        toLauncher()
    }

    // The pick is delegated to the document UI; a missing picker answers "cancelled" instead of leaving the caller hanging.
    @Suppress("DEPRECATION")
    private fun pick() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*")
        try { startActivityForResult(i, REQ_PICK) } catch (e: ActivityNotFoundException) { setResult(RESULT_CANCELED); finish() }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode == REQ_PICK && resultCode == RESULT_OK && uri != null) {
            setResult(RESULT_OK, Intent().setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } else setResult(RESULT_CANCELED)
        finish()
    }

    private fun toLauncher() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }

    private companion object {
        const val ACTION_SOUND_SETTINGS = "com.imotor.settings.SOUND_SETTINGS"
        const val REQ_PICK = 41
    }
}
