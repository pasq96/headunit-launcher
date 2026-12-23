package com.pasq96.headunit.ui

import com.pasq96.headunit.LauncherHub
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.IntOffset
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.animation.core.Animatable
import kotlin.math.roundToInt
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.offset
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.key
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextLayoutResult
import com.pasq96.headunit.radio.FreqInput
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pasq96.headunit.R
import com.pasq96.headunit.radio.Band
import com.pasq96.headunit.radio.RadioFavorite
import java.math.BigDecimal
import java.math.RoundingMode

/** 97500 → "97.50" (FM always shows two decimals, as the stock radio does); AM stays in kHz. */
internal fun fmtFreq(khz: Int, unit: Boolean): String {
    if (khz <= 0) return "--.-"
    if (khz < 2000) return if (unit) "$khz kHz" else "$khz"
    val mhz = BigDecimal(khz).movePointLeft(3).setScale(2, RoundingMode.HALF_UP)
    return if (unit) "$mhz MHz" else mhz.toPlainString()
}


@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RadioPanel(vm: LauncherHub, accent: Color, modifier: Modifier) {
    val r by vm.radio.state.collectAsStateWithLifecycle()
    val p by vm.prefs.collectAsStateWithLifecycle()
    val am = r.band.am
    val live = r.live && !r.muted
    // the radio's own memory when it reports one, otherwise the launcher's list: show the page holding the tuned station
    val saved = r.stockPresets.take(p.presetCount).ifEmpty { p.presets.take(p.presetCount).filter { it > 0 } }

    // Tile = glance view: frequency, station name, a row of memories and the transport. The rest is in the full section (tap).
    BoxWithConstraints(modifier) {
    val fit = ((maxWidth - Sp.m * 2 + Sp.s) / (QuickW + Sp.s)).toInt().coerceIn(2, QUICK_PRESETS)
    val freqSize = if (maxWidth < NarrowTile) 36 else 52
    val page = saved.chunked(fit).let { pages -> pages.firstOrNull { r.freqKhz in it } ?: pages.firstOrNull().orEmpty() }
    Column(
        Modifier.fillMaxSize().card().drawBehind { drawRect(Brush.verticalGradient(listOf(accent.copy(alpha = if (live) 0.24f else 0.08f), Color.Transparent), endY = size.height * 0.7f)) }.padding(Sp.m),
        Arrangement.spacedBy(Sp.s),
    ) {
        Column(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(Rad.s)).clickable { vm.radioScreen = true }, Arrangement.Center, Alignment.CenterHorizontally) {
            Txt(if (am) "AM" else "FM", T.section, TextLo, align = TextAlign.Center)
            Txt(fmtFreq(r.freqKhz, unit = true), freqSize, bold = true, align = TextAlign.Center)
            Txt(r.ps ?: "", 26, accent, bold = true, align = TextAlign.Center)
            // Radio text scrolls only when wider than the panel.
            // a new text restarts the scroll; it stops after a few passes instead of animating for as long as the launcher is visible
            key(r.rt) {
                BasicText(
                    r.rt ?: "", Modifier.fillMaxWidth().padding(top = Sp.xs).basicMarquee(iterations = MARQUEE_PASSES),
                    TextStyle(color = TextLo, fontSize = 17.sp, textAlign = TextAlign.Center), softWrap = false, maxLines = 1,
                )
            }
            if (!r.connected) Txt(str(R.string.radio_no_data), T.caption, Warn, align = TextAlign.Center, maxLines = 2, modifier = Modifier.padding(top = Sp.s))
        }
        if (page.isNotEmpty()) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Sp.s)) {
            page.forEach { f ->
                val on = f == r.freqKhz
                Box(Modifier.weight(1f).height(Sp.touch).card(Rad.s, if (on) accent else Surface2).clickable { vm.radio.setFrequency(f) }, Alignment.Center) {
                    Txt(fmtFreq(f, unit = false), T.bodyStrong, if (on) onAccent(accent) else TextHi)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Sp.s)) {
            RadioBtn(Modifier.weight(1f), false, accent, { vm.radio.seekDown() }) { Glyph(G.SEEK_DOWN, TextHi, Ico.l) }
            RadioBtn(Modifier.weight(1f), true, accent, { vm.radio.toggleMute() }) { Glyph(if (r.muted) G.PLAY else G.STOP, onAccent(accent), Ico.l) }
            RadioBtn(Modifier.weight(1f), false, accent, { vm.radio.seekUp() }) { Glyph(G.SEEK_UP, TextHi, Ico.l) }
        }
    }
    }
}

private const val QUICK_PRESETS = 4
private val QuickW = 60.dp            // narrowest memory button that still shows "107.90"
private val NarrowTile = 310.dp
private const val MARQUEE_PASSES = 3

private enum class RadioOverlay { NONE, KEYPAD, PTY }

/** Full radio section, opened from the radio tile: same data as the tile at full size, plus the shortcut to the stock app. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RadioScreen(vm: LauncherHub, accent: Color) {
    val r by vm.radio.state.collectAsStateWithLifecycle()
    val p by vm.prefs.collectAsStateWithLifecycle()
    val tune = vm.radio.canTune
    val am = r.band.am
    val favs by vm.radio.favorites.collectAsStateWithLifecycle()
    var overlay by remember { mutableStateOf(RadioOverlay.NONE) }
    var favTab by remember { mutableStateOf(false) }
    val ptyList = str(R.string.radio_pty_list)
    val ptyNames = remember(ptyList) { ptyList.split('|') }
    val step = if (am) p.amStepKhz else p.fmStepKhz
    val close = { vm.radioScreen = false }
    val drawerW = 280.dp
    val drawerPx = with(LocalDensity.current) { drawerW.toPx() + 8.dp.toPx() }
    val prog = remember { Animatable(0f) }          // 0 = hidden, 1 = shown; follows the finger while dragging
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { vm.radio.resume() }
    val settle = { to: Float -> scope.launch { prog.animateTo(to, tween(240)) }; Unit }
    // read through derivedStateOf: the screen recomposes when the drawer crosses half way, not on every animation frame
    val open by remember { derivedStateOf { prog.value > 0.5f } }
    Box(Modifier.fillMaxSize().background(Bg)) {
    // the radio's own memory when it reports one (like the stock app), otherwise the launcher's own list
    val stock = r.stockPresets.take(p.presetCount)
    Row(Modifier.fillMaxSize().padding(start = 24.dp, top = 24.dp, end = 24.dp, bottom = 24.dp).pointerInput(Unit) { detectTapGestures { if (prog.value > 0.5f) settle(0f) } }, Arrangement.spacedBy(20.dp)) {
    Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            if (tune) r.bands.forEach { b -> Chip(b.label, r.band == b, accent, height = 56.dp) { vm.radio.setBand(b) } }
            else Chip(if (am) "AM" else "FM", true, accent, height = 56.dp) { vm.radio.toggleBand() }
            Box(Modifier.width(14.dp))
            Chip("ST", r.stereoOn, accent, height = 56.dp) { vm.radio.toggleStereo() }
            if (tune) {
                Chip("LOC", r.loc, accent, height = 56.dp) { vm.radio.toggleLoc() }
                Chip("AF", r.af, accent, height = 56.dp) { vm.radio.toggleAf() }
                Chip("TA", r.ta, accent, height = 56.dp) { vm.radio.toggleTa() }
            }
            Box(Modifier.weight(1f))
            GlyphButton(G.RADIO, TextHi, { close(); vm.radio.openStockApp() }, glyph = 30.dp)
            GlyphButton(G.CLOSE, TextHi, close)
        }
        if (r.taActive) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Warn.copy(alpha = 0.22f)).padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Glyph(G.WARN, Warn, 28.dp)
            Box(Modifier.weight(1f)) { Txt(str(R.string.radio_traffic), 18, Warn, bold = true) }
            Chip(str(R.string.radio_traffic_cancel), false, accent, height = 40.dp) { vm.radio.cancelTa() }
        }
        Column(Modifier.fillMaxWidth().weight(1f), Arrangement.Center, Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Txt(fmtFreq(r.freqKhz, unit = false), 104, bold = true, align = TextAlign.Center)
                Txt(if (am) "kHz" else "MHz", 30, TextLo, bold = true, modifier = Modifier.padding(bottom = 18.dp))
            }
            Txt(r.ps ?: "", 34, accent, bold = true, align = TextAlign.Center)
            key(r.rt) {
                BasicText(
                    r.rt ?: "", Modifier.fillMaxWidth().padding(top = 6.dp).basicMarquee(iterations = MARQUEE_PASSES),
                    TextStyle(color = TextLo, fontSize = 20.sp, textAlign = TextAlign.Center), softWrap = false, maxLines = 1,
                )
            }
            if (tune && (r.tp || r.pty > 0)) Txt(listOfNotNull(if (r.tp) "TP" else null, ptyNames.getOrNull(r.pty)?.takeIf { r.pty > 0 }).joinToString("  ·  "), 18, TextLo, bold = true, align = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
            if (!r.connected) Txt(str(R.string.radio_no_data), 14, Warn, align = TextAlign.Center, maxLines = 2, modifier = Modifier.padding(top = 8.dp))
        }
        if (tune) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            val isFav = favs.any { it.khz == r.freqKhz }
            Chip("★", isFav, accent, height = 48.dp) { if (r.freqKhz > 0) vm.radio.toggleFavorite(r.freqKhz) }
            Chip(str(R.string.radio_freq_enter), false, accent, height = 48.dp) { overlay = RadioOverlay.KEYPAD }
            Box(Modifier.width(14.dp))
            Chip("RDS", r.rds, accent, height = 48.dp) { vm.radio.toggleRds() }
            Chip(if (r.pty > 0) ptyNames.getOrElse(r.pty) { str(R.string.radio_pty) } else str(R.string.radio_pty), r.pty > 0, accent, height = 48.dp) { overlay = RadioOverlay.PTY }
            Chip("TP", r.tp, accent, height = 48.dp) {}
            Chip(str(R.string.radio_ta_overlay), r.taOverlay, accent, height = 48.dp) { vm.radio.setTaOverlay(!r.taOverlay) }
        }
        val marks = remember(stock, p.presets) { stock.ifEmpty { p.presets.filter { it > 0 } } }
        if (tune) TunerBar(r.freqKhz, r.band, step, accent, marks) { vm.radio.setFrequency(it) } else PositionBar(r.freqKhz, r.band, accent)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
            RadioBtn(Modifier.weight(1f), false, accent, { vm.radio.seekDown() }) { Glyph(G.SEEK_DOWN, TextHi, 44.dp) }
            if (tune) {
                RadioBtn(Modifier.weight(1f), false, accent, { vm.radio.step(false, step) }) { Glyph(G.STEP_DOWN, TextHi, 40.dp) }
                // play / stop: always the accent colour and wider, so it cannot be mistaken for the grey step arrows
                RadioBtn(Modifier.weight(1.4f), true, accent, { vm.radio.toggleMute() }) { Glyph(if (r.muted) G.PLAY else G.STOP, onAccent(accent), 44.dp) }
                RadioBtn(Modifier.weight(1f), r.scanning, accent, { if (r.scanning) vm.radio.stopSeek() else vm.radio.autoScan() }) { Txt(if (r.scanning) "■" else "AS", 20, if (r.scanning) onAccent(accent) else TextHi, bold = true) }
                RadioBtn(Modifier.weight(1f), false, accent, { if (r.scanning) vm.radio.stopSeek() else vm.radio.previewScan() }) { Txt("PS", 20, TextHi, bold = true) }
                RadioBtn(Modifier.weight(1f), false, accent, { vm.radio.step(true, step) }) { Glyph(G.STEP_UP, TextHi, 40.dp) }
            }
            RadioBtn(Modifier.weight(1f), false, accent, { vm.radio.seekUp() }) { Glyph(G.SEEK_UP, TextHi, 44.dp) }
        }
    }
    }
    // slide-out saved stations: pull the tab (or tap it) to show, tap the radio or pull back to hide
    Row(
        Modifier.align(Alignment.CenterStart).offset { IntOffset((-(1f - prog.value) * drawerPx).roundToInt(), 0) }.fillMaxHeight().padding(vertical = 16.dp).padding(start = 8.dp)
            .pointerInput(Unit) {
                detectHorizontalDragGestures(onDragEnd = { settle(if (prog.value > 0.5f) 1f else 0f) }, onDragCancel = { settle(if (prog.value > 0.5f) 1f else 0f) }) { c, d ->
                    c.consume(); scope.launch { prog.snapTo((prog.value + d / drawerPx).coerceIn(0f, 1f)) }
                }
            },
    ) {
        val list = remember(stock, p.presets, p.presetCount) {
            if (stock.isNotEmpty()) stock.mapIndexed { i, f -> i to f }
            else p.presets.withIndex().filter { it.index < p.presetCount && it.value > 0 }.map { it.index to it.value }
        }
        Column(Modifier.width(drawerW).fillMaxHeight().clip(RoundedCornerShape(18.dp)).background(Surface).padding(12.dp), Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                Chip(str(R.string.radio_memories), !favTab, accent, height = 40.dp) { favTab = false }
                Chip(str(R.string.radio_favorites), favTab, accent, height = 40.dp) { favTab = true }
            }
            if (favTab) FavoriteColumn(
                favs, r.freqKhz, accent, Modifier.weight(1f), { vm.radio.setFrequency(it) }, { f, n -> vm.radio.renameFavorite(f, n) }, { vm.radio.toggleFavorite(it) },
                if (r.freqKhz > 0 && favs.none { it.khz == r.freqKhz }) ({ vm.radio.toggleFavorite(r.freqKhz) }) else null,
            ) else PresetColumn(list, r.freqKhz, accent, Modifier.weight(1f), if (stock.isEmpty()) ({ vm.saveCurrentPreset() }) else null, { vm.radio.setFrequency(it) }, if (stock.isEmpty()) ({ vm.clearPreset(it) }) else null)
        }
        Box(
            Modifier.align(Alignment.CenterVertically).width(40.dp).height(104.dp).clip(RoundedCornerShape(topEnd = 16.dp, bottomEnd = 16.dp)).background(if (open) accent else Surface)
                .clickable { settle(if (prog.value > 0.5f) 0f else 1f) },
            Alignment.Center,
        ) { Glyph(if (open) G.CHEV_L else G.CHEV_R, if (open) onAccent(accent) else TextHi, 30.dp) }
    }
    when (overlay) {
        RadioOverlay.KEYPAD -> FreqKeypad(accent, am, { overlay = RadioOverlay.NONE; vm.radio.setFrequency(it) }, { overlay = RadioOverlay.NONE })
        RadioOverlay.PTY -> PtyPicker(ptyNames, r.pty, accent, { overlay = RadioOverlay.NONE; vm.radio.setPty(it) }, { overlay = RadioOverlay.NONE })
        RadioOverlay.NONE -> {}
    }
    }
}

/** Dimmed full-screen layer with a centred card; a tap outside the card cancels. */
@Composable
private fun Scrim(onCancel: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).pointerInput(Unit) { detectTapGestures { onCancel() } }, Alignment.Center) {
        Column(Modifier.width(420.dp).clip(RoundedCornerShape(20.dp)).background(Surface).swallowTaps().padding(16.dp), Arrangement.spacedBy(10.dp), content = content)
    }
}

/** Numeric frequency entry: "97.5", "975", "9750" (FM) or "1008" (AM), parsed by [FreqInput] with the current band as tie-break. */
@Composable
private fun FreqKeypad(accent: Color, preferAm: Boolean, onDone: (Int) -> Unit, onCancel: () -> Unit) {
    var text by remember { mutableStateOf("") }
    val parsed = FreqInput.parse(text, preferAm)
    Scrim(onCancel) {
        Txt(str(R.string.radio_freq_enter), 16, TextLo, bold = true)
        Txt(text.ifEmpty { "--.-" }, 56, if (text.isEmpty()) TextLo else TextHi, bold = true, modifier = Modifier.fillMaxWidth(), align = TextAlign.Center)
        Txt(if (parsed != null) fmtFreq(parsed, unit = true) else if (text.isEmpty()) "" else str(R.string.radio_freq_invalid), 16, if (parsed != null) accent else Warn, bold = true, modifier = Modifier.fillMaxWidth(), align = TextAlign.Center)
        listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", ".", "0", "<").chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                row.forEach { k ->
                    Box(
                        Modifier.weight(1f).height(60.dp).clip(RoundedCornerShape(14.dp)).background(Surface2)
                            .clickable { text = if (k == "<") text.dropLast(1) else if (text.length < 7) text + k else text },
                        Alignment.Center,
                    ) { if (k == "<") Glyph(G.BACKSPACE, TextHi, 32.dp) else Txt(k, 28, TextHi, bold = true) }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            Chip(str(R.string.radio_cancel), false, accent, height = 52.dp, onClick = onCancel)
            Box(Modifier.weight(1f))
            Chip(str(R.string.radio_ok), parsed != null, accent, height = 52.dp) { if (parsed != null) onDone(parsed) }
        }
    }
}

/** RDS programme-type list; choosing one sets the seek/scan filter. */
@Composable
private fun PtyPicker(names: List<String>, current: Int, accent: Color, onPick: (Int) -> Unit, onCancel: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).pointerInput(Unit) { detectTapGestures { onCancel() } }, Alignment.Center) {
        Column(Modifier.width(420.dp).fillMaxHeight(0.85f).clip(RoundedCornerShape(20.dp)).background(Surface).swallowTaps().padding(16.dp), Arrangement.spacedBy(10.dp)) {
            Txt(str(R.string.radio_pty_title), 16, TextLo, bold = true)
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(names) { i, n ->
                    val on = i == current
                    Box(Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(12.dp)).background(if (on) accent else Surface2).clickable { onPick(i) }.padding(horizontal = 16.dp), Alignment.CenterStart) {
                        Txt(n, 18, if (on) onAccent(accent) else TextHi, bold = on)
                    }
                }
            }
        }
    }
}

/** Starred stations with an optional name: tap tunes, the pencil renames, the cross removes. */
@Composable
private fun FavoriteColumn(
    favs: List<RadioFavorite>, tuned: Int, accent: Color, modifier: Modifier, onTap: (Int) -> Unit,
    onRename: (Int, String) -> Unit, onDelete: (Int) -> Unit, onAdd: (() -> Unit)?,
) {
    var editing by remember { mutableStateOf<Int?>(null) }
    var draft by remember { mutableStateOf("") }
    Column(modifier, Arrangement.spacedBy(8.dp)) {
        val e = editing
        if (e != null) {
            val focus = remember { FocusRequester() }
            LaunchedEffect(e) { runCatching { focus.requestFocus() } }
            Txt(str(R.string.radio_fav_rename) + " · " + fmtFreq(e, unit = true), 16, TextLo, bold = true)
            Box(Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(14.dp)).background(Surface2).padding(horizontal = 16.dp), Alignment.CenterStart) {
                if (draft.isEmpty()) Txt(str(R.string.radio_fav_name_hint), 17, TextLo)
                BasicTextField(draft, { draft = it.take(24) }, singleLine = true, textStyle = TextStyle(color = TextHi, fontSize = 18.sp), cursorBrush = SolidColor(accent), modifier = Modifier.fillMaxWidth().focusRequester(focus))
            }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                Chip(str(R.string.radio_cancel), false, accent, height = 44.dp) { editing = null }
                Chip(str(R.string.radio_ok), true, accent, height = 44.dp) { onRename(e, draft); editing = null }
            }
            return@Column
        }
        if (onAdd != null) Box(Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(14.dp)).background(accent).clickable(onClick = onAdd), Alignment.Center) {
            Txt("★ " + str(R.string.radio_fav_add), 17, onAccent(accent), bold = true)
        }
        if (favs.isEmpty()) Txt(str(R.string.radio_fav_empty), 14, TextLo, maxLines = 4, modifier = Modifier.padding(4.dp))
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(favs, key = { it.khz }) { f ->
                val on = f.khz == tuned
                val fg = if (on) onAccent(accent) else TextHi
                Row(Modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(14.dp)).background(if (on) accent else Surface2), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).fillMaxHeight().clickable { onTap(f.khz) }.padding(start = 14.dp), Arrangement.Center) {
                        if (f.name.isNotBlank()) {
                            Txt(f.name, 20, fg, bold = true)
                            Txt(fmtFreq(f.khz, unit = true), 13, if (on) fg else TextLo)
                        } else Txt(fmtFreq(f.khz, unit = false), 26, fg, bold = true)
                    }
                    Box(Modifier.size(48.dp).clickable { editing = f.khz; draft = f.name }, Alignment.Center) { Txt("✎", 22, if (on) fg else TextLo) }
                    Box(Modifier.size(48.dp).clickable { onDelete(f.khz) }, Alignment.Center) { Glyph(G.CLOSE, if (on) fg else TextLo, 20.dp) }
                }
            }
        }
    }
}

/** Saved stations as a scrollable list: tap tunes, "Save" stores the tuned frequency, the cross removes an entry. */
@Composable
private fun PresetColumn(entries: List<Pair<Int, Int>>, tuned: Int, accent: Color, modifier: Modifier, onSave: (() -> Unit)?, onTap: (Int) -> Unit, onDelete: ((Int) -> Unit)?) {
    Column(modifier, Arrangement.spacedBy(8.dp)) {
        Txt(str(R.string.radio_presets), 16, TextLo, bold = true, modifier = Modifier.padding(start = 4.dp))
        if (onSave != null) Box(Modifier.fillMaxWidth().height(60.dp).clip(RoundedCornerShape(14.dp)).background(accent).clickable(onClick = onSave), Alignment.Center) {
            Txt("+ " + str(R.string.radio_save), 18, onAccent(accent), bold = true)
        }
        if (entries.isEmpty()) Txt(str(R.string.radio_presets_empty), 14, TextLo, maxLines = 3, modifier = Modifier.padding(4.dp))
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(entries, key = { it.first }) { (slot, f) ->
                val on = f == tuned
                Row(Modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(14.dp)).background(if (on) accent else Surface2), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).fillMaxHeight().clickable { onTap(f) }.padding(start = 16.dp), Alignment.CenterStart) {
                        Txt(fmtFreq(f, unit = false), 26, if (on) onAccent(accent) else TextHi, bold = true)
                    }
                    if (onDelete != null) Box(Modifier.size(64.dp).clickable { onDelete(slot) }, Alignment.Center) { Glyph(G.CLOSE, if (on) onAccent(accent) else TextLo, 22.dp) }
                }
            }
        }
    }
}

/** Read-only ruler like the stock one: a tick per step across the band, the needle on the tuned frequency. */
@Composable
private fun PositionBar(freqKhz: Int, band: Band, accent: Color) {
    val am = band.am
    val (lo, hi) = if (am) 522 to 1710 else 87_500 to 108_000
    val step = if (am) 9 else 100
    val f = ((freqKhz - lo).toFloat() / (hi - lo)).coerceIn(0f, 1f)
    val minor = TextLo; val major = TextHi
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        Canvas(Modifier.fillMaxWidth().height(48.dp)) {
            val n = (hi - lo) / step
            for (i in 0..n) {
                val x = size.width * i / n
                val big = i % 10 == 0
                drawLine(if (big) major else minor, Offset(x, size.height * (if (big) 0.1f else 0.4f)), Offset(x, size.height * 0.9f), if (big) 3f else 2f)
            }
            val nx = size.width * f
            drawLine(accent, Offset(nx, 0f), Offset(nx, size.height), 8f)
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.SpaceBetween) {
            Txt(fmtFreq(lo, unit = false), 12, TextLo); Txt(fmtFreq(hi, unit = false), 12, TextLo)
        }
    }
}

@Composable
private fun RadioBtn(modifier: Modifier, primary: Boolean, accent: Color, onClick: () -> Unit, content: @Composable () -> Unit) =
    Box(modifier.height(72.dp).card(Rad.m, if (primary) accent else Surface2).clickable(onClick = onClick), Alignment.Center) { content() }

/**
 * Scrollable tuning ruler: drag left to go up in frequency, right to go down. The ruler follows the finger; the new
 * frequency is sent while dragging (throttled) and once more on release. Without a finger it glides to every new
 * frequency (scan, seek), and saved stations show as dots on the scale.
 */
@Composable
private fun TunerBar(freqKhz: Int, band: Band, stepKhz: Int, accent: Color, marks: List<Int>, onTune: (Int) -> Unit) {
    val measurer = rememberTextMeasurer()
    val am = band.am
    val (lo, hi) = if (am) 522 to 1710 else 87_500 to 108_000
    var drag by remember { mutableIntStateOf(-1) }       // frequency under the finger, -1 = not dragging
    val sentAt = remember { longArrayOf(0L) }
    val tune by rememberUpdatedState(onTune)
    val glide by animateFloatAsState(freqKhz.toFloat(), tween(320), label = "tuner")
    val tick = TextLo
    // every scale label is laid out once per band: drawing (drag, glide) never touches the text layout cache again
    val labels = remember(band, measurer, tick) {
        val every = if (am) 200 else 2000
        val style = TextStyle(color = tick, fontSize = 11.sp)
        val out = ArrayList<Pair<Int, TextLayoutResult>>()
        var f = (lo + every - 1) / every * every
        while (f <= hi) { out.add(f to measurer.measure(if (am) "$f" else "${f / 1000}", style)); f += every }
        out
    }
    val needle = remember { Path() }
    val pad = with(LocalDensity.current) { 14.dp.toPx() }
    val step = stepKhz.coerceAtLeast(1)

    // the whole band is laid out edge to edge: the needle travels from one end to the other, tap or drag anywhere to tune
    fun freqAt(x: Float, w: Float): Int {
        val frac = ((x - pad) / (w - 2 * pad)).coerceIn(0f, 1f)
        return (lo + (frac * (hi - lo) / step).roundToInt() * step).coerceIn(lo, hi)
    }

    Canvas(
        Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(12.dp)).background(Surface2)
            .pointerInput(band, step) { detectTapGestures { tune(freqAt(it.x, size.width.toFloat())) } }
            .pointerInput(band, step) {
                detectHorizontalDragGestures(
                    onDragStart = { drag = freqAt(it.x, size.width.toFloat()); tune(drag); sentAt[0] = System.currentTimeMillis() },
                    onDragEnd = { if (drag >= 0) tune(drag); drag = -1 },
                    onDragCancel = { drag = -1 },
                ) { change, _ ->
                    change.consume()
                    drag = freqAt(change.position.x, size.width.toFloat())
                    val now = System.currentTimeMillis()
                    if (now - sentAt[0] > 200) { tune(drag); sentAt[0] = now }
                }
            },
    ) {
        if (freqKhz <= 0) return@Canvas
        val span = (hi - lo).toFloat()
        fun xOf(f: Float) = pad + (f - lo) / span * (size.width - 2 * pad)
        val majorEvery = if (am) 100 else 1000
        val minorEvery = if (am) 9 else 500
        var f = (lo + minorEvery - 1) / minorEvery * minorEvery
        while (f <= hi) {
            val x = xOf(f.toFloat())
            val major = f % majorEvery == 0
            val h = if (major) size.height * 0.45f else size.height * 0.22f
            drawLine(tick, Offset(x, size.height - h), Offset(x, size.height), if (major) 3f else 2f)
            f += minorEvery
        }
        labels.forEach { (lf, layout) -> drawText(layout, topLeft = Offset(xOf(lf.toFloat()) - layout.size.width / 2f, 4f)) }
        marks.forEach { m -> if (m in lo..hi) drawCircle(accent, 5f, Offset(xOf(m.toFloat()), size.height - 8f)) }
        val nx = xOf(if (drag >= 0) drag.toFloat() else glide.coerceIn(lo.toFloat(), hi.toFloat()))
        drawLine(accent, Offset(nx, 0f), Offset(nx, size.height), 4f)
        needle.rewind(); needle.moveTo(nx - 8f, 0f); needle.lineTo(nx + 8f, 0f); needle.lineTo(nx, 12f); needle.close()
        drawPath(needle, accent)
    }
}
