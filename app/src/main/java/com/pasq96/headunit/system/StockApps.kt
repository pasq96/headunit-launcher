package com.pasq96.headunit.system

import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.pasq96.headunit.R
import com.pasq96.headunit.phone.DialerRole

/** Live "the native side works" flags that gate which stock apps "hide stock apps" removes from the drawer. Updated by the hub. */
object StockCoverage {
    var phone by mutableStateOf(false); private set
    var link by mutableStateOf(false); private set
    var radio by mutableStateOf(false); private set

    fun update(phone: Boolean, link: Boolean, radio: Boolean) {
        if (this.phone != phone) this.phone = phone
        if (this.link != link) this.link = link
        if (this.radio != radio) this.radio = radio
    }
}

/**
 * Stock iMotor packages, how well the launcher covers each, and the shell commands that switch them off / on.
 * Nothing here runs by itself: the user triggers every change from the stock-apps screen.
 */
object StockApps {
    enum class Cover { FULL, PARTIAL, NONE }
    enum class Presence { MISSING, ON, OFF }

    class Entry(val pkg: String, @StringRes val name: Int, @StringRes val note: Int)
    class Row(val entry: Entry, val presence: Presence, val cover: Cover)

    val ENTRIES = listOf(
        Entry("com.imotor.music", R.string.app_music, R.string.core_note_music),
        Entry("com.imotor.btmusic", R.string.app_btmusic, R.string.core_note_btmusic),
        Entry("com.imotor.filemanager", R.string.app_files, R.string.core_note_files),
        Entry("com.imotor.soundequalizer", R.string.app_eq, R.string.core_note_eq),
        Entry("com.imotor.dialer", R.string.core_pkg_dialer, R.string.core_note_dialer),
        Entry("com.imotor.contacts", R.string.core_pkg_contacts, R.string.core_note_contacts),
        Entry("com.imotor.phoneconnect", R.string.core_pkg_phoneconnect, R.string.core_note_phoneconnect),
        Entry("com.imotor.fmam", R.string.core_pkg_fmam, R.string.core_note_fmam),
    )

    /** Blocking (package manager + dialer role lookups): call off the main thread. */
    fun rows(ctx: Context): List<Row> = ENTRIES.map { Row(it, presence(ctx, it.pkg), cover(ctx, it.pkg)) }

    private fun cover(ctx: Context, pkg: String): Cover = when (pkg) {
        "com.imotor.soundequalizer" -> Cover.FULL
        "com.imotor.dialer", "com.imotor.contacts" -> if (DialerRole.held(ctx)) Cover.FULL else Cover.NONE
        "com.imotor.phoneconnect" -> if (Mirroring.available(ctx).isNotEmpty()) Cover.FULL else Cover.NONE
        "com.imotor.music", "com.imotor.btmusic", "com.imotor.filemanager" -> Cover.PARTIAL
        else -> Cover.NONE   // fmam owns the radio audio path: nothing native replaces it
    }

    private fun presence(ctx: Context, pkg: String): Presence {
        val s = runCatching { ctx.packageManager.getApplicationEnabledSetting(pkg) }.getOrNull() ?: return Presence.MISSING
        return if (s == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER || s == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) Presence.OFF else Presence.ON
    }

    /** `pm disable-user` / `pm enable` for user 0 through the internal adb shell; true when the package ended up in the wanted state. Blocking. */
    fun setEnabled(ctx: Context, pkg: String, enable: Boolean): Boolean {
        if (ENTRIES.none { it.pkg == pkg }) return false   // only the known stock packages ever reach the shell
        InternalAdb.run(ctx, if (enable) "pm enable --user 0 $pkg" else "pm disable-user --user 0 $pkg")
        return (presence(ctx, pkg) == Presence.ON) == enable
    }
}
