package com.pasq96.headunit.radio

import com.pasq96.headunit.system.Reflect
import android.content.Context
import android.util.Log

/**
 * Reflection wrapper around com.imotor.framework.radio.RadioManager, the firmware class the stock radio drives
 * (static getInstance(Context); seekToNext/Prev, fineTuneNext/Prev, scanAS, stopWork, switchAf/Ta/Stereo, toggleLOC,
 * switchWaveband(int), play(band, freq, index), getCurrentStation, getRadioStatus). Lookups are cached by [Reflect].
 */
internal class FrameworkRadio(private val ctx: Context) {
    @Volatile private var mgr: Any? = null
    private var failures = 0

    val ready get() = mgr != null
    fun manager(): Any? = mgr

    @Synchronized
    fun connect() {
        if (mgr != null) return
        mgr = CLASSES.firstNotNullOfOrNull { n ->
            Reflect.instance(n, ctx).onFailure { Log.w(TAG, "$n.getInstance: ${it.cause ?: it}") }.getOrNull()
        }
        mgr?.let { m ->
            Log.i(TAG, "manager ${m.javaClass.name}: " + m.javaClass.methods.map { it.name }.distinct().sorted().joinToString(","))
            Log.i(TAG, "sigs: " + m.javaClass.methods.filter { it.name in SIGS }
                .joinToString { f -> "${f.name}(${f.parameterTypes.joinToString { it.simpleName }}):${f.returnType.simpleName}" })
        }
    }

    /** Invokes [name] on the manager; true when it ran without throwing. Failures are logged (first ones only). */
    fun call(name: String, vararg args: Any?): Boolean {
        val m = mgr ?: return false
        return runCatching { invoke(m, name, args) }.onFailure { if (failures++ < MAX_LOGGED) Log.w(TAG, "$name(${args.joinToString()}): ${it.cause ?: it}") }.isSuccess
    }

    /** Reads a no-arg getter chain, e.g. get("getCurrentStation", "getFreq"); null on any failure. */
    fun get(vararg chain: String): Any? {
        var o: Any? = mgr ?: return null
        for (n in chain) o = runCatching { invoke(o!!, n, NONE) }.getOrNull() ?: return null
        return o
    }

    private fun invoke(target: Any, name: String, args: Array<out Any?>): Any? {
        val m = Reflect.method(target.javaClass, name, args.size) ?: throw NoSuchMethodException(name)
        val conv = Array(args.size) { i ->
            val t = m.parameterTypes[i]
            if (t == Int::class.javaPrimitiveType || t == Int::class.javaObjectType) (args[i] as Number).toInt() else args[i]
        }
        return m.invoke(target, *conv)
    }

    private companion object {
        const val TAG = "HURadio"
        const val MAX_LOGGED = 20
        val SIGS = setOf("getFreqList", "saveFreqToBand", "getPlayingFreq", "playNextChannel", "playPrevChannel", "play", "switchBand", "switchWaveband", "getBandTypeInfo")
        val NONE = emptyArray<Any?>()
        val CLASSES = listOf("com.imotor.framework.radio.RadioManager", "com.imotor.framework.radio.LocalRadioManager")
    }
}
