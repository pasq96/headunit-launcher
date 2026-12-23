package com.pasq96.headunit.ui

import com.pasq96.headunit.LauncherHub
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pasq96.headunit.R
import com.pasq96.headunit.data.accentArgb

private val Scrim = Color(0xCC000000)

// ---- system shortcuts (also the safe-mode exit) ----

/** Overlay windows draw above every app: close them first or the launched screen opens hidden behind them. */
internal fun Context.openOutside(i: Intent): Boolean {
    (applicationContext as? com.pasq96.headunit.HeadUnitApp)?.hub?.closeOverlays()
    return runCatching { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
}

internal fun openNotificationAccess(ctx: Context) { ctx.openOutside(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }

private fun openAndroidSettings(ctx: Context) { ctx.openOutside(Intent(Settings.ACTION_SETTINGS)) }

private fun openDefaultApps(ctx: Context) { if (!ctx.openOutside(Intent(Settings.ACTION_HOME_SETTINGS))) openAndroidSettings(ctx) }

internal fun openOverlayAccess(ctx: Context) { ctx.openOutside(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))) }

internal fun openWriteSettings(ctx: Context) { ctx.openOutside(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${ctx.packageName}"))) }

internal fun openUsageAccess(ctx: Context) { ctx.openOutside(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }

@Composable
internal fun EmergencyBar(vm: LauncherHub, modifier: Modifier = Modifier) {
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
internal fun Dim(onDismiss: () -> Unit, content: @Composable BoxScope.() -> Unit) =
    Box(Modifier.fillMaxSize().background(Scrim).pointerInput(Unit) { detectTapGestures { onDismiss() } }) { content() }
