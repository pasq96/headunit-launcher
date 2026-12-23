package com.pasq96.headunit.ui

import com.pasq96.headunit.PickerKind
import com.pasq96.headunit.LauncherHub
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import android.graphics.Rect
import androidx.compose.foundation.Image
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.pasq96.headunit.data.DockPos
import com.pasq96.headunit.data.K
import com.pasq96.headunit.data.MediaMode
import com.pasq96.headunit.data.Panels
import com.pasq96.headunit.data.Prefs
import com.pasq96.headunit.data.SettingsStore
import com.pasq96.headunit.embed.Embedder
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
        val overlayWanted = remember { com.pasq96.headunit.OverlayService.wanted(ctx) }
        val expectOverlay = grace && p.dockOverlay && overlayWanted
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
        if (showNav) vm.navRect?.let { r -> p.navPkg?.let { vm.placeInPanel(ctx, it, r) } }
        if (showMedia && embedMedia) vm.mediaRect?.let { r -> vm.placeInPanel(ctx, p.mediaPkg, r) }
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
                (if (pkg == nav) vm.navRect else vm.mediaRect)?.let { vm.placeInPanel(ctx, pkg, it) }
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
    val embed = remember(p.embedWindows) { p.embedWindows && Embedder.canEmbed(ctx) }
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
        Box(Modifier.fillMaxWidth().height(TITLE_BAR_DP.dp).background(Surface).padding(horizontal = Sp.l), Alignment.CenterStart) {
            Txt(label, T.bodyStrong)
        }
    }
}

// handle pill, hosted-app title bar covered by the shield (must match the system bar), preview art
private val HandleBarW = 5.dp

private val HandleBarH = 56.dp

private val PanelIcon = 96.dp

/** Height of the system caption bar of a freeform window. */
internal const val TITLE_BAR_DP = 36
