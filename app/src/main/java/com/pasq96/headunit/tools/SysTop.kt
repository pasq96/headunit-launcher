package com.pasq96.headunit.tools

import android.content.Context
import android.os.SystemClock
import com.pasq96.headunit.system.InternalAdb
import java.util.concurrent.TimeUnit

class TopRow(val name: String, val cpu: Float, val ramMb: Int)
class TopSnap(val load: Float?, val tasks: Int?, val rows: List<TopRow>)

/** Process list and CPU load: apps cannot read /proc on Android 11, so `top` runs over the internal adb channel (one session kept). */
object SysTop {
    @Volatile private var session: InternalAdb.Session? = null
    /** Why the last snapshot failed (null while it works). */
    @Volatile var failure: InternalAdb.Fail? = null; private set
    private var prevStat: LongArray? = null
    private var lastSnap: TopSnap? = null
    private var lastAt = 0L
    private var cpuinfoRetryAt = 0L

    /** Closes the kept adb session (screen off, low memory); the next snapshot reopens it. */
    @Synchronized
    fun release() { session?.let { runCatching { it.close() } }; session = null }

    /** Callers may poll faster than the process list is worth refreshing: answers within [MIN_GAP_MS] reuse the last snapshot. */
    @Synchronized
    fun snapshot(ctx: Context): TopSnap? {
        val now = SystemClock.elapsedRealtime()
        lastSnap?.let { if (now - lastAt < MIN_GAP_MS) return it }
        return fresh(ctx).also { lastSnap = it; lastAt = SystemClock.elapsedRealtime() }
    }

    private fun fresh(ctx: Context): TopSnap? {
        cpuinfo()?.let { failure = null; return it }
        repeat(2) {
            val s = session ?: try { InternalAdb.open(ctx).also { session = it; failure = null } } catch (e: InternalAdb.AdbException) { failure = e.fail; return statOnly() }
            val out = runCatching { String(s.exec("top -b -n 1 -m 14")) }.getOrNull()
            if (!out.isNullOrBlank()) return parse(out)
            runCatching { s.close() }; session = null
        }
        return statOnly()
    }

    private const val MIN_GAP_MS = 4_000L
    private const val CPUINFO_TIMEOUT_S = 2L
    private const val CPUINFO_RETRY_MS = 300_000L
    private val CI_ROW = Regex("^\\s*([\\d.]+)% (\\d+)/([^:]+): ")
    private val CI_TOTAL = Regex("([\\d.]+)% TOTAL")

    /** `dumpsys cpuinfo` runs from the app itself once DUMP + PACKAGE_USAGE_STATS were granted (pm grant): per-process CPU, no adb session. */
    private fun cpuinfo(): TopSnap? {
        if (SystemClock.elapsedRealtime() < cpuinfoRetryAt) return null   // remembered failure (no DUMP / no usage access): do not spawn dumpsys every tick
        var proc: Process? = null
        val snap = runCatching {
            val p = ProcessBuilder("dumpsys", "cpuinfo").redirectErrorStream(true).start().also { proc = it }
            // watchdog: a stuck dumpsys would otherwise hold the lock forever
            val dog = Thread { runCatching { if (!p.waitFor(CPUINFO_TIMEOUT_S, TimeUnit.SECONDS)) p.destroyForcibly() } }.apply { isDaemon = true; start() }
            val out = try { p.inputStream.bufferedReader().readText() } finally { dog.interrupt() }
            val total = CI_TOTAL.find(out)?.groupValues?.get(1)?.toFloatOrNull() ?: return@runCatching null
            val rows = out.lineSequence().mapNotNull { l -> CI_ROW.find(l)?.let { TopRow(it.groupValues[3].trim(), it.groupValues[1].toFloat(), 0) } }.take(14).toList()
            TopSnap(total.coerceIn(0f, 100f), null, rows)
        }.getOrNull()
        proc?.destroyForcibly()
        if (snap == null) cpuinfoRetryAt = SystemClock.elapsedRealtime() + CPUINFO_RETRY_MS
        return snap
    }

    /** Without the adb channel only the aggregate load can work, and only if /proc/stat is readable for apps. */
    private fun statOnly(): TopSnap? {
        val f = runCatching { java.io.File("/proc/stat").readLines().first().split(Regex("\\s+")).drop(1).map { it.toLong() } }.getOrNull() ?: return null
        val idle = f[3] + f.getOrElse(4) { 0 }; val total = f.sum()
        val prev = prevStat; prevStat = longArrayOf(idle, total)
        if (prev == null || total <= prev[1]) return null
        return TopSnap((100f * (1f - (idle - prev[0]).toFloat() / (total - prev[1]))).coerceIn(0f, 100f), null, emptyList())
    }

    private val CPU_TOTAL = Regex("(\\d+)%cpu")
    private val CPU_IDLE = Regex("(\\d+)%idle")
    private val TASKS = Regex("Tasks:\\s*(\\d+)")
    private val SIZE = Regex("^([\\d.]+)([KMGkmg]?)$")

    internal fun parse(out: String): TopSnap {
        val total = CPU_TOTAL.find(out)?.groupValues?.get(1)?.toFloatOrNull()
        val idle = CPU_IDLE.find(out)?.groupValues?.get(1)?.toFloatOrNull()
        val load = if (total != null && idle != null && total > 0f) (100f * (1f - idle / total)).coerceIn(0f, 100f) else null
        val rows = out.lineSequence().mapNotNull { line ->
            // PID USER PR NI VIRT RES SHR S %CPU %MEM TIME+ ARGS
            val t = line.trim().split(Regex("\\s+"))
            if (t.size < 12 || t[0].toIntOrNull() == null) return@mapNotNull null
            val cpu = t[8].toFloatOrNull() ?: return@mapNotNull null
            val name = t.drop(11).joinToString(" ").substringBefore(' ')
            if (name == "top") null else TopRow(name, cpu, mb(t[5]))
        }.toList()
        return TopSnap(load, TASKS.find(out)?.groupValues?.get(1)?.toIntOrNull(), rows)
    }

    private fun mb(s: String): Int {
        val m = SIZE.find(s) ?: return 0
        val v = m.groupValues[1].toFloatOrNull() ?: return 0
        return when (m.groupValues[2].lowercase()) { "g" -> v * 1024; "m" -> v; else -> v / 1024 }.toInt()
    }
}
