package com.pasq96.headunit.ui

import com.pasq96.headunit.LauncherHub
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pasq96.headunit.R
import com.pasq96.headunit.media.SourceKind
import com.pasq96.headunit.media.Volume

/** Common shell of the built-in app screens: full screen, title row with optional actions and close. */
@Composable
internal fun NativeFrame(vm: LauncherHub, title: String, actions: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(Bg).swallowTaps().padding(horizontal = 28.dp, vertical = 18.dp)) {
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
internal fun PlayerCard(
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
internal fun PlayButton(playing: Boolean, accent: Color, onClick: () -> Unit) =
    Box(Modifier.size(80.dp).clip(CircleShape).background(accent).clickable(onClick = onClick), Alignment.Center) {
        Glyph(if (playing) G.PAUSE else G.PLAY, onAccent(accent), 44.dp)
    }

/** Storage access prompts: the runtime read permission, and the all-files switch in system settings. */
@Composable
internal fun StorageAccess(vm: LauncherHub, accent: Color) {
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
internal fun volName(v: Volume): String = when (v.kind) {
    SourceKind.HD -> str(R.string.files_hd)
    SourceKind.SD -> str(R.string.files_sd)
    SourceKind.USB -> v.label.ifBlank { str(R.string.files_usb_stick) }
}
