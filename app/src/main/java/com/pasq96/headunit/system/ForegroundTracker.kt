package com.pasq96.headunit.system

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Single incremental reader of the usage-event log (needs usage access): last resumed package + last lifecycle event per package.
 * The first [poll] scans [FIRST_SCAN_MS]; later polls only read what is new, so callers never re-parse hours of events.
 */
class ForegroundTracker(context: Context) {
    private val ctx = context.applicationContext
    private val last = HashMap<String, Int>()
    private var since = 0L
    private val _seq = MutableStateFlow(0L)

    /** Package of the activity resumed last (null until one was seen). */
    @Volatile var top: String? = null; private set

    /** True after the first successful poll: before that [alive] has no data and answers "yes". */
    @Volatile var ready = false; private set

    /** Bumped on every poll that saw a resume event, even for the same package (StateFlow would swallow repeats). */
    val resumes: StateFlow<Long> = _seq.asStateFlow()

    /** Blocking binder call: run off the main thread. */
    @Synchronized
    fun poll() {
        val um = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val from = if (since == 0L) now - FIRST_SCAN_MS else since
        val ev = runCatching { um.queryEvents(from, now) }.getOrNull() ?: return
        val e = UsageEvents.Event()
        var resumed: String? = null
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            val t = e.eventType
            if (t != RESUMED && t != PAUSED && t != STOPPED) continue
            last[e.packageName] = t
            if (t == RESUMED) resumed = e.packageName
        }
        since = now - 500   // small overlap: replaying an event is harmless
        ready = true
        if (resumed != null) { top = resumed; _seq.value = _seq.value + 1 }
    }

    /** False when the package has no live activity (never seen, or its last event is "stopped"). */
    @Synchronized
    fun alive(pkg: String): Boolean {
        if (!ready) return true
        val t = last[pkg] ?: return false
        return t == RESUMED || t == PAUSED
    }

    private companion object {
        const val FIRST_SCAN_MS = 6 * 3_600_000L
        const val RESUMED = 1
        const val PAUSED = 2
        const val STOPPED = 23
    }
}
