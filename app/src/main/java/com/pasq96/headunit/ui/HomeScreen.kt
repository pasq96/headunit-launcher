package com.pasq96.headunit.ui

import com.pasq96.headunit.data.SOURCE_RADIO
import android.os.SystemClock
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.runtime.mutableLongStateOf
import com.pasq96.headunit.media.NowPlaying
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Path
import androidx.compose.foundation.Canvas
import android.graphics.Rect
import androidx.compose.foundation.Image
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import java.util.Locale
import java.util.Date
import java.text.SimpleDateFormat
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pasq96.headunit.R
import com.pasq96.headunit.data.accentArgb
import com.pasq96.headunit.data.AppInfo
import com.pasq96.headunit.data.DockPos
import com.pasq96.headunit.data.K
import com.pasq96.headunit.data.MediaMode
import com.pasq96.headunit.data.Panels
import com.pasq96.headunit.data.Prefs
import com.pasq96.headunit.data.SettingsStore
import com.pasq96.headunit.embed.Embedder
import com.pasq96.headunit.tools.CarTools
import com.pasq96.headunit.tools.Links
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
fun HomeScreen(vm: LauncherHub) = HeadUnitTheme(vm) { HomeContent(vm) }

@Composable
private fun HomeContent(vm: LauncherHub) {
    val p by vm.prefs.collectAsStateWithLifecycle()
    val apps by vm.apps.collectAsStateWithLifecycle()
    val accent = accentColor(p.accentArgb)

    Box(Modifier.fillMaxSize().background(Bg)) {
        // With the dock in the overlay service the in-activity dock stays a blank spacer of the same size (same panel geometry).
        // At start the overlay dock is not added yet: assume it will be (for a moment) so the in-activity dock never flashes and vanishes.
        val ctx = LocalContext.current
        var grace by remember { mutableStateOf(true) }
        LaunchedEffect(Unit) { delay(2_000); grace = false }
        val expectOverlay = grace && p.dockOverlay && com.pasq96.headunit.OverlayService.wanted(ctx)
        val dock = @Composable { if (vm.dockInOverlay || expectOverlay) Box(dockSize(p)) else Dock(vm, p, apps, accent) }
        when (p.dock) {
            DockPos.BOTTOM -> Column(Modifier.fillMaxSize()) { Split(vm, p, accent, Modifier.weight(1f)); dock() }
            DockPos.LEFT -> Row(Modifier.fillMaxSize()) { dock(); Split(vm, p, accent, Modifier.weight(1f)) }
            DockPos.RIGHT -> Row(Modifier.fillMaxSize()) { Split(vm, p, accent, Modifier.weight(1f)); dock() }
        }
        if (!vm.overlayInWindow) OverlayLayer(vm)
    }
}

// ---- split view: two panels + draggable handle ----

@Composable
private fun Split(vm: LauncherHub, p: Prefs, accent: Color, modifier: Modifier) {
    val ctx = LocalContext.current
    val view = LocalView.current
    var width by remember { mutableIntStateOf(1) }
    var dragging by remember { mutableStateOf(false) }
    var drag by remember { mutableFloatStateOf(-1f) }          // live ratio of the LEFT panel while/after dragging
    LaunchedEffect(p.ratio) { if (!dragging) drag = -1f }       // stored value caught up: drop the override

    val showNav = p.panels != Panels.MEDIA
    val showMedia = p.panels != Panels.NAV
    val embedMedia = p.mediaMode == MediaMode.EMBED && p.mediaPkg != null

    fun screenRect(c: LayoutCoordinates): Rect {
        val b = c.boundsInWindow(); val loc = IntArray(2); view.getLocationOnScreen(loc)
        return Rect(b.left.roundToInt() + loc[0], b.top.roundToInt() + loc[1], b.right.roundToInt() + loc[0], b.bottom.roundToInt() + loc[1])
    }

    // Debounced: apps are (re)placed only once the layout has settled, never while dragging.
    LaunchedEffect(p.navPkg, p.mediaPkg, p.mediaMode, p.panels, p.swapPanels, p.dock, p.dockDp, p.handleDp, p.ratio, dragging, vm.restoreTick) {
        if (dragging || !p.embedWindows || !Embedder.canEmbed(ctx)) return@LaunchedEffect
        delay(450)
        if (showNav) vm.navRect?.let { r -> p.navPkg?.let { Embedder.launch(ctx, it, r) } }
        if (showMedia && embedMedia) vm.mediaRect?.let { r -> Embedder.launch(ctx, p.mediaPkg, r) }
    }

    // Keeper: a hosted app that was closed from its own window (Back) or never started gets relaunched into its panel.
    LaunchedEffect(p.navPkg, p.mediaPkg, p.embedWindows, p.panels, p.mediaMode, vm.homeVisible, vm.screenOn) {
        if (!p.embedWindows || !vm.homeVisible || !vm.screenOn || !Embedder.canEmbed(ctx)) return@LaunchedEffect
        delay(6_000)   // the placement above goes first
        while (true) {
            val nav = if (showNav) p.navPkg else null
            val med = if (showMedia && embedMedia) p.mediaPkg else null
            val dead = listOfNotNull(nav, med).filterNot { vm.tracker.alive(it) }   // in-memory lookup, fed by the hub's shared tracker
            if (!dragging && !vm.hasOverlay()) dead.forEach { pkg ->
                (if (pkg == nav) vm.navRect else vm.mediaRect)?.let { Embedder.launch(ctx, pkg, it) }
            }
            delay(5_000)
        }
    }

    val navSlot = @Composable { m: Modifier ->
        AppPanel(
            str(R.string.panel_nav), PickerKind.NAV, p.navPkg, vm, accent,
            m.onGloballyPositioned { vm.navRect = screenRect(it) },
        ) { vm.navRect }
    }
    val mediaSlot = @Composable { m: Modifier ->
        val mm = m.onGloballyPositioned { vm.mediaRect = screenRect(it) }
        when {
            embedMedia -> AppPanel(str(R.string.panel_player), PickerKind.PLAYER, p.mediaPkg, vm, accent, mm) { vm.mediaRect }
            p.mediaMode == MediaMode.RADIO -> RadioPanel(vm, accent, mm)
            else -> MediaSwitch(vm, accent, mm)
        }
    }
    val slots = (if (p.swapPanels) listOf(false to mediaSlot, true to navSlot) else listOf(true to navSlot, false to mediaSlot))
        .filter { (isNav, _) -> if (isNav) showNav else showMedia }

    // The ratio is read in the measure pass only: dragging relayouts the panels without recomposing them.
    Layout(
        content = {
            slots.forEachIndexed { i, (_, slot) ->
                slot(Modifier)
                if (slots.size == 2 && i == 0) Handle(accent,
                    onStart = { dragging = true; if (drag < 0f) drag = p.ratio },
                    onDrag = { dx -> drag = (drag + dx / width).coerceIn(SettingsStore.MIN_RATIO, SettingsStore.MAX_RATIO) },
                    onEnd = { dragging = false; vm.set(K.ratio, drag) })
            }
        },
        modifier = modifier.onSizeChanged { width = it.width.coerceAtLeast(1) }.padding(Sp.s),
    ) { ms, c ->
        val w = c.maxWidth; val h = c.maxHeight
        if (ms.size < 3) {
            val only = ms.firstOrNull()?.measure(Constraints.fixed(w, h))
            layout(w, h) { only?.place(0, 0) }
        } else {
            val hw = p.handleDp.dp.roundToPx()
            val hit = maxOf(hw, Sp.touch.roundToPx())
            val lw = ((w - hw) * (if (drag >= 0f) drag else p.ratio)).roundToInt()
            val a = ms[0].measure(Constraints.fixed(lw, h))
            val hd = ms[1].measure(Constraints.fixed(hit, h))
            val b = ms[2].measure(Constraints.fixed(w - hw - lw, h))
            layout(w, h) { a.place(0, 0); b.place(lw + hw, 0); hd.place(lw + hw / 2 - hit / 2, 0) }
        }
    }
}

@Composable
private fun Handle(accent: Color, onStart: () -> Unit, onDrag: (Float) -> Unit, onEnd: () -> Unit) {
    // callbacks capture the split ratio: always call the latest ones from the long-lived pointer coroutine
    val start by rememberUpdatedState(onStart)
    val drag by rememberUpdatedState(onDrag)
    val end by rememberUpdatedState(onEnd)
    var held by remember { mutableStateOf(false) }
    Box(
        Modifier.fillMaxSize().pointerInput(Unit) {
            detectHorizontalDragGestures(onDragStart = { held = true; start() }, onDragEnd = { held = false; end() }, onDragCancel = { held = false; end() }) { c, dx -> c.consume(); drag(dx) }
        },
        Alignment.Center,
    ) { Box(Modifier.size(HandleBarW, HandleBarH).clip(CircleShape).background(if (held) accent else TextLo.copy(alpha = 0.4f))) }
}

/** Placeholder window for an app shown through the Embedder (the real app is drawn above it by the system). */
@Composable
private fun AppPanel(title: String, kind: PickerKind, pkg: String?, vm: LauncherHub, accent: Color, modifier: Modifier, rect: () -> Rect?) {
    val ctx = LocalContext.current
    val apps by vm.apps.collectAsStateWithLifecycle()
    val shots by vm.previews.collectAsStateWithLifecycle()
    val p by vm.prefs.collectAsStateWithLifecycle()
    val app = apps.firstOrNull { it.pkg == pkg }
    val label = app?.label
    val shot = pkg?.let { shots[it] }
    val embed = p.embedWindows && Embedder.canEmbed(ctx)
    Box(
        modifier.card().clickable { if (pkg == null) vm.picker = kind else Embedder.launch(ctx, pkg, if (embed) rect() else null) },
        Alignment.Center,
    ) {
        if (shot != null) {
            Image(shot, label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Row(
                Modifier.align(Alignment.BottomStart).padding(Sp.m).card(Rad.l, Bg.copy(alpha = 0.82f)).padding(horizontal = Sp.m, vertical = Sp.s),
                Arrangement.spacedBy(Sp.s), Alignment.CenterVertically,
            ) {
                if (app != null) Image(app.icon, null, Modifier.size(Ico.m))
                Txt(label ?: title, T.bodyStrong)
            }
        } else Column(Modifier.padding(Sp.xl), Arrangement.spacedBy(Sp.m, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            // a soft accent halo behind the app (or the panel's own symbol) so an empty panel still reads as a button
            Box(
                Modifier.size(PanelIcon * 1.7f).drawBehind { drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = 0.28f), Color.Transparent))) },
                Alignment.Center,
            ) {
                if (app != null) Image(app.icon, null, Modifier.size(PanelIcon))
                else Glyph(if (kind == PickerKind.NAV) G.NAV else G.MUSIC, accent, PanelIcon * 0.7f)
            }
            Txt(label ?: title, T.headline, align = TextAlign.Center)
            Txt(
                when {
                    pkg == null -> str(R.string.panel_pick_app)
                    !embed -> str(R.string.panel_open_fullscreen, label ?: pkg)
                    else -> str(R.string.panel_reopen, label ?: pkg)
                },
                T.body, TextLo, maxLines = 3, align = TextAlign.Center,
            )
        }
    }
}

/** Overlay over a hosted app window: covers the system title bar with the panel's own header and turns the panel into a preview. */
@Composable
internal fun ShieldTile(hub: LauncherHub, pkg: String) = HeadUnitTheme(hub) {
    val ctx = LocalContext.current
    val apps by hub.apps.collectAsStateWithLifecycle()
    val label = apps.firstOrNull { it.pkg == pkg }?.label ?: pkg
    Column(Modifier.fillMaxSize().clickable { Embedder.launch(ctx, pkg, null) }) {
        Box(Modifier.fillMaxWidth().height(TitleBarH).background(Surface).padding(horizontal = Sp.l), Alignment.CenterStart) {
            Txt(label, T.bodyStrong)
        }
    }
}

// ---- native media widget ----

/** Swipeable sources: music (any active media session) and radio; follows the radio while it is the active source. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaSwitch(vm: LauncherHub, accent: Color, modifier: Modifier) {
    val r by vm.radio.state.collectAsStateWithLifecycle()
    // the first slide is whatever is audible: radio while it plays, otherwise the media session (Bluetooth, music, streaming)
    val radioAudible = r.live && !r.muted
    val pager = rememberPagerState(initialPage = if (radioAudible) 1 else 0) { 2 }
    LaunchedEffect(radioAudible) { pager.animateScrollToPage(if (radioAudible) 1 else 0) }
    Column(modifier, Arrangement.spacedBy(Sp.s)) {
        HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), pageSpacing = Sp.s) { page ->
            if (page == 0) MediaCard(vm, accent, Modifier.fillMaxSize()) else RadioPanel(vm, accent, Modifier.fillMaxSize())
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Sp.s, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            repeat(2) { i ->
                val on = pager.currentPage == i
                val w by animateDpAsState(if (on) Sp.xl else Sp.s, tween(Mo.base), label = "dot")
                Box(Modifier.size(w, Sp.s).clip(CircleShape).background(if (on) accent else Surface2))
            }
        }
    }
}

@Composable
private fun MediaCard(vm: LauncherHub, accent: Color, modifier: Modifier) {
    val ctx = LocalContext.current
    val np by vm.media.state.collectAsStateWithLifecycle()
    val bt by vm.media.btState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    // the card takes its mood from the cover: a still wash, no animation on the home screen
    val tint = remember(np.art, accent) { coverColors(np.art, accent).first() }
    Column(
        modifier.card().drawBehind { drawRect(Brush.verticalGradient(listOf(tint.copy(alpha = 0.34f), Color.Transparent), endY = size.height * 0.85f)) }
            .clickable {
                // opens full screen and starts playing, like the radio tile
                if (np.pkg != null && np.pkg == bt.pkg) { vm.openNative(NativeApp.BT); vm.media.btPlay() }
                else {
                    vm.openNative(NativeApp.MUSIC)
                    scope.launch { if (!vm.music.state.value.playing) { vm.music.resumeLast(); vm.music.toggle() } }
                }
            }.padding(Sp.m),
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        if (!np.hasAccess) {
            Txt(str(R.string.media_need_access), T.body, TextLo, align = TextAlign.Center, maxLines = 3)
            Button(str(R.string.media_enable), accent, { openNotificationAccess(ctx) }, Modifier.padding(top = Sp.m))
            return@Column
        }
        // the cover takes all the height the text and buttons leave free
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            Box(Modifier.aspectRatio(1f).card(Rad.m, Surface2), Alignment.Center) {
                val art = np.art
                if (art != null) Image(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) else Glyph(G.MUSIC, TextLo, Ico.l + Sp.xl)
            }
        }
        Txt(np.title ?: str(R.string.media_no_track), T.title, modifier = Modifier.padding(top = Sp.s), align = TextAlign.Center)
        Txt(np.artist ?: "", T.body, TextLo, align = TextAlign.Center)
        TrackProgress(np, accent, Modifier.padding(horizontal = Sp.l, vertical = Sp.xs))
        Row(Modifier.padding(top = Sp.xs), Arrangement.spacedBy(Sp.s), Alignment.CenterVertically) {
            GlyphButton(G.PREV, TextHi, { vm.media.previous() }, Sp.touch, Ico.l)
            Box(Modifier.size(Sp.touch + Sp.l).clip(CircleShape).background(accent).clickable { vm.media.playPause() }, Alignment.Center) {
                Glyph(if (np.playing) G.PAUSE else G.PLAY, onAccent(accent), Ico.l, str(if (np.playing) R.string.a11y_pause else R.string.a11y_play))
            }
            GlyphButton(G.NEXT, TextHi, { vm.media.next() }, Sp.touch, Ico.l)
        }
    }
}

/** Thin elapsed bar, advanced once a second while playing; the clock is read while drawing, so a tick never recomposes. */
@Composable
private fun TrackProgress(np: NowPlaying, accent: Color, modifier: Modifier) {
    var tick by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(np.playing, np.stamp) { tick = SystemClock.elapsedRealtime(); while (np.playing && np.dur > 0) { delay(1_000); tick = SystemClock.elapsedRealtime() } }
    val track = Surface2
    Canvas(modifier.fillMaxWidth().height(Sp.xs)) {
        if (np.dur <= 0) return@Canvas
        val y = size.height / 2
        drawLine(track, Offset(0f, y), Offset(size.width, y), size.height, StrokeCap.Round)
        val f = (np.position(tick).toFloat() / np.dur).coerceIn(0f, 1f)
        if (f > 0f) drawLine(accent, Offset(0f, y), Offset(size.width * f, y), size.height, StrokeCap.Round)
    }
}

// ---- dock ----

@Composable
internal fun DockLayer(hub: LauncherHub) = HeadUnitTheme(hub) {
    val p by hub.prefs.collectAsStateWithLifecycle()
    val apps by hub.apps.collectAsStateWithLifecycle()
    Dock(hub, p, apps, accentColor(p.accentArgb))
}

/** Swipe distance that reveals a hidden dock. */
private const val SWIPE_PX = 36f

// handle pill, hosted-app title bar covered by the shield (must match the system bar), preview art
private val HandleBarW = 5.dp
private val HandleBarH = 56.dp
private val PanelIcon = 96.dp
private val TitleBarH = 36.dp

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

@Composable
private fun Dock(vm: LauncherHub, p: Prefs, apps: List<AppInfo>, accent: Color) {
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
            LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(Sp.s), verticalAlignment = Alignment.CenterVertically) { items(pinned, key = { it.pkg }) { icon(it) } }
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
