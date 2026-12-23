package com.pasq96.headunit.ui

import com.pasq96.headunit.LauncherHub
import com.pasq96.headunit.data.SOURCE_RADIO
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import java.util.Locale
import java.util.Date
import java.text.SimpleDateFormat
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pasq96.headunit.R
import com.pasq96.headunit.data.accentArgb
import com.pasq96.headunit.data.AppInfo
import com.pasq96.headunit.data.DockPos
import com.pasq96.headunit.data.MediaMode
import com.pasq96.headunit.data.Panels
import com.pasq96.headunit.data.Prefs
import com.pasq96.headunit.embed.Embedder
import com.pasq96.headunit.tools.CarTools
import com.pasq96.headunit.tools.Links
import kotlinx.coroutines.launch

// ---- dock ----

@Composable
internal fun DockLayer(hub: LauncherHub) = HeadUnitTheme(hub) {
    val p by hub.prefs.collectAsStateWithLifecycle()
    val apps by hub.apps.collectAsStateWithLifecycle()
    Dock(hub, p, apps, accentColor(p.accentArgb))
}

/** Swipe distance that reveals a hidden dock. */
private const val SWIPE_PX = 36f

/** Invisible edge zone: a swipe towards the screen brings the dock back (no tab is drawn over full-screen apps). */
@Composable
internal fun DockHandle(vertical: Boolean, inward: Int, onReveal: () -> Unit) {
    val reveal by rememberUpdatedState(onReveal)
    var pulled by remember { mutableFloatStateOf(0f) }
    Box(
        Modifier.fillMaxSize().pointerInput(vertical, inward) {
            detectDragGestures(onDragStart = { pulled = 0f }) { c, d ->
                c.consume()
                val before = pulled
                pulled += if (vertical) d.x * inward else -d.y   // towards the screen: up for a bottom dock
                if (before < SWIPE_PX && pulled >= SWIPE_PX) reveal()
            }
        },
    )
}

internal fun dockSize(p: Prefs): Modifier =
    if (p.dock != DockPos.BOTTOM) Modifier.width(p.dockDp.dp).fillMaxHeight() else Modifier.height(p.dockDp.dp).fillMaxWidth()

private val DOCK_SHORTCUTS = listOf(NativeApp.PHONE, NativeApp.MUSIC, NativeApp.BT)

@Composable
internal fun Dock(vm: LauncherHub, p: Prefs, apps: List<AppInfo>, accent: Color) {
    val vertical = p.dock != DockPos.BOTTOM
    val pinned = remember(apps, p.pinned) { p.pinned.mapNotNull { pkg -> apps.firstOrNull { it.pkg == pkg } } }
    val edge = Outline
    // a hairline on the side that faces the panels
    val mod = dockSize(p).background(Surface).drawBehind {
        val t = 1.dp.toPx()
        when (p.dock) {
            DockPos.BOTTOM -> drawRect(edge, size = Size(size.width, t))
            DockPos.LEFT -> drawRect(edge, Offset(size.width - t, 0f), Size(t, size.height))
            DockPos.RIGHT -> drawRect(edge, size = Size(t, size.height))
        }
    }
    val icon: @Composable (AppInfo) -> Unit = { a -> DockIcon(a, a.pkg == p.navPkg || a.pkg == p.mediaPkg, p.iconDp, p.dockLabels && (p.dock != com.pasq96.headunit.data.DockPos.BOTTOM || p.dockDp >= p.iconDp + 40), vm, accent) }
    val buttons: @Composable () -> Unit = {
        GlyphButton(when (p.panels) { Panels.BOTH -> G.SPLIT; Panels.NAV -> G.SOLO_L; Panels.MEDIA -> G.SOLO_R }, TextHi, { vm.cyclePanels() })
        GlyphButton(G.GEAR, TextHi, { vm.settings = !vm.settings; vm.drawer = false }, desc = str(R.string.settings_title))
        Box(Modifier.clip(RoundedCornerShape(Rad.m)).background(accent.copy(alpha = 0.16f))) {
            GlyphButton(G.GRID, accent, { vm.drawer = !vm.drawer }, glyph = Ico.l, desc = str(R.string.drawer_title))
        }
    }
    if (vertical) {
        Column(mod.padding(vertical = Sp.s), Arrangement.spacedBy(Sp.s), Alignment.CenterHorizontally) {
            ClockBlock(p, vertical = true, vm, accent)
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Sp.s), horizontalAlignment = Alignment.CenterHorizontally) { items(pinned, key = { it.pkg }) { icon(it) } }
            if (p.dockMedia) DockMedia(vm, p, accent, vertical = true)
            buttons()
        }
    } else {
        Row(mod.padding(horizontal = Sp.m), Arrangement.spacedBy(Sp.s), Alignment.CenterVertically) {
            LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(Sp.s), verticalAlignment = Alignment.CenterVertically) {
                // nothing pinned yet: the screens used while driving are one tap away instead of a dead strip
                if (p.pinned.isEmpty()) items(DOCK_SHORTCUTS) { a -> GlyphButton(a.glyph, TextHi, { vm.screen = a }, desc = str(a.label)) }
                else items(pinned, key = { it.pkg }) { icon(it) }
            }
            if (p.dockMedia) DockMedia(vm, p, accent, vertical = false)
            buttons()
            ClockBlock(p, vertical = false, vm, accent)
        }
    }
}

/**
 * Mini transport in the dock, only while the home media panel is out of sight (navigator or another app in front,
 * maps-only layout): radio while it is audible, otherwise the active media session.
 */
@Composable
private fun DockMedia(vm: LauncherHub, p: Prefs, accent: Color, vertical: Boolean) {
    if (vm.homeVisible && p.panels != Panels.NAV && p.mediaMode != MediaMode.EMBED && !vm.hasOverlay()) return
    val np by vm.media.state.collectAsStateWithLifecycle()
    val r by vm.radio.state.collectAsStateWithLifecycle()
    // a radio muted from here stays in the dock (with PLAY) until something else starts
    val radio = (r.live && !r.muted) || (r.muted && !np.playing && p.lastSource == SOURCE_RADIO)
    if (!radio && (np.pkg == null || np.title == null)) return
    val playing = if (radio) !r.muted else np.playing
    val toggle = { if (radio) vm.radio.toggleMute() else vm.media.playPause() }
    val play: @Composable () -> Unit = {
        GlyphButton(if (!playing) G.PLAY else if (radio) G.STOP else G.PAUSE, accent, toggle)
    }
    if (vertical) { play(); return }
    Row(Modifier.card(Rad.m, Surface2).padding(start = Sp.s), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(DockTitleW).height(Sp.touch).clickable { if (radio) vm.radioScreen = true else vm.openNative(if (np.pkg == vm.media.btState.value.pkg) NativeApp.BT else NativeApp.MUSIC) }, Arrangement.Center) {
            Txt(if (radio) r.ps ?: fmtFreq(r.freqKhz, unit = true) else np.title.orEmpty(), T.bodyStrong)
            Txt(if (radio) fmtFreq(r.freqKhz, unit = true) else np.artist.orEmpty(), T.caption, TextLo)
        }
        GlyphButton(G.PREV, TextHi, { if (radio) vm.steerRadio(false) else vm.media.previous() }, glyph = Ico.m)
        play()
        GlyphButton(G.NEXT, TextHi, { if (radio) vm.steerRadio(true) else vm.media.next() }, glyph = Ico.m)
    }
}

private val DockTitleW = 132.dp

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun DockIcon(a: AppInfo, role: Boolean, iconDp: Int, labels: Boolean, vm: LauncherHub, accent: Color) {
    val ctx = LocalContext.current
    Column(
        Modifier.clip(RoundedCornerShape(Rad.s))
            .androidxCombined(onClick = { vm.recordUse(a.pkg); Embedder.launch(ctx, a.pkg, vm.boundsFor(a.pkg)) }, onLong = { vm.menuApp = a })
            // the navigator and the player carry a small accent mark under the icon
            .drawBehind { if (role) drawRoundRect(accent, Offset(size.width / 2 - 9.dp.toPx(), size.height - 3.dp.toPx()), Size(18.dp.toPx(), 3.dp.toPx()), CornerRadius(2.dp.toPx())) }
            .padding(Sp.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(a.icon, a.label, Modifier.size(iconDp.dp))
        if (labels) Txt(a.label, T.caption, TextLo, modifier = Modifier.width(iconDp.dp + Sp.s), align = TextAlign.Center)
    }
}

@Composable
private fun ClockBlock(p: Prefs, vertical: Boolean, vm: LauncherHub, accent: Color) {
    val ctx = LocalContext.current
    val time by remember(p.clock24h) { CarTools.clock(ctx, p.clock24h) }.collectAsStateWithLifecycle("")
    // time ticks every minute, which is also when the date can change
    val date = remember(time, p.lang) { SimpleDateFormat("EEE d MMM", Locale.forLanguageTag(p.lang.tag)).format(Date()) }
    val icons: @Composable () -> Unit = {
        val l by remember { CarTools.links(ctx) }.collectAsStateWithLifecycle(Links(false, false, false))
        val off = TextLo.copy(alpha = 0.5f)
        if (p.showWifi) Glyph(G.WIFI, if (l.wifi) Ok else off, Ico.s)
        if (p.showWifi && l.hotspot) Glyph(G.HOTSPOT, accent, Ico.s)
        if (p.showBt) Glyph(G.BT, if (l.bluetooth) Info else off, Ico.s)
    }
    val narrow = vertical && p.dockDp < 96      // "23:59" at headline size needs the whole width
    val clock: @Composable () -> Unit = {
        Column(Modifier.clickable { vm.clockScreen = true }.padding(vertical = Sp.xs), horizontalAlignment = Alignment.CenterHorizontally) {
            Txt(time, if (narrow) T.value else T.headline)
            if (p.showDate) Txt(date, T.caption, TextLo)
        }
    }
    if (vertical) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            clock()
            if (p.showWifi || p.showBt) Row(Modifier.padding(top = Sp.xs), Arrangement.spacedBy(Sp.s)) { icons() }
        }
    } else {
        Row(Modifier.padding(horizontal = Sp.s), Arrangement.spacedBy(Sp.m), Alignment.CenterVertically) {
            if (p.showWifi || p.showBt) Column(verticalArrangement = Arrangement.spacedBy(Sp.xs), horizontalAlignment = Alignment.CenterHorizontally) { icons() }
            clock()
        }
    }
}
