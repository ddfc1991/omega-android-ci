package com.omegabot.core

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log

/**
 * [omega 1.0.5] The small round dot parked at the left screen edge.
 *
 * Omega draws no such element: the sidebar handle is a 5 × 64 dp bar, the tool capsule is ≥ 220 dp wide
 * and always at least half on screen, and nothing in the Compose tree sits at the edge. The dot sits at the
 * same pixel on every page since 1.0.3, above full-screen pages too, so it is most likely (not confirmed on
 * the phone) Android's floating 无障碍按钮 (accessibility floating menu) that the system shows when an accessibility
 * service is assigned to the accessibility-button shortcut; with 「不使用时淡出」 it fades to a
 * translucent disc docked against the edge — on top of every app, which is why it shows on every page.
 *
 * Omega's own entry in that shortcut list is removed once (Settings.Secure, needs WRITE_SECURE_SETTINGS,
 * which Omega gets via Shizuku/ADB). Other services' entries are left alone, and the user can add
 * Omega back in system settings; after the first removal Omega does not touch it again.
 */
object OmegaA11yButton {
    private const val TAG = "OmegaA11yButton"
    private const val KEY_BUTTON = "accessibility_button_targets"
    private const val PREFS = "omega_a11y_button"

    private fun serviceId() = com.openminis.app.accessibility.MinisAccessibilityService.SERVICE_ID

    private fun entries(ctx: Context): List<String> =
        runCatching { Settings.Secure.getString(ctx.contentResolver, KEY_BUTTON) }.getOrNull().orEmpty()
            .split(':').filter { it.isNotBlank() }

    private fun isOurs(entry: String, ctx: Context): Boolean {
        val id = serviceId()
        // The system stores either the full or the short (".accessibility.X") class form.
        return entry.equals(id, true) || (entry.startsWith(ctx.packageName + "/", true) && entry.endsWith("MinisAccessibilityService", true))
    }

    /** True when the system's floating accessibility button carries Omega's service. */
    fun omegaOnButton(ctx: Context): Boolean = entries(ctx).any { isOurs(it, ctx) }

    fun canWriteSecure(ctx: Context): Boolean =
        ctx.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED

    /** Removes Omega from the button's targets. Returns null on success or a Chinese reason. */
    fun remove(ctx: Context): String? {
        val all = entries(ctx)
        if (all.none { isOurs(it, ctx) }) return null
        if (!canWriteSecure(ctx)) return "需要「修改安全设置」权限（通过 Shizuku 授予）才能自动关闭，可以在系统无障碍设置里关掉 Omega 的快捷方式"
        return runCatching {
            Settings.Secure.putString(ctx.contentResolver, KEY_BUTTON, all.filterNot { isOurs(it, ctx) }.joinToString(":"))
            Log.i(TAG, "removed Omega from accessibility_button_targets")
            null
        }.getOrElse { "系统拒绝修改：${it.message ?: it.javaClass.simpleName}" }
    }

    /** At app start: remove Omega's own floating-button entry once. */
    fun autoFixOnce(ctx: Context) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (p.getBoolean("done", false)) return
        if (!omegaOnButton(ctx)) return
        if (remove(ctx) == null) p.edit().putBoolean("done", true).apply()
    }

    fun settingsIntent(): Intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
