@file:Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")

package com.pasq96.headunit.phone

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import android.telecom.VideoProfile
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** One call as the UI sees it. */
data class CallInfo(
    val id: Int, val name: String, val number: String, val state: Int,
    val canHold: Boolean, val canMerge: Boolean, val conference: Boolean, val connectMs: Long,
) {
    val ringing get() = state == Call.STATE_RINGING
    val holding get() = state == Call.STATE_HOLDING
    val dialing get() = state == Call.STATE_DIALING || state == Call.STATE_CONNECTING
    val active get() = state == Call.STATE_ACTIVE
}

/** Everything the in-call screen draws: the live calls plus the audio state shared by all of them. */
data class CallsUi(
    val calls: List<CallInfo> = emptyList(), val muted: Boolean = false,
    val carAudio: Boolean = true,            // routed to the car (Bluetooth) rather than the phone
    val canSwitchAudio: Boolean = false,
)

/**
 * Process-wide call model fed by [CallService]; Telecom delivers every callback on the main thread, so the call list is
 * main-thread only and the UI observes [ui]. Actions are no-ops for an unknown id.
 */
object CallHub {
    private val _ui = MutableStateFlow(CallsUi())
    val ui: StateFlow<CallsUi> = _ui.asStateFlow()

    private val calls = ArrayList<Call>()
    private var service: InCallService? = null
    private var audio: CallAudioState? = null
    private val names = ConcurrentHashMap<String, String>()
    private val main = Handler(Looper.getMainLooper())
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val callback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) = publish()
        override fun onDetailsChanged(call: Call, details: Call.Details) = publish()
    }

    internal fun attach(s: InCallService) {
        service = s
        audio = runCatching { s.callAudioState }.getOrNull()
        publish()
    }

    internal fun detach(s: InCallService) {
        if (service !== s) return
        service = null
        calls.forEach { it.unregisterCallback(callback) }
        calls.clear()
        publish()
    }

    internal fun add(ctx: Context, c: Call) {
        if (c !in calls) { calls.add(c); c.registerCallback(callback) }
        lookup(ctx, numberOf(c))
        publish()
    }

    internal fun remove(c: Call) {
        c.unregisterCallback(callback)
        calls.remove(c)
        publish()
    }

    internal fun audioChanged(a: CallAudioState?) { audio = a; publish() }

    private fun idOf(c: Call) = System.identityHashCode(c)
    private fun find(id: Int) = calls.firstOrNull { idOf(it) == id }

    private fun numberOf(c: Call): String {
        val d: Call.Details? = c.details
        return d?.handle?.schemeSpecificPart.orEmpty()
    }

    /** Contact name for a number, looked up once off the main thread; the screen refreshes when it arrives. */
    private fun lookup(ctx: Context, number: String) {
        if (number.isEmpty() || names.putIfAbsent(number, "") != null) return
        val app = ctx.applicationContext
        io.launch {
            val n = runCatching {
                app.contentResolver.query(
                    Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
                    arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null,
                )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull()
            if (!n.isNullOrEmpty()) { names[number] = n; main.post { publish() } }
        }
    }

    private fun info(c: Call): CallInfo {
        val d: Call.Details? = c.details
        val number = numberOf(c)
        val caps = d?.callCapabilities ?: 0
        val props = d?.callProperties ?: 0
        val name = d?.callerDisplayName?.takeIf { it.isNotBlank() } ?: names[number].orEmpty()
        return CallInfo(
            idOf(c), name, number, c.state,
            canHold = (caps and Call.Details.CAPABILITY_HOLD) != 0,
            canMerge = (caps and Call.Details.CAPABILITY_MERGE_CONFERENCE) != 0 || c.conferenceableCalls.isNotEmpty(),
            conference = (props and Call.Details.PROPERTY_CONFERENCE) != 0 || c.children.isNotEmpty(),
            connectMs = d?.connectTimeMillis ?: 0L,
        )
    }

    private fun publish() {
        val a = audio
        _ui.value = CallsUi(
            calls = calls.map { info(it) },
            muted = a?.isMuted == true,
            carAudio = a == null || a.route == CallAudioState.ROUTE_BLUETOOTH,
            canSwitchAudio = a != null && Integer.bitCount(a.supportedRouteMask) > 1,
        )
    }

    // ---- actions ----

    fun answer(id: Int) { find(id)?.answer(VideoProfile.STATE_AUDIO_ONLY) }
    fun reject(id: Int) { find(id)?.reject(false, null) }
    fun end(id: Int) { find(id)?.disconnect() }

    fun toggleHold(id: Int) { find(id)?.let { if (it.state == Call.STATE_HOLDING) it.unhold() else it.hold() } }

    /** Resumes a held call: Telecom parks the active one by itself. */
    fun resume(id: Int) { find(id)?.unhold() }

    fun merge(id: Int) {
        val c = find(id) ?: return
        val other = c.conferenceableCalls.firstOrNull()
        if (other != null) c.conference(other) else c.mergeConference()
    }

    fun setMuted(on: Boolean) { service?.setMuted(on) }

    /** Car (Bluetooth) <-> phone: the first other route the stack offers. */
    fun toggleAudio() {
        val a = audio ?: return
        val wanted = if (a.route == CallAudioState.ROUTE_BLUETOOTH)
            listOf(CallAudioState.ROUTE_EARPIECE, CallAudioState.ROUTE_WIRED_HEADSET, CallAudioState.ROUTE_SPEAKER)
        else listOf(CallAudioState.ROUTE_BLUETOOTH)
        wanted.firstOrNull { (a.supportedRouteMask and it) != 0 }?.let { service?.setAudioRoute(it) }
    }

    fun dtmf(id: Int, key: Char) {
        val c = find(id) ?: return
        c.playDtmfTone(key)
        main.postDelayed({ c.stopDtmfTone() }, DTMF_MS)
    }

    private const val DTMF_MS = 160L
}

/**
 * Native in-call service: bound by Telecom only while the launcher is the default dialer (see [DialerRole]); otherwise
 * the stock dialer keeps drawing the call and this class stays idle.
 */
class CallService : InCallService() {
    override fun onCallAdded(call: Call) {
        CallHub.attach(this)
        CallHub.add(applicationContext, call)
        // direct start: allowed for the dialer role and covered by SYSTEM_ALERT_WINDOW
        runCatching { startActivity(Intent(this, InCallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)) }
    }

    override fun onCallRemoved(call: Call) { CallHub.remove(call) }

    override fun onCallAudioStateChanged(audioState: CallAudioState?) { CallHub.audioChanged(audioState) }

    override fun onDestroy() {
        CallHub.detach(this)
        super.onDestroy()
    }
}
