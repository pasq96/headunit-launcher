package com.pasq96.headunit.media

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One entry of a session's play queue ([id] is what skipToQueueItem takes). */
data class QueueEntry(val id: Long, val title: String, val sub: String)

/** Data class so identical snapshots are dropped by the StateFlow; [art] compares by identity (one cached bitmap per cover). */
data class NowPlaying(
    val hasAccess: Boolean = false,
    val pkg: String? = null,
    val title: String? = null,
    val artist: String? = null,
    val art: ImageBitmap? = null,
    val playing: Boolean = false,
    val album: String? = null,
    val pos: Long = 0,          // ms at [stamp]
    val dur: Long = 0,
    val speed: Float = 1f,
    val stamp: Long = 0,        // elapsedRealtime of the position sample
    val queue: List<QueueEntry> = emptyList(),   // only followed for the Bluetooth session
    val queueId: Long = -1,                      // active queue item, -1 = none
    val canSeek: Boolean = false,                // the session advertises ACTION_SEEK_TO (AVRCP sinks usually do not)
) {
    /** Position extrapolated to now while playing. */
    fun position(now: Long = SystemClock.elapsedRealtime()): Long =
        if (playing) (pos + ((now - stamp) * speed).toLong()).coerceIn(0, if (dur > 0) dur else Long.MAX_VALUE) else pos
}

/**
 * Media sessions seen through the notification-listener grant. [state] follows any app (dock card, steering wheel);
 * [btState] only the phone's Bluetooth session (AVRCP, owned by com.android.bluetooth), plus the A2DP/AVRCP link state.
 */
class MediaRepo(private val ctx: Context) {
    private val msm = ctx.getSystemService(MediaSessionManager::class.java)
    private val listener = ComponentName(ctx, MediaListener::class.java)
    private val any = Tracker(false) { true }
    private val bt = Tracker(true) { isBluetoothPkg(it.packageName) }
    private var started = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var autoJob: Job? = null
    private val prefs = ctx.getSharedPreferences("btmusic", Context.MODE_PRIVATE)
    private val _btAuto = MutableStateFlow(prefs.getBoolean(AUTOPLAY, false))

    /** Start the phone's playback when the A2DP link comes up. */
    val btAutoplay: StateFlow<Boolean> = _btAuto.asStateFlow()
    fun setBtAutoplay(on: Boolean) { prefs.edit().putBoolean(AUTOPLAY, on).apply(); _btAuto.value = on }

    val state: StateFlow<NowPlaying> get() = any.state
    val btState: StateFlow<NowPlaying> get() = bt.state

    private val link = BtLink(ctx)
    /** True while an A2DP sink or AVRCP controller connection to a phone exists. */
    val btLinked: StateFlow<Boolean> get() = link.linked

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { refresh(it.orEmpty()) }

    fun hasAccess() = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)

    /** Idempotent; call again after the user grants Notification access. */
    fun start() {
        link.start()
        if (coverJob == null) coverJob = scope.launch { NotifCovers.map.collect { any.refreshArt(); bt.refreshArt() } }
        if (autoJob == null) autoJob = scope.launch {
            var was = false
            link.linked.collect { up -> if (up && !was && _btAuto.value) autoplay(); was = up }
        }
        if (!hasAccess()) { any.clear(false); bt.clear(false); return }
        if (!started) {
            runCatching { msm.addOnActiveSessionsChangedListener(sessionsListener, listener) }.onSuccess { started = true }
        }
        refresh(sessions())
    }

    fun stop() {
        if (started) runCatching { msm.removeOnActiveSessionsChangedListener(sessionsListener) }
        started = false
        any.detach(); bt.detach(); link.stop()
        autoJob?.cancel(); autoJob = null
        coverJob?.cancel(); coverJob = null
    }

    var mayAutoplay: () -> Boolean = { true }

    /** The AVRCP session shows up a moment after the link: wait for it, and leave alone a phone that is already playing. */
    private suspend fun autoplay() {
        delay(AUTOPLAY_DELAY_MS)
        if (!mayAutoplay()) return
        repeat(AUTOPLAY_TRIES) {
            val c = bt.controller
            if (c != null) { if (!any.state.value.playing) c.transportControls.play(); return }
            delay(500)
        }
    }

    // ---- any session (dock card, hardware keys) ----

    fun playPause() = any.playPause { sendKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
    fun next() = any.next { sendKey(KeyEvent.KEYCODE_MEDIA_NEXT) }
    fun previous() = any.previous { sendKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS) }

    /** Hands a hardware key to the active session; false = none active, caller must not consume it. */
    fun dispatchKey(e: KeyEvent): Boolean = any.controller?.dispatchMediaButtonEvent(e) == true

    // ---- Bluetooth session only: no key fallback, a global key would reach whatever app is playing ----

    fun btPlayPause() {
        Log.i("HUMedia", "btPlayPause controller=${bt.controller?.packageName} state=${bt.controller?.playbackState?.state}")
        bt.playPause { }
    }
    fun btSeekTo(ms: Long) = bt.seekTo(ms)
    fun btNext() = bt.next { }
    fun btPrevious() = bt.previous { }
    fun btSkipToQueue(id: Long) { bt.controller?.transportControls?.skipToQueueItem(id) }
    /** Starts the phone's player unless it already plays. */
    fun btPlay() { bt.controller?.takeIf { it.playbackState?.state != PlaybackState.STATE_PLAYING }?.transportControls?.play() }

    /** Pauses the phone only if it is playing (the radio takes over). */
    fun btPause() { bt.controller?.takeIf { it.playbackState?.state == PlaybackState.STATE_PLAYING }?.transportControls?.pause() }

    fun sendKey(code: Int) {
        val am = ctx.getSystemService(AudioManager::class.java)
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun sessions(): List<MediaController> = runCatching { msm.getActiveSessions(listener) }.getOrDefault(emptyList())

    private var coverJob: Job? = null
    private var lastSeen = ""

    private fun refresh(list: List<MediaController>) {
        val seen = list.joinToString { it.packageName }
        if (seen != lastSeen) { lastSeen = seen; Log.i("HUMedia", "sessions: ${seen.ifEmpty { "none" }}") }
        any.pick(list); bt.pick(list)
    }

    /** Follows the best session among those [accept]ed: a playing one first. */
    private inner class Tracker(private val withQueue: Boolean, private val accept: (MediaController) -> Boolean) {
        private val _state = MutableStateFlow(NowPlaying())
        val state: StateFlow<NowPlaying> = _state.asStateFlow()
        var controller: MediaController? = null
            private set
        private var artKey: Bitmap? = null
        private var artImage: ImageBitmap? = null
        private var artUri: String? = null
        private var lookedKey: String? = null
        private var artLooked = false      // [artImage] came from the online lookup, so it belongs to [lookedKey] only
        private var queue: List<QueueEntry> = emptyList()
        private var meta: MediaMetadata? = null

        private val callback = object : MediaController.Callback() {
            override fun onMetadataChanged(metadata: MediaMetadata?) { meta = metadata; publish() }
            override fun onPlaybackStateChanged(state: PlaybackState?) = publish()
            override fun onQueueChanged(queue: MutableList<MediaSession.QueueItem>?) { loadQueue(); publish() }
            override fun onSessionDestroyed() = refresh(sessions())
        }

        fun clear(access: Boolean) { detach(); _state.value = NowPlaying(hasAccess = access) }

        /** Re-reads the session: a notification cover can arrive after the metadata. */
        fun refreshArt() { if (controller != null) publish() }

        fun detach() { controller?.unregisterCallback(callback); controller = null; queue = emptyList(); meta = null }

        /** The queue costs a binder call, so it is read on change only. */
        private fun loadQueue() {
            if (!withQueue) return
            queue = controller?.queue.orEmpty().take(MAX_QUEUE).map {
                QueueEntry(it.queueId, it.description.title?.toString().orEmpty(), it.description.subtitle?.toString().orEmpty())
            }
        }

        fun pick(all: List<MediaController>) {
            val list = all.filter(accept)
            val best = list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list.firstOrNull()
            if (best?.sessionToken != controller?.sessionToken) {
                controller?.unregisterCallback(callback)
                controller = best
                best?.registerCallback(callback)
                meta = best?.metadata
                loadQueue()
            }
            publish()
        }

        fun playPause(fallback: () -> Unit) {
            val c = controller ?: return fallback()
            if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause() else c.transportControls.play()
        }

        fun seekTo(ms: Long) { controller?.transportControls?.seekTo(ms) }
        fun next(fallback: () -> Unit) { controller?.transportControls?.skipToNext() ?: fallback() }
        fun previous(fallback: () -> Unit) { controller?.transportControls?.skipToPrevious() ?: fallback() }

        /** Decodes the cover off the main thread; dropped if the track changed meanwhile. */
        private fun loadArt(uri: String) {
            scope.launch {
                val bmp = withContext(Dispatchers.IO) {
                    runCatching {
                        val u = Uri.parse(uri)
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        ctx.contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                        val opts = BitmapFactory.Options().apply { inSampleSize = (maxOf(bounds.outWidth, bounds.outHeight) / ART_PX).coerceAtLeast(1) }
                        ctx.contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, opts) }
                    }.onFailure { Log.w("HUMedia", "cover $uri: $it") }.getOrNull()
                }
                if (bmp != null && artUri == uri) { artImage = bmp.asImageBitmap(); artLooked = false; publish() }
            }
        }

        /** Centre crop to a square of at most [ART_PX]: wide video thumbnails are cut, not squashed. */
        private fun square(b: Bitmap): ImageBitmap {
            val side = minOf(b.width, b.height)
            val crop = if (b.width == b.height) b else Bitmap.createBitmap(b, (b.width - side) / 2, (b.height - side) / 2, side, side)
            return (if (side > ART_PX) Bitmap.createScaledBitmap(crop, ART_PX, ART_PX, true) else crop).asImageBitmap()
        }

        private fun publish() {
            val c = controller
            val md = meta
            val ps = c?.playbackState
            val raw = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: md?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
                ?: c?.packageName?.let { NotifCovers.map.value[it] }
            if (raw !== artKey) {
                // sessions hand out a new Bitmap on every read: identical pixels are the same cover
                val same = raw != null && artKey?.let { raw.sameAs(it) } == true
                artKey = raw
                if (!same) { artImage = raw?.let { square(it) }; artLooked = false }
            }
            // phones send the cover as a content uri (AVRCP cover art) more often than as a bitmap
            val uri = if (raw != null) null else listOf(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, MediaMetadata.METADATA_KEY_ART_URI, MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)
                .firstNotNullOfOrNull { md?.getString(it)?.takeIf { u -> u.isNotBlank() } }
            if (uri != artUri) {
                artUri = uri
                if (raw == null) artImage = null   // never leave the previous cover up while, or if, the new one fails to load
                if (uri != null) loadArt(uri)
            }
            // nothing usable in the session: ask by artist and title
            val tTitle = md?.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()
            val tArtist = (md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST))?.trim().orEmpty()
            val noArt = raw == null && uri == null && c?.packageName?.let { NotifCovers.map.value[it] } == null
            val tAlbum = md?.getString(MediaMetadata.METADATA_KEY_ALBUM)?.trim().orEmpty()
            val key = if (noArt && tTitle.isNotEmpty() && tArtist.isNotEmpty()) "$tArtist|$tTitle|$tAlbum" else null
            if (key != lookedKey) {
                lookedKey = key
                if (artLooked) { artImage = null; artLooked = false }
                if (key != null) {
                    artImage = null
                    scope.launch {
                        val b = CoverLookup.find(ctx, tArtist, tTitle, tAlbum)
                        if (b != null && lookedKey == key) { artImage = square(b); artLooked = true; publish() }
                    }
                }
            }
            val playing = ps?.state == PlaybackState.STATE_PLAYING
            _state.value = NowPlaying(
                hasAccess = true,
                pkg = c?.packageName,
                title = md?.getString(MediaMetadata.METADATA_KEY_TITLE),
                artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST),
                art = artImage,
                playing = playing,
                album = md?.getString(MediaMetadata.METADATA_KEY_ALBUM),
                pos = ps?.position?.coerceAtLeast(0) ?: 0,
                dur = md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0,
                speed = ps?.playbackSpeed ?: 1f,
                queue = queue,
                queueId = ps?.activeQueueItemId ?: -1,
                canSeek = ps != null && (ps.actions and PlaybackState.ACTION_SEEK_TO) != 0L,
                // only meaningful (and only kept, so duplicate snapshots compare equal) while playing
                stamp = if (playing) ps.lastPositionUpdateTime.takeIf { it > 0 } ?: SystemClock.elapsedRealtime() else 0L,
            )
        }
    }

    private companion object {
        const val ART_PX = 512
        const val MAX_QUEUE = 200
        const val AUTOPLAY = "autoplay"
        const val AUTOPLAY_DELAY_MS = 2_500L
        const val AUTOPLAY_TRIES = 10
        const val BT_PKG = "com.android.bluetooth"
        /** The AVRCP session lives in com.android.bluetooth; vendor stacks use other bluetooth-named packages. */
        fun isBluetoothPkg(p: String) = p == BT_PKG || p.startsWith("$BT_PKG.") || p.contains("bluetooth", true) || p.contains("a2dp", true)
    }
}

/** Phone link for Bluetooth music: A2DP sink (profile 11) or AVRCP controller (profile 12) with a connected device. */
private class BtLink(private val ctx: Context) {
    private val _linked = MutableStateFlow(false)
    val linked: StateFlow<Boolean> = _linked.asStateFlow()
    private val adapter: BluetoothAdapter? get() = ctx.getSystemService(BluetoothManager::class.java)?.adapter
    private val proxies = HashMap<Int, BluetoothProfile>()
    private var registered = false

    private val rx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { recompute() }
    }

    private fun listener(profile: Int) = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(p: Int, proxy: BluetoothProfile) { proxies[profile] = proxy; recompute() }
        override fun onServiceDisconnected(p: Int) { proxies.remove(profile); recompute() }
    }

    fun start() {
        if (registered) { recompute(); return }
        registered = true
        val a = adapter
        PROFILES.forEach { p -> runCatching { a?.getProfileProxy(ctx, listener(p), p) } }
        val f = IntentFilter().apply { listOf(A2DP_SINK_STATE, AVRCP_CT_STATE, HFP_CLIENT_STATE, BluetoothAdapter.ACTION_STATE_CHANGED).forEach { addAction(it) } }
        ContextCompat.registerReceiver(ctx, rx, f, ContextCompat.RECEIVER_EXPORTED)
    }

    @Suppress("DEPRECATION")
    fun stop() {
        if (!registered) return
        registered = false
        runCatching { ctx.unregisterReceiver(rx) }
        val a = adapter
        proxies.forEach { (p, proxy) -> runCatching { a?.closeProfileProxy(p, proxy) } }
        proxies.clear()
        _linked.value = false
    }

    private fun recompute() {
        // the phone app trusts the HFP client state, so it counts here too; proxies alone can stay empty on this stack
        val byState = LINK_PROFILES.any { runCatching { adapter?.getProfileConnectionState(it) == BluetoothProfile.STATE_CONNECTED }.getOrDefault(false) }
        _linked.value = byState || proxies.values.any { runCatching { it.connectedDevices.isNotEmpty() }.getOrDefault(false) }
    }

    private companion object {
        val PROFILES = intArrayOf(11, 12)
        val LINK_PROFILES = intArrayOf(11, 12, 16)
        const val HFP_CLIENT_STATE = "android.bluetooth.headsetclient.profile.action.CONNECTION_STATE_CHANGED"
        const val A2DP_SINK_STATE = "android.bluetooth.a2dp-sink.profile.action.CONNECTION_STATE_CHANGED"
        const val AVRCP_CT_STATE = "android.bluetooth.avrcp-controller.profile.action.CONNECTION_STATE_CHANGED"
    }
}
