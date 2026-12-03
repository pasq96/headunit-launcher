@file:Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")

package com.pasq96.headunit.phone

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.Settings
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.DisconnectCause
import android.telecom.InCallService
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import android.media.AudioManager
import android.telecom.VideoProfile
import com.pasq96.headunit.HeadUnitApp
import com.pasq96.headunit.data.accentArgb
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Job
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
        override fun onStateChanged(call: Call, state: Int) { track(call, state); publish() }
        override fun onDetailsChanged(call: Call, details: Call.Details) = publish()
    }

    // ---- call history bookkeeping (main thread): decides "missed" and drives auto-answer ----
    private val ringSeen = HashSet<Int>()      // calls that rang here (incoming)
    private val answered = HashSet<Int>()      // calls that reached ACTIVE
    private val declined = HashSet<Int>()      // calls rejected from this UI
    private val autoAnswer = HashMap<Int, Runnable>()
    private val uiMain = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var appCtx: Context? = null
    private var reverseJob: Job? = null
    private var reversing = false
    private var uiShown = false

    /** InCallActivity in the foreground: the floating window stays away. */
    internal fun setUiShown(on: Boolean) { uiShown = on; updateFloat() }

    private fun track(c: Call, state: Int) {
        val id = idOf(c)
        if (state == Call.STATE_RINGING) ringSeen.add(id)
        if (state == Call.STATE_ACTIVE) answered.add(id)
        if (state != Call.STATE_RINGING) disarm(c)
    }

    private fun armAutoAnswer(c: Call) {
        val sec = PhoneSettings.state.value.autoAnswerSec
        if (sec <= 0 || c.state != Call.STATE_RINGING || calls.any { it !== c && it.state != Call.STATE_RINGING }) return
        val id = idOf(c)
        val r = Runnable { autoAnswer.remove(id); if (c in calls && c.state == Call.STATE_RINGING) c.answer(VideoProfile.STATE_AUDIO_ONLY) }
        autoAnswer[id] = r
        main.postDelayed(r, sec * 1_000L)
    }

    private fun disarm(c: Call) { autoAnswer.remove(idOf(c))?.let { main.removeCallbacks(it) } }

    /** Shows or hides the over-apps window; hidden while the car reverses (camera first) or without the overlay permission. */
    private fun updateFloat() {
        val ctx = appCtx ?: return
        val show = PhoneSettings.state.value.floatWindow && !uiShown && !reversing && Settings.canDrawOverlays(ctx)
        val accent = runCatching { (ctx as HeadUnitApp).hub.prefs.value.accentArgb }.getOrDefault(0xFF4FC3F7.toInt())
        CallFloat.update(ctx, _ui.value, show, accent)
    }

    internal fun attach(s: InCallService) {
        service = s
        val ctx = s.applicationContext
        appCtx = ctx
        PhoneSettings.load(ctx)
        audio = runCatching { s.callAudioState }.getOrNull()
        if (reverseJob == null) reverseJob = uiMain.launch {
            runCatching { (ctx as HeadUnitApp).hub.reversing.collect { reversing = it; updateFloat() } }
        }
        publish()
    }

    internal fun detach(s: InCallService) {
        if (service !== s) return
        service = null
        calls.forEach { it.unregisterCallback(callback); disarm(it) }
        calls.clear()
        reverseJob?.cancel(); reverseJob = null
        publish()
    }

    internal fun add(ctx: Context, c: Call) {
        if (c !in calls) { calls.add(c); c.registerCallback(callback) }
        track(c, c.state)
        armAutoAnswer(c)
        lookup(ctx, numberOf(c))
        publish()
    }

    internal fun remove(ctx: Context, c: Call) {
        val id = idOf(c)
        val cause = c.details?.disconnectCause?.code
        val missed = id in ringSeen && id !in answered && id !in declined && cause != DisconnectCause.REJECTED && cause != DisconnectCause.LOCAL
        val number = numberOf(c)
        c.unregisterCallback(callback)
        disarm(c)
        calls.remove(c)
        ringSeen.remove(id); answered.remove(id); declined.remove(id)
        publish()
        if (missed) {
            CallNotifier.missed(ctx, names[number]?.takeIf { it.isNotEmpty() } ?: number.ifEmpty { ctx.getString(com.pasq96.headunit.R.string.call_unknown) })
            // Telecom writes the log row a moment later
            main.postDelayed({ PhoneData.refreshMissed(ctx) }, 1_500)
        }
    }

    // ---- no dialer role / no InCallService: mirror Telecom's phone-state broadcast so the screen still appears ----
    private const val SHADOW_ID = -1
    private var shadowSince = 0L
    private var shadowNumber = ""
    private var shadowMuted = false

    /** Fed by the PHONE_STATE broadcast; ignored while a real [InCallService] drives the model. */
    internal fun shadow(ctx: Context, state: String?, number: String?) {
        if (service != null) return
        appCtx = ctx.applicationContext
        PhoneSettings.load(ctx)
        if (!number.isNullOrEmpty()) { shadowNumber = number; lookup(ctx, number) }
        val callState = when (state) {
            TelephonyManager.EXTRA_STATE_RINGING -> Call.STATE_RINGING
            TelephonyManager.EXTRA_STATE_OFFHOOK -> Call.STATE_ACTIVE
            else -> { shadowSince = 0L; shadowNumber = ""; shadowMuted = false; _ui.value = CallsUi(); updateFloat(); return }
        }
        if (callState == Call.STATE_ACTIVE && shadowSince == 0L) shadowSince = System.currentTimeMillis()
        if (callState == Call.STATE_RINGING) shadowSince = 0L
        val info = CallInfo(SHADOW_ID, names[shadowNumber].orEmpty(), shadowNumber, callState, false, false, false, shadowSince)
        _ui.value = CallsUi(listOf(info), muted = shadowMuted)
        updateFloat()
        runCatching { ctx.startActivity(Intent(ctx, InCallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)) }
    }

    private fun telecom() = appCtx?.getSystemService(TelecomManager::class.java)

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
        updateFloat()
    }

    // ---- actions ----

    fun answer(id: Int) { if (id == SHADOW_ID) runCatching { telecom()?.acceptRingingCall() } else find(id)?.answer(VideoProfile.STATE_AUDIO_ONLY) }
    /** Declines; with the option on, Telecom also sends the preset text to the caller. */
    fun reject(id: Int) {
        if (id == SHADOW_ID) { end(id); return }
        val c = find(id) ?: return
        declined.add(id)
        val o = PhoneSettings.state.value
        if (o.rejectSms && o.rejectText.isNotBlank() && numberOf(c).isNotEmpty()) c.reject(true, o.rejectText) else c.reject(false, null)
    }
    fun end(id: Int) { if (id == SHADOW_ID) runCatching { telecom()?.endCall() } else find(id)?.disconnect() }

    fun toggleHold(id: Int) { find(id)?.let { if (it.state == Call.STATE_HOLDING) it.unhold() else it.hold() } }

    /** Resumes a held call: Telecom parks the active one by itself. */
    fun resume(id: Int) { find(id)?.unhold() }

    fun merge(id: Int) {
        val c = find(id) ?: return
        val other = c.conferenceableCalls.firstOrNull()
        if (other != null) c.conference(other) else c.mergeConference()
    }

    fun setMuted(on: Boolean) {
        val s = service
        if (s != null) { s.setMuted(on); return }
        val ctx = appCtx ?: return
        runCatching { ctx.getSystemService(AudioManager::class.java).isMicrophoneMute = on; shadowMuted = on; _ui.value = _ui.value.copy(muted = on) }
    }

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

    override fun onCallRemoved(call: Call) { CallHub.remove(applicationContext, call) }

    override fun onBringToForeground(showDialpad: Boolean) {
        runCatching { startActivity(Intent(this, InCallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)) }
    }

    override fun onCallAudioStateChanged(audioState: CallAudioState?) { CallHub.audioChanged(audioState) }

    override fun onDestroy() {
        CallHub.detach(this)
        super.onDestroy()
    }
}
