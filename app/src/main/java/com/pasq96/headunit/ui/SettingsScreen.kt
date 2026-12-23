package com.pasq96.headunit.ui

import com.pasq96.headunit.LauncherHub
import androidx.compose.runtime.key
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.pasq96.headunit.R
import com.pasq96.headunit.data.AppInfo

@Composable
internal fun SettingsPanel(vm: LauncherHub, apps: List<AppInfo>, accent: Color) {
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
                .swallowTaps().padding(Sp.l),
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
