package com.pasq96.headunit.audio

import android.content.Context
import android.util.Log
import com.pasq96.headunit.R
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** [titleRes] is parallel to [styles]: our own string per firmware style, 0 when the style is unknown. */
class EqInfo(val hzs: List<String>, val min: Int, val max: Int, val styles: List<Int>, val titleRes: List<Int>)

/**
 * Firmware audio effects (com.imotor.framework.media.IMAudioManager, boot classpath), same calls as the stock
 * SoundEqualizer app: per-style band values, loudness, subwoofer and the 2-D balance point. Reflection only.
 * Every getter / setter blocks on a binder call: run them off the main thread.
 */
class AudioFx(ctx: Context) {
    private val app = ctx.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val pending = LinkedHashMap<String, () -> Unit>()
    private var running = false
    private var mgr: Any? = null
    private var hw: Any? = null
    private var logged = 0
    private val methods = ConcurrentHashMap<String, Method>()
    private val _error = MutableStateFlow<String?>(null)

    /** Last firmware call that failed (cleared by the next success), shown on the equalizer screen. */
    val error: StateFlow<String?> = _error.asStateFlow()

    private fun manager(): Any? = mgr ?: synchronized(this) {
        mgr ?: runCatching { Class.forName(AUDIO).getMethod("getInstance", Context::class.java).invoke(null, app) }
            .onFailure { Log.w(TAG, "IMAudioManager: ${it.cause ?: it}"); _error.value = "IMAudioManager: ${(it.cause ?: it).javaClass.simpleName} ${(it.cause ?: it).message}" }.getOrNull()?.also { fixIdentity(it) }.also { mgr = it }
    }

    /**
     * The firmware manager may keep a system Context (package "android"), so its binder calls are rejected for our uid
     * ("Package android does not belong to ..."): every Context / package-name field is pointed back at this app.
     */
    private fun fixIdentity(o: Any, depth: Int = 0) {
        var c: Class<*>? = o.javaClass
        while (c != null && c != Any::class.java) {
            for (f in c.declaredFields) runCatching {
                if (java.lang.reflect.Modifier.isStatic(f.modifiers) && f.type != Context::class.java) return@runCatching
                f.isAccessible = true
                val v = f.get(o)
                when {
                    v is String && v == "android" -> f.set(o, app.packageName)
                    v is Context && v.packageName != app.packageName -> f.set(o, app)
                    depth == 0 && v != null && !f.type.isPrimitive && v.javaClass.name.startsWith("com.imotor") -> fixIdentity(v, 1)
                    else -> Unit
                }
            }
            c = c.superclass
        }
    }

    private fun call(name: String, vararg a: Any?): Any? {
        val o = manager() ?: return null
        return runCatching {
            methods.getOrPut("$name/${a.size}") { o.javaClass.methods.first { it.name == name && it.parameterCount == a.size } }.invoke(o, *a)
        }.recoverCatching {
            // the service applies the values first and only then broadcasts ACTION_EQ_CHANGED as the system context while
            // still running under our uid, which AppOps rejects: the DSP already has the change, so this one is not a failure
            if (((it.cause ?: it).message ?: "").contains("does not belong to")) { if (logged++ < 5) Log.i(TAG, "$name applied, broadcast refused: ${(it.cause ?: it).message}"); Unit }
            else throw it
        }.onFailure { if (logged++ < 20) Log.w(TAG, "$name: ${it.cause ?: it}"); _error.value = "$name: ${(it.cause ?: it).javaClass.simpleName} ${(it.cause ?: it).message}" }
            .onSuccess { _error.value = null }.getOrNull()
    }

    private fun ints(o: Any?): IntArray? = o as? IntArray

    /** Static description of the equalizer; null when the firmware API is not there. */
    fun info(): EqInfo? {
        val hzs = (call("getEqItemHzs") as? Array<*>)?.map { it.toString() } ?: return null
        val r = call("getEqItemRange")
        fun bound(n: String, def: Int) = r?.let { runCatching { it.javaClass.getMethod(n).invoke(it) as Int }.getOrNull() } ?: def
        val styles = ints(call("getEqStyles"))?.toList().orEmpty()
        return EqInfo(hzs, bound("min", -15), bound("max", 15), styles, styles.mapIndexed { i, s -> titleOf(i, s) })
    }

    /** Titles are our own (the stock package may be disabled): firmware order is Standard, Pop, Rock, Jazz, Classic, Surround, Heavy bass, Custom. */
    private fun titleOf(index: Int, style: Int): Int = if (style == CUSTOM) R.string.eq_s_custom else STYLE_TITLES.getOrElse(index) { 0 }

    fun currentStyle(): Int = (call("getCurrentEqStyle") as? Int) ?: CUSTOM
    fun values(style: Int): IntArray? = ints(call("getEqValues", style))?.copyOf()

    /** Selecting a style = writing its own values back, as the stock title buttons do. */
    fun select(style: Int): IntArray? = values(style)?.also { call("setEqValues", style, it) }

    fun reset(): IntArray? {
        val flat = values(FLAT) ?: return null
        call("setEqValues", CUSTOM, flat)
        return values(CUSTOM)
    }

    /** Slider drags arrive faster than the DSP wants them: only the latest value per key goes out, every 40 ms. */
    private fun queue(key: String, block: () -> Unit) {
        synchronized(lock) { pending[key] = block; if (running) return; running = true }
        scope.launch {
            while (true) {
                delay(40)
                val batch = synchronized(lock) { val l = pending.values.toList(); pending.clear(); if (l.isEmpty()) running = false; l }
                if (batch.isEmpty()) return@launch
                batch.forEach { runCatching(it) }
            }
        }
    }

    fun setValues(style: Int, v: IntArray) = queue("eq") { call("setEqValues", style, v) }

    fun loudness(): Boolean = call("isLoudnessOn") == true
    fun setLoudness(on: Boolean) { scope.launch { call("setLoudnessOn", on) } }

    /** Audio DSP chip of this unit (persist.sys.audio.dsp), e.g. pt2348, bd37033, common. */
    fun dsp(): String = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java, String::class.java).invoke(null, "persist.sys.audio.dsp", "") as? String
    }.getOrNull().orEmpty()

    /** Loudness amount (pt2348 only, like the stock bar): null when the firmware has no such range. */
    fun loudnessRange(): IntRange? {
        if (dsp() != PT2348) return null
        val r = call("getLoudnessRange") ?: return null
        fun bound(n: String) = runCatching { r.javaClass.getMethod(n).invoke(r) as Int }.getOrNull()
        val lo = bound("min") ?: return null
        val hi = bound("max") ?: return null
        return if (hi > lo) lo..hi else null
    }
    fun loudnessLevel(): Int = (call("getLoudness") as? Int) ?: 0
    fun setLoudnessLevel(v: Int) = queue("loud") { call("setLoudness", v) }

    fun subSupported(): Boolean = runCatching {
        val h = hw ?: Class.forName(HARDWARE).getMethod("getInstance", Context::class.java).invoke(null, app).also { hw = it }
        h!!.javaClass.getMethod("supportSubwooferMute").invoke(h) == true
    }.getOrDefault(false)
    fun sub(): Boolean = call("isSubwooferEnabled") == true
    fun setSub(on: Boolean) { scope.launch { call("setSubwooferEnabled", on) } }

    /** Size of the balance field, in the firmware's own units. */
    fun balanceRect(): Pair<Int, Int> = ints(call("getBalanceRectWidthHeight"))?.takeIf { it.size >= 2 }?.let { it[0] to it[1] } ?: (100 to 100)
    fun balancePos(): Pair<Int, Int> = ints(call("getBalancePos"))?.takeIf { it.size >= 2 }?.let { it[0] to it[1] } ?: balanceRect().let { it.first / 2 to it.second / 2 }
    fun setBalance(leftRight: Int, frontBack: Int) = queue("bal") {
        val r = call("setBalance", leftRight, frontBack)
        if (balLogged++ < 12) Log.i(TAG, "setBalance($leftRight, $frontBack) -> ${(r as? Array<*>)?.joinToString() ?: r}")
    }
    private var balLogged = 0

    companion object {
        const val CUSTOM = 0
        const val FLAT = 1
        const val ACTION_CHANGED = "imotor.intent.action.ACTION_EQ_CHANGED"
        private const val TAG = "HUAudio"
        private const val AUDIO = "com.imotor.framework.media.IMAudioManager"
        private const val HARDWARE = "com.imotor.framework.hardware.IMHardwareManager"
        private const val PT2348 = "pt2348"
        private val STYLE_TITLES = listOf(
            R.string.eq_s_standard, R.string.eq_s_pop, R.string.eq_s_rock, R.string.eq_s_jazz,
            R.string.eq_s_classic, R.string.eq_s_surround, R.string.eq_s_heavy_bass,
        )
    }
}
