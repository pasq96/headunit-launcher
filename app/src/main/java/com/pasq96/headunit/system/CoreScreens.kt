package com.pasq96.headunit.system

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.pasq96.headunit.R
import com.pasq96.headunit.ui.Banner
import com.pasq96.headunit.ui.BannerKind
import com.pasq96.headunit.ui.Bg
import com.pasq96.headunit.ui.BtnStyle
import com.pasq96.headunit.ui.Button
import com.pasq96.headunit.ui.Chip
import com.pasq96.headunit.ui.EmptyState
import com.pasq96.headunit.ui.G
import com.pasq96.headunit.ui.Info
import com.pasq96.headunit.ui.LauncherHub
import com.pasq96.headunit.ui.Ok
import com.pasq96.headunit.ui.Rad
import com.pasq96.headunit.ui.ScreenHeader
import com.pasq96.headunit.ui.Sp
import com.pasq96.headunit.ui.Surface2
import com.pasq96.headunit.ui.T
import com.pasq96.headunit.ui.TextHi
import com.pasq96.headunit.ui.TextLo
import com.pasq96.headunit.ui.Txt
import com.pasq96.headunit.ui.Warn
import com.pasq96.headunit.ui.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Native replacement of the stock phone-projection selector: one button per mode this unit has. */
@Composable
internal fun LinkScreen(vm: LauncherHub, accent: Color) {
    val ctx = LocalContext.current
    var modes by remember { mutableStateOf<List<Mirroring.Mode>?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { modes = withContext(Dispatchers.IO) { Mirroring.available(ctx) } }

    Box(Modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.fillMaxSize().padding(Sp.xl), Arrangement.spacedBy(Sp.l)) {
            ScreenHeader(str(R.string.core_link_title), G.GLOBE, { vm.screen = null })
            if (failed) Banner(BannerKind.WARN, str(R.string.core_link_fail))
            val list = modes
            if (list != null && list.isEmpty()) EmptyState(G.INFO, str(R.string.core_link_none))
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), Arrangement.spacedBy(Sp.m)) {
                list?.forEach { m ->
                    Button(str(m.label), accent, {
                        failed = !Mirroring.launch(ctx, m)
                        if (!failed) vm.closeOverlays()
                    }, Modifier.fillMaxWidth(), icon = G.GLOBE)
                }
            }
        }
    }
}

/** Per stock package: how much the launcher covers, and an explicit disable / restore button (never automatic). */
@Composable
internal fun StockScreen(vm: LauncherHub, accent: Color) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf<List<StockApps.Row>>(emptyList()) }
    var confirm by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { rows = withContext(Dispatchers.IO) { StockApps.rows(ctx) } }

    Box(Modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.fillMaxSize().padding(Sp.xl), Arrangement.spacedBy(Sp.l)) {
            ScreenHeader(str(R.string.core_stock_title), G.SHIELD, { vm.screen = null })
            Banner(BannerKind.WARN, str(R.string.core_stock_warn))
            if (failed) Banner(BannerKind.WARN, str(R.string.core_stock_adb))
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(Sp.m)) {
                items(rows, key = { it.entry.pkg }) { r ->
                    val pkg = r.entry.pkg
                    StockRow(
                        r, accent, busy, confirm == pkg,
                        onAsk = { confirm = pkg },
                        onCancel = { confirm = null },
                        onApply = { enable ->
                            scope.launch {
                                busy = true
                                failed = !withContext(Dispatchers.IO) { StockApps.setEnabled(ctx, pkg, enable) }
                                rows = withContext(Dispatchers.IO) { StockApps.rows(ctx) }
                                confirm = null
                                busy = false
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun StockRow(r: StockApps.Row, accent: Color, busy: Boolean, asking: Boolean, onAsk: () -> Unit, onCancel: () -> Unit, onApply: (Boolean) -> Unit) {
    val (coverLabel, coverColor) = when (r.cover) {
        StockApps.Cover.FULL -> str(R.string.core_cover_full) to Ok
        StockApps.Cover.PARTIAL -> str(R.string.core_cover_partial) to Info
        StockApps.Cover.NONE -> str(R.string.core_cover_none) to Warn
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(Rad.m)).background(Surface2).padding(Sp.l),
        Arrangement.spacedBy(Sp.l), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(Sp.xs)) {
            Txt(str(r.entry.name), T.bodyStrong, TextHi)
            Txt(r.entry.pkg, T.caption, TextLo)
            Txt(str(r.entry.note), T.caption, TextLo, maxLines = 2)
            Txt(coverLabel, T.caption, coverColor)
        }
        when (r.presence) {
            StockApps.Presence.MISSING -> Txt(str(R.string.core_stock_missing), T.caption, TextLo)
            StockApps.Presence.OFF -> Button(str(R.string.core_stock_enable), accent, { onApply(true) }, enabled = !busy, style = BtnStyle.Secondary)
            StockApps.Presence.ON -> if (asking) {
                Row(horizontalArrangement = Arrangement.spacedBy(Sp.s), verticalAlignment = Alignment.CenterVertically) {
                    Button(str(R.string.core_stock_confirm), accent, { onApply(false) }, enabled = !busy)
                    Chip(str(R.string.cancel), false, accent) { onCancel() }
                }
            } else Button(str(R.string.core_stock_disable), accent, onAsk, enabled = !busy, style = BtnStyle.Secondary)
        }
    }
}

/** Every Android settings page in one place, plus the shell one-shots, so nothing depends on a hidden menu or a typed command. */
@Composable
internal fun SettingsScreen(vm: LauncherHub, accent: Color) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var main by remember { mutableStateOf<List<AllSettings.Entry>>(emptyList()) }
    var all by remember { mutableStateOf<List<AllSettings.Entry>>(emptyList()) }
    var result by remember { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { main = AllSettings.main(ctx); all = AllSettings.discovered(ctx) } }

    fun run(block: () -> Boolean) = scope.launch { busy = true; result = withContext(Dispatchers.IO) { block() }; busy = false }
    fun open(e: AllSettings.Entry) = scope.launch { vm.closeOverlays(); result = withContext(Dispatchers.IO) { AllSettings.open(ctx, e) }.takeIf { !it } }

    Box(Modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.fillMaxSize().padding(Sp.xl), Arrangement.spacedBy(Sp.l)) {
            ScreenHeader(str(R.string.set_title), G.GEAR, { vm.screen = null })
            result?.let { Banner(if (it) BannerKind.OK else BannerKind.WARN, str(if (it) R.string.set_ok else R.string.set_fail)) }
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(Sp.m)) {
                item { Txt(str(R.string.set_quick), T.bodyStrong, TextLo) }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(Sp.m)) {
                        Button(str(R.string.set_dark), accent, { run { AllSettings.forceDark(ctx) } }, enabled = !busy, style = BtnStyle.Secondary)
                        Button(str(R.string.set_grant), accent, { run { AllSettings.grantSystemAccess(ctx) } }, enabled = !busy, style = BtnStyle.Secondary)
                        Button(str(R.string.set_dev), accent, { run { AllSettings.enableDeveloper(ctx) } }, enabled = !busy, style = BtnStyle.Secondary)
                    }
                }
                item { Txt(str(R.string.set_main), T.bodyStrong, TextLo) }
                items(main, key = { "m" + it.label }) { SettingsRow(it) { e -> open(e) } }
                item { Txt(str(R.string.set_all), T.bodyStrong, TextLo) }
                items(all, key = { "a" + it.label }) { SettingsRow(it) { e -> open(e) } }
            }
        }
    }
}

@Composable
private fun SettingsRow(e: AllSettings.Entry, onOpen: (AllSettings.Entry) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(Rad.m)).background(Surface2).clickable { onOpen(e) }.padding(Sp.l),
        Arrangement.spacedBy(Sp.l), Alignment.CenterVertically,
    ) { Txt(e.label, T.body, TextHi, Modifier.weight(1f)) }
}
