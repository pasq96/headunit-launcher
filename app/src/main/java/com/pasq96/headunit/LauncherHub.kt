package com.pasq96.headunit

import com.pasq96.headunit.ui.TITLE_BAR_DP
import com.pasq96.headunit.ui.Button
import com.pasq96.headunit.ui.NativeApp
import com.pasq96.headunit.system.activityIntent
import com.pasq96.headunit.audio.AudioLevel
import com.pasq96.headunit.system.PermissionGranter
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.graphics.Rect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.datastore.preferences.core.Preferences
import com.pasq96.headunit.MainActivity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import android.telephony.TelephonyManager
import android.os.SystemClock
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.pasq96.headunit.phone.DialerRole
import com.pasq96.headunit.system.ForegroundTracker
import com.pasq96.headunit.system.Mirroring
import com.pasq96.headunit.system.StockCoverage
import com.pasq96.headunit.system.Previews
import com.pasq96.headunit.system.VehicleSignals
import com.pasq96.headunit.tools.SysTop
import com.pasq96.headunit.data.LedSource
import android.os.PowerManager
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.update
import com.pasq96.headunit.data.AppInfo
import com.pasq96.headunit.embed.Embedder
import com.pasq96.headunit.data.AppRepo
import com.pasq96.headunit.data.AppSort
import com.pasq96.headunit.data.orderedApps
import com.pasq96.headunit.data.DimMode
import com.pasq96.headunit.data.K
import com.pasq96.headunit.data.MediaMode
import com.pasq96.headunit.data.Panels
import com.pasq96.headunit.data.PRESET_MAX
import com.pasq96.headunit.data.Prefs
import com.pasq96.headunit.data.SOURCE_MUSIC
import com.pasq96.headunit.data.SOURCE_RADIO
import com.pasq96.headunit.data.SettingsStore
import com.pasq96.headunit.data.ThemeMode
import com.pasq96.headunit.audio.AudioFx
import com.pasq96.headunit.media.MediaRepo
import com.pasq96.headunit.media.MusicPlayer
import com.pasq96.headunit.media.Track
import com.pasq96.headunit.radio.DefaultImotorRadioBridge
import com.pasq96.headunit.radio.ImotorRadioController
import com.pasq96.headunit.system.IlluminationMonitor
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class PickerKind { NAV, PLAYER }

/**
 * Process-wide state shared by the activity and the overlay service (dock + panels), so both always show the same thing.
 * Owned by [com.pasq96.headunit.HeadUnitApp], not by an activity.
 */
class LauncherHub(private val app: Application) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, e -> Log.w("HUHub", "uncaught", e) })
    private var loadJob: Job? = null
    var bootHandled = false
    private val store = SettingsStore(app)
    /** False until the stored preferences arrived: the splash waits for it so the first frame is not drawn with defaults. */
    @Volatile var prefsLoaded = false; private set
    val prefs: StateFlow<Prefs> = store.prefs.onEach { prefsLoaded = true }.stateIn(scope, SharingStarted.Eagerly, Prefs())
    /** [prefs] without the placeholder defaults emitted before the store has been read. */
    val loadedPrefs: Flow<Prefs> = prefs.filter { prefsLoaded }
    val apps = MutableStateFlow<List<AppInfo>>(emptyList())
    /** Latest still of the nav / player app, shown in its panel. */
    val previews = MutableStateFlow<Map<String, ImageBitmap>>(emptyMap())
    private val lastCap = HashMap<String, Long>()
    private val previewLoaded = HashSet<String>()
    /** The one usage-event reader: dock hiding, hosted-app keeper and preview capture all read from it. */
    val tracker = ForegroundTracker(app)
    val media = MediaRepo(app)
    val radio: ImotorRadioController = DefaultImotorRadioBridge(app)
    val audio = AudioFx(app)
    val music = MusicPlayer(app)
    val illumination = IlluminationMonitor(app)
    val vehicle = VehicleSignals(app)
    /** Reverse gear engaged: overlay windows step aside so the camera view is never covered. */
    val reversing: StateFlow<Boolean> = vehicle.state.map { it.reversing }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, false)
    /** Button LEDs lit (true), off (false) or unknown (null); the firmware ILL signal wins when the source allows broadcasts. */
    val lit: StateFlow<Boolean?> = combine(illumination.state, vehicle.state, prefs.map { it.ledSource to it.ledInvert }.distinctUntilChanged()) { r, v, cfg ->
        v.ill?.takeIf { cfg.first == LedSource.AUTO || cfg.first == LedSource.BROADCAST }?.let { it != cfg.second } ?: r.on
    }.stateIn(scope, SharingStarted.Eagerly, null)

    var drawer by mutableStateOf(false)
    var radioScreen by mutableStateOf(false)         // full radio section opened from the radio tile
    var settings by mutableStateOf(false)
    var settingsPage by mutableIntStateOf(0)           // category last opened in the settings
    var granting by mutableStateOf(false); private set
    var grantReport by mutableStateOf<PermissionGranter.Report?>(null); private set
    var menuApp by mutableStateOf<AppInfo?>(null)
    var screen by mutableStateOf<NativeApp?>(null)
    var clockScreen by mutableStateOf(false)         // flip clock + calendar, opened from the dock clock
    var hideManager by mutableStateOf(false)          // apps in front of which the dock hides
    var manager by mutableStateOf(false)              // drawer apps: visibility + custom order
    var colorPicker by mutableStateOf(false)         // custom accent colour dialog
    var picker by mutableStateOf<PickerKind?>(null)  // app chooser (navigator / player)
    var overlayInWindow by mutableStateOf(false)   // panels hosted by the overlay service (above freeform apps)
    var dockInOverlay by mutableStateOf(false)     // dock hosted by the overlay service: the in-activity dock stays blank
    var restoreTick by mutableIntStateOf(0)        // bumped on wake: HomeScreen re-places embedded windows
    var brightOverride by mutableFloatStateOf(-1f)  // panel level applied through an overlay window (system setting is ignored by this firmware)
    var phoneTick by mutableIntStateOf(0)           // bumped when the phone permissions answer comes back
    var storageTick by mutableIntStateOf(0)        // bumped when the storage permission answer comes back
    var gpsTick by mutableIntStateOf(0)            // bumped when the location permission answer comes back
    var homeVisible by mutableStateOf(false)       // launcher activity on screen
    private val kick = Channel<Unit>(Channel.CONFLATED)
    var screenOn by mutableStateOf(true)           // display awake: background pollers sleep while false

    init {
        reloadApps()
        vehicle.start()
        screenOn = app.getSystemService(PowerManager::class.java).isInteractive
        ContextCompat.registerReceiver(app, object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                screenOn = i.action == Intent.ACTION_SCREEN_ON
                if (!screenOn) releaseSessions()
                AudioLevel.screen(app, screenOn)
            }
        }, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) }, ContextCompat.RECEIVER_NOT_EXPORTED)
        scope.launch { snapshotFlow { homeVisible to screenOn }.collect { kick.trySend(Unit) } }
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                if (!screenOn) { kick.receive(); continue }   // nothing to watch with the display off
                runCatching { trackTick() }
                // 1 s only while something else is in front and the dock may need to step aside; otherwise 3 s
                val p = prefs.value
                withTimeoutOrNull(if (!homeVisible && p.dockOverlay && p.dockHideFull) 1_000L else 3_000L) { kick.receive() }
            }
        }
        // Icons are rasterised once; afterwards only a package change refreshes the list.
        val pkgFilter = IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply {
            addAction(Intent.ACTION_PACKAGE_REMOVED); addAction(Intent.ACTION_PACKAGE_REPLACED); addDataScheme("package")
        }
        ContextCompat.registerReceiver(app, object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { reloadJob?.cancel(); reloadJob = scope.launch { delay(800); reloadApps() } }
        }, pkgFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
        // a call must never ring behind our own panels (they sit above every app): close them when it starts
        ContextCompat.registerReceiver(app, object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                val st = i.getStringExtra(TelephonyManager.EXTRA_STATE)
                if (st != TelephonyManager.EXTRA_STATE_IDLE) closeOverlays()
                @Suppress("DEPRECATION") com.pasq96.headunit.phone.CallHub.shadow(c, st, i.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER))
            }
        }, IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED)
        // The LED monitor runs only while an AUTO mode needs it (or the settings panel shows its diagnostics).
        scope.launch {
            combine(
                prefs.map { Triple(it.theme == ThemeMode.AUTO || it.dimMode == DimMode.AUTO, it.ledSource, it.ledInvert) }.distinctUntilChanged(),
                snapshotFlow { settings },
            ) { (need, src, inv), open -> Triple(need || open, src, inv) }.distinctUntilChanged()
                .collect { (run, src, inv) -> if (run) illumination.start(src, inv) else illumination.stop() }
        }
        // the audio source that played last is what a cold start / ACC-on resumes
        scope.launch { music.state.map { it.playing }.distinctUntilChanged().filter { it }.collect { markSource(SOURCE_MUSIC) } }
        // media and radio tracking follow the screen, not the activity: native screens live in overlay windows above other apps
        scope.launch {
            snapshotFlow { screenOn }.distinctUntilChanged().collect { on ->
                if (on) { media.start(); radio.start() } else { media.stop(); radio.stop() }
            }
        }
        // one source at a time, the last one started wins: the radio pauses the phone and the player, and steps aside when the phone starts
        // called from the radio's background thread: the player is main-thread only
        radio.onAudible = { scope.launch { markSource(SOURCE_RADIO); media.btPause(); if (music.state.value.playing) music.toggle() } }
        // phone autoplay must not take over from the radio at every wake
        media.mayAutoplay = { prefs.value.lastSource != SOURCE_RADIO }
        scope.launch {
            media.btState.map { it.playing }.distinctUntilChanged().filter { it }.collect {
                val r = radio.state.value
                if (r.live && !r.muted) radio.toggleMute()
            }
        }
        // "hide stock apps" follows what the native side really covers right now
        scope.launch { snapshotFlow { homeVisible }.filter { it }.collect { refreshCoverage() } }
        scope.launch { radio.state.map { it.connected }.distinctUntilChanged().collect { refreshCoverage() } }
    }

    private fun markSource(source: String) { if (prefs.value.lastSource != source) set(K.lastSource, source) }

    private fun refreshCoverage() {
        scope.launch {
            val link = withContext(Dispatchers.IO) { Mirroring.available(app).isNotEmpty() }
            StockCoverage.update(DialerRole.held(app), link, radio.canTune && radio.state.value.connected)
        }
    }

    /** Opens a native screen from outside the UI (public intents): panels close first so it is what the user sees. */
    fun openNative(target: NativeApp) { closeOverlays(); screen = target }

    /** VIEW of an audio uri: opens the player and plays [uri], through its library entry when it has one, else as a one-track queue. */
    fun openAudio(uri: Uri) {
        openNative(NativeApp.MUSIC)
        scope.launch {
            if (music.library.value.isEmpty()) music.scan()
            val lib = music.library.value
            val path = uri.takeIf { it.scheme == "file" }?.path.orEmpty()
            val i = lib.indexOfFirst { it.uri == uri || (path.isNotEmpty() && it.path == path) }
            if (i >= 0) music.play(lib, i)
            else music.play(listOf(Track(uri, uri.lastPathSegment?.substringBeforeLast('.').orEmpty(), "", "", path)), 0)
        }
    }

    // Last measured panel windows (screen px), used to open an app straight into its panel.
    var navRect by mutableStateOf<Rect?>(null)
    var mediaRect by mutableStateOf<Rect?>(null)

    suspend fun loadedPrefs(): Prefs = store.prefs.first()

    private var reloadJob: Job? = null
    private var capture: Job? = null

    /** Closes the kept adb sessions (display off, low memory); they reopen on demand. Never on the main thread: they are lock-guarded. */
    fun releaseSessions() { scope.launch(Dispatchers.IO) { Previews.release(); SysTop.release() } }

    /** One pass of the shared poller: refresh the usage tracker if anyone needs it, then maybe capture a still. */
    private fun trackTick() {
        val p = prefs.value
        val pkgs = listOfNotNull(p.navPkg.takeUnless { navLive(p) }, p.mediaPkg.takeIf { p.mediaMode == MediaMode.EMBED })
        for (pkg in pkgs) if (previewLoaded.add(pkg)) Previews.load(app, pkg)?.let { b -> previews.update { it + (pkg to b.asImageBitmap()) } }
        val still = p.previews && pkgs.isNotEmpty()
        if (!(p.dockOverlay && p.dockHideFull) && !(p.embedWindows && pkgs.isNotEmpty()) && !still) return
        tracker.poll()
        if (!still) return
        val fg = tracker.top?.takeIf { it in pkgs } ?: return
        val now = SystemClock.elapsedRealtime()
        if (now - (lastCap[fg] ?: -CAPTURE_MS) < CAPTURE_MS) return   // PNG-encoding a full screen is costly: keep it rare
        if (capture?.isActive == true) return
        lastCap[fg] = now
        // on its own: an unanswered adb prompt blocks for a long time
        capture = scope.launch(Dispatchers.IO) {
            val b = runCatching { Previews.capture(app) }.getOrNull() ?: return@launch
            previews.update { it + (fg to b.asImageBitmap()) }
            Previews.save(app, fg, b)
        }
    }
    fun trimMemory() = releaseSessions()

    fun reloadApps() { loadJob?.cancel(); loadJob = scope.launch { apps.value = AppRepo.load(app) } }

    fun <V> set(key: Preferences.Key<V>, value: V) { scope.launch { store.set(key, value) } }
    fun setEnum(key: Preferences.Key<String>, value: Enum<*>) { scope.launch { store.setEnum(key, value) } }

    fun autogrant() {
        if (granting) return
        granting = true
        scope.launch {
            try { grantReport = withContext(Dispatchers.IO) { PermissionGranter.run(app) } } finally { granting = false }
        }
    }

    fun togglePin(pkg: String) { scope.launch { store.toggleIn(K.pinned, pkg) } }

    fun toggleDockHide(pkg: String) {
        // stored as plain package names: one drawer entry per launcher activity ("pkg/Activity") all map to the same app
        val id = pkg.substringBefore('/'); val cur = prefs.value.dockHideApps
        set(K.dockHideApps, (if (id in cur) cur - id else cur + id).joinToString(","))
    }

    fun toggleHidden(pkg: String) { scope.launch { store.toggleIn(K.hidden, pkg) } }

    /** Moves [pkg] inside the custom order (which first absorbs the current visible order); [delta] = null sends it to the top. */
    fun moveInOrder(pkg: String, delta: Int?) {
        val list = orderedApps(apps.value, prefs.value.copy(sort = AppSort.CUSTOM), includeHidden = true).map { it.pkg }.toMutableList()
        val i = list.indexOf(pkg).takeIf { it >= 0 } ?: return
        val j = if (delta == null) 0 else (i + delta).coerceIn(0, list.lastIndex)
        list.add(j, list.removeAt(i))
        set(K.order, list.joinToString(","))
    }

    /** Switches the drawer to custom order, seeded with the order currently on screen so nothing jumps. */
    fun enableCustomOrder() {
        val p = prefs.value
        if (p.sort == AppSort.CUSTOM) return
        val order = orderedApps(apps.value, p, includeHidden = true).map { it.pkg }
        scope.launch { store.set(K.order, order.joinToString(",")); store.setEnum(K.sort, AppSort.CUSTOM) }
    }

    // Launch counters live in memory and reach the DataStore a few seconds later, so launching an app never triggers a Prefs emission.
    private var usageMem: MutableMap<String, Int>? = null
    private var usageJob: Job? = null

    fun recordUse(pkg: String) {
        val u = usageMem ?: prefs.value.usage.toMutableMap().also { usageMem = it }
        u[pkg] = (u[pkg] ?: 0) + 1
        usageJob?.cancel()
        usageJob = scope.launch { delay(5_000); store.set(K.usage, u.entries.joinToString(",") { "${it.key}=${it.value}" }) }
    }

    fun cyclePanels() = setEnum(K.panels, when (prefs.value.panels) {
        Panels.BOTH -> Panels.NAV
        Panels.NAV -> Panels.MEDIA
        Panels.MEDIA -> Panels.BOTH
    })

    fun hasOverlay() = drawer || radioScreen || settings || menuApp != null || picker != null || colorPicker || manager || hideManager || screen != null || clockScreen

    fun closeOverlays() { drawer = false; radioScreen = false; settings = false; menuApp = null; picker = null; colorPicker = false; manager = false; hideManager = false; screen = null; clockScreen = false }

    /** Dark overlay on/off for the current preferences and LED state. */
    fun dimOn(p: Prefs = prefs.value, lit: Boolean? = this.lit.value) = p.dimMode == DimMode.ON || (p.dimMode == DimMode.AUTO && lit == true)

    fun pick(pkg: String) {
        when (picker) { PickerKind.NAV -> set(K.nav, pkg); PickerKind.PLAYER -> set(K.media, pkg); null -> {} }
        picker = null
    }

    /** The location prompt needs an activity: bring the launcher up and ask there. */
    fun requestLocation() = askViaActivity(MainActivity.EXTRA_REQUEST_LOCATION)
    fun requestStorage() = askViaActivity(MainActivity.EXTRA_REQUEST_STORAGE)
    fun requestPhone() = askViaActivity(MainActivity.EXTRA_REQUEST_PHONE)

    /** Permission prompts need an activity: close the overlays and bring the launcher up with the request. */
    private fun askViaActivity(extra: String) {
        closeOverlays()
        app.startActivity(app.activityIntent<MainActivity>().putExtra(extra, true))
    }

    class Shield(val slot: Int, val pkg: String, val rect: Rect)

    /** The navigator is meant to be used where it is: a live window in its panel, not a preview. */
    private fun navLive(p: Prefs) = p.embedWindows && p.navTouch && p.panels != Panels.MEDIA && Embedder.freeformEnabled(app)

    /** Panels whose hosted app window must be covered by a touch shield (the panel is a preview: a tap opens the app full screen). */
    fun shields(): List<Shield> {
        val p = prefs.value
        if (!p.embedWindows || !Embedder.freeformEnabled(app) || !homeVisible || hasOverlay()) return emptyList()
        return buildList {
            // a live navigator only has its system title bar covered (no dragging or closing the window; a tap there goes full screen)
            val bar = (TITLE_BAR_DP * app.resources.displayMetrics.density).toInt()
            if (p.panels != Panels.MEDIA) p.navPkg?.let { pkg -> navRect?.let { add(Shield(0, pkg, if (navLive(p)) Rect(it.left, it.top, it.right, it.top + bar) else it)) } }
            if (p.panels != Panels.NAV && p.mediaMode == MediaMode.EMBED) p.mediaPkg?.let { pkg -> mediaRect?.let { add(Shield(1, pkg, it)) } }
        }
    }

    private var coveredPlacements = 0

    /**
     * Puts [pkg] into its panel window. If the system opens it over the whole screen instead (freeform not really
     * there), the launcher would be buried again at every HOME press: after two such placements it stops trying.
     */
    fun placeInPanel(ctx: Context, pkg: String, rect: Rect) {
        if (coveredPlacements >= MAX_COVERED) return
        Embedder.launch(ctx, pkg, rect)
        scope.launch {
            delay(PLACEMENT_CHECK_MS)
            if (screenOn) coveredPlacements = if (homeVisible) 0 else coveredPlacements + 1
        }
    }

    /** Window an app should open into: its panel when it is the navigator / embedded player, else null (full screen). */
    fun boundsFor(pkg: String): Rect? {
        val p = prefs.value
        if (!p.embedWindows) return null
        return when {
            pkg == p.navPkg && p.panels != Panels.MEDIA -> navRect
            pkg == p.mediaPkg && p.mediaMode == MediaMode.EMBED && p.panels != Panels.NAV -> mediaRect
            else -> null
        }
    }

    // ---- native radio: local presets (DataStore, independent from the MCU memory) ----

    fun radioActive() = prefs.value.mediaMode == MediaMode.RADIO && prefs.value.panels != Panels.NAV

    private fun setPresets(l: List<Int>) = set(K.presets, l.joinToString(","))


    /** Stores the tuned frequency in the first free slot (no-op when already saved or the list is full). */
    fun saveCurrentPreset() {
        val cur = radio.state.value.freqKhz
        val list = prefs.value.presets.toMutableList()
        if (cur <= 0 || cur in list) return
        val i = list.take(prefs.value.presetCount).indexOf(0)
        if (i < 0) return
        list[i] = cur
        setPresets(list)
    }

    fun clearPreset(slot: Int) {
        val list = prefs.value.presets.toMutableList()
        if (slot in list.indices) { list[slot] = 0; setPresets(list) }
    }

    fun importStockPresets() {
        val s = radio.state.value.stockPresets
        if (s.isNotEmpty()) setPresets(List(PRESET_MAX) { if (it < prefs.value.presetCount) s.getOrElse(it) { 0 } else 0 })
    }

    /** Steering wheel NEXT/PREV while the radio panel is active: walk the saved presets, or seek when there are none. */
    fun steerRadio(next: Boolean) {
        val p = prefs.value
        val saved = p.presets.filter { it > 0 }
        if (p.swcSeek || saved.isEmpty() || !radio.canTune) { if (next) radio.seekUp() else radio.seekDown(); return }
        val idx = saved.indexOf(radio.state.value.freqKhz)
        val target = if (idx < 0) (if (next) saved.first() else saved.last())
        else saved[(idx + (if (next) 1 else -1) + saved.size) % saved.size]
        radio.setFrequency(target)
    }

    private companion object {
        const val CAPTURE_MS = 60_000L
    }
}

private const val MAX_COVERED = 2
private const val PLACEMENT_CHECK_MS = 2_500L
