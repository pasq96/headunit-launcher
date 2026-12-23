package com.pasq96.headunit.ui

import com.pasq96.headunit.LauncherHub
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pasq96.headunit.R
import com.pasq96.headunit.media.Lrc
import com.pasq96.headunit.media.REPEAT_OFF
import com.pasq96.headunit.media.REPEAT_ONE
import com.pasq96.headunit.media.Track
import com.pasq96.headunit.media.Volume
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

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
    WhileStarted { while (true) { pos = mp.position(); dur = mp.duration(); delay(500) } }
    LaunchedEffect(vols) { if (srcDir != null && vols.none { it.dir.path == srcDir }) srcDir = null }
    val labels = vols.associate { it.dir.path to volName(it) }
    val inSrc = remember(lib, srcDir) { val d = srcDir; if (d == null) lib else lib.filter { it.path.startsWith("$d/") } }
    val list = remember(tab, inSrc, favs, recents, folder, vols, srcDir, labels) {
        fun pick(uris: List<String>): MusicList {
            val byUri = inSrc.associateBy { it.uri.toString() }
            return MusicList(emptyList(), uris.mapNotNull(byUri::get))
        }
        when (tab) {
            1 -> pick(favs)
            2 -> pick(recents)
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
                    items(list.dirs, key = { "d:" + it.first }, contentType = { "dir" }) { (path, label) ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Surface2).clickable { folder = path }.padding(horizontal = 12.dp, vertical = 10.dp),
                            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                        ) {
                            Glyph(G.FOLDER, accent, 26.dp)
                            Txt(label, 18)
                        }
                    }
                    itemsIndexed(list.tracks, key = { _, tr -> tr.uri.toString() }, contentType = { _, _ -> "track" }) { i, tr ->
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
