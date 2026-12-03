package com.pasq96.headunit.ui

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
    val accent = Color(p.accentArgb)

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
    Box(
        Modifier.fillMaxSize().pointerInput(Unit) {
            detectHorizontalDragGestures(onDragStart = { start() }, onDragEnd = { end() }, onDragCancel = { end() }) { c, dx -> c.consume(); drag(dx) }
        },
        Alignment.Center,
    ) { Box(Modifier.size(HandleBarW, HandleBarH).clip(CircleShape).background(accent)) }
}

/** Placeholder window for an app shown through the Embedder (the real app is drawn above it by the system). */
@Composable
private fun AppPanel(title: String, kind: PickerKind, pkg: String?, vm: LauncherHub, accent: Color, modifier: Modifier, rect: () -> Rect?) {
    val ctx = LocalContext.current
    val apps by vm.apps.collectAsStateWithLifecycle()
    val shots by vm.previews.collectAsStateWithLifecycle()
    val p by vm.prefs.collectAsStateWithLifecycle()
    val label = apps.firstOrNull { it.pkg == pkg }?.label
    val shot = pkg?.let { shots[it] }
    val embed = p.embedWindows && Embedder.canEmbed(ctx)
    Box(
        modifier.clip(RoundedCornerShape(Rad.m)).background(Surface)
            .clickable { if (pkg == null) vm.picker = kind else Embedder.launch(ctx, pkg, if (embed) rect() else null) },
        Alignment.Center,
    ) {
        if (shot != null) {
            Image(shot, label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.align(Alignment.BottomStart).padding(Sp.m).clip(RoundedCornerShape(Rad.s)).background(Bg.copy(alpha = 0.72f)).padding(horizontal = Sp.m, vertical = Sp.xs)) {
                Txt(label ?: title, T.bodyStrong)
            }
        } else Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Txt(title, T.title)
            Txt(
                when {
                    pkg == null -> str(R.string.panel_pick_app)
                    !embed -> str(R.string.panel_open_fullscreen, label ?: pkg)
                    else -> str(R.string.panel_reopen, label ?: pkg)
                },
                T.body, TextLo, Modifier.padding(Sp.xl), maxLines = 3, align = TextAlign.Center,
            )
            if (pkg != null) Box(Modifier.size(Sp.touch, Sp.xs).background(accent))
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
        Row(Modifier.fillMaxWidth(), Arrangement.Center, Alignment.CenterVertically) {
            repeat(2) { i ->
                val on = pager.currentPage == i
                Box(Modifier.padding(Sp.xs).size(if (on) Sp.m else Sp.s).clip(CircleShape).background(if (on) accent else Surface2))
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
    Column(
        modifier.clip(RoundedCornerShape(Rad.m)).background(Surface).clickable {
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
        Box(Modifier.weight(1f).aspectRatio(1f, matchHeightConstraintsFirst = true).clip(RoundedCornerShape(Rad.s)).background(Surface2), Alignment.Center) {
            np.art?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Txt(np.title ?: str(R.string.media_no_track), T.title, modifier = Modifier.padding(top = Sp.s), align = TextAlign.Center)
        Txt(np.artist ?: "", T.body, TextLo, align = TextAlign.Center)
        Row(Modifier.padding(top = Sp.s), Arrangement.spacedBy(Sp.m), Alignment.CenterVertically) {
            GlyphButton(G.PREV, TextHi, { vm.media.previous() }, Sp.touch + Sp.s, Ico.l)
            GlyphButton(if (np.playing) G.PAUSE else G.PLAY, accent, { vm.media.playPause() }, Sp.touch + Sp.xl, Ico.l + Sp.s)
            GlyphButton(G.NEXT, TextHi, { vm.media.next() }, Sp.touch + Sp.s, Ico.l)
        }
    }
}

// ---- dock ----

@Composable
internal fun DockLayer(hub: LauncherHub) = HeadUnitTheme(hub) {
    val p by hub.prefs.collectAsStateWithLifecycle()
    val apps by hub.apps.collectAsStateWithLifecycle()
    Dock(hub, p, apps, Color(p.accentArgb))
}

/** Swipe distance that reveals a hidden dock. */
private const val SWIPE_PX = 36f

// handle pill, hosted-app title bar covered by the shield (must match the system bar), preview art, active-app dock border
private val HandleBarW = 6.dp
private val HandleBarH = 72.dp
private val TitleBarH = 36.dp
private val RoleBorder = 2.dp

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
    val mod = dockSize(p).background(Surface)
    val icon: @Composable (AppInfo) -> Unit = { a -> DockIcon(a, a.pkg == p.navPkg || a.pkg == p.mediaPkg, p.iconDp, p.dockLabels && (p.dock != com.pasq96.headunit.data.DockPos.BOTTOM || p.dockDp >= p.iconDp + 40), vm, accent) }
    val buttons: @Composable () -> Unit = {
        GlyphButton(when (p.panels) { Panels.BOTH -> G.SPLIT; Panels.NAV -> G.SOLO_L; Panels.MEDIA -> G.SOLO_R }, TextHi, { vm.cyclePanels() })
        GlyphButton(G.GEAR, TextHi, { vm.settings = !vm.settings; vm.drawer = false }, desc = str(R.string.settings_title))
        GlyphButton(G.GRID, accent, { vm.drawer = !vm.drawer }, glyph = Ico.l, desc = str(R.string.drawer_title))
    }
    if (vertical) {
        Column(mod.padding(vertical = Sp.s), Arrangement.spacedBy(Sp.s), Alignment.CenterHorizontally) {
            ClockBlock(p, vertical = true, vm, accent)
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Sp.s), horizontalAlignment = Alignment.CenterHorizontally) { items(pinned, key = { it.pkg }) { icon(it) } }
            buttons()
        }
    } else {
        Row(mod.padding(horizontal = Sp.m), Arrangement.spacedBy(Sp.s), Alignment.CenterVertically) {
            LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(Sp.s), verticalAlignment = Alignment.CenterVertically) { items(pinned, key = { it.pkg }) { icon(it) } }
            buttons()
            ClockBlock(p, vertical = false, vm, accent)
        }
    }
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun DockIcon(a: AppInfo, role: Boolean, iconDp: Int, labels: Boolean, vm: LauncherHub, accent: Color) {
    val ctx = LocalContext.current
    Column(
        Modifier.clip(RoundedCornerShape(Rad.s))
            .androidxCombined(onClick = { vm.recordUse(a.pkg); Embedder.launch(ctx, a.pkg, vm.boundsFor(a.pkg)) }, onLong = { vm.menuApp = a })
            .then(if (role) Modifier.border(RoleBorder, accent, RoundedCornerShape(Rad.s)) else Modifier).padding(Sp.xs),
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
    val clock: @Composable () -> Unit = {
        Column(Modifier.clickable { vm.clockScreen = true }.padding(Sp.xs), horizontalAlignment = Alignment.CenterHorizontally) {
            Txt(time, T.headline)
            if (p.showDate) Txt(date, T.caption, TextLo)
        }
    }
    if (vertical) {
        Column(Modifier.padding(horizontal = Sp.s), horizontalAlignment = Alignment.CenterHorizontally) {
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
