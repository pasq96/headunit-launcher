package com.pasq96.headunit.ui

import com.pasq96.headunit.LauncherHub
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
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
import com.pasq96.headunit.media.Track
import com.pasq96.headunit.media.owning
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---- file manager: HD / SD / USB, copy-move-delete-rename, search; audio files play in the built-in player ----

private fun fmtDate(ctx: Context, ms: Long): String =
    DateUtils.formatDateTime(ctx, ms, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NUMERIC_DATE or DateUtils.FORMAT_SHOW_YEAR)

/** A listed file with everything a row shows, read once on the IO thread: rows never touch the disk. */
private class Entry(val file: File) {
    val path: String = file.path
    val name: String = file.name
    val isDir = file.isDirectory
    val isFile = !isDir && file.isFile
    val size = if (isFile) file.length() else 0L
    val modified = file.lastModified()
    val audio = isFile && file.extension.lowercase() in AUDIO_EXT
}

private enum class SortKey(val label: Int) { NAME(R.string.files_sort_name), SIZE(R.string.files_sort_size), DATE(R.string.files_sort_date) }

/** Folders first, then by [key]; [desc] flips the order inside each group. */
private fun sortEntries(l: List<Entry>, key: SortKey, desc: Boolean): List<Entry> {
    val by: Comparator<Entry> = when (key) {
        SortKey.NAME -> compareBy { it.name.lowercase() }
        SortKey.SIZE -> compareBy<Entry> { it.size }.thenBy { it.name.lowercase() }
        SortKey.DATE -> compareBy<Entry> { it.modified }.thenBy { it.name.lowercase() }
    }
    return l.sortedWith(compareBy<Entry> { !it.isDir }.then(if (desc) by.reversed() else by))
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
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).swallowTaps(), Alignment.Center) {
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
    var entries by remember { mutableStateOf<List<Entry>>(emptyList()) }
    var denied by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<Entry>?>(null) }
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
        entries = if (l == null) emptyList() else withContext(Dispatchers.IO) { sortEntries(l.filter { showHidden || !it.name.startsWith('.') }.map(::Entry), sortKey, desc) }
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
    val picked = (results ?: entries).filter { it.path in selected }.map { it.file }
    NativeFrame(vm, str(R.string.app_files), actions = {
        if (cur != null) GlyphButton(G.UP, TextHi, { dir = if (vol?.dir?.path == cur.path) null else cur.parentFile })
    }) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                if (cur != null) Txt(title, 15, TextLo, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
                else Box(Modifier.padding(top = Sp.m))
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
                    val rows: List<Entry> = results ?: entries
                    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (cur == null) items(vols, key = { it.dir.path }) { v ->
                            FileRow(volName(v), "", G.FOLDER, false, false, accent, { dir = v.dir }, { })
                        }
                        items(rows, key = { it.path }) { f ->
                            val audio = f.audio
                            val playing = audio && ms.track?.path == f.path
                            val on = f.path in selected
                            val sub = when {
                                results != null -> f.file.parent.orEmpty()
                                f.isFile -> Formatter.formatShortFileSize(ctx, f.size) + " · " + fmtDate(ctx, f.modified)
                                else -> fmtDate(ctx, f.modified)
                            }
                            FileRow(f.name, sub, if (f.isDir) G.FOLDER else if (audio) G.MUSIC else G.DATA, playing, on, accent, {
                                when {
                                    selecting -> selected = if (on) selected - f.path else selected + f.path
                                    f.isDir -> dir = f.file
                                    audio -> {
                                        val q = rows.filter { it.audio }
                                        mp.play(q.map { Track(Uri.fromFile(it.file), it.file.nameWithoutExtension, "", it.file.parentFile?.name.orEmpty(), it.path) }, q.indexOf(f))
                                    }
                                    else -> msg = openFile(ctx, f.file).takeIf { it != 0 }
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
                            try { results = withContext(Dispatchers.IO) { FileOps.search(root, q).map(::Entry) } } finally { busy = null }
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
