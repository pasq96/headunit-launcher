package com.pasq96.headunit.ui

import androidx.compose.runtime.key
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pasq96.headunit.R
import com.pasq96.headunit.data.ACCENTS
import com.pasq96.headunit.data.accentArgb
import com.pasq96.headunit.data.AppActions
import com.pasq96.headunit.data.AppInfo
import androidx.compose.ui.draw.alpha
import com.pasq96.headunit.data.orderedApps
import com.pasq96.headunit.data.AppSort
import com.pasq96.headunit.data.DimMode
import com.pasq96.headunit.data.DockPos
import com.pasq96.headunit.data.K
import com.pasq96.headunit.data.Lang
import com.pasq96.headunit.data.LedSource
import com.pasq96.headunit.data.MediaMode
import com.pasq96.headunit.data.Panels
import com.pasq96.headunit.data.PRESET_MAX
import com.pasq96.headunit.data.Prefs
import com.pasq96.headunit.data.ThemeMode
import com.pasq96.headunit.embed.Embedder
import com.pasq96.headunit.system.InternalAdb
import com.pasq96.headunit.tools.CarTools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val Scrim = Color(0xCC000000)
private val Hairline = 1.dp

// panel widths and the colour-square height: layout sizes for the 1024x600 target
private val MenuW = 440.dp
private val ListW = 560.dp
private val PickerW = 460.dp
private val SvHeight = 200.dp
private val MenuMaxH = 560.dp
private val ValueMaxW = 140.dp
private val Danger: Color @Composable @ReadOnlyComposable get() = Warn

// ---- system shortcuts (also the safe-mode exit) ----

/** Overlay windows draw above every app: close them first or the launched screen opens hidden behind them. */
internal fun Context.openOutside(i: Intent): Boolean {
    (applicationContext as? com.pasq96.headunit.HeadUnitApp)?.hub?.closeOverlays()
    return runCatching { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
}
internal fun openNotificationAccess(ctx: Context) { ctx.openOutside(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
private fun openAndroidSettings(ctx: Context) { ctx.openOutside(Intent(Settings.ACTION_SETTINGS)) }
private fun openDefaultApps(ctx: Context) { if (!ctx.openOutside(Intent(Settings.ACTION_HOME_SETTINGS))) openAndroidSettings(ctx) }
private fun openOverlayAccess(ctx: Context) { ctx.openOutside(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))) }
private fun openWriteSettings(ctx: Context) { ctx.openOutside(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${ctx.packageName}"))) }
private fun openUsageAccess(ctx: Context) { ctx.openOutside(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }

@Composable
private fun EmergencyBar(vm: LauncherHub, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    Row(modifier, Arrangement.spacedBy(Sp.s)) {
        EmergencyButton(str(R.string.emg_android_settings), G.GEAR, Modifier.weight(1f)) { vm.closeOverlays(); openAndroidSettings(ctx) }
        EmergencyButton(str(R.string.emg_default_apps), G.GRID, Modifier.weight(1f)) { vm.closeOverlays(); openDefaultApps(ctx) }
    }
}

@Composable
private fun EmergencyButton(text: String, icon: G, modifier: Modifier, onClick: () -> Unit) =
    Row(modifier.height(Sp.touch).clip(RoundedCornerShape(Rad.s)).background(Surface2).clickable(onClick = onClick).padding(horizontal = Sp.m), Arrangement.spacedBy(Sp.s, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        Glyph(icon, TextLo, Ico.s); Txt(text, T.caption, TextHi)
    }

// ---- layer ----

/** Drawer / quick tools / settings / app menu / app picker. Inline in the activity, or in an overlay window while apps are embedded. */
@Composable
fun OverlayLayer(vm: LauncherHub) = HeadUnitTheme(vm) {
    val p by vm.prefs.collectAsStateWithLifecycle()
    val apps by vm.apps.collectAsStateWithLifecycle()
    val accent = accentColor(p.accentArgb)
    Panel(vm.drawer) { Drawer(vm, p, apps, accent) }
    Panel(vm.radioScreen) { RadioScreen(vm, accent) }
    Panel(vm.settings) { SettingsPanel(vm, apps, accent) }
    PanelOf(vm.menuApp) { AppMenu(vm, p, it, accent) }
    PanelOf(vm.picker) { AppPicker(vm, p, apps, it, accent) }
    Panel(vm.colorPicker) { ColorPicker(vm, p) }
    Panel(vm.manager) { DrawerManager(vm, p, apps, accent) }
    Panel(vm.hideManager) { DockHideManager(vm, p, apps, accent) }
    PanelOf(vm.screen) { NativeScreen(vm, it, accent) }
    Panel(vm.clockScreen) { ClockScreen(vm, accent) }
}

@Composable
private fun Dim(onDismiss: () -> Unit, content: @Composable BoxScope.() -> Unit) =
    Box(Modifier.fillMaxSize().background(Scrim).pointerInput(Unit) { detectTapGestures { onDismiss() } }) { content() }

// ---- app drawer: vertical or horizontal grid, fixed span or auto ----

private sealed interface DrawerCell {
    val key: String
    data object Dev : DrawerCell { override val key = "#dev" }
    class Native(val app: NativeApp) : DrawerCell { override val key get() = "#" + app.name }
    class App(val info: AppInfo) : DrawerCell { override val key get() = info.pkg }
}

@Composable
private fun Drawer(vm: LauncherHub, p: Prefs, apps: List<AppInfo>, accent: Color) {
    val ctx = LocalContext.current
    val cell: @Composable (DrawerCell, Dp) -> Unit = { c, size ->
        val label = when (c) { DrawerCell.Dev -> str(R.string.drawer_dev); is DrawerCell.Native -> str(c.app.label); is DrawerCell.App -> c.info.label }
        Column(
            Modifier.padding(Sp.xs).clip(RoundedCornerShape(Rad.s))
                .androidxCombined(
                    onClick = {
                        vm.drawer = false
                        when (c) {
                            DrawerCell.Dev -> { vm.closeOverlays(); AppActions.developerOptions(ctx) }
                            is DrawerCell.Native -> vm.screen = c.app
                            is DrawerCell.App -> { vm.recordUse(c.info.pkg); Embedder.launch(ctx, c.info.pkg, vm.boundsFor(c.info.pkg)) }
                        }
                    },
                    onLong = { if (c is DrawerCell.App) vm.menuApp = c.info },
                )
                .padding(Sp.s),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (c is DrawerCell.App) Image(c.info.icon, c.info.label, Modifier.size(size))
            else {
                val (top, bottom) = TILES[if (c is DrawerCell.Native) c.app.ordinal % TILES.size else TILES.lastIndex]
                Box(Modifier.size(size).clip(RoundedCornerShape(size / 4)).background(Brush.linearGradient(listOf(top, bottom))), Alignment.Center) {
                    Glyph(if (c is DrawerCell.Native) c.app.glyph else G.DEV, Color.White, size * 0.56f)
                }
            }
            if (p.drawerLabels) Txt(label, T.caption, maxLines = 2, align = TextAlign.Center, modifier = Modifier.width(size + Sp.xl).padding(top = Sp.xs))
        }
    }
    // system shortcuts come first: Car Tools (no dock button anymore), then developer options when enabled
    val stock = NATIVE_STOCK_PKGS
    val shown = remember(apps, p.hidden, p.sort, p.customOrder, p.usage, p.hideStock, stock) {
        orderedApps(apps, p).let { l -> if (p.hideStock) l.filter { it.pkg.substringBefore('/') !in stock } else l }
    }
    val entries: List<DrawerCell> = remember(shown, p.drawerDev) {
        NATIVE_READY.map { DrawerCell.Native(it) } + (if (p.drawerDev) listOf(DrawerCell.Dev) else emptyList()) + shown.map { DrawerCell.App(it) }
    }
    val cells = if (p.drawerSpan == 0) GridCells.Adaptive(p.drawerIconDp.dp + Sp.xl * 2) else GridCells.Fixed(p.drawerSpan)
    val pad = PaddingValues(Sp.s)
    Column(Modifier.fillMaxSize().background(Bg).padding(Sp.l)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Txt(str(R.string.drawer_title), T.title)
            GlyphButton(G.CLOSE, TextHi, { vm.drawer = false })
        }
        val fixedSize = p.drawerIconDp.dp
        if (p.drawerFill && !p.drawerHorizontal) BoxWithConstraints(Modifier.fillMaxSize()) {
            // pick the column count that gives the biggest icon while every cell still fits without scrolling
            val n = entries.size; val pad2 = 24f; val labelH = if (p.drawerLabels) 44f else 0f
            val candidates = if (p.drawerSpan > 0) p.drawerSpan..p.drawerSpan else 1..n
            var cols = candidates.first; var icon = 0f
            for (c in candidates) {
                val r = (n + c - 1) / c
                val s = minOf(maxWidth.value / c - pad2, maxHeight.value / r - pad2 - labelH)
                if (s > icon) { icon = s; cols = c }
            }
            if (icon >= 56f) {
                val rows = (n + cols - 1) / cols
                val cellH = maxHeight / rows
                LazyVerticalGrid(GridCells.Fixed(cols), Modifier.fillMaxSize(), userScrollEnabled = false) {
                    items(entries, key = { it.key }) { Box(Modifier.fillMaxWidth().height(cellH), Alignment.Center) { cell(it, minOf(icon, 128f).dp) } }
                }
            } else if (p.drawerSpan > 0) {
                // too many apps for one screen: scroll, with the icon following the column width
                val ic = (maxWidth.value / p.drawerSpan * 0.42f).coerceIn(p.drawerIconDp.toFloat(), 104f).dp
                LazyVerticalGrid(GridCells.Fixed(p.drawerSpan), Modifier.fillMaxSize(), contentPadding = pad) { items(entries, key = { it.key }) { cell(it, ic) } }
            } else LazyVerticalGrid(cells, Modifier.fillMaxSize(), contentPadding = pad) { items(entries, key = { it.key }) { cell(it, fixedSize) } }
        }
        else if (p.drawerHorizontal) LazyHorizontalGrid(cells, Modifier.fillMaxSize(), contentPadding = pad) { items(entries, key = { it.key }) { cell(it, fixedSize) } }
        else LazyVerticalGrid(cells, Modifier.fillMaxSize(), contentPadding = pad) { items(entries, key = { it.key }) { cell(it, fixedSize) } }
    }
}

/** Gradient per [NativeApp] (by ordinal), the last one for the developer shortcut; all carry a white glyph. */
private val TILES = listOf(
    Color(0xFFE5486F) to Color(0xFF9B2355),   // music
    Color(0xFF3B8CFF) to Color(0xFF1D4FBF),   // bluetooth
    Color(0xFFE59A1E) to Color(0xFFAD5E0A),   // files
    Color(0xFF8E63E8) to Color(0xFF5531A8),   // equalizer
    Color(0xFF2FAE62) to Color(0xFF15703A),   // phone
    Color(0xFF1AA6B7) to Color(0xFF0C6673),   // phone link
    Color(0xFFE0603A) to Color(0xFFA0321A),   // car tools
    Color(0xFF6B7A90) to Color(0xFF3E4A5C),   // stock apps
    Color(0xFF454F5E) to Color(0xFF262D38),   // developer options
)

private enum class Destructive { CACHE, STOP, DATA, UNINSTALL }

/** Long-press menu: safe actions first, then destructive ones in red, mildest to harshest (cache, stop, data, uninstall). */
@Composable
private fun AppMenu(vm: LauncherHub, p: Prefs, a: AppInfo, accent: Color) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val removable = remember(a.pkg) { AppActions.isRemovable(ctx, a.pkgName) }
    var confirm by remember { mutableStateOf<Destructive?>(null) }
    val done = str(R.string.msg_done)
    val viaSettings = str(R.string.msg_use_settings)
    val close = { vm.menuApp = null }

    fun run(d: Destructive) {
        if (d == Destructive.UNINSTALL) { vm.closeOverlays(); AppActions.uninstall(ctx, a.pkgName); return }
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                when (d) {
                    Destructive.CACHE -> AppActions.clearCache(ctx, a.pkgName)
                    Destructive.STOP -> AppActions.forceStop(ctx, a.pkgName)
                    else -> AppActions.clearData(ctx, a.pkgName)
                }
            }
            Toast.makeText(ctx, if (r == AppActions.Result.DONE) done else viaSettings, Toast.LENGTH_SHORT).show()
            if (r == AppActions.Result.SETTINGS) vm.closeOverlays() else close()
        }
    }

    Dim(close) {
        Column(
            Modifier.align(Alignment.Center).width(MenuW).heightIn(max = MenuMaxH).card(Rad.l)
                .pointerInput(Unit) { detectTapGestures { } }.verticalScroll(rememberScrollState()).padding(Sp.xl),
            Arrangement.spacedBy(Sp.s),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Sp.m)) {
                Image(a.icon, null, Modifier.size(Ico.l)); Txt(a.label, T.title)
            }
            MenuBtn(str(R.string.menu_info), TextHi, G.INFO) { vm.closeOverlays(); AppActions.info(ctx, a.pkgName) }
            MenuBtn(str(if (a.pkg in p.pinned) R.string.menu_unpin else R.string.menu_pin), accent, G.PIN) { vm.togglePin(a.pkg); close() }
            MenuBtn(str(R.string.menu_hide), TextHi, G.EYE_OFF) { vm.toggleHidden(a.pkg); close() }
            MenuBtn(str(R.string.menu_move), TextHi, G.SWAP) { vm.enableCustomOrder(); vm.manager = true; close() }
            // role shortcuts only for apps that actually declare navigation / music
            if (a.nav) MenuBtn(str(R.string.menu_set_nav), accent, if (a.pkg == p.navPkg) G.CHECK else G.NAV) { vm.set(K.nav, a.pkg); close() }
            if (a.music) MenuBtn(str(R.string.menu_set_player), accent, if (a.pkg == p.mediaPkg) G.CHECK else G.MUSIC) { vm.set(K.media, a.pkg); close() }
            Box(Modifier.fillMaxWidth().height(Hairline).background(Divider))
            val c = confirm
            if (c == null) {
                MenuBtn(str(R.string.menu_clear_cache), Danger, G.REFRESH) { run(Destructive.CACHE) }
                MenuBtn(str(R.string.menu_force_stop), Danger, G.STOP) { confirm = Destructive.STOP }
                MenuBtn(str(R.string.menu_clear_data), Danger, G.DATA) { confirm = Destructive.DATA }
                if (removable) MenuBtn(str(R.string.menu_uninstall), Danger, G.TRASH) { confirm = Destructive.UNINSTALL }
                MenuBtn(str(R.string.cancel), TextLo, G.CLOSE) { close() }
            } else {
                Txt(
                    str(when (c) { Destructive.STOP -> R.string.confirm_force_stop; Destructive.DATA -> R.string.confirm_clear_data; else -> R.string.confirm_uninstall }, a.label),
                    T.body, maxLines = 3,
                )
                MenuBtn(str(R.string.confirm_yes), Danger, G.WARN) { run(c) }
                MenuBtn(str(R.string.cancel), TextLo, G.CLOSE) { confirm = null }
            }
        }
    }
}

@Composable
private fun MenuBtn(text: String, tint: Color, icon: G, onClick: () -> Unit) =
    Row(
        Modifier.fillMaxWidth().height(Sp.touch).clip(RoundedCornerShape(Rad.s)).background(Surface2).clickable(onClick = onClick).padding(horizontal = Sp.l),
        Arrangement.spacedBy(Sp.m), Alignment.CenterVertically,
    ) { Glyph(icon, tint, Ico.m); Txt(text, T.bodyStrong, tint) }

// ---- app picker: navigators / players, prefiltered by what the apps declare ----

@Composable
private fun AppPicker(vm: LauncherHub, p: Prefs, apps: List<AppInfo>, kind: PickerKind, accent: Color) {
    val nav = kind == PickerKind.NAV
    var all by remember { mutableStateOf(false) }
    val list = if (all) apps else apps.filter { if (nav) it.nav else it.music }
    val current = if (nav) p.navPkg else p.mediaPkg
    val close = { vm.picker = null }
    Dim(close) {
        Column(
            Modifier.align(Alignment.Center).width(ListW).fillMaxHeight(0.86f).card(Rad.l)
                .pointerInput(Unit) { detectTapGestures { } }.padding(Sp.xl),
        ) {
            ScreenHeader(str(if (nav) R.string.picker_nav_title else R.string.picker_player_title), onClose = close)
            if (!all) Txt(str(if (nav) R.string.picker_filter_nav else R.string.picker_filter_player), T.caption, TextLo, maxLines = 2)
            ToggleRow(str(R.string.picker_show_all), all, accent, icon = G.GRID) { all = it }
            if (list.isEmpty()) EmptyState(G.INFO, str(R.string.picker_empty))
            LazyColumn(Modifier.weight(1f)) {
                items(list, key = { it.pkg }) { a ->
                    val sel = a.pkg == current
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = Sp.xs).clip(RoundedCornerShape(Rad.s))
                            .background(if (sel) accent.copy(alpha = 0.2f) else Surface2).clickable { vm.pick(a.pkg) }.padding(Sp.m),
                        Arrangement.spacedBy(Sp.m), Alignment.CenterVertically,
                    ) {
                        Image(a.icon, null, Modifier.size(Ico.l))
                        Box(Modifier.weight(1f)) { Txt(a.label, T.bodyStrong) }
                        if (sel) Txt(str(R.string.picker_current), T.section, accent)
                    }
                }
            }
        }
    }
}

// ---- drawer manager: hide apps, reorder in custom mode ----

@Composable
private fun DrawerManager(vm: LauncherHub, p: Prefs, apps: List<AppInfo>, accent: Color) {
    val list = remember(apps, p.hidden, p.sort, p.customOrder, p.usage) { orderedApps(apps, p, includeHidden = true) }
    val close = { vm.manager = false }
    Dim(close) {
        Column(
            Modifier.align(Alignment.Center).width(ListW).fillMaxHeight(0.9f).card(Rad.l)
                .pointerInput(Unit) { detectTapGestures { } }.padding(Sp.xl),
        ) {
            ScreenHeader(str(R.string.manage_title), onClose = close)
            Txt(str(if (p.sort == AppSort.CUSTOM) R.string.manage_hint_custom else R.string.manage_hint), T.caption, TextLo, maxLines = 2, modifier = Modifier.padding(bottom = Sp.s))
            LazyColumn(Modifier.weight(1f)) {
                items(list, key = { it.pkg }) { a ->
                    val hidden = a.pkg in p.hidden
                    Row(Modifier.fillMaxWidth().height(Sp.touch), Arrangement.spacedBy(Sp.m), Alignment.CenterVertically) {
                        Image(a.icon, null, Modifier.size(Ico.l).alpha(if (hidden) 0.4f else 1f))
                        Box(Modifier.weight(1f)) { Txt(a.label, T.body, if (hidden) TextLo else TextHi) }
                        if (p.sort == AppSort.CUSTOM) {
                            GlyphButton(G.UP, TextHi, { vm.moveInOrder(a.pkg, -1) }, glyph = Ico.m)
                            GlyphButton(G.DOWN, TextHi, { vm.moveInOrder(a.pkg, 1) }, glyph = Ico.m)
                        }
                        GlyphButton(if (hidden) G.EYE_OFF else G.EYE, if (hidden) TextLo else accent, { vm.toggleHidden(a.pkg) }, glyph = Ico.m)
                    }
                }
            }
        }
    }
}

// ---- dock auto-hide: pick the apps in front of which the dock steps aside ----

@Composable
private fun DockHideManager(vm: LauncherHub, p: Prefs, apps: List<AppInfo>, accent: Color) {
    val list = remember(apps, p.dockHideApps) { apps.sortedWith(compareByDescending<AppInfo> { it.pkg.substringBefore('/') in p.dockHideApps }.thenBy { it.label.lowercase() }) }
    val close = { vm.hideManager = false }
    Dim(close) {
        Column(
            Modifier.align(Alignment.Center).width(ListW).fillMaxHeight(0.9f).card(Rad.l)
                .pointerInput(Unit) { detectTapGestures { } }.padding(Sp.xl),
        ) {
            ScreenHeader(str(R.string.hide_apps_title), onClose = close)
            Txt(str(R.string.hide_apps_hint), T.caption, TextLo, maxLines = 2, modifier = Modifier.padding(bottom = Sp.s))
            LazyColumn(Modifier.weight(1f)) {
                items(list, key = { it.pkg }) { a ->
                    val on = a.pkg.substringBefore('/') in p.dockHideApps
                    Row(Modifier.fillMaxWidth().height(Sp.touch).clickable(role = Role.Switch) { vm.toggleDockHide(a.pkg) }, Arrangement.spacedBy(Sp.m), Alignment.CenterVertically) {
                        Image(a.icon, null, Modifier.size(Ico.l))
                        Box(Modifier.weight(1f)) { Txt(a.label, T.body, if (on) TextHi else TextLo) }
                        Glyph(if (on) G.EYE_OFF else G.EYE, if (on) accent else TextLo, Ico.m)
                    }
                }
            }
        }
    }
}

// ---- custom accent colour: saturation/value square + hue bar ----

@Composable
private fun ColorPicker(vm: LauncherHub, p: Prefs) {
    val init = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(p.accentArgb, it) } }
    var h by remember { mutableFloatStateOf(init[0]) }
    var sat by remember { mutableFloatStateOf(init[1]) }
    var v by remember { mutableFloatStateOf(init[2].coerceAtLeast(MIN_V)) }
    var sv by remember { mutableStateOf(IntSize(1, 1)) }
    var hb by remember { mutableIntStateOf(1) }
    val color = Color.hsv(h, sat, v)
    val close = { vm.colorPicker = false }
    val setSv = { o: Offset -> sat = (o.x / sv.width).coerceIn(0f, 1f); v = (1f - o.y / sv.height).coerceIn(MIN_V, 1f) }
    val setHue = { x: Float -> h = (x / hb * 360f).coerceIn(0f, 359.9f) }
    val ring = TextHi
    Dim(close) {
        Column(
            Modifier.align(Alignment.Center).width(PickerW).card(Rad.l)
                .pointerInput(Unit) { detectTapGestures { } }.padding(Sp.xl),
            Arrangement.spacedBy(Sp.m),
        ) {
            Labeled(str(R.string.color_pick_title), G.THEME, TextHi, T.title.size, T.title.bold, Ico.m)
            Canvas(
                Modifier.fillMaxWidth().height(SvHeight).clip(RoundedCornerShape(Rad.s)).onSizeChanged { sv = it }
                    .pointerInput(Unit) { detectTapGestures { setSv(it) } }
                    .pointerInput(Unit) { detectDragGestures { c, _ -> c.consume(); setSv(c.position) } },
            ) {
                drawRect(Brush.horizontalGradient(listOf(Color.White, Color.hsv(h, 1f, 1f))))
                drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
                val c = Offset(sat * size.width, (1f - v) * size.height)
                drawCircle(Color.Black, 8.dp.toPx(), c, style = Stroke(2.dp.toPx())); drawCircle(Color.White, 6.5.dp.toPx(), c, style = Stroke(1.5.dp.toPx()))
            }
            Canvas(
                Modifier.fillMaxWidth().height(Ico.l).clip(CircleShape).onSizeChanged { hb = it.width.coerceAtLeast(1) }
                    .pointerInput(Unit) { detectTapGestures { setHue(it.x) } }
                    .pointerInput(Unit) { detectHorizontalDragGestures { c, _ -> c.consume(); setHue(c.position.x) } },
            ) {
                drawRect(Brush.horizontalGradient((0..6).map { Color.hsv(it * 60f % 360f, 1f, 1f) }))
                val x = h / 360f * size.width
                drawCircle(ring, 8.dp.toPx(), Offset(x, size.height / 2), style = Stroke(2.dp.toPx()))
            }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Sp.m), Alignment.CenterVertically) {
                Box(Modifier.size(Ico.l).clip(CircleShape).background(color))
                Txt("#%06X".format(color.toArgb() and 0xFFFFFF), T.value)
            }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Sp.m)) {
                Button(str(R.string.cancel), color, close, Modifier.weight(1f), style = BtnStyle.Secondary)
                Button(str(R.string.color_apply), color, { vm.set(K.accentCustom, color.toArgb()); vm.set(K.accent, ACCENTS.size); close() }, Modifier.weight(1f))
            }
        }
    }
}

// minimum brightness keeps text on accent fills and the accent itself readable on the dark theme
private const val MIN_V = 0.35f

// ---- quick tools ----

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipRow(modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    FlowRow(modifier, Arrangement.spacedBy(Sp.s), Arrangement.spacedBy(Sp.s)) { content() }

@Composable
private fun ThemeChips(vm: LauncherHub, theme: ThemeMode, accent: Color) = ChipRow {
    Chip(str(R.string.theme_dark), theme == ThemeMode.DARK, accent) { vm.setEnum(K.theme, ThemeMode.DARK) }
    Chip(str(R.string.theme_light), theme == ThemeMode.LIGHT, accent) { vm.setEnum(K.theme, ThemeMode.LIGHT) }
    Chip(str(R.string.theme_auto), theme == ThemeMode.AUTO, accent) { vm.setEnum(K.theme, ThemeMode.AUTO) }
}

@Composable
private fun DimChips(vm: LauncherHub, dim: DimMode, accent: Color) = ChipRow {
    Chip(str(R.string.dim_off), dim == DimMode.OFF, accent) { vm.setEnum(K.dim, DimMode.OFF) }
    Chip(str(R.string.dim_on), dim == DimMode.ON, accent) { vm.setEnum(K.dim, DimMode.ON) }
    Chip(str(R.string.dim_auto), dim == DimMode.AUTO, accent) { vm.setEnum(K.dim, DimMode.AUTO) }
}

@Composable
private fun Stat(label: String, value: String, color: Color = TextHi, icon: G? = null) =
    Row(Modifier.fillMaxWidth().height(Sp.touch), Arrangement.spacedBy(Sp.m), Alignment.CenterVertically) {
        Labeled(label, icon, TextLo, modifier = Modifier.weight(1f)); Txt(value, T.bodyStrong, color)
    }

/** Live LED reading: collected here so a sensor tick recomposes this row only, not the whole panel. */
@Composable
private fun LedStat(vm: LauncherHub) {
    val reading by vm.illumination.state.collectAsStateWithLifecycle()
    Stat(
        str(R.string.led_state),
        str(when (reading.on) { true -> R.string.led_on; false -> R.string.led_off; null -> R.string.led_unknown }) + (reading.source?.let { " · $it" } ?: ""),
    )
}

/** Vehicle signals behind the LED diagnosis (reverse, ACC, ILL, parking brake): state as text, not only colour. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VehicleStat(vm: LauncherHub) {
    val v by vm.vehicle.state.collectAsStateWithLifecycle()
    FlowRow(Modifier.fillMaxWidth().padding(vertical = Sp.s), Arrangement.spacedBy(Sp.s), Arrangement.spacedBy(Sp.s)) {
        VehiclePill(str(R.string.veh_reverse), v.reversing)
        VehiclePill(str(R.string.veh_acc), v.acc)
        VehiclePill(str(R.string.veh_ill), v.ill)
        VehiclePill(str(R.string.veh_brake), v.parkingBrake)
    }
}

@Composable
private fun VehiclePill(label: String, on: Boolean?) {
    val state = str(when (on) { true -> R.string.veh_on; false -> R.string.veh_off; null -> R.string.veh_unknown })
    Box(Modifier.clip(RoundedCornerShape(Rad.l)).background(Surface2).padding(horizontal = Sp.m, vertical = Sp.s)) {
        Txt("$label: $state", T.caption, if (on == true) Ok else TextLo)
    }
}

// ---- settings: one composable per section, each collecting only its own slice of the prefs ----

/** Prefs slice: the caller recomposes only when the selected value changes. */
@Composable
private fun <T> LauncherHub.slice(select: (Prefs) -> T): T {
    val flow = remember { prefs.map(select).distinctUntilChanged() }
    val v by flow.collectAsStateWithLifecycle(select(prefs.value))
    return v
}

private data class LookS(val theme: ThemeMode, val lang: Lang, val accent: Int, val custom: Int)
private data class LedS(val source: LedSource, val invert: Boolean, val dim: DimMode, val night: Float)
private data class LayoutS(
    val panels: Panels, val dock: DockPos, val dockDp: Int, val iconDp: Int, val labels: Boolean, val handle: Int, val ratio: Float, val swap: Boolean,
)
private data class DrawerS(
    val horizontal: Boolean, val span: Int, val iconDp: Int, val sort: AppSort, val hidden: Int,
    val hideStock: Boolean, val dev: Boolean, val labels: Boolean, val fill: Boolean,
)
private data class AppsS(val nav: String?, val media: String?, val mode: MediaMode)
private data class RadioS(val presets: Int, val swc: Boolean, val fm: Int, val am: Int)
private data class DockS(
    val overlay: Boolean, val hideFull: Boolean, val media: Boolean, val hideApps: Int, val previews: Boolean, val embed: Boolean,
    val h24: Boolean, val date: Boolean, val wifi: Boolean, val bt: Boolean,
)
private data class ToolsS(val interval: Int, val tempWarn: Int)
private data class BootS(val auto: Boolean, val autoDelay: Int, val play: Boolean, val playDelay: Int, val resume: Boolean, val wakeDelay: Int)

@Composable
private fun SettingsPanel(vm: LauncherHub, apps: List<AppInfo>, accent: Color) {
    // Permission/status rows are re-read every time the user comes back from a system settings screen.
    var tick by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(o); onDispose { owner.lifecycle.removeObserver(o) }
    }
    val page = SettingsPage.entries.getOrElse(vm.settingsPage) { SettingsPage.LOOK }
    Dim({ vm.settings = false }) {
        Column(
            Modifier.align(Alignment.Center).fillMaxWidth(0.94f).fillMaxHeight(0.94f).card(Rad.l)
                .pointerInput(Unit) { detectTapGestures { } }.padding(Sp.l),
        ) {
            Row(Modifier.fillMaxWidth().padding(bottom = Sp.m), Arrangement.spacedBy(Sp.m), Alignment.CenterVertically) {
                Txt(str(R.string.settings_title), T.title, modifier = Modifier.weight(1f))
                EmergencyBar(vm, Modifier.weight(2.4f))
                GlyphButton(G.CLOSE, TextHi, { vm.settings = false })
            }
            Row(Modifier.fillMaxSize(), Arrangement.spacedBy(Sp.l)) {
                Column(Modifier.width(RailW).fillMaxHeight().verticalScroll(rememberScrollState()), Arrangement.spacedBy(Sp.xs)) {
                    SettingsPage.entries.forEach { s ->
                        val on = s == page
                        Row(
                            Modifier.fillMaxWidth().height(Sp.touch).clip(RoundedCornerShape(Rad.s)).background(if (on) accent else Color.Transparent)
                                .clickable(role = Role.Tab) { vm.settingsPage = s.ordinal }.padding(horizontal = Sp.m),
                            Arrangement.spacedBy(Sp.m), Alignment.CenterVertically,
                        ) {
                            val fg = if (on) onAccent(accent) else TextHi
                            Glyph(s.icon, fg, Ico.m)
                            Txt(str(s.label), if (on) T.bodyStrong else T.body, fg)
                        }
                    }
                }
                // a new scroll position per page
                key(page) {
                    Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                        when (page) {
                            SettingsPage.LOOK -> { LookSection(vm, accent); LedSection(vm, accent) }
                            SettingsPage.LAYOUT -> { LayoutSection(vm, accent); DockSection(vm, accent) }
                            SettingsPage.DRAWER -> DrawerSection(vm, accent)
                            SettingsPage.MEDIA -> { AppsSection(vm, apps, accent); RadioSection(vm, accent) }
                            SettingsPage.SYSTEM -> { BootSection(vm, accent); ToolsSection(vm, accent) }
                            SettingsPage.PERMS -> { AutograntSection(vm, accent); PermsSection(vm, accent, tick) }
                        }
                    }
                }
            }
        }
    }
}

private val RailW = 196.dp

private enum class SettingsPage(val label: Int, val icon: G) {
    LOOK(R.string.sec_look, G.THEME), LAYOUT(R.string.sec_layout, G.SPLIT), DRAWER(R.string.sec_drawer, G.GRID),
    MEDIA(R.string.page_media, G.MUSIC), SYSTEM(R.string.sec_system, G.POWER), PERMS(R.string.page_perms, G.SHIELD),
}

@Composable
private fun LookSection(vm: LauncherHub, accent: Color) {
    val s = vm.slice { LookS(it.theme, it.lang, it.accent, it.accentCustom) }
    Section(str(R.string.sec_look), accent, G.THEME) {
        SubLabel(str(R.string.theme_label)); ThemeChips(vm, s.theme, accent)
        SubLabel(str(R.string.lang_label))
        ChipRow {
            Chip(str(R.string.lang_it), s.lang == Lang.IT, accent) { vm.setEnum(K.lang, Lang.IT) }
            Chip(str(R.string.lang_en), s.lang == Lang.EN, accent) { vm.setEnum(K.lang, Lang.EN) }
        }
        SubLabel(str(R.string.accent_label))
        ChipRow {
            ACCENTS.forEachIndexed { i, c -> Swatch(Color(c), s.accent == i) { vm.set(K.accent, i) } }
            RainbowSwatch(s.accent == ACCENTS.size, Color(s.custom)) { vm.colorPicker = true }
        }
    }
}

@Composable
private fun LedSection(vm: LauncherHub, accent: Color) {
    val s = vm.slice { LedS(it.ledSource, it.ledInvert, it.dimMode, it.nightAlpha) }
    Section(str(R.string.sec_led), accent, G.LED) {
        SubLabel(str(R.string.led_source))
        ChipRow {
            Chip(str(R.string.src_all), s.source == LedSource.AUTO, accent) { vm.setEnum(K.ledSource, LedSource.AUTO) }
            Chip(str(R.string.src_broadcast), s.source == LedSource.BROADCAST, accent) { vm.setEnum(K.ledSource, LedSource.BROADCAST) }
            Chip(str(R.string.src_setting), s.source == LedSource.SETTING, accent) { vm.setEnum(K.ledSource, LedSource.SETTING) }
        }
        ToggleRow(str(R.string.led_invert), s.invert, accent, hint = str(R.string.led_invert_hint)) { vm.set(K.ledInvert, it) }
        LedStat(vm)
        VehicleStat(vm)
        Txt(str(R.string.led_hint), T.caption, TextLo, maxLines = 2)
        SubLabel(str(R.string.dim_mode))
        DimChips(vm, s.dim, accent)
        Txt(str(R.string.dim_strength, (s.night * 100).roundToInt()), T.body, TextLo)
        var alpha by remember(s.night) { mutableFloatStateOf((s.night - 0.1f) / 0.75f) }
        SimpleSlider(alpha, accent, { alpha = it }, onDone = { vm.set(K.nightAlpha, 0.1f + alpha * 0.75f) })
    }
}

@Composable
private fun LayoutSection(vm: LauncherHub, accent: Color) {
    val s = vm.slice { LayoutS(it.panels, it.dock, it.dockDp, it.iconDp, it.dockLabels, it.handleDp, it.ratio, it.swapPanels) }
    Section(str(R.string.sec_layout), accent, G.SPLIT) {
        SubLabel(str(R.string.sec_panels))
        ChipRow {
            Chip(str(R.string.panels_split), s.panels == Panels.BOTH, accent) { vm.setEnum(K.panels, Panels.BOTH) }
            Chip(str(R.string.panels_nav_only), s.panels == Panels.NAV, accent) { vm.setEnum(K.panels, Panels.NAV) }
            Chip(str(R.string.panels_player_only), s.panels == Panels.MEDIA, accent) { vm.setEnum(K.panels, Panels.MEDIA) }
        }
        SubLabel(str(R.string.dock_pos))
        ChipRow {
            Chip(str(R.string.dock_bottom), s.dock == DockPos.BOTTOM, accent) { vm.setEnum(K.dock, DockPos.BOTTOM) }
            Chip(str(R.string.dock_left), s.dock == DockPos.LEFT, accent) { vm.setEnum(K.dock, DockPos.LEFT) }
            Chip(str(R.string.dock_right), s.dock == DockPos.RIGHT, accent) { vm.setEnum(K.dock, DockPos.RIGHT) }
        }
        StepRow(str(R.string.dock_thickness), "${s.dockDp} dp", accent, { vm.set(K.dockDp, s.dockDp - 8) }, { vm.set(K.dockDp, s.dockDp + 8) })
        StepRow(str(R.string.dock_icon_size), "${s.iconDp} dp", accent, { vm.set(K.iconDp, s.iconDp - 4) }, { vm.set(K.iconDp, s.iconDp + 4) })
        ToggleRow(str(R.string.dock_labels), s.labels, accent) { vm.set(K.labels, it) }
        StepRow(str(R.string.divider_width), "${s.handle} dp", accent, { vm.set(K.handle, s.handle - 4) }, { vm.set(K.handle, s.handle + 4) })
        StepRow(str(R.string.split_ratio), "${(s.ratio * 100).roundToInt()}/${100 - (s.ratio * 100).roundToInt()}", accent,
            { vm.set(K.ratio, s.ratio - 0.05f) }, { vm.set(K.ratio, s.ratio + 0.05f) })
        ToggleRow(str(R.string.swap_panels), s.swap, accent, hint = str(R.string.swap_panels_hint)) { vm.set(K.swap, it) }
    }
}

@Composable
private fun DrawerSection(vm: LauncherHub, accent: Color) {
    val s = vm.slice { DrawerS(it.drawerHorizontal, it.drawerSpan, it.drawerIconDp, it.sort, it.hidden.size, it.hideStock, it.drawerDev, it.drawerLabels, it.drawerFill) }
    val auto = str(R.string.auto)
    Section(str(R.string.sec_drawer), accent, G.GRID) {
        ChipRow {
            Chip(str(R.string.drawer_vertical), !s.horizontal, accent) { vm.set(K.drawerH, false) }
            Chip(str(R.string.drawer_horizontal), s.horizontal, accent) { vm.set(K.drawerH, true) }
        }
        StepRow(str(if (s.horizontal) R.string.drawer_rows else R.string.drawer_cols), if (s.span == 0) auto else "${s.span}", accent,
            { vm.set(K.drawerSpan, s.span - 1) }, { vm.set(K.drawerSpan, s.span + 1) })
        StepRow(str(R.string.drawer_icon_size), "${s.iconDp} dp", accent, { vm.set(K.drawerIcon, s.iconDp - 8) }, { vm.set(K.drawerIcon, s.iconDp + 8) })
        SubLabel(str(R.string.drawer_sort))
        ChipRow {
            Chip(str(R.string.sort_alpha), s.sort == AppSort.ALPHA, accent) { vm.setEnum(K.sort, AppSort.ALPHA) }
            Chip(str(R.string.sort_usage), s.sort == AppSort.USAGE, accent) { vm.setEnum(K.sort, AppSort.USAGE) }
            Chip(str(R.string.sort_custom), s.sort == AppSort.CUSTOM, accent) { vm.enableCustomOrder() }
        }
        ChooseRow(str(R.string.drawer_manage), str(R.string.drawer_hidden_count, s.hidden), accent) { vm.manager = true }
        ToggleRow(str(R.string.hide_stock), s.hideStock, accent, hint = str(R.string.hide_stock_hint)) { vm.set(K.hideStock, it) }
        ToggleRow(str(R.string.drawer_dev_show), s.dev, accent) { vm.set(K.drawerDev, it) }
        ToggleRow(str(R.string.drawer_labels), s.labels, accent) { vm.set(K.drawerLabels, it) }
        ToggleRow(str(R.string.drawer_fill), s.fill, accent, hint = str(R.string.drawer_fill_hint)) { vm.set(K.drawerFill, it) }
    }
}

@Composable
private fun AppsSection(vm: LauncherHub, apps: List<AppInfo>, accent: Color) {
    val s = vm.slice { AppsS(it.navPkg, it.mediaPkg, it.mediaMode) }
    val notSet = str(R.string.not_set)
    val label = { pkg: String? -> pkg?.let { id -> apps.firstOrNull { it.pkg == id }?.label ?: id } ?: notSet }
    Section(str(R.string.sec_apps), accent, G.NAV) {
        ChooseRow(str(R.string.navigator), label(s.nav), accent) { vm.picker = PickerKind.NAV }
        ChooseRow(str(R.string.player), label(s.media), accent) { vm.picker = PickerKind.PLAYER }
        Txt(str(R.string.apps_hint), T.caption, TextLo)
        ChipRow(Modifier.padding(top = Sp.s)) {
            Chip(str(R.string.mode_widget), s.mode == MediaMode.WIDGET, accent) { vm.setEnum(K.mode, MediaMode.WIDGET) }
            Chip(str(R.string.mode_app_embedded), s.mode == MediaMode.EMBED, accent) { vm.setEnum(K.mode, MediaMode.EMBED) }
            Chip(str(R.string.mode_radio_native), s.mode == MediaMode.RADIO, accent) { vm.setEnum(K.mode, MediaMode.RADIO) }
        }
    }
}

@Composable
private fun RadioSection(vm: LauncherHub, accent: Color) {
    val s = vm.slice { RadioS(it.presetCount, it.swcSeek, it.fmStepKhz, it.amStepKhz) }
    Section(str(R.string.sec_radio), accent, G.RADIO) {
        StepRow(str(R.string.radio_preset_count), "${s.presets}", accent,
            { vm.set(K.presetCount, (s.presets - 5).coerceAtLeast(5)) }, { vm.set(K.presetCount, (s.presets + 5).coerceAtMost(PRESET_MAX)) })
        if (vm.radio.canTune) {
            ToggleRow(str(R.string.swc_seek), s.swc, accent) { vm.set(K.swcSeek, it) }
            SubLabel(str(R.string.fm_step))
            ChipRow { listOf(50, 100, 200).forEach { k -> Chip("$k kHz", s.fm == k, accent) { vm.set(K.fmStep, k) } } }
            SubLabel(str(R.string.am_step))
            ChipRow { listOf(9, 10).forEach { k -> Chip("$k kHz", s.am == k, accent) { vm.set(K.amStep, k) } } }
            ChipRow(Modifier.padding(top = Sp.s)) {
                Chip(str(R.string.presets_import), false, accent, icon = G.DATA) { vm.importStockPresets() }
                Chip(str(R.string.radio_open_stock), false, accent, icon = G.RADIO) { vm.closeOverlays(); vm.radio.openStockApp() }
            }
        } else ChipRow {
            Chip(str(R.string.radio_open_stock), false, accent, icon = G.RADIO) { vm.closeOverlays(); vm.radio.openStockApp() }
        }
    }
}

@Composable
private fun DockSection(vm: LauncherHub, accent: Color) {
    val s = vm.slice { DockS(it.dockOverlay, it.dockHideFull, it.dockMedia, it.dockHideApps.size, it.previews, it.embedWindows, it.clock24h, it.showDate, it.showWifi, it.showBt) }
    Section(str(R.string.sec_dock), accent, G.DOCK) {
        ToggleRow(str(R.string.dock_overlay), s.overlay, accent, hint = str(R.string.dock_overlay_hint)) { vm.set(K.dockOverlay, it) }
        ToggleRow(str(R.string.dock_hide_full), s.hideFull, accent, hint = str(R.string.dock_hide_full_hint)) { vm.set(K.dockHideFull, it) }
        if (s.hideFull) ChooseRow(str(R.string.dock_hide_apps), str(R.string.dock_hide_apps_count, s.hideApps), accent) { vm.hideManager = true }
        ToggleRow(str(R.string.dock_media), s.media, accent, hint = str(R.string.dock_media_hint)) { vm.set(K.dockMedia, it) }
        ToggleRow(str(R.string.previews), s.previews, accent, hint = str(R.string.previews_hint)) { vm.set(K.previews, it) }
        ToggleRow(str(R.string.embed_windows), s.embed, accent, hint = str(R.string.embed_windows_hint)) { vm.set(K.embedWindows, it) }
        ToggleRow(str(R.string.clock_24h), s.h24, accent) { vm.set(K.clock24, it) }
        ToggleRow(str(R.string.show_date), s.date, accent) { vm.set(K.date, it) }
        ToggleRow(str(R.string.show_wifi), s.wifi, accent) { vm.set(K.wifi, it) }
        ToggleRow(str(R.string.show_bt), s.bt, accent) { vm.set(K.bt, it) }
    }
}

@Composable
private fun ToolsSection(vm: LauncherHub, accent: Color) {
    val s = vm.slice { ToolsS(it.toolsIntervalSec, it.tempWarnC) }
    Section(str(R.string.sec_cartools), accent, G.GAUGE) {
        StepRow(str(R.string.sensor_interval), "${s.interval} s", accent, { vm.set(K.interval, s.interval - 1) }, { vm.set(K.interval, s.interval + 1) })
        StepRow(str(R.string.temp_warn), "${s.tempWarn} °C", accent, { vm.set(K.tempWarn, s.tempWarn - 5) }, { vm.set(K.tempWarn, s.tempWarn + 5) })
    }
}

@Composable
private fun BootSection(vm: LauncherHub, accent: Color) {
    val s = vm.slice { BootS(it.autoStart, it.autoStartDelaySec, it.autoPlay, it.autoPlayDelaySec, it.resumeOnWake, it.wakeDelaySec) }
    Section(str(R.string.sec_boot), accent, G.POWER) {
        ToggleRow(str(R.string.auto_start), s.auto, accent) { vm.set(K.auto, it) }
        StepRow(str(R.string.auto_start_delay), "${s.autoDelay} s", accent, { vm.set(K.autoDelay, s.autoDelay - 1) }, { vm.set(K.autoDelay, s.autoDelay + 1) })
        ToggleRow(str(R.string.auto_play), s.play, accent) { vm.set(K.play, it) }
        StepRow(str(R.string.auto_play_delay), "${s.playDelay} s", accent, { vm.set(K.playDelay, s.playDelay - 1) }, { vm.set(K.playDelay, s.playDelay + 1) })
        ToggleRow(str(R.string.resume_on_wake), s.resume, accent) { vm.set(K.resume, it) }
        StepRow(str(R.string.wake_delay), "${s.wakeDelay} s", accent, { vm.set(K.wakeDelay, s.wakeDelay - 1) }, { vm.set(K.wakeDelay, s.wakeDelay + 1) })
    }
}

@Composable
private fun AutograntSection(vm: LauncherHub, accent: Color) {
    Section(str(R.string.sec_autogrant), accent, G.SHIELD) {
        Txt(str(R.string.autogrant_hint), T.caption, TextLo, maxLines = 4, modifier = Modifier.padding(bottom = Sp.s))
        Chip(str(if (vm.granting) R.string.autogrant_busy else R.string.autogrant_run), false, accent, icon = G.SHIELD) { vm.autogrant() }
        vm.grantReport?.let { r ->
            r.fail?.let { Banner(BannerKind.WARN, str(if (it == InternalAdb.Fail.AUTH) R.string.autogrant_err_auth else R.string.autogrant_err_connect), Modifier.padding(top = Sp.s)) }
            r.steps.forEach { (label, ok) -> Stat(str(label), str(if (ok) R.string.perm_ok else R.string.autogrant_fail), if (ok) Ok else Warn, if (ok) G.CHECK else G.WARN) }
        }
    }
}

@Composable
private fun PermsSection(vm: LauncherHub, accent: Color, tick: Int) {
    val ctx = LocalContext.current
    val overlay = remember(tick, vm.grantReport) { Settings.canDrawOverlays(ctx) }
    val write = remember(tick, vm.grantReport) { CarTools.canWriteSettings(ctx) }
    val listener = remember(tick, vm.grantReport) { vm.media.hasAccess() }
    val freeform = remember(tick, vm.grantReport) { Embedder.freeformEnabled(ctx) }
    Section(str(R.string.sec_perms), accent, G.SHIELD) {
        PermRow(str(R.string.perm_overlay), overlay) { vm.closeOverlays(); openOverlayAccess(ctx) }
        PermRow(str(R.string.perm_write), write) { vm.closeOverlays(); openWriteSettings(ctx) }
        PermRow(str(R.string.perm_listener), listener) { vm.closeOverlays(); openNotificationAccess(ctx) }
        PermRow(str(R.string.perm_usage), null) { vm.closeOverlays(); openUsageAccess(ctx) }
        Stat(str(R.string.freeform_windows), str(if (freeform) R.string.freeform_on else R.string.freeform_off), if (freeform) Ok else Warn)
    }
}

@Composable
private fun ChooseRow(label: String, value: String, accent: Color, icon: G? = null, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().height(Sp.touch).clickable(role = Role.Button, onClick = onClick), Arrangement.spacedBy(Sp.m), Alignment.CenterVertically) {
        Labeled(label, icon, TextHi, modifier = Modifier.weight(1f))
        Txt(value, T.body, TextLo, modifier = Modifier.widthIn(max = ValueMaxW)); Txt(str(R.string.choose), T.bodyStrong, accent)
    }

/** Permission state row: green when granted, red when missing, neutral when it cannot be queried. */
@Composable
private fun PermRow(label: String, ok: Boolean?, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().height(Sp.touch).clickable(role = Role.Button, onClick = onClick), Arrangement.spacedBy(Sp.m), Alignment.CenterVertically) {
        Labeled(label, null, TextHi, modifier = Modifier.weight(1f))
        Txt(str(when (ok) { true -> R.string.perm_ok; false -> R.string.perm_grant; null -> R.string.perm_open }), T.bodyStrong, if (ok == true) Ok else Warn)
    }
