package com.pasq96.headunit.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.audiofx.Visualizer
import android.util.Log
import androidx.core.content.ContextCompat
import com.pasq96.headunit.system.InternalAdb
import kotlin.concurrent.thread
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Loudness of the audio mix the unit is playing right now (0..1, bass-weighted), from a global-output [Visualizer].
 * Needs RECORD_AUDIO: when missing it is granted once through the internal adb shell. [live] stays false while nothing
 * but silence arrives (e.g. a hardware audio path that bypasses the Android mixer), so callers can fall back.
 */
object AudioLevel {
    private const val TAG = "HUAudio"
    private val _level = MutableStateFlow(0f)
    val level: StateFlow<Float> = _level.asStateFlow()
    private val _live = MutableStateFlow(false)
    val live: StateFlow<Boolean> = _live.asStateFlow()

    private var vis: Visualizer? = null
    private var opening = false
    private var wanted = false
    private var asleep = false
    private var grantTried = false     // adb unreachable: do not scan its ports again on every play
    private var peak = 0.05f
    private var smooth = 0f
    private var rms = 0f
    private var bass = 0f
    private var heardAt = 0L

    @Synchronized
    fun start(ctx: Context) {
        wanted = true
        if (vis != null || opening || asleep) return
        val app = ctx.applicationContext
        opening = true
        thread(name = "audio-level") {
            try {
                if (ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED && !grantTried) {
                    grantTried = true
                    InternalAdb.run(app, "pm grant ${app.packageName} android.permission.RECORD_AUDIO")
                }
                open()
            } finally { opening = false }
        }
    }

    @Synchronized
    private fun open() {
        if (vis != null || !wanted || asleep) return
        runCatching {
            val v = Visualizer(0)
            v.enabled = false
            val r = Visualizer.getCaptureSizeRange()
            v.captureSize = 512.coerceIn(r[0], r[1])
            v.setDataCaptureListener(listener, Visualizer.getMaxCaptureRate() / 2, true, true)
            v.enabled = true
            vis = v
        }.onFailure { Log.w(TAG, "visualizer unavailable: $it") }
    }

    @Synchronized
    fun stop() {
        wanted = false
        close()
    }

    /** No capture while the display is off; picks up again on wake if a glow is still on screen. */
    @Synchronized
    fun screen(ctx: Context, on: Boolean) {
        asleep = !on
        if (!on) grantTried = false   // one new attempt after the next wake
        if (!on) close() else if (wanted) start(ctx)
    }

    private fun close() {
        vis?.let { runCatching { it.enabled = false; it.release() } }
        vis = null
        _level.value = 0f; _live.value = false
        smooth = 0f; peak = 0.05f
    }

    private val listener = object : Visualizer.OnDataCaptureListener {
        override fun onWaveFormDataCapture(v: Visualizer?, w: ByteArray?, rate: Int) {
            if (w == null || w.isEmpty()) return
            var sum = 0f
            for (b in w) { val x = ((b.toInt() and 0xFF) - 128) / 128f; sum += x * x }
            rms = sqrt(sum / w.size)
            publish()
        }

        override fun onFftDataCapture(v: Visualizer?, fft: ByteArray?, rate: Int) {
            if (fft == null || fft.size < 8) return
            var s = 0f
            for (k in 1..3) s += hypot(fft[2 * k].toFloat(), fft[2 * k + 1].toFloat()) / 128f   // ~90..350 Hz at 512 samples
            bass = s / 3f
        }
    }

    private fun publish() {
        val target = max(bass, rms * 1.2f)
        val now = System.currentTimeMillis()
        if (target > 0.004f) heardAt = now
        val heard = now - heardAt < 2_000
        if (heard != _live.value) _live.value = heard
        peak = max(target, peak * 0.995f).coerceAtLeast(0.02f)    // slow auto-gain: quiet and loud tracks both reach the top
        val norm = if (heard) (target / peak).coerceIn(0f, 1f) else 0f
        smooth += (norm - smooth) * (if (norm > smooth) 0.65f else 0.14f)
        _level.value = smooth
    }
}
