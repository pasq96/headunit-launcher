package com.pasq96.headunit.ui

import com.pasq96.headunit.PickerKind
import com.pasq96.headunit.LauncherHub
import androidx.compose.runtime.key
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pasq96.headunit.R
import com.pasq96.headunit.data.AppActions
import com.pasq96.headunit.data.AppInfo
import androidx.compose.ui.draw.alpha
import com.pasq96.headunit.data.orderedApps
import com.pasq96.headunit.data.AppSort
import com.pasq96.headunit.data.K
import com.pasq96.headunit.data.Prefs
import com.pasq96.headunit.embed.Embedder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Hairline = 1.dp

// panel widths and the colour-square height: layout sizes for the 1024x600 target
private val MenuW = 440.dp

private val ListW = 560.dp

private val MenuMaxH = 560.dp

private val Danger: Color @Composable @ReadOnlyComposable get() = Warn

// ---- app drawer: vertical or horizontal grid, fixed span or auto ----

private sealed interface DrawerCell {
    val key: String
    data object Dev : DrawerCell { override val key = "#dev" }
    class Native(val app: NativeApp) : DrawerCell { override val key get() = "#" + app.name }
    class App(val info: AppInfo) : DrawerCell { override val key get() = info.pkg }
}

@Composable
internal fun Drawer(vm: LauncherHub, p: Prefs, apps: List<AppInfo>, accent: Color) {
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
                    items(entries, key = { it.key }, contentType = { it is DrawerCell.App }) { Box(Modifier.fillMaxWidth().height(cellH), Alignment.Center) { cell(it, minOf(icon, 128f).dp) } }
                }
            } else if (p.drawerSpan > 0) {
                // too many apps for one screen: scroll, with the icon following the column width
                val ic = (maxWidth.value / p.drawerSpan * 0.42f).coerceIn(p.drawerIconDp.toFloat(), 104f).dp
                LazyVerticalGrid(GridCells.Fixed(p.drawerSpan), Modifier.fillMaxSize(), contentPadding = pad) { items(entries, key = { it.key }, contentType = { it is DrawerCell.App }) { cell(it, ic) } }
            } else LazyVerticalGrid(cells, Modifier.fillMaxSize(), contentPadding = pad) { items(entries, key = { it.key }, contentType = { it is DrawerCell.App }) { cell(it, fixedSize) } }
        }
        else if (p.drawerHorizontal) LazyHorizontalGrid(cells, Modifier.fillMaxSize(), contentPadding = pad) { items(entries, key = { it.key }, contentType = { it is DrawerCell.App }) { cell(it, fixedSize) } }
        else LazyVerticalGrid(cells, Modifier.fillMaxSize(), contentPadding = pad) { items(entries, key = { it.key }, contentType = { it is DrawerCell.App }) { cell(it, fixedSize) } }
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
internal fun AppMenu(vm: LauncherHub, p: Prefs, a: AppInfo, accent: Color) {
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
                .swallowTaps().verticalScroll(rememberScrollState()).padding(Sp.xl),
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
internal fun AppPicker(vm: LauncherHub, p: Prefs, apps: List<AppInfo>, kind: PickerKind, accent: Color) {
    val nav = kind == PickerKind.NAV
    var all by remember { mutableStateOf(false) }
    val list = if (all) apps else apps.filter { if (nav) it.nav else it.music }
    val current = if (nav) p.navPkg else p.mediaPkg
    val close = { vm.picker = null }
    Dim(close) {
        Column(
            Modifier.align(Alignment.Center).width(ListW).fillMaxHeight(0.86f).card(Rad.l)
                .swallowTaps().padding(Sp.xl),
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
internal fun DrawerManager(vm: LauncherHub, p: Prefs, apps: List<AppInfo>, accent: Color) {
    val list = remember(apps, p.hidden, p.sort, p.customOrder, p.usage) { orderedApps(apps, p, includeHidden = true) }
    val close = { vm.manager = false }
    Dim(close) {
        Column(
            Modifier.align(Alignment.Center).width(ListW).fillMaxHeight(0.9f).card(Rad.l)
                .swallowTaps().padding(Sp.xl),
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
internal fun DockHideManager(vm: LauncherHub, p: Prefs, apps: List<AppInfo>, accent: Color) {
    val list = remember(apps, p.dockHideApps) { apps.sortedWith(compareByDescending<AppInfo> { it.pkg.substringBefore('/') in p.dockHideApps }.thenBy { it.label.lowercase() }) }
    val close = { vm.hideManager = false }
    Dim(close) {
        Column(
            Modifier.align(Alignment.Center).width(ListW).fillMaxHeight(0.9f).card(Rad.l)
                .swallowTaps().padding(Sp.xl),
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
