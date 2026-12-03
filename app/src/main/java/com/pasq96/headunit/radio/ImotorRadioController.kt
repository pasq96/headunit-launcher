package com.pasq96.headunit.radio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Firmware band codes (RadioInfo.isFMBand = 0..2, isAMBand = 3..4); FM3 (0) and AM2 (4) only exist on some units. */
enum class Band(val label: String, val code: Int, val am: Boolean) {
    FM1("FM1", 1, false), FM2("FM2", 2, false), FM3("FM3", 0, false), AM("AM", 3, true), AM2("AM2", 4, true)
}

/** A starred station with an optional user-given name. */
data class RadioFavorite(val khz: Int, val name: String)

internal val NO_FAVORITES = MutableStateFlow<List<RadioFavorite>>(emptyList())

data class RadioState(
    val connected: Boolean = false,     // true once the radio has reported at least once
    val live: Boolean = false,          // true while updates keep arriving, i.e. the radio is the active source
    val band: Band = Band.FM1,
    val freqKhz: Int = 0,               // 0 = unknown
    val ps: String? = null,             // RDS programme service name
    val rt: String? = null,             // RDS radio text
    val muted: Boolean = false,
    val stereo: Boolean = false,
    val af: Boolean = false,
    val ta: Boolean = false,
    val stockPresets: List<Int> = emptyList(), // kHz, as reported by the radio's own memory
    val loc: Boolean = false,           // local (reduced sensitivity) mode
    val stereoOn: Boolean = true,       // stereo decoding enabled (false = forced mono)
    val scanning: Boolean = false,      // auto-scan in progress
    val bands: List<Band> = listOf(Band.FM1, Band.FM2, Band.AM), // bands the firmware exposes
    val tp: Boolean = false,            // RDS traffic programme flag of the tuned station
    val rds: Boolean = true,            // RDS decoding enabled
    val pty: Int = 0,                   // RDS programme type of the tuned station (0 = none)
    val taActive: Boolean = false,      // a traffic announcement is on air right now
    val taOverlay: Boolean = false,     // show the announcement as a window over other apps
)

/** Commands to / state from the stock radio. The stock app owns the sound: focus is only taken when it is disabled. */
interface ImotorRadioController {
    val state: StateFlow<RadioState>
    /** False when the radio only accepts next/previous station and band switch (no direct tuning, presets, AF/TA, mute). */
    val canTune: Boolean get() = true
    fun start()
    fun stop()
    fun nextStation()
    fun previousStation()
    fun seekUp()
    fun seekDown()
    fun step(up: Boolean, stepKhz: Int)
    fun setFrequency(khz: Int)
    fun setBand(band: Band)
    fun toggleBand()
    fun toggleMute()
    /** Called whenever this app makes the radio audible (tune, resume, unmute): other sources have to step aside. */
    var onAudible: (() -> Unit)?
        get() = null
        set(_) {}
    /** Starts the radio if it is stopped (mode on + the last station); no-op while it plays. */
    fun resume() {}
    fun toggleAf()
    fun toggleTa()
    fun toggleStereo()
    fun toggleLoc()
    /** Auto store (AS): scans the band and stores the strongest stations. */
    fun autoScan()
    /** Preview scan (PS): plays each station for a few seconds. */
    fun previewScan() {}
    fun stopSeek()
    /** Starred stations, persisted by the controller. */
    val favorites: StateFlow<List<RadioFavorite>> get() = NO_FAVORITES
    /** Adds the station, or removes it when already starred. */
    fun toggleFavorite(khz: Int) {}
    fun renameFavorite(khz: Int, name: String) {}
    fun toggleRds() {}
    /** Programme-type filter for seek/scan (0 = off). */
    fun setPty(code: Int) {}
    /** Dismisses the running traffic announcement. */
    fun cancelTa() {}
    /** Whether a traffic announcement is also drawn over other apps (needs the overlay permission). */
    fun setTaOverlay(on: Boolean) {}
    /** Opens the original radio app; false when none is installed. */
    fun openStockApp(): Boolean
}
