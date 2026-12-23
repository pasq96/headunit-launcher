package com.pasq96.headunit.radio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.provider.Settings
import com.pasq96.headunit.HeadUnitApp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import androidx.core.content.ContextCompat
import android.os.SystemClock
import com.pasq96.headunit.embed.Embedder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Bridge to the stock iMotor radio (com.imotor.fmam). The app publishes no state broadcasts: the tuned frequency is read
 * from the system log line `VehicleHelperService: setRadioInfo:<n>` (needs READ_LOGS, granted over adb) and commands are
 * the platform RadioManager (reflection, see FrameworkRadio) with the RadioService actions as fallback.
 *
 * Still delegated to the stock app (com.imotor.fmam, RadioService) and NOT replicated here:
 *  - audio: RadioPlayer (silent AudioTrack keeping the stream open), IMAudioManager.updateAudioChannel(RADIO); plain audio focus
 *    is requested here only when fmam is disabled (see [grabFocus]);
 *  - MediaSession "fmam_mediaButton" + MEDIA_BUTTON receiver (steering wheel, long press = scan, vendor keys 318/319/330/331);
 *  - TaService window and focus "com.imotor.fmam.rds" (here the TA flag drives an own overlay, see [TaOverlay]; off by default while fmam is on);
 *  - broadcasts MEDIA_INFO / MEDIA_PLAY_STATE / MEDIA_APP_EXIT consumed by the DSP and the cluster;
 *  - voice commands (com.imotor.radio.data), writing to the MCU station memory;
 *  - MEDIA_INFO and VehicleManager.setRadioInfo for the cluster: extras/argument types unverified, not emitted.
 * With fmam disabled only the reflection path on RadioManager stays alive, without focus or session.
 */
class DefaultImotorRadioBridge(context: Context) : ImotorRadioController {
    private val ctx = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs by lazy { ctx.getSharedPreferences("radio", Context.MODE_PRIVATE) }
    private val fm3 = File("/system/app/FMAM/FM123").exists()
    private val _state = MutableStateFlow(RadioState(bands = initialBands(), taOverlay = prefs.getBoolean("ta_overlay", !stockActive())))
    override val state: StateFlow<RadioState> = _state.asStateFlow()
    private val _favs = MutableStateFlow(loadFavs())
    override val favorites: StateFlow<List<RadioFavorite>> = _favs.asStateFlow()
    private val fw = FrameworkRadio(ctx)
    override val canTune = true
    private var logJob: Job? = null
    private var pollJob: Job? = null
    private var watchdog: Job? = null
    private var taJob: Job? = null
    private val audioMgr by lazy { ctx.getSystemService(AudioManager::class.java) }
    private var focus: AudioFocusRequest? = null
    @Volatile private var started = false     // this process switched the tuner on ('live' only means the firmware answers)
    private val procLock = Any()
    private var proc: Process? = null          // guarded by procLock
    private var running = false                // guarded by procLock: false = stop() won the race, never keep a new logcat
    @Volatile private var lastSeen = 0L
    @Volatile private var taSince = 0L
    private var savedKhz = 0
    private var mediaLogged = false

    /** The stock RadioService broadcasts this on every station/RDS change (RadioUtil.sendMediaInfo): no READ_LOGS needed. */
    private val mediaRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { runCatching { media(i) } }
    }

    /** TaService trigger (imotor.intent.action.TA_CHANGED, extra "ta") and the emergency TA_START broadcast. */
    private val taRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val on = i.action == ACTION_TA_START || i.getBooleanExtra("ta", false) || i.getIntExtra("ta", 0) != 0
            if (on) taSince = SystemClock.elapsedRealtime()
            _state.update { it.copy(taActive = on) }
        }
    }

    private fun media(i: Intent) {
        val e = i.extras ?: return
        if (!mediaLogged) { mediaLogged = true; Log.i(TAG, "MEDIA_UPDATE keys " + e.keySet().joinToString()) }
        val raw = listOf("Media_Title", "Media_Artist", "Media_Album").firstNotNullOfOrNull { k ->
            val v = e.getString(k)?.trim().orEmpty()
            val d = RE_NUM.find(v)?.value?.toDoubleOrNull() ?: return@firstNotNullOfOrNull null
            when {
                v.contains('.') && d in 64.0..110.0 -> Math.round(d * 100).toInt()   // "97.45" MHz -> 9745
                d in 6_500.0..10_800.0 || d in 530.0..1_710.0 -> d.toInt()           // raw FM (10 kHz) / AM (kHz)
                else -> null
            }
        }
        e.getString("Media_Album")?.trim()?.toIntOrNull()?.let { bandOf(it) }
        raw?.let { apply(it) }
        e.getString("Media_PsName")?.trim()?.takeIf { it.isNotEmpty() }?.let { n -> touch { copy(ps = n) } }
    }

    override fun start() {
        if (pollJob?.isActive == true) return
        synchronized(procLock) { running = true }
        runCatching { ContextCompat.registerReceiver(ctx, mediaRx, IntentFilter("com.imotor.intent.MEDIA_UPDATE"), ContextCompat.RECEIVER_EXPORTED) }
        // TA listening outlives stop(): the announcement window has to work while another app is on top
        if (taJob == null) {
            runCatching {
                val f = IntentFilter(ACTION_TA_CHANGED).apply { addAction(ACTION_TA_START) }
                ContextCompat.registerReceiver(ctx, taRx, f, ContextCompat.RECEIVER_EXPORTED)
            }
            taJob = scope.launch {
                _state.map { it.taActive && it.taOverlay }.distinctUntilChanged().collectLatest { on ->
                    withContext(Dispatchers.Main) { updateTaOverlay(on) }
                    // an announcement whose end broadcast was missed must not stay on screen
                    if (on) { delay(TA_MAX_MS); _state.update { it.copy(taActive = false) } }
                }
            }
        }
        pollJob = scope.launch {
            while (isActive) {
                if (!fw.ready) runCatching { fw.connect() }
                runCatching { poll() }
                checkScanEnd()
                delay(if (_state.value.scanning) SCAN_POLL_MS else if (_state.value.live) POLL_MS else IDLE_POLL_MS)
            }
        }
        logJob = scope.launch {
            var wait = 5_000L
            while (isActive) {
                val t0 = SystemClock.elapsedRealtime()
                runCatching { readLog() }
                // logcat exits at once without READ_LOGS: back off instead of respawning every few seconds
                wait = if (SystemClock.elapsedRealtime() - t0 < 3_000) (wait * 2).coerceAtMost(60_000) else 5_000
                delay(wait)
            }
        }
        watchdog = scope.launch {
            while (isActive) {
                delay(2_000)
                val now = SystemClock.elapsedRealtime()
                if (_state.value.live && now - lastSeen > LIVE_MS) _state.update { it.copy(live = false) }
                // an announcement whose end broadcast was missed must not stay on screen
                if (_state.value.taActive && now - taSince > TA_MAX_MS) _state.update { it.copy(taActive = false) }
            }
        }
    }

    override fun stop() {
        runCatching { ctx.unregisterReceiver(mediaRx) }
        pollJob?.cancel(); pollJob = null
        logJob?.cancel(); logJob = null
        watchdog?.cancel(); watchdog = null
        synchronized(procLock) { running = false; proc?.destroy(); proc = null }
    }

    /** Blocks on the filtered logcat stream until the process ends (stop() destroys it). */
    private fun readLog() {
        val p = ProcessBuilder("logcat", "-T", "1", "-s", "$LOG_TAG:D", "RadioControlProxy:D", "RadioControl:I").redirectErrorStream(true).start()
        // stop() may have run between start() and here: it would never see this process, so check under the same lock
        val keep = synchronized(procLock) { if (running) { proc = p; true } else false }
        if (!keep) { p.destroy(); return }
        try {
            p.inputStream.bufferedReader().useLines { lines -> for (line in lines) parse(line) }
        } finally { p.destroy(); synchronized(procLock) { if (proc === p) proc = null } }
    }

    private fun parse(line: String) {
        if (line.contains("onStationChanged")) RE_STATION.find(line)?.let { m -> bandOf(m.groupValues[2].toInt()); apply(m.groupValues[1].toInt()); return }
        if (line.contains("WorkInfo")) RE_WORK.find(line)?.let { m ->
            val on = m.groupValues[1] == "1"
            if (on || SystemClock.elapsedRealtime() - scanSince > 2_000) touch { copy(scanning = on) }
            return
        }
        if (line.contains("FM list")) RE_LIST.find(line)?.let { m -> presets(m.groupValues[1]); return }
        if (line.contains("onRadioStatusChanged")) {
            RE_STATUS.find(line)?.let { m ->
                val g = m.groupValues
                touch { copy(ta = g[1] == "true", af = g[2] == "true", stereoOn = g[3] == "true", loc = g[4] == "true") }
            }
            RE_ST.find(line)?.let { m -> touch { copy(stereo = m.groupValues[1] == "true") } }
            RE_RT.find(line)?.let { m -> touch { copy(ps = m.groupValues[1].trim().ifEmpty { null }, rt = m.groupValues[2].trim().ifEmpty { null }) } }
            return
        }
        if (line.contains("PS name:")) { RE_PS.find(line)?.let { m -> touch { copy(ps = m.groupValues[1].trim().ifEmpty { null }) } }; return }
        if (line.contains("setRadioInfo")) RE_FREQ.find(line)?.groupValues?.get(1)?.toIntOrNull()?.let { apply(it) }
    }

    /** Direct state read from the manager: works without READ_LOGS and keeps the panel live while the stock app is closed. */
    private fun poll() {
        val st0 = fw.get("getCurrentStation")
        // station object first, then the manager's own getters (the station is empty until the first tune after boot)
        val f = st0?.let { (call0(it, "getFreq") as? Int)?.takeIf { v -> v > 0 } }
            ?: fw.manager()?.let { m -> listOf("getCurrentFreq", "getCurrentFrequency", "getFreq").firstNotNullOfOrNull { n -> (call0(m, n) as? Int)?.takeIf { v -> v > 0 } } }
            ?: return
        st0?.let { s -> (call0(s, "getBand") as? Int)?.let { bandOf(it) } }
        apply(f)
        readList()
        val st = fw.get("getRadioStatus") ?: return
        fun flag(n: String) = call0(st, n) as? Boolean
        val ps = (call0(st, "getPsName") as? String)?.trim()
        val tpNow = flag("getStatusTP")
        val ptyNow = call0(st, "getPty") as? Int
        val rdsNow = (call0(st, "getRdsSwitch") ?: fw.get("getRdsSwitch")) as? Boolean
        touch {
            copy(ta = flag("getStatusTA") ?: ta, af = flag("getStatusAF") ?: af, stereoOn = flag("getStatusST") ?: stereoOn,
                loc = flag("getStatusFMLOC") ?: loc, stereo = flag("getStereo") ?: stereo, ps = if (ps.isNullOrEmpty()) this.ps else ps,
                tp = tpNow ?: tp, pty = ptyNow ?: pty, rds = rdsNow ?: rds)
        }
    }

    private var listAt = 0L
    private var listLogged = false

    /** The radio's own station memory via getFreqList (no-arg or band-code arg; array, list or anything printing the numbers). */
    private fun readList() {
        val now = SystemClock.elapsedRealtime()
        if (now - listAt < (if (_state.value.scanning) 1_000L else LIST_MS)) return
        listAt = now
        val m = fw.manager() ?: return
        val g = m.javaClass.methods.firstOrNull { it.name == "getFreqList" && (it.parameterCount == 0 || (it.parameterCount == 1 && it.parameterTypes[0] == Int::class.javaPrimitiveType)) } ?: return
        val raw = runCatching { if (g.parameterCount == 0) g.invoke(m) else g.invoke(m, _state.value.band.code) }.getOrNull() ?: return
        val text = when (raw) { is IntArray -> raw.joinToString(","); is Array<*> -> raw.joinToString(","); is Collection<*> -> raw.joinToString(","); else -> raw.toString() }
        if (!listLogged) { listLogged = true; Log.i(TAG, "getFreqList -> $text") }
        presets(Regex("\\d+").findAll(text).joinToString(",") { it.value })
    }

    private val getters = java.util.concurrent.ConcurrentHashMap<String, java.lang.reflect.Method?>()
    private fun call0(o: Any, name: String): Any? =
        runCatching { getters.getOrPut("${o.javaClass.name}#$name") { o.javaClass.getMethod(name) }?.invoke(o) }.getOrNull()

    private fun initialBands(): List<Band> = buildList {
        add(Band.FM1); add(Band.FM2)
        if (fm3) add(Band.FM3)
        add(Band.AM)
        if (prefs.getBoolean("am2", false)) add(Band.AM2)
    }

    /** Maps a firmware band code; FM3 (code 0, also the "unset" value) only counts on units with the 3-band FM layout, AM2 once seen. */
    private fun bandOf(i: Int) {
        val b = Band.entries.firstOrNull { it.code == i } ?: return
        if (b == Band.FM3 && !fm3) return
        if (b == Band.AM2 && !prefs.getBoolean("am2", false)) prefs.edit().putBoolean("am2", true).apply()
        touch { copy(band = b, bands = if (b in bands) bands else (bands + b).sortedBy { it.ordinal }) }
    }

    /** The radio's own station memory, FM only (tens of kHz); the factory default list is ignored while it is all band edges. */
    private fun presets(csv: String) {
        val l = csv.split(',').mapNotNull { it.trim().toIntOrNull() }.filter { it in 8_750..10_800 }.map { it * 10 }.distinct().take(60)
        if (l.isNotEmpty()) touch { copy(stockPresets = l) }
    }

    private fun touch(f: RadioState.() -> RadioState) { lastSeen = SystemClock.elapsedRealtime(); _state.update { it.f().copy(connected = true, live = true) } }

    /** FM comes as tens of kHz (9540 = 95.40 MHz), AM as kHz. */
    private fun apply(raw: Int) {
        val fm = raw in 6_500..10_800
        if (_state.value.scanning && (if (fm) raw * 10 else raw) != _state.value.freqKhz) scanLastChange = SystemClock.elapsedRealtime()
        val khz = if (fm) raw * 10 else raw
        // persisted outside the state update: its lambda can be re-run by the CAS loop
        if (khz > 0 && khz != savedKhz) { savedKhz = khz; prefs.edit().putInt("last_khz", khz).apply() }
        touch {
            // a new station invalidates the old RDS name until the next report
            copy(freqKhz = khz, ps = if (khz != freqKhz) null else ps, rt = if (khz != freqKhz) null else rt,
                band = if (!fm) (if (band.am) band else Band.AM) else if (band.am) Band.FM1 else band)
        }
    }

    // ---- commands: the firmware RadioManager, the same calls the stock app makes ----

    private fun run(block: () -> Unit) { scope.launch { runCatching { if (!fw.ready) fw.connect(); block() } } }

    /**
     * Same entry point the stock UI/steering-wheel path uses: RadioService (exported, runs inside fmam next to its own
     * RadioControl) maps CMD_NAME to RadioControl calls. Codes read from RadioService.cmdByMediaButton:
     * 1 next preset, 2 prev preset, 5/6 seek next/prev, 7 auto scan, 9/16 fine tune up/down.
     */
    private fun svc(cmd: Int, reflect: () -> Unit = {}) = scope.launch {
        val ok = runCatching {
            ctx.startForegroundService(Intent(ACTION_MEDIA_BUTTON).setClassName(PKG, SERVICE).putExtra("CMD_NAME", cmd))
        }.onFailure { Log.w(TAG, "svc($cmd): $it") }.isSuccess
        if (!ok) runCatching { if (!fw.ready) fw.connect(); reflect() }
    }

    override fun step(up: Boolean, stepKhz: Int) { svc(if (up) 9 else 16) { fw.call(if (up) "fineTuneNext" else "fineTunePrev") } }
    override fun seekUp() { svc(5) { fw.call("seekToNext") } }
    override fun seekDown() { svc(6) { fw.call("seekToPrev") } }
    override fun nextStation() { svc(1) { walk(true) } }
    override fun previousStation() { svc(2) { walk(false) } }

    /** Next/previous entry of the radio's station memory; plain seek when it is empty. */
    private fun walk(next: Boolean) {
        val l = _state.value.stockPresets.sorted()
        val cur = _state.value.freqKhz
        val t = if (l.isEmpty()) null else if (next) l.firstOrNull { it > cur } ?: l.first() else l.lastOrNull { it < cur } ?: l.last()
        if (t != null) setFrequency(t) else if (next) seekUp() else seekDown()
    }

    /** FM goes out in tens of kHz (9745 = 97.45 MHz), AM in kHz; index -1 = not a memory slot. */
    override fun setFrequency(khz: Int) = run {
        val cur = _state.value.band
        // the band follows the frequency: a typed AM value on FM (or the reverse) switches family
        val b = if (khz < 2_000) (if (cur.am) cur else Band.AM) else if (cur.am) Band.FM1 else cur
        val raw = if (b.am) khz else khz / 10
        apply(raw)   // show it at once, the next poll confirms or corrects
        if (_state.value.muted) { touch { copy(muted = false) }; grabFocus(); selectRadioChannel() }
        started = true
        onAudible?.invoke()
        fw.call("play", b.code, raw, -1)
    }

    override fun setBand(band: Band) = run { fw.call("switchWaveband", band.code) }
    override fun toggleBand() { scope.launch {
        val ok = runCatching { ctx.startForegroundService(Intent(ACTION_SWITCH_BAND).setClassName(PKG, SERVICE)) }.isSuccess
        if (!ok) runCatching {
            if (!fw.ready) fw.connect()
            val st = _state.value
            fw.call("switchWaveband", st.bands[(st.bands.indexOf(st.band) + 1) % st.bands.size].code)
        }
    } }
    /** Radio off = the firmware's setRadioMode(0) (its audio player stops, same as releaseMode); on = mode 1 and the last station again. */
    override fun toggleMute() = run {
        val st = _state.value
        if (!st.muted) {
            touch { copy(muted = true) }
            started = false
            dropFocus()
            if (!fw.call("setRadioMode", 0)) fw.call("releaseMode")
        } else {
            touch { copy(muted = false) }
            grabFocus()
            selectRadioChannel()
            started = true
            onAudible?.invoke()
            fw.call("setRadioMode", 1)
            if (st.freqKhz > 0) fw.call("play", st.band.code, if (st.band.am) st.freqKhz else st.freqKhz / 10, -1)
        }
    }
    /**
     * What the stock RadioControl.requestAudioFocus does first: routes the head unit's audio input to the radio
     * (IMAudioManager.updateAudioChannel(pkg, Channel.RADIO)). Without it the tuner runs but stays silent until the stock app opens.
     */
    private fun selectRadioChannel() {
        runCatching {
            val mc = Class.forName("com.imotor.framework.media.IMAudioManager")
            val radio = Class.forName("com.imotor.framework.media.IMAudioManager\$Channel").enumConstants?.firstOrNull { (it as Enum<*>).name == "RADIO" } ?: return
            val m = mc.getMethod("getInstance", Context::class.java).invoke(null, ctx)
            mc.methods.first { it.name == "updateAudioChannel" && it.parameterCount == 2 }.invoke(m, ctx.packageName, radio)
        }.onFailure { Log.w(TAG, "updateAudioChannel: ${it.cause ?: it}") }
    }

    override fun resume() = run {
        val st = _state.value
        selectRadioChannel()
        // already playing: retuning on every screen open only glitches the audio
        if (started && st.live && !st.muted && st.freqKhz > 0) { grabFocus(); return@run }
        touch { copy(muted = false) }
        grabFocus()
        started = true
        onAudible?.invoke()
        fw.call("setRadioMode", 1)
        // frequency unknown after boot: retune a known one so the display and seek/step start from a real station
        val khz = st.freqKhz.takeIf { it > 0 } ?: prefs.getInt("last_khz", 0).takeIf { it > 0 } ?: st.stockPresets.firstOrNull() ?: 87_500
        val band = if (khz < 2_000) (if (st.band.am) st.band else Band.AM) else if (st.band.am) Band.FM1 else st.band
        val raw = if (band.am) khz else khz / 10
        apply(raw)
        fw.call("play", band.code, raw, -1)
    }
    override fun toggleAf() = run { fw.call("switchAf") }
    override fun toggleTa() = run { fw.call("switchTa") }
    override fun toggleStereo() = run { fw.call("switchStereo") }
    override fun toggleLoc() = run { fw.call("toggleLOC") }
    /** RDS on/off: method names not confirmed on the unit, both spellings are tried. */
    override fun toggleRds() = run {
        val on = !_state.value.rds
        touch { copy(rds = on) }
        if (!fw.call("switchRds")) fw.call("setRdsSwitch", on)
    }
    /** PTY filter for seek/scan, same call the stock RdsDialog makes on a list pick. */
    override fun setPty(code: Int) = run { fw.call("switchPty", code) }
    /** Draws the announcement over the running app; never while reversing (camera first) or without the overlay permission. */
    private fun updateTaOverlay(on: Boolean) {
        val reversing = runCatching { (ctx as HeadUnitApp).hub.reversing.value }.getOrDefault(false)
        if (on && !reversing && Settings.canDrawOverlays(ctx)) TaOverlay.show(ctx) { cancelTa() } else TaOverlay.hide(ctx)
    }

    override fun setTaOverlay(on: Boolean) {
        prefs.edit().putBoolean("ta_overlay", on).apply()
        _state.update { it.copy(taOverlay = on) }
    }

    /** The stock radio app is installed and enabled, i.e. it still owns focus, session and its own TA window. */
    private fun stockActive(): Boolean = runCatching {
        val s = ctx.packageManager.getApplicationEnabledSetting(PKG)
        s == PackageManager.COMPONENT_ENABLED_STATE_ENABLED || s == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
    }.getOrDefault(false)

    override var onAudible: (() -> Unit)? = null

    /**
     * Media focus while the radio is on. The stock app only takes its own focus when its UI binds the service (RadioControl.startRadio),
     * which never happens when the radio is driven from here, so it is requested here whatever the stock state.
     */
    private fun grabFocus() {
        if (focus != null) return
        val r = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener { change ->
                // another player took the focus for good: the radio stops, as the stock one does
                if (change == AudioManager.AUDIOFOCUS_LOSS && !_state.value.muted) { focus = null; toggleMute() }
            }
            .build()
        if (audioMgr?.requestAudioFocus(r) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) focus = r
    }

    private fun dropFocus() {
        focus?.let { audioMgr?.abandonAudioFocusRequest(it) }
        focus = null
    }

    override fun cancelTa() = run {
        _state.update { it.copy(taActive = false) }
        if (!fw.call("cancelTa")) fw.call("switchTa")
    }

    // ---- favorites: kept here, independent from the MCU memory ----

    override fun toggleFavorite(khz: Int) {
        if (khz <= 0) return
        val l = _favs.value
        saveFavs(if (l.any { it.khz == khz }) l.filter { it.khz != khz } else l + RadioFavorite(khz, ""))
    }

    override fun renameFavorite(khz: Int, name: String) =
        saveFavs(_favs.value.map { if (it.khz == khz) it.copy(name = name.trim()) else it })

    private fun loadFavs(): List<RadioFavorite> = runCatching {
        val a = JSONArray(prefs.getString("favs", "[]"))
        List(a.length()) { i -> a.getJSONObject(i).let { RadioFavorite(it.getInt("f"), it.optString("n", "")) } }
    }.getOrDefault(emptyList())

    private fun saveFavs(l: List<RadioFavorite>) {
        _favs.value = l
        val a = JSONArray()
        l.forEach { a.put(JSONObject().put("f", it.khz).put("n", it.name)) }
        prefs.edit().putString("favs", a.toString()).apply()
    }
    override fun autoScan() {
        scanSince = SystemClock.elapsedRealtime(); scanLastChange = scanSince
        touch { copy(scanning = true) }   // shown at once; the log or the idle check below ends it
        svc(7) { fw.call("scanAS") }
    }
    /** PS: the firmware plays each station briefly (RadioControl.autoScanPS); the spelling is not confirmed on the unit, both are tried. */
    override fun previewScan() {
        scanSince = SystemClock.elapsedRealtime(); scanLastChange = scanSince
        touch { copy(scanning = true) }
        run { if (!fw.call("autoScanPS")) fw.call("autoScanPs") }
    }
    override fun stopSeek() { touch { copy(scanning = false) }; run { fw.call("stopWork") } }

    private var scanSince = 0L
    private var scanLastChange = 0L

    /** Scan over when the frequency has stopped moving for a few seconds (the log may be unreadable), or after a minute and a half. */
    private fun checkScanEnd() {
        if (!_state.value.scanning) return
        val now = SystemClock.elapsedRealtime()
        if ((now - scanLastChange > SCAN_IDLE_MS && now - scanSince > SCAN_IDLE_MS) || now - scanSince > 90_000L) touch { copy(scanning = false) }
    }

    override fun openStockApp(): Boolean = Embedder.launch(ctx, PKG)

    private companion object {
        const val PKG = "com.imotor.fmam"
        const val SERVICE = "com.imotor.radiosupport.radio.RadioService"
        const val ACTION_MEDIA_BUTTON = "com.imotor.fmam.ACTION_MEDIA_BUTTON"
        const val ACTION_SWITCH_BAND = "com.imotor.radio.ACTION_SWITCH_BAND"
        const val TAG = "HURadio"
        const val ACTION_TA_CHANGED = "imotor.intent.action.TA_CHANGED"
        const val ACTION_TA_START = "android.intent.action.TA_START"
        const val TA_MAX_MS = 120_000L
        const val LOG_TAG = "VehicleHelperService"
        const val LIVE_MS = 4_000L
        const val POLL_MS = 700L
        const val SCAN_POLL_MS = 200L
        const val SCAN_IDLE_MS = 4_000L
        const val IDLE_POLL_MS = 3_000L
        const val LIST_MS = 4_000L
        val RE_NUM = Regex("\\d+(\\.\\d+)?")
        val RE_STATION = Regex("RadioControl: +---> onStationChanged: StationInfo \\{freq=(\\d+), band=(\\d)")
        val RE_WORK = Regex("WorkInfo \\{workMode=\\d+, seekType=\\d+, seekStatus=(\\d)")
        val RE_LIST = Regex("FM list: \\[([^\\]]*)\\]")
        val RE_STATUS = Regex("mStatusTA:(\\w+),mStatusAF:(\\w+),[^}]*?mStatusST:(\\w+),mStatusFMLOC:(\\w+)")
        val RE_FREQ = Regex("setRadioInfo:(\\d+)")
        val RE_PS = Regex("PS name:(.*?)\\s+tp:")
        val RE_ST = Regex("mStereo:(true|false)")
        val RE_RT = Regex("mPsName:(.*?),mRt:(.*?),\\}")
    }
}
