package com.pasq96.headunit.system

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings

/** Every settings screen the ROM ships, including the ones its own menu hides; launch falls back to the privileged shell. */
object AllSettings {
    private const val PKG = "com.android.settings"

    data class Entry(val label: String, val cls: String?, val intent: Intent?)

    /** Well-known pages, in a useful order; labels come from the system so they follow the UI language. */
    private val MAIN = listOf(
        Settings.ACTION_WIFI_SETTINGS, Settings.ACTION_BLUETOOTH_SETTINGS, Settings.ACTION_DISPLAY_SETTINGS,
        Settings.ACTION_SOUND_SETTINGS, Settings.ACTION_INTERNAL_STORAGE_SETTINGS, Settings.ACTION_APPLICATION_SETTINGS,
        Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, Settings.ACTION_HOME_SETTINGS,
        Settings.ACTION_DATE_SETTINGS, Settings.ACTION_LOCALE_SETTINGS, Settings.ACTION_INPUT_METHOD_SETTINGS,
        Settings.ACTION_ACCESSIBILITY_SETTINGS, Settings.ACTION_LOCATION_SOURCE_SETTINGS, Settings.ACTION_PRIVACY_SETTINGS,
        Settings.ACTION_SECURITY_SETTINGS, Settings.ACTION_BATTERY_SAVER_SETTINGS, Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS,
        Settings.ACTION_USAGE_ACCESS_SETTINGS, Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, Settings.ACTION_DEVICE_INFO_SETTINGS,
        Settings.ACTION_SETTINGS,
    )

    fun main(ctx: Context): List<Entry> {
        val pm = ctx.packageManager
        return MAIN.mapNotNull { a ->
            val i = Intent(a)
            val ri = pm.resolveActivity(i, 0) ?: return@mapNotNull null
            Entry(ri.loadLabel(pm).toString(), null, i)
        }.distinctBy { it.label }
    }

    /** Activities of the system Settings app, declared or not exported, one per label. */
    fun discovered(ctx: Context): List<Entry> = runCatching {
        val pm = ctx.packageManager
        val info = pm.getPackageInfo(PKG, PackageManager.GET_ACTIVITIES or PackageManager.MATCH_DISABLED_COMPONENTS)
        info.activities.orEmpty()
            .filter { it.name.substringAfterLast('.').contains("Settings") }
            .mapNotNull { a ->
                val label = a.loadLabel(pm).toString()
                if (label.isBlank() || label.contains('.')) null else Entry(label, a.name, null)
            }
            .distinctBy { it.label }
            .sortedBy { it.label.lowercase() }
    }.getOrDefault(emptyList())

    /** Opens the page; a hidden or non-exported one is started through the shell, which is allowed to. */
    fun open(ctx: Context, e: Entry): Boolean {
        val i = e.intent ?: Intent().setComponent(ComponentName(PKG, e.cls ?: return false))
        if (runCatching { ctx.startActivity(Intent(i).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return true
        val cmd = if (e.cls != null) "am start -n $PKG/${e.cls}" else return false
        return InternalAdb.run(ctx, cmd)
    }

    // ---- privileged one-shots (what used to be typed by hand over adb) ----

    fun forceDark(ctx: Context) = InternalAdb.run(ctx, "cmd uimode night yes")

    fun grantSystemAccess(ctx: Context) = InternalAdb.run(ctx, "pm grant ${ctx.packageName} android.permission.WRITE_SECURE_SETTINGS")

    fun enableDeveloper(ctx: Context) = InternalAdb.run(ctx, "settings put global development_settings_enabled 1")
}
