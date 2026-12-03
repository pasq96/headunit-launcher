package com.pasq96.headunit.phone

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.telecom.TelecomManager
import com.pasq96.headunit.system.InternalAdb

/**
 * Default-dialer role helpers: Telecom binds [CallService] only to the app holding it. How the role can be granted on
 * this ROM is unverified, so three routes are offered and the caller picks the first that works:
 * 1. [requestIntent] (system prompt, must be started for result from an Activity);
 * 2. [settingsIntent] (default apps screen, the user picks the launcher);
 * 3. [shellCommand] (run through the internal adb shell).
 */
object DialerRole {
    private fun roles(ctx: Context): RoleManager? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ctx.getSystemService(RoleManager::class.java) else null

    /** The platform can grant a dialer role to this app at all. */
    fun available(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) runCatching { roles(ctx)?.isRoleAvailable(RoleManager.ROLE_DIALER) == true }.getOrDefault(false) else true

    /** The launcher is the default dialer right now. */
    fun held(ctx: Context): Boolean = runCatching {
        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && roles(ctx)?.isRoleHeld(RoleManager.ROLE_DIALER) == true) ||
            ctx.getSystemService(TelecomManager::class.java).defaultDialerPackage == ctx.packageName
    }.getOrDefault(false)

    /**
     * ROMs without the dialer role ("Role is unavailable") still let the shell pin Telecom's default dialer; the pin is
     * not persistent, so it is re-applied on every launcher start. Needs the internal adb shell.
     */
    fun pinTelecom(ctx: Context): Boolean = held(ctx) || InternalAdb.run(ctx, "cmd telecom set-test-default-dialer ${ctx.packageName}")

    /** System prompt asking for the role; null when the platform cannot build one. Start it with startActivityForResult. */
    fun requestIntent(ctx: Context): Intent? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) roles(ctx)?.createRequestRoleIntent(RoleManager.ROLE_DIALER)
        else Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER).putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, ctx.packageName)
    }.getOrNull()

    fun settingsIntent(): Intent = Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)

    /** Same effect as the prompt, for a shell with the needed rights. */
    fun shellCommand(ctx: Context): String = "cmd role add-role-holder --user 0 android.app.role.DIALER ${ctx.packageName}"
}
