package com.pasq96.headunit.system

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import com.pasq96.headunit.R

/**
 * Phone-projection modes started straight on the vendor apps that really mirror (what com.imotor.phoneconnect does:
 * MAIN/LAUNCHER on the component, NEW_TASK | RESET_TASK_IF_NEEDED, CarLetter modes picked by the int extra FragmentTypeTag).
 * Switching the active mode itself needs the system uid and stays with the stock app / firmware.
 */
object Mirroring {
    class Mode(val id: String, @StringRes val label: Int, val pkg: String, val cls: String, val tag: Int?, val supportProp: String?)

    private const val CARLETTER = "com.carletter.car"
    private const val CARLETTER_ACT = "com.carletter.car.ui.CarletterActivity"
    private const val TAG_EXTRA = "FragmentTypeTag"
    private const val START_FLAGS = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED

    val MODES = listOf(
        Mode("carplay", R.string.core_link_carplay, CARLETTER, CARLETTER_ACT, 2, "persist.sys.support.carplay"),
        Mode("aauto", R.string.core_link_aauto, CARLETTER, CARLETTER_ACT, 3, "persist.sys.support.androidauto"),
        Mode("airplay", R.string.core_link_airplay, CARLETTER, CARLETTER_ACT, 1, "persist.sys.support.airplay"),
        Mode("androidLink", R.string.core_link_androidlink, CARLETTER, CARLETTER_ACT, 4, "persist.sys.support.androidLink"),
        Mode("carlife", R.string.core_link_carlife, CARLETTER, CARLETTER_ACT, 5, "persist.sys.support.carlife"),
        Mode("carlink", R.string.core_link_carlink, "com.ucarhu.carlink", "com.ucarhu.carlink.UCarMainActivity", null, null),
        Mode("hicar", R.string.core_link_hicar, "com.imotor.hicar", "com.imotor.hicar.HiCarActivity", null, null),
    )

    /** Packages that end up in front while a phone is mirrored (plus the stock selector): the dock steps aside for all of them. */
    val PACKAGES: Set<String> = MODES.mapTo(HashSet<String>()) { it.pkg } + "com.imotor.phoneconnect"

    fun intent(m: Mode): Intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        .setComponent(ComponentName(m.pkg, m.cls)).addFlags(START_FLAGS).also { i -> m.tag?.let { i.putExtra(TAG_EXTRA, it) } }

    /** Modes whose activity exists and is enabled, minus those the firmware flags as unsupported (property set to 0 / false). */
    @Suppress("DEPRECATION")   // the flag-less overload is the only one on API 26-32
    fun available(ctx: Context): List<Mode> {
        val pm = ctx.packageManager
        return MODES.filter { m ->
            val there = runCatching { pm.getActivityInfo(ComponentName(m.pkg, m.cls), 0) }.isSuccess
            there && (m.supportProp == null || prop(m.supportProp) !in OFF)
        }
    }

    fun launch(ctx: Context, m: Mode): Boolean = runCatching { ctx.startActivity(intent(m)) }.isSuccess

    private val OFF = setOf("0", "false")

    private fun prop(name: String): String = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java, String::class.java).invoke(null, name, "") as String
    }.getOrDefault("").trim().lowercase()
}
