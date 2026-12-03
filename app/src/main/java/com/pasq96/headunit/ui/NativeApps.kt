package com.pasq96.headunit.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.graphics.Color
import com.pasq96.headunit.R
import com.pasq96.headunit.system.LinkScreen
import com.pasq96.headunit.system.StockCoverage
import com.pasq96.headunit.system.StockScreen

/** Built-in screens standing in for the stock iMotor apps (own drawer entry). */
enum class NativeApp(val label: Int, val glyph: G, val stock: Set<String>) {
    MUSIC(R.string.app_music, G.MUSIC, setOf("com.imotor.music")),
    BT(R.string.app_btmusic, G.BT, setOf("com.imotor.btmusic")),
    FILES(R.string.app_files, G.FOLDER, setOf("com.imotor.filemanager")),
    EQ(R.string.app_eq, G.EQ, setOf("com.imotor.soundequalizer")),
    PHONE(R.string.app_phone, G.PHONE, setOf("com.imotor.contacts", "com.imotor.dialer")),   // hidden only once the dialer role is ours
    LINK(R.string.core_link_title, G.GLOBE, setOf("com.imotor.phoneconnect")),               // hidden only when a mirroring mode exists
    TOOLS(R.string.tools_title, G.GAUGE, emptySet()),
    STOCK(R.string.core_stock_title, G.SHIELD, emptySet()),
    SETTINGS(R.string.set_title, G.GEAR, emptySet()),
}

/** Screens with a drawer entry; their stock twins are hidden when "hide stock apps" is on. */
val NATIVE_READY: List<NativeApp> = NativeApp.entries.toList()

private fun NativeApp.covered() = when (this) {
    NativeApp.PHONE -> StockCoverage.phone
    NativeApp.LINK -> StockCoverage.link
    else -> true
}

/** Stock packages "hide stock apps" removes: phone and link only while the native side works, fmam (radio audio owner) only while the native radio is live. */
val NATIVE_STOCK_PKGS: Set<String> get() = stockPkgs.value

private val stockPkgs = derivedStateOf {
    NATIVE_READY.filter { it.covered() }.flatMapTo(HashSet<String>()) { it.stock } + (if (StockCoverage.radio) setOf("com.imotor.fmam") else emptySet())
}

@Composable
internal fun NativeScreen(vm: LauncherHub, app: NativeApp, accent: Color) {
    when (app) {
        NativeApp.EQ -> EqualizerScreen(vm, accent)
        NativeApp.MUSIC -> MusicScreen(vm, accent)
        NativeApp.BT -> BtMusicScreen(vm, accent)
        NativeApp.FILES -> FilesScreen(vm, accent)
        NativeApp.PHONE -> PhoneScreen(vm, accent)
        NativeApp.TOOLS -> ToolsScreen(vm, accent)
        NativeApp.LINK -> LinkScreen(vm, accent)
        NativeApp.STOCK -> StockScreen(vm, accent)
        NativeApp.SETTINGS -> com.pasq96.headunit.system.SettingsScreen(vm, accent)
    }
}
