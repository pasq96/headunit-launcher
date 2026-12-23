package com.pasq96.headunit.ui

import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pasq96.headunit.R
import com.pasq96.headunit.files.FileOps
import com.pasq96.headunit.media.AUDIO_EXT
import com.pasq96.headunit.media.Lrc
import com.pasq96.headunit.media.REPEAT_OFF
import com.pasq96.headunit.media.REPEAT_ONE
import com.pasq96.headunit.media.SourceKind
import com.pasq96.headunit.media.Track
import com.pasq96.headunit.media.Volume
import com.pasq96.headunit.media.owning
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Common shell of the built-in app screens: full screen, title row with optional actions and close. */
@Composable
internal fun NativeFrame(vm: LauncherHub, title: String, actions: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(Bg).pointerInput(Unit) { detectTapGestures { } }.padding(horizontal = 28.dp, vertical = 18.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Txt(title, 26, bold = true) }
            actions()
            GlyphButton(G.CLOSE, TextHi, { vm.screen = null })
        }
        content()
    }
}

private fun fmtTime(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0); return "%d:%02d".format(s / 60, s % 60) }

/** Cover, titles, seek bar and a slot for the transport buttons; [compact] stacks the cover above the text. */
@Composable
private fun PlayerCard(
    art: ImageBitmap?, title: String, sub: String, pos: () -> Long, dur: Long, accent: Color, compact: Boolean,
    modifier: Modifier, onSeek: (Long) -> Unit, lyric: () -> String = { "" }, canSeek: Boolean = true, playing: Boolean = false, controls: @Composable () -> Unit,
) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val cover = @Composable { m: Modifier ->
        Box(m.card(Rad.l, Surface2), Alignment.Center) {
            if (art != null) Image(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) else Glyph(G.MUSIC, TextLo, 90.dp)
        }
    }
    val info = @Composable { m: Modifier ->
        Column(m, Arrangement.Center, if (compact) Alignment.CenterHorizontally else Alignment.Start) {
            Txt(title, 28, bold = true, maxLines = 2, align = if (compact) TextAlign.Center else TextAlign.Start)
            sub.split('\n').filter { it.isNotBlank() }.forEachIndexed { i, line ->
                Txt(line, if (i == 0) 22 else 18, if (i == 0) TextHi else TextLo, maxLines = 1, align = if (compact) TextAlign.Center else TextAlign.Start, modifier = Modifier.padding(top = 4.dp))
            }
            val line = lyric()
            if (line.isNotBlank()) Txt(line, 17, accent, maxLines = 2, align = if (compact) TextAlign.Center else TextAlign.Start, modifier = Modifier.padding(top = 8.dp))
            val at = pos()
            val frac = drag ?: if (dur > 0) (at.toFloat() / dur).coerceIn(0f, 1f) else 0f
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), Arrangement.SpaceBetween) {
                Txt(fmtTime(if (drag != null) (frac * dur).toLong() else at), 14, TextLo); Txt(if (dur > 0) fmtTime(dur) else "", 14, TextLo)
            }
            if (canSeek) SimpleSlider(frac, accent, { drag = it }, { drag?.let { f -> if (dur > 0) onSeek((f * dur).toLong()) }; drag = null })
            else Box(Modifier.fillMaxWidth().padding(vertical = 20.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(Surface2)) {
                Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(accent))
            }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) { controls() }
        }
    }
    Box(modifier) {
        AmbientGlow(art, playing, accent, Modifier.matchParentSize())
        if (compact) Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
            cover(Modifier.weight(1f, fill = false).sizeIn(maxWidth = 230.dp, maxHeight = 230.dp).aspectRatio(1f, matchHeightConstraintsFirst = true))
            info(Modifier.fillMaxWidth().padding(top = Sp.s))
        }
        else Row(Modifier.fillMaxSize(), Arrangement.spacedBy(28.dp), Alignment.CenterVertically) { cover(Modifier.size(300.dp)); info(Modifier.weight(1f)) }
    }
}

@Composable
private fun PlayButton(playing: Boolean, accent: Color, onClick: () -> Unit) =
    Box(Modifier.size(80.dp).clip(CircleShape).background(accent).clickable(onClick = onClick), Alignment.Center) {
        Glyph(if (playing) G.PAUSE else G.PLAY, onAccent(accent), 44.dp)
    }

/** Storage access prompts: the runtime read permission, and the all-files switch in system settings. */
@Composable
private fun StorageAccess(vm: LauncherHub, accent: Color) {
    val ctx = LocalContext.current
    val all = remember(vm.storageTick) { android.os.Build.VERSION.SDK_INT >= 30 && android.os.Environment.isExternalStorageManager() }
    var tried by remember { mutableStateOf(false) }
    Column(Modifier.padding(top = 8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(str(R.string.perm_storage_read), false, accent) { vm.requestStorage() }
            if (all) Chip(str(R.string.perm_storage_all_on), true, accent) { }
            else Chip(str(R.string.perm_storage_all), false, accent) {
                tried = true
                val pkg = Uri.parse("package:${ctx.packageName}")
                val app = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (!ctx.openOutside(app)) ctx.openOutside(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        }
        // this firmware's settings screen closes at once: the adb command is the way
        if (!all && tried) Txt(str(R.string.perm_storage_adb), 13, TextLo, maxLines = 3, modifier = Modifier.padding(top = 6.dp))
    }
}

// ---- local music: MediaStore library + the built-in player ----

@Composable
private fun volName(v: Volume): String = when (v.kind) {
    SourceKind.HD -> str(R.string.files_hd)
    SourceKind.SD -> str(R.string.files_sd)
    SourceKind.USB -> v.label.ifBlank { str(R.string.files_usb_stick) }
}

/** Rows of the music list: [dirs] are (path, label) folder entries shown above the [tracks]. */
private class MusicList(val dirs: List<Pair<String, String>>, val tracks: List<Track>)

/** Folder view over the library: volumes at the top, then the sub-folders and tracks directly inside [folder]. */
private fun folderList(folder: String?, tracks: List<Track>, vols: List<Volume>, labels: Map<String, String>): MusicList {
    if (folder == null) return MusicList(vols.map { it.dir.path to (labels[it.dir.path] ?: it.dir.name) }, emptyList())
    val prefix = "$folder/"
    val subs = sortedSetOf<String>()
    val here = ArrayList<Track>()
    for (t in tracks) {
        if (!t.path.startsWith(prefix)) continue
        val rest = t.path.substring(prefix.length)
        val slash = rest.indexOf('/')
        if (slash < 0) here += t else subs += prefix + rest.substring(0, slash)
    }
    return MusicList(subs.map { it to it.substringAfterLast('/') }, here.sortedBy { it.title.lowercase() })
}

@Composable
internal fun MusicScreen(vm: LauncherHub, accent: Color) {
    val mp = vm.music
    val s by mp.state.collectAsStateWithLifecycle()
    val lib by mp.library.collectAsStateWithLifecycle()
    val vols by mp.volumes.collectAsStateWithLifecycle()
    val favs by mp.favourites.collectAsStateWithLifecycle()
    val recents by mp.recents.collectAsStateWithLifecycle()
    val auto by mp.autoplay.collectAsStateWithLifecycle()
    var scanned by remember { mutableStateOf<Boolean?>(null) }
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    var tab by remember { mutableIntStateOf(0) }
    var srcDir by remember { mutableStateOf<String?>(null) }
    var folder by remember { mutableStateOf<String?>(null) }
    val t = s.track
    val lyrics by produceState<Lrc?>(null, t?.path) { value = withContext(Dispatchers.IO) { t?.path?.let { Lrc.forFile(it) } } }
    LaunchedEffect(scanned) { if (scanned == null) scanned = mp.scan() }
    LaunchedEffect(Unit) { while (true) { pos = mp.position(); dur = mp.duration(); delay(500) } }
    LaunchedEffect(vols) { if (srcDir != null && vols.none { it.dir.path == srcDir }) srcDir = null }
    val labels = vols.associate { it.dir.path to volName(it) }
    val inSrc = remember(lib, srcDir) { val d = srcDir; if (d == null) lib else lib.filter { it.path.startsWith("$d/") } }
    val list = remember(tab, inSrc, favs, recents, folder, vols, srcDir, labels) {
        val ok = inSrc.mapTo(HashSet()) { it.uri.toString() }
        when (tab) {
            1 -> MusicList(emptyList(), mp.resolve(favs).filter { it.uri.toString() in ok })
            2 -> MusicList(emptyList(), mp.resolve(recents).filter { it.uri.toString() in ok })
            3 -> folderList(folder, inSrc, vols.filter { srcDir == null || it.dir.path == srcDir }, labels)
            else -> MusicList(emptyList(), inSrc)
        }
    }
    NativeFrame(vm, str(R.string.app_music), actions = {
        if (t != null) GlyphButton(G.HEART, if (t.uri.toString() in favs) accent else TextLo, { mp.toggleFavourite(t) })
        GlyphButton(G.EQ, accent, { vm.screen = NativeApp.EQ })
    }) {
        Row(Modifier.fillMaxSize().padding(top = 10.dp), Arrangement.spacedBy(24.dp)) {
            PlayerCard(
                s.art, t?.title ?: str(R.string.music_idle), listOfNotNull(t?.artist?.takeIf { it.isNotBlank() }, t?.album?.takeIf { it.isNotBlank() }).joinToString("\n"),
                { pos }, dur, accent, true, Modifier.weight(0.9f).fillMaxHeight(), { mp.seekTo(it) }, { lyrics?.lineAt(pos).orEmpty() }, playing = s.playing,
            ) {
                GlyphButton(G.SHUFFLE, if (s.shuffle) accent else TextLo, { mp.toggleShuffle() })
                GlyphButton(G.PREV, TextHi, { mp.previous() }, glyph = 38.dp)
                PlayButton(s.playing, accent) { mp.toggle() }
                GlyphButton(G.NEXT, TextHi, { mp.next() }, glyph = 38.dp)
                Box(contentAlignment = Alignment.Center) {
                    GlyphButton(G.REPEAT, if (s.repeat != REPEAT_OFF) accent else TextLo, { mp.cycleRepeat() })
                    if (s.repeat == REPEAT_ONE) Txt("1", 13, accent, bold = true)
                }
            }
            Column(Modifier.weight(1.1f).fillMaxHeight().card(Rad.l).padding(12.dp), Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    listOf(R.string.music_tab_all, R.string.music_tab_fav, R.string.music_tab_recent, R.string.music_tab_folders).forEachIndexed { i, r ->
                        Chip(str(r), tab == i, accent, 40.dp) { tab = i }
                    }
                    Box(Modifier.weight(1f))
                    GlyphButton(G.REFRESH, TextHi, { scanned = null }, size = 44.dp, glyph = 26.dp)
                }
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    if (vols.size > 1) {
                        Chip(str(R.string.music_src_all), srcDir == null, accent, 36.dp) { srcDir = null; folder = null }
                        vols.forEach { v -> Chip(v.kind.name, srcDir == v.dir.path, accent, 36.dp) { srcDir = v.dir.path; folder = null } }
                    }
                    Box(Modifier.weight(1f))
                    Chip(str(R.string.music_autoplay), auto, accent, 36.dp) { mp.setAutoplay(!auto) }
                }
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    if (tab == 3 && folder != null) {
                        GlyphButton(G.UP, TextHi, { val f = folder; folder = if (f == null || vols.any { it.dir.path == f }) null else File(f).parent }, size = 40.dp, glyph = 24.dp)
                        Box(Modifier.weight(1f)) { Txt(folder.orEmpty().substringAfterLast('/'), 15, TextLo) }
                    } else Txt(str(R.string.music_tracks, list.tracks.size), 16, TextLo, bold = true, modifier = Modifier.padding(start = 4.dp))
                }
                val emptyMsg = when {
                    list.dirs.isNotEmpty() || list.tracks.isNotEmpty() -> 0
                    tab == 1 -> R.string.music_fav_empty
                    tab == 2 -> R.string.music_recent_empty
                    tab == 3 && folder != null -> R.string.music_folder_empty
                    scanned == false -> R.string.music_no_access
                    else -> R.string.music_empty
                }
                if (emptyMsg != 0) Txt(str(emptyMsg), 15, TextLo, maxLines = 4, modifier = Modifier.padding(6.dp))
                if (lib.isEmpty() && scanned == false) StorageAccess(vm, accent)
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(list.dirs, key = { "d:" + it.first }) { (path, label) ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Surface2).clickable { folder = path }.padding(horizontal = 12.dp, vertical = 10.dp),
                            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                        ) {
                            Glyph(G.FOLDER, accent, 26.dp)
                            Txt(label, 18)
                        }
                    }
                    itemsIndexed(list.tracks, key = { _, tr -> tr.uri.toString() }) { i, tr ->
                        val on = t?.uri == tr.uri
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (on) accent else Color.Transparent).clickable { mp.play(list.tracks, i) }.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            Txt(tr.title, 18, if (on) onAccent(accent) else TextHi, bold = on)
                            Txt(listOf(tr.artist, tr.album).filter { it.isNotBlank() }.joinToString("\n"), 13, if (on) onAccent(accent) else TextLo)
                        }
                    }
                }
            }
        }
    }
}

// ---- Bluetooth music: remote control of the phone's media session ----

@Composable
internal fun BtMusicScreen(vm: LauncherHub, accent: Color) {
    val ctx = LocalContext.current
    val np by vm.media.btState.collectAsStateWithLifecycle()
    val linked by vm.media.btLinked.collectAsStateWithLifecycle()
    val auto by vm.media.btAutoplay.collectAsStateWithLifecycle()
    var showQueue by remember { mutableStateOf(false) }
    var tick by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    // the clock only ticks while playing: a paused screen does not recompose
    LaunchedEffect(np.playing) { tick = SystemClock.elapsedRealtime(); while (np.playing) { delay(1000); tick = SystemClock.elapsedRealtime() } }
    NativeFrame(vm, str(R.string.app_btmusic), actions = {
        if (np.queue.isNotEmpty()) Chip(str(if (showQueue) R.string.bt_queue_back else R.string.bt_queue), showQueue, accent, 40.dp) { showQueue = !showQueue }
        Chip(str(R.string.bt_autoplay), auto, accent, 40.dp) { vm.media.setBtAutoplay(!auto) }
    }) {
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            when {
                !np.hasAccess -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Txt(str(R.string.bt_no_access), 18, TextLo, maxLines = 3, align = TextAlign.Center)
                    Chip(str(R.string.perm_listener), false, accent) { openNotificationAccess(ctx) }
                }
                np.pkg == null -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Txt(str(if (linked) R.string.bt_linked_idle else R.string.bt_not_linked), 20, TextLo, maxLines = 3, align = TextAlign.Center)
                    if (!linked) Chip(str(R.string.bt_settings), false, accent, icon = G.BT) { ctx.openOutside(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
                }
                showQueue && np.queue.isNotEmpty() -> LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(np.queue, key = { it.id }) { e ->
                        val on = e.id == np.queueId
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (on) accent else Surface2).clickable { vm.media.btSkipToQueue(e.id) }.padding(horizontal = 14.dp, vertical = 8.dp)) {
                            Txt(e.title, 18, if (on) onAccent(accent) else TextHi, bold = on)
                            if (e.sub.isNotBlank()) Txt(e.sub, 13, if (on) onAccent(accent) else TextLo)
                        }
                    }
                }
                else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    PlayerCard(
                        np.art, np.title ?: "", listOfNotNull(np.artist, np.album).filter { it.isNotBlank() }.joinToString("\n"),
                        { np.position(tick) }, np.dur, accent, false, Modifier.fillMaxWidth(0.9f), { vm.media.btSeekTo(it) }, canSeek = np.canSeek, playing = np.playing,
                    ) {
                        GlyphButton(G.PREV, TextHi, { vm.media.btPrevious() }, glyph = 42.dp)
                        PlayButton(np.playing, accent) { vm.media.btPlayPause() }
                        GlyphButton(G.NEXT, TextHi, { vm.media.btNext() }, glyph = 42.dp)
                    }
                }
            }
        }
    }
}

// ---- file manager: HD / SD / USB, copy-move-delete-rename, search; audio files play in the built-in player ----

private fun fmtDate(ctx: Context, ms: Long): String =
    DateUtils.formatDateTime(ctx, ms, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NUMERIC_DATE or DateUtils.FORMAT_SHOW_YEAR)

private fun File.isAudio() = isFile && extension.lowercase() in AUDIO_EXT

private enum class SortKey(val label: Int) { NAME(R.string.files_sort_name), SIZE(R.string.files_sort_size), DATE(R.string.files_sort_date) }

/** Folders first, then by [key]; [desc] flips the order inside each group. */
private fun sortEntries(l: List<File>, key: SortKey, desc: Boolean): List<File> {
    val metric: Map<File, Long> = when (key) {
        SortKey.NAME -> emptyMap()
        SortKey.SIZE -> l.associateWith { if (it.isDirectory) 0L else it.length() }
        SortKey.DATE -> l.associateWith { it.lastModified() }
    }
    val by: Comparator<File> = when (key) {
        SortKey.NAME -> compareBy { it.name.lowercase() }
        else -> compareBy<File> { metric[it] ?: 0L }.thenBy { it.name.lowercase() }
    }
    return l.sortedWith(compareBy<File> { !it.isDirectory }.then(if (desc) by.reversed() else by))
}

private sealed interface FileDialog {
    data class Rename(val f: File) : FileDialog
    data class Delete(val files: List<File>) : FileDialog
    data object NewFolder : FileDialog
    data object Search : FileDialog
}

/** Opens [f] with whatever app handles its type, through the FileProvider; 0 on success, else a string resource. */
private fun openFile(ctx: Context, f: File): Int {
    val mime = FileOps.mime(f)
    if (mime == APK_MIME && !ctx.packageManager.canRequestPackageInstalls()) {
        ctx.openOutside(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")))
        return R.string.files_install_allow
    }
    val uri = runCatching { FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f) }.getOrNull() ?: return R.string.files_no_app
    val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    return if (ctx.openOutside(view)) 0 else R.string.files_no_app
}

private const val APK_MIME = "application/vnd.android.package-archive"

@Composable
private fun DialogCard(accent: Color, title: String, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).pointerInput(Unit) { detectTapGestures { } }, Alignment.Center) {
        Column(Modifier.width(520.dp).card(Rad.l, Bg).padding(22.dp), Arrangement.spacedBy(14.dp)) {
            Txt(title, 20, accent, bold = true, maxLines = 3)
            content()
        }
    }
}

@Composable
private fun TextPrompt(accent: Color, title: String, initial: String, onOk: (String) -> Unit, onCancel: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    DialogCard(accent, title) {
        BasicTextField(
            text, { text = it },
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Surface2).padding(14.dp).focusRequester(focus),
            textStyle = TextStyle(color = TextHi, fontSize = 20.sp), singleLine = true, cursorBrush = SolidColor(accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { onOk(text) }),
        )
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp, Alignment.End)) {
            Chip(str(R.string.files_cancel), false, accent) { onCancel() }
            Chip(str(R.string.files_ok), true, accent) { onOk(text) }
        }
    }
}

@Composable
internal fun FilesScreen(vm: LauncherHub, accent: Color) {
    val ctx = LocalContext.current
    val mp = vm.music
    val ms by mp.state.collectAsStateWithLifecycle()
    val vols by mp.volumes.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var dir by remember { mutableStateOf<File?>(null) }
    var entries by remember { mutableStateOf<List<File>>(emptyList()) }
    var denied by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<File>?>(null) }
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var clip by remember { mutableStateOf<List<File>>(emptyList()) }
    var clipMove by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<FileDialog?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var msg by remember { mutableStateOf<Int?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var sortKey by remember { mutableStateOf(SortKey.NAME) }
    var desc by remember { mutableStateOf(false) }
    var showHidden by remember { mutableStateOf(false) }
    var pct by remember { mutableIntStateOf(-1) }
    val working = str(R.string.files_working)
    val searching = str(R.string.files_searching)

    LaunchedEffect(Unit) { mp.refreshVolumes() }
    // a volume that went away (USB pulled) takes the browser back to the list
    LaunchedEffect(vols) { val d = dir; if (d != null && vols.owning(d.path) == null) dir = null }
    LaunchedEffect(dir) { selected = emptySet(); selecting = false; results = null }
    LaunchedEffect(dir, reload, sortKey, desc, showHidden) {
        val d = dir
        val l = d?.let { withContext(Dispatchers.IO) { it.listFiles() } }
        denied = d != null && l == null
        entries = if (l == null) emptyList() else withContext(Dispatchers.IO) { sortEntries(l.filter { showHidden || !it.name.startsWith('.') }, sortKey, desc) }
    }

    fun launchOp(block: suspend () -> Int) {
        job = scope.launch {
            busy = working; msg = null; pct = -1
            try { msg = withContext(Dispatchers.IO) { block() }.takeIf { it != 0 } } finally { busy = null; pct = -1; reload++ }
        }
    }

    val cur = dir
    val vol = cur?.let { vols.owning(it.path) }
    val title = if (cur == null) str(R.string.app_files) else (vol?.let { volName(it) } ?: "") + cur.path.removePrefix(vol?.dir?.path ?: "")
    val picked = (results ?: entries).filter { it.path in selected }
    NativeFrame(vm, str(R.string.app_files), actions = {
        if (cur != null) GlyphButton(G.UP, TextHi, { dir = if (vol?.dir?.path == cur.path) null else cur.parentFile })
    }) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Txt(title, 15, TextLo, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
                if (cur != null) Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    if (selecting) {
                        Chip(str(R.string.files_selected, picked.size), true, accent, icon = G.CHECK) { selecting = false; selected = emptySet() }
                        if (picked.isNotEmpty()) {
                            Chip(str(R.string.files_copy), false, accent) { clip = picked; clipMove = false; selecting = false; selected = emptySet() }
                            Chip(str(R.string.files_cut), false, accent) { clip = picked; clipMove = true; selecting = false; selected = emptySet() }
                            Chip(str(R.string.files_delete), false, accent, icon = G.TRASH) { dialog = FileDialog.Delete(picked) }
                            if (picked.size == 1) Chip(str(R.string.files_rename), false, accent) { dialog = FileDialog.Rename(picked[0]) }
                        }
                    } else {
                        Chip(str(R.string.files_select), false, accent, icon = G.CHECK) { selecting = true }
                        Chip(str(R.string.files_new_folder), false, accent, icon = G.FOLDER) { dialog = FileDialog.NewFolder }
                        Chip(str(R.string.files_search), results != null, accent) { if (results != null) results = null else dialog = FileDialog.Search }
                        Chip(str(sortKey.label), false, accent, icon = if (desc) G.DOWN else G.UP) {
                            if (desc) { desc = false; sortKey = SortKey.entries[(sortKey.ordinal + 1) % SortKey.entries.size] } else desc = true
                        }
                        Chip(str(R.string.files_hidden), showHidden, accent, icon = if (showHidden) G.EYE else G.EYE_OFF) { showHidden = !showHidden }
                        if (clip.isNotEmpty()) {
                            Chip(str(R.string.files_paste) + " (" + clip.size + ")", true, accent) {
                                val items = clip; val mv = clipMove
                                launchOp { FileOps.paste(ctx, items, cur, mv) { pct = it } }
                                clip = emptyList()
                            }
                        }
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    val rows: List<File> = results ?: entries
                    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (cur == null) items(vols, key = { it.dir.path }) { v ->
                            FileRow(volName(v), "", G.FOLDER, false, false, accent, { dir = v.dir }, { })
                        }
                        items(rows, key = { it.path }) { f ->
                            val audio = f.isAudio()
                            val playing = audio && ms.track?.path == f.path
                            val on = f.path in selected
                            val sub = when {
                                results != null -> f.parent.orEmpty()
                                f.isFile -> Formatter.formatShortFileSize(ctx, f.length()) + " · " + fmtDate(ctx, f.lastModified())
                                else -> fmtDate(ctx, f.lastModified())
                            }
                            FileRow(f.name, sub, if (f.isDirectory) G.FOLDER else if (audio) G.MUSIC else G.DATA, playing, on, accent, {
                                when {
                                    selecting -> selected = if (on) selected - f.path else selected + f.path
                                    f.isDirectory -> dir = f
                                    audio -> {
                                        val q = rows.filter { it.isAudio() }
                                        mp.play(q.map { Track(Uri.fromFile(it), it.nameWithoutExtension, "", it.parentFile?.name.orEmpty(), it.path) }, q.indexOf(f))
                                    }
                                    else -> msg = openFile(ctx, f).takeIf { it != 0 }
                                }
                            }, { selecting = true; selected = selected + f.path })
                        }
                    }
                    if (denied) Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        Txt(str(R.string.files_denied), 16, TextLo, maxLines = 4, align = TextAlign.Center)
                        StorageAccess(vm, accent)
                    }
                    else if (cur != null && results == null && entries.isEmpty()) Txt(str(R.string.files_empty), 16, TextLo, modifier = Modifier.align(Alignment.Center))
                    else if (results?.isEmpty() == true) Txt(str(R.string.files_no_results), 16, TextLo, modifier = Modifier.align(Alignment.Center))
                    else if (cur == null && vols.isEmpty()) Txt(str(R.string.music_empty), 16, TextLo, modifier = Modifier.align(Alignment.Center))
                }
                busy?.let { b ->
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { Txt(if (pct >= 0) str(R.string.files_working_pct, pct) else b, 16, TextLo) }
                        Chip(str(R.string.files_cancel), false, accent) { job?.cancel() }
                    }
                }
                msg?.let { Txt(str(it), 15, Warn, maxLines = 2, modifier = Modifier.padding(top = 8.dp)) }
                ms.track?.let { t ->
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(14.dp)).background(Surface2).padding(horizontal = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                        Glyph(G.MUSIC, accent, 26.dp)
                        Box(Modifier.weight(1f).clickable { vm.screen = NativeApp.MUSIC }) { Txt(t.title, 17) }
                        GlyphButton(G.PREV, TextHi, { mp.previous() }, size = 48.dp, glyph = 26.dp)
                        GlyphButton(if (ms.playing) G.PAUSE else G.PLAY, accent, { mp.toggle() }, size = 48.dp, glyph = 26.dp)
                        GlyphButton(G.NEXT, TextHi, { mp.next() }, size = 48.dp, glyph = 26.dp)
                    }
                }
            }
            when (val d = dialog) {
                is FileDialog.Rename -> TextPrompt(accent, str(R.string.files_rename), d.f.name, { n -> dialog = null; launchOp { FileOps.rename(ctx, d.f, n) } }, { dialog = null })
                FileDialog.NewFolder -> TextPrompt(accent, str(R.string.files_new_folder), "", { n -> dialog = null; cur?.let { p -> launchOp { FileOps.mkdir(p, n) } } }, { dialog = null })
                FileDialog.Search -> TextPrompt(accent, str(R.string.files_search), "", { q ->
                    dialog = null
                    cur?.let { root ->
                        job = scope.launch {
                            busy = searching; msg = null
                            try { results = withContext(Dispatchers.IO) { FileOps.search(root, q) } } finally { busy = null }
                        }
                    }
                }, { dialog = null })
                is FileDialog.Delete -> DialogCard(accent, str(R.string.files_confirm_delete, d.files.size)) {
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp, Alignment.End)) {
                        Chip(str(R.string.files_cancel), false, accent) { dialog = null }
                        Chip(str(R.string.files_delete), true, accent, icon = G.TRASH) { dialog = null; selected = emptySet(); selecting = false; launchOp { FileOps.delete(ctx, d.files) } }
                    }
                }
                null -> Unit
            }
        }
    }
}

@Composable
private fun FileRow(name: String, sub: String, glyph: G, playing: Boolean, picked: Boolean, accent: Color, onClick: () -> Unit, onLong: () -> Unit) {
    val hot = playing || picked
    Row(
        Modifier.fillMaxWidth().height(60.dp).clip(RoundedCornerShape(12.dp)).background(if (hot) accent else Surface2).androidxCombined(onClick, onLong).padding(horizontal = 14.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        val tint = if (hot) onAccent(accent) else if (glyph == G.FOLDER) accent else TextLo
        Glyph(if (picked) G.CHECK else glyph, tint, 28.dp)
        Box(Modifier.weight(1f)) { Txt(name, 18, if (hot) onAccent(accent) else TextHi) }
        if (sub.isNotEmpty()) Txt(sub, 13, if (hot) onAccent(accent) else TextLo)
    }
}
