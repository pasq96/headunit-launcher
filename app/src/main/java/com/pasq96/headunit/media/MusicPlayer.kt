package com.pasq96.headunit.media

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import java.io.File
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
import kotlinx.coroutines.withContext

/** [path] is the file path when known (folder browsing, source filter); empty for pure content uris. */
class Track(val uri: Uri, val title: String, val artist: String, val album: String, val path: String = "")

data class MusicState(
    val queue: List<Track> = emptyList(),
    val index: Int = -1,
    val playing: Boolean = false,
    val shuffle: Boolean = false,
    val repeat: Int = REPEAT_OFF,
    val art: ImageBitmap? = null,
) {
    val track: Track? get() = queue.getOrNull(index)
}

val AUDIO_EXT = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "oga", "opus", "wma", "ape", "amr", "mid", "3gp", "mka", "wv", "mp2")

const val REPEAT_OFF = 0
const val REPEAT_ALL = 1
const val REPEAT_ONE = 2

/** Local player: MediaPlayer + a MediaSession, so the dock panel and steering wheel keys see it like any other app. All state changes run on the main thread. */
class MusicPlayer(private val ctx: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val am = ctx.getSystemService(AudioManager::class.java)
    private val store = MusicStore(ctx)
    private val _state = MutableStateFlow(MusicState())
    val state: StateFlow<MusicState> = _state.asStateFlow()
    private val _library = MutableStateFlow<List<Track>>(emptyList())
    val library: StateFlow<List<Track>> = _library.asStateFlow()
    private val _volumes = MutableStateFlow<List<Volume>>(emptyList())
    val volumes: StateFlow<List<Volume>> = _volumes.asStateFlow()
    private val _favourites = MutableStateFlow(store.favourites())
    val favourites: StateFlow<List<String>> = _favourites.asStateFlow()
    private val _recents = MutableStateFlow(store.recents())
    val recents: StateFlow<List<String>> = _recents.asStateFlow()
    private val _autoplay = MutableStateFlow(store.autoplay)
    val autoplay: StateFlow<Boolean> = _autoplay.asStateFlow()
    private var mp: MediaPlayer? = null
    private var session: MediaSession? = null
    private var focus: AudioFocusRequest? = null
    private var ticker: Job? = null
    private var fails = 0              // consecutive unplayable tracks, bounds the skip-forward loop
    private var pendingSeek = 0L       // restored position, applied once the player is prepared
    private var resumeOnGain = false
    private var prepared = false       // MediaPlayer accepts transport calls only after onPrepared
    private var playWhenReady = false  // what to do when it gets there

    private val mountRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val mounted = i.action == Intent.ACTION_MEDIA_MOUNTED
            val root = i.data?.path
            scope.launch {
                if (mounted) delay(MOUNT_SETTLE_MS)   // let every volume come up before scanning
                refreshVolumes()
                if (mounted && store.autoplay && !_state.value.playing && scan()) autoplayFrom(root)
            }
        }
    }

    init {
        current = this
        val f = IntentFilter().apply {
            listOf(Intent.ACTION_MEDIA_MOUNTED, Intent.ACTION_MEDIA_UNMOUNTED, Intent.ACTION_MEDIA_EJECT, Intent.ACTION_MEDIA_REMOVED, Intent.ACTION_MEDIA_BAD_REMOVAL).forEach { addAction(it) }
            addDataScheme("file")
        }
        ContextCompat.registerReceiver(ctx, mountRx, f, ContextCompat.RECEIVER_EXPORTED)
    }

    // ---- library ----

    suspend fun refreshVolumes() { _volumes.value = withContext(Dispatchers.IO) { Volumes.list(ctx) } }

    /** All audio: MediaStore first (internal storage, SD and USB), a file walk when it knows nothing. False without storage read access. */
    suspend fun scan(): Boolean {
        val ok = withContext(Dispatchers.IO) {
            val vols = Volumes.list(ctx)
            _volumes.value = vols
            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED && !allFiles()) {
                _library.value = emptyList(); return@withContext false
            }
            val out = ArrayList<Track>()
            runCatching { queryStore(out) }
            if (out.isEmpty()) walk(out, vols)   // USB sticks are often not indexed
            _library.value = out
            true
        }
        if (ok) restoreIfIdle()
        return ok
    }

    private fun allFiles() = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()

    @Suppress("DEPRECATION")   // DATA is the only way to get the folder without a per-row query
    private fun queryStore(out: MutableList<Track>) {
        val base = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        ctx.contentResolver.query(
            base,
            arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.DATA),
            "${MediaStore.Audio.Media.IS_MUSIC} != 0", null, "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC",
        )?.use {
            while (it.moveToNext()) {
                val artist = it.getString(2)?.takeUnless { a -> a == "<unknown>" }.orEmpty()
                val album = it.getString(3)?.takeUnless { a -> a == "<unknown>" }.orEmpty()
                out += Track(ContentUris.withAppendedId(base, it.getLong(0)), it.getString(1).orEmpty(), artist, album, it.getString(4).orEmpty())
            }
        }
    }

    private fun walk(out: MutableList<Track>, vols: List<Volume>) {
        fun go(d: File, depth: Int) {
            if (depth > 6 || out.size >= MAX_WALK) return
            d.listFiles()?.forEach { f ->
                if (f.name.startsWith('.')) return@forEach
                if (f.isDirectory) go(f, depth + 1)
                else if (f.extension.lowercase() in AUDIO_EXT) out += Track(Uri.fromFile(f), f.nameWithoutExtension, "", f.parentFile?.name.orEmpty(), f.path)
            }
        }
        vols.forEach { go(it.dir, 0) }
        out.sortBy { it.title.lowercase() }
    }

    // ---- favourites, recents, autoplay ----

    fun toggleFavourite(t: Track) { store.toggleFavourite(t.uri.toString()); _favourites.value = store.favourites() }

    fun setAutoplay(on: Boolean) { store.autoplay = on; _autoplay.value = on }

    private fun markRecent(t: Track) { store.addRecent(t.uri.toString()); _recents.value = store.recents() }

    /** Puts the last session back (track, position, modes) without starting it. */
    private fun restoreIfIdle() {
        if (_state.value.queue.isNotEmpty()) return
        val r = store.resume() ?: return
        val lib = _library.value
        val i = lib.indexOfFirst { it.uri.toString() == r.uri }
        if (i < 0) return
        pendingSeek = r.pos
        _state.update { it.copy(queue = lib, index = i, shuffle = r.shuffle, repeat = r.repeat, art = null) }
        loadArt(lib[i])
    }

    /** Cold start: scan, restore the last track and play it; false when there is nothing to play. */
    suspend fun resumeLast(): Boolean {
        if (_state.value.playing) return true
        if (!scan()) return false
        if (_state.value.queue.isEmpty()) { autoplayFrom(null); return _state.value.queue.isNotEmpty() }
        playNow()
        return true
    }

    private fun autoplayFrom(root: String?) {
        val lib = _library.value.filter { root == null || it.path.startsWith(root) }
        if (lib.isNotEmpty()) play(lib, 0)
    }

    // ---- transport ----

    fun play(queue: List<Track>, index: Int) {
        if (index !in queue.indices) return
        fails = 0; pendingSeek = 0
        _state.update { it.copy(queue = queue, index = index, art = null) }
        start()
    }

    fun toggle() { resumeOnGain = false; if (wantsPlay()) pause() else playNow() }

    /** [broken] = the current track could not be played: skip it even under repeat-one. */
    fun next(auto: Boolean = false, broken: Boolean = false) {
        val s = _state.value; val n = s.queue.size
        if (n == 0) return
        val i = when {
            auto && !broken && s.repeat == REPEAT_ONE -> s.index
            s.shuffle && n > 1 -> generateSequence { (0 until n).random() }.first { it != s.index }
            s.index + 1 < n -> s.index + 1
            !auto || s.repeat == REPEAT_ALL -> 0
            else -> { stopPlayback(); return }
        }
        pendingSeek = 0
        _state.update { it.copy(index = i, art = null) }; start()
    }

    fun previous() {
        val s = _state.value
        if (s.queue.isEmpty()) return
        if (position() > 3000 || s.queue.size == 1) { seekTo(0); return }
        pendingSeek = 0
        _state.update { it.copy(index = if (s.index > 0) s.index - 1 else s.queue.lastIndex, art = null) }; start()
    }

    fun seekTo(ms: Long) {
        val p = mp
        if (p == null || !prepared) pendingSeek = ms else runCatching { p.seekTo(ms.toInt()) }
        publish()
    }

    fun position(): Long = (if (prepared) runCatching { mp?.currentPosition?.toLong() }.getOrNull() else null) ?: pendingSeek
    fun duration(): Long = (if (prepared) runCatching { mp?.duration?.toLong() }.getOrNull()?.coerceAtLeast(0) else null) ?: 0L
    fun toggleShuffle() { _state.update { it.copy(shuffle = !it.shuffle) } }
    fun cycleRepeat() { _state.update { it.copy(repeat = (it.repeat + 1) % 3) } }

    private fun playingNow() = prepared && runCatching { mp?.isPlaying == true }.getOrDefault(false)

    /** Playing, or about to once the track is prepared. */
    private fun wantsPlay() = if (mp != null && !prepared) playWhenReady else playingNow()

    private fun playNow() {
        val p = mp
        if (p == null) { if (_state.value.queue.isNotEmpty()) start() }
        else if (!wantsPlay()) resume()
    }

    private fun start() {
        val t = _state.value.track ?: return
        stopPlayer()
        if (!requestFocus()) { publish(); return }
        val p = MediaPlayer()
        mp = p
        playWhenReady = true
        val ok = runCatching {
            p.setAudioAttributes(ATTRS)
            p.setWakeMode(ctx, PowerManager.PARTIAL_WAKE_LOCK)   // keep the CPU up while the screen sleeps
            p.setDataSource(ctx, t.uri)
            p.setOnCompletionListener { if (mp === p) next(auto = true) }
            p.setOnErrorListener { _, _, _ -> if (mp === p) failed(); true }
            p.setOnPreparedListener {
                if (mp !== it) return@setOnPreparedListener
                fails = 0
                prepared = true
                if (pendingSeek > 0) { it.seekTo(pendingSeek.toInt()); pendingSeek = 0 }
                if (playWhenReady) { it.start(); markRecent(t); saveResume(0) }
                publishMeta(); publish(); startTicker()
            }
            p.prepareAsync()
        }.isSuccess
        if (!ok) { failed(); return }
        ensureSession().isActive = true
        hostService(true)
        loadArt(t); publishMeta(); publish()
    }

    /** Unplayable track: skip forward, but give up once a whole queue (or a few tracks in a row) failed. */
    private fun failed() {
        if (++fails >= minOf(_state.value.queue.size, MAX_FAILS)) { fails = 0; stopPlayback(); return }
        next(auto = true, broken = true)
    }

    private fun pause() { playWhenReady = false; if (mp != null) { saveResume(); if (prepared) runCatching { mp?.pause() } }; publish() }
    private fun resume() {
        if (!requestFocus()) return
        if (prepared) runCatching { mp?.start() } else playWhenReady = true
        publish()
    }

    private fun stopPlayback() { saveResume(); ticker?.cancel(); stopPlayer(); abandonFocus(); session?.isActive = false; hostService(false); publish() }

    /** The foreground service keeps this process (and so the session and the steering wheel keys) alive while a track is loaded. */
    private fun hostService(on: Boolean) {
        val i = Intent(ctx, MediaPlaybackService::class.java)
        runCatching { if (on) ContextCompat.startForegroundService(ctx, i) else ctx.stopService(i) }
    }

    private fun stopPlayer() { mp?.let { runCatching { it.reset(); it.release() } }; mp = null; prepared = false }

    fun release() {
        saveResume(); ticker?.cancel(); stopPlayer(); abandonFocus(); hostService(false)
        if (current === this) current = null
        runCatching { ctx.unregisterReceiver(mountRx) }
        session?.release(); session = null
    }

    private fun saveResume(pos: Long = position()) {
        val s = _state.value
        s.track?.let { store.saveResume(MusicResume(it.uri.toString(), pos, s.shuffle, s.repeat)) }
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch { while (isActive) { delay(SAVE_EVERY_MS); if (playingNow()) saveResume() } }
    }

    // ---- audio focus ----

    private val focusListener = AudioManager.OnAudioFocusChangeListener {
        when (it) {
            AudioManager.AUDIOFOCUS_LOSS -> { resumeOnGain = false; pause() }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> { resumeOnGain = resumeOnGain || wantsPlay(); pause() }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> mp?.setVolume(0.3f, 0.3f)
            AudioManager.AUDIOFOCUS_GAIN -> { mp?.setVolume(1f, 1f); if (resumeOnGain) { resumeOnGain = false; resume() } }
        }
    }

    private fun requestFocus(): Boolean {
        val r = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(ATTRS).setOnAudioFocusChangeListener(focusListener).build().also { focus = it }
        return am.requestAudioFocus(r) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonFocus() { focus?.let { am.abandonAudioFocusRequest(it) }; focus = null; resumeOnGain = false }

    // ---- session / metadata ----

    @Suppress("DEPRECATION")   // flags are mandatory below API 31 for hardware media keys to reach the session
    private fun ensureSession(): MediaSession = session ?: MediaSession(ctx, "HeadUnitMusic").also { s ->
        s.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
        s.setCallback(object : MediaSession.Callback() {
            override fun onPlay() { playNow() }
            override fun onPause() { resumeOnGain = false; if (wantsPlay()) pause() }
            override fun onStop() { stopPlayback() }
            override fun onSkipToNext() = next()
            override fun onSkipToPrevious() = previous()
            override fun onSeekTo(pos: Long) = seekTo(pos)
        })
        session = s
    }

    /** Playback state only (cheap); track data goes through [publishMeta]. */
    private fun publish() {
        val playing = wantsPlay()
        _state.update { if (it.playing == playing) it else it.copy(playing = playing) }
        val s = session ?: return
        val st = when {
            playing -> PlaybackState.STATE_PLAYING
            _state.value.track != null -> PlaybackState.STATE_PAUSED
            else -> PlaybackState.STATE_STOPPED
        }
        val actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or
            PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO
        s.setPlaybackState(PlaybackState.Builder().setActions(actions).setState(st, position(), 1f, SystemClock.elapsedRealtime()).build())
    }

    private fun publishMeta() {
        val s = session ?: return
        val st = _state.value
        val t = st.track
        s.setMetadata(
            MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, t?.title).putString(MediaMetadata.METADATA_KEY_ARTIST, t?.artist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, t?.album).putLong(MediaMetadata.METADATA_KEY_DURATION, duration())
                .apply { st.art?.let { putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it.asAndroidBitmap()) } }.build(),
        )
    }

    /** MediaStore thumbnail first, then the picture embedded in the file (covers file: uris, which MediaStore cannot thumbnail). */
    private fun loadArt(t: Track) {
        scope.launch {
            val bmp: Bitmap? = withContext(Dispatchers.IO) {
                (if (Build.VERSION.SDK_INT >= 29) runCatching { ctx.contentResolver.loadThumbnail(t.uri, Size(512, 512), null) }.getOrNull() else null)
                    ?: embeddedArt(t.uri)
            }
            _state.update { if (it.track === t) it.copy(art = bmp?.asImageBitmap()) else it }
            publishMeta()
        }
    }

    private fun embeddedArt(uri: Uri): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(ctx, uri)
            r.embeddedPicture?.let {
                // tag pictures can be several thousand pixels wide: decode near the size actually drawn
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(it, 0, it.size, o)
                o.inSampleSize = (maxOf(o.outWidth, o.outHeight) / 512).coerceAtLeast(1)
                o.inJustDecodeBounds = false
                BitmapFactory.decodeByteArray(it, 0, it.size, o)
            }
        } catch (e: Exception) {
            null
        } finally {
            runCatching { r.release() }
        }
    }

    companion object {
        /** The live player of this process, for the playback service. */
        @Volatile var current: MusicPlayer? = null
            private set

        private const val MAX_FAILS = 5
        private const val MAX_WALK = 5_000
        private const val SAVE_EVERY_MS = 10_000L
        private const val MOUNT_SETTLE_MS = 1_500L
        private val ATTRS: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    }
}
