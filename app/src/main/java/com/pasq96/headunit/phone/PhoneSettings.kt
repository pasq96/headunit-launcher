package com.pasq96.headunit.phone

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Phone options kept in their own preferences file; the UI observes [state], the call code reads it. */
data class PhoneOptions(
    val autoAnswerSec: Int = 0,            // 0 = off, else seconds of ringing before answering
    val rejectSms: Boolean = false,        // decline sends [rejectText] through Telecom
    val rejectText: String = "",
    val floatWindow: Boolean = true,       // call window over other apps (needs the overlay permission)
)

object PhoneSettings {
    private val _state = MutableStateFlow(PhoneOptions())
    val state: StateFlow<PhoneOptions> = _state.asStateFlow()
    private var loaded = false

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("phone", Context.MODE_PRIVATE)

    /** Loads the stored values once; safe to call from anywhere. */
    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val p = prefs(ctx)
        _state.value = PhoneOptions(p.getInt("auto_answer", 0), p.getBoolean("reject_sms", false), p.getString("reject_text", "").orEmpty(), p.getBoolean("float", true))
    }

    fun update(ctx: Context, f: PhoneOptions.() -> PhoneOptions) {
        load(ctx)
        val o = _state.value.f()
        _state.value = o
        prefs(ctx).edit().putInt("auto_answer", o.autoAnswerSec).putBoolean("reject_sms", o.rejectSms).putString("reject_text", o.rejectText).putBoolean("float", o.floatWindow).apply()
    }
}
