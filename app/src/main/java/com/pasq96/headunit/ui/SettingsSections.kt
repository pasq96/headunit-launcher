package com.pasq96.headunit.ui

import com.pasq96.headunit.PickerKind
import com.pasq96.headunit.LauncherHub
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pasq96.headunit.R
import com.pasq96.headunit.data.ACCENTS
import com.pasq96.headunit.data.AppInfo
import androidx.compose.ui.draw.alpha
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.roundToInt

private val ValueMaxW = 140.dp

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
    val overlay: Boolean, val hideFull: Boolean, val media: Boolean, val hideApps: Int, val previews: Boolean, val embed: Boolean, val navTouch: Boolean,
    val h24: Boolean, val date: Boolean, val wifi: Boolean, val bt: Boolean,
)

private data class ToolsS(val interval: Int, val tempWarn: Int)

private data class BootS(val auto: Boolean, val autoDelay: Int, val play: Boolean, val playDelay: Int, val resume: Boolean, val wakeDelay: Int)

@Composable
internal fun LookSection(vm: LauncherHub, accent: Color) {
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
internal fun LedSection(vm: LauncherHub, accent: Color) {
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
internal fun LayoutSection(vm: LauncherHub, accent: Color) {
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
internal fun DrawerSection(vm: LauncherHub, accent: Color) {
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
internal fun AppsSection(vm: LauncherHub, apps: List<AppInfo>, accent: Color) {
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
internal fun RadioSection(vm: LauncherHub, accent: Color) {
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
internal fun DockSection(vm: LauncherHub, accent: Color) {
    val s = vm.slice { DockS(it.dockOverlay, it.dockHideFull, it.dockMedia, it.dockHideApps.size, it.previews, it.embedWindows, it.navTouch, it.clock24h, it.showDate, it.showWifi, it.showBt) }
    Section(str(R.string.sec_dock), accent, G.DOCK) {
        ToggleRow(str(R.string.dock_overlay), s.overlay, accent, hint = str(R.string.dock_overlay_hint)) { vm.set(K.dockOverlay, it) }
        ToggleRow(str(R.string.dock_hide_full), s.hideFull, accent, hint = str(R.string.dock_hide_full_hint)) { vm.set(K.dockHideFull, it) }
        if (s.hideFull) ChooseRow(str(R.string.dock_hide_apps), str(R.string.dock_hide_apps_count, s.hideApps), accent) { vm.hideManager = true }
        ToggleRow(str(R.string.dock_media), s.media, accent, hint = str(R.string.dock_media_hint)) { vm.set(K.dockMedia, it) }
        ToggleRow(str(R.string.previews), s.previews, accent, hint = str(R.string.previews_hint)) { vm.set(K.previews, it) }
        ToggleRow(str(R.string.embed_windows), s.embed, accent, hint = str(R.string.embed_windows_hint)) { vm.set(K.embedWindows, it) }
        if (s.embed) ToggleRow(str(R.string.nav_touch), s.navTouch, accent, hint = str(R.string.nav_touch_hint)) { vm.set(K.navTouch, it) }
        ToggleRow(str(R.string.clock_24h), s.h24, accent) { vm.set(K.clock24, it) }
        ToggleRow(str(R.string.show_date), s.date, accent) { vm.set(K.date, it) }
        ToggleRow(str(R.string.show_wifi), s.wifi, accent) { vm.set(K.wifi, it) }
        ToggleRow(str(R.string.show_bt), s.bt, accent) { vm.set(K.bt, it) }
    }
}

@Composable
internal fun ToolsSection(vm: LauncherHub, accent: Color) {
    val s = vm.slice { ToolsS(it.toolsIntervalSec, it.tempWarnC) }
    Section(str(R.string.sec_cartools), accent, G.GAUGE) {
        StepRow(str(R.string.sensor_interval), "${s.interval} s", accent, { vm.set(K.interval, s.interval - 1) }, { vm.set(K.interval, s.interval + 1) })
        StepRow(str(R.string.temp_warn), "${s.tempWarn} °C", accent, { vm.set(K.tempWarn, s.tempWarn - 5) }, { vm.set(K.tempWarn, s.tempWarn + 5) })
    }
}

@Composable
internal fun BootSection(vm: LauncherHub, accent: Color) {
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
internal fun AutograntSection(vm: LauncherHub, accent: Color) {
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
internal fun PermsSection(vm: LauncherHub, accent: Color, tick: Int) {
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
