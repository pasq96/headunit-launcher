package com.pasq96.headunit.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Vehicle signals as announced by the firmware; [ill], [acc] stay null until the first report (the wire may not exist on every car). */
data class VehicleState(
    val reversing: Boolean = false,
    val parkingBrake: Boolean = false,
    val ill: Boolean? = null,
    val acc: Boolean? = null,
    val turn: Int = 0,
)

/**
 * Reverse / parking brake / ILL (lights) / ACC / turn signal from the firmware broadcast `com.imotor.intent.VEHICLE_INFO`
 * (int extras TYPE, STATE). Receivers are dynamic only; the initial state is requested with `QUERY_VEHICLE_INFO`.
 */
class VehicleSignals(context: Context) {
    private val ctx = context.applicationContext
    private val _state = MutableStateFlow(VehicleState())
    val state: StateFlow<VehicleState> = _state.asStateFlow()
    private var on = false

    private val rx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { onSignal(i.getIntExtra(EXTRA_TYPE, -1), i.getIntExtra(EXTRA_STATE, 0)) }
    }

    @Synchronized
    fun start() {
        if (on) return
        on = runCatching { ContextCompat.registerReceiver(ctx, rx, IntentFilter(ACTION_INFO), ContextCompat.RECEIVER_EXPORTED) }.isSuccess
        if (on) query()
    }

    @Synchronized
    fun stop() {
        if (!on) return
        on = false
        runCatching { ctx.unregisterReceiver(rx) }
    }

    /** Asks the firmware to republish each signal (the process may have started after the last change). */
    fun query() {
        for (t in QUERY_TYPES) runCatching { ctx.sendBroadcast(Intent(ACTION_QUERY).putExtra(EXTRA_TYPE, t)) }
    }

    private fun onSignal(type: Int, value: Int) {
        val set = value != 0
        when (type) {
            REVERSING -> _state.update { it.copy(reversing = set) }
            PARKING_BRAKE -> _state.update { it.copy(parkingBrake = set) }
            ILL -> _state.update { it.copy(ill = set) }
            ACC -> _state.update { it.copy(acc = set) }
            TURN -> _state.update { it.copy(turn = value) }
        }
    }

    private companion object {
        const val ACTION_INFO = "com.imotor.intent.VEHICLE_INFO"
        const val ACTION_QUERY = "com.imotor.intent.QUERY_VEHICLE_INFO"
        const val EXTRA_TYPE = "TYPE"
        const val EXTRA_STATE = "STATE"
        const val REVERSING = 0
        const val PARKING_BRAKE = 1
        const val ILL = 2
        const val ACC = 3
        const val TURN = 2000
        val QUERY_TYPES = intArrayOf(REVERSING, PARKING_BRAKE, ILL, ACC)
    }
}
