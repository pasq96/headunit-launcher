package com.pasq96.headunit.phone

import com.pasq96.headunit.system.activityIntent
import android.app.Activity
import android.os.Bundle
import com.pasq96.headunit.HeadUnitApp
import com.pasq96.headunit.MainActivity
import com.pasq96.headunit.ui.NativeApp

/**
 * Entry for DIAL / CALL_BUTTON / VIEW (call log, person): no UI of its own, it opens the launcher's phone screen,
 * prefilled with the dialled number or on the call log, and finishes.
 */
class DialActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val number = intent.data?.takeIf { it.scheme == "tel" }?.schemeSpecificPart
        PhoneData.offerNumber(number?.takeIf { it.isNotBlank() })
        PhoneData.offerRecents(intent.type?.contains("calls") == true)
        val hub = (application as HeadUnitApp).hub
        hub.closeOverlays()
        hub.screen = NativeApp.PHONE
        startActivity(activityIntent<MainActivity>())
        finish()
    }
}
