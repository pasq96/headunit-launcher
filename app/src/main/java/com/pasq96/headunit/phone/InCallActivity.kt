package com.pasq96.headunit.phone

import com.pasq96.headunit.ui.accentColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pasq96.headunit.HeadUnitApp
import com.pasq96.headunit.data.accentArgb
import com.pasq96.headunit.ui.HeadUnitTheme

/** Full-screen call UI started by [CallService]; closes itself when the last call ends. */
class InCallActivity : ComponentActivity() {
    override fun onStart() { super.onStart(); CallHub.setUiShown(true) }

    override fun onStop() { CallHub.setUiShown(false); super.onStop() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val hub = (application as HeadUnitApp).hub
        setContent {
            val p by hub.prefs.collectAsStateWithLifecycle()
            val ui by CallHub.ui.collectAsStateWithLifecycle()
            // no call (anymore): nothing to show, also when the activity is opened by hand
            LaunchedEffect(ui.calls.isEmpty()) { if (ui.calls.isEmpty()) finish() }
            HeadUnitTheme(hub) { InCallContent(accentColor(p.accentArgb)) }
        }
    }
}
