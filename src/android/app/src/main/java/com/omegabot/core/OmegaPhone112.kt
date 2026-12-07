package com.omegabot.core

import android.content.Context
import android.content.Intent
import android.util.Log
import com.openminis.app.MinisApp
import com.openminis.app.offload.ShizukuManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * [omegabot 1.0.12] One source of truth for "can Omega run other apps on a virtual display" (P1-5): Shizuku alone
 * is not enough - the trusted display lives in the built-in helper (uid 2000) that Shizuku starts. 功能自检, the
 * phone_app status line and `open` all read [state]; `open` and the self-check fix call [ensureHelper].
 */
object OmegaVdState {
    data class State(val shizuku: Boolean, val helper: Boolean, val line: String)

    fun state(ctx: Context): State {
        val shizuku = runCatching { ShizukuManager.isReady() }.getOrDefault(false)
        val helper = runCatching { (ctx.applicationContext as? MinisApp)?.vdManager?.shellAvailable() == true }.getOrDefault(false)
        val line = when {
            helper -> "受信任虚拟屏可用（内置助手已连接${if (shizuku) "，经 Shizuku" else ""}）：其他应用在虚拟屏里运行，不打扰前台"
            shizuku -> "Shizuku 已就绪，但内置助手还没启动：点「启动助手」（或第一次 open 应用时自动启动）后才能在虚拟屏运行其他应用" +
                (lastFailure?.let { "；上次启动失败：$it" } ?: "")
            else -> "没有 Shizuku / 内置助手：只能建本进程虚拟屏（OWN_CONTENT_ONLY），第三方应用只能在主屏运行"
        }
        return State(shizuku, helper, line)
    }

    @Volatile var lastFailure: String? = null
        private set

    /** Starts the helper through Shizuku when needed. Null = the shell is available now; else the reason. */
    suspend fun ensureHelper(ctx: Context): String? {
        val app = ctx.applicationContext
        val mgr = (app as? MinisApp)?.vdManager ?: return "应用未初始化"
        if (runCatching { mgr.shellAvailable() }.getOrDefault(false)) return null
        if (!runCatching { ShizukuManager.isReady() }.getOrDefault(false)) return "需要 Shizuku 或内置助手（未就绪）"
        val r = runCatching {
            withTimeoutOrNull(15_000L) { com.mibot.cap.phone.PhoneServices.of(app).shellManager.launchHelperViaShizukuDetailed() }
        }.getOrNull()
        if (r == null) { lastFailure = "15 秒内没有完成"; return "内置助手启动超时" }
        if (!r.ok) { lastFailure = r.reason; return "内置助手启动失败：${r.reason}" }
        repeat(10) { if (runCatching { mgr.shellAvailable() }.getOrDefault(false)) { lastFailure = null; return null }; delay(300) }
        lastFailure = "助手已启动但没有连上"
        return "内置助手已启动但没有连上"
    }
}

/**
 * [omegabot 1.0.12] CI: proves phone_app never acts on the wrong window (P1-11/12/13). Two real activities in two
 * packages (system Settings + a second app, else Omega itself): read Settings, bring the other one to the front,
 * then tap an element of the Settings snapshot → must be refused with wrong_window, and the foreground must not
 * change. Then Settings again → a read reports exactly one package, never Omega's text, and a tap works.
 * Logs `OmegaPhoneWinCI` PASS / FAIL lines and DONE.
 */
object OmegaPhoneWindowProbe {
    private const val TAG = "OmegaPhoneWinCI"

    private suspend fun call(ctx: Context, o: JSONObject) = OmegaPhoneApp.execute(ctx, null, o.put("tool_title", "ci").toString())

    private fun front(ctx: Context, i: Intent): Boolean = runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true }.getOrDefault(false)

    private fun pkgOf(text: String) = Regex("app=([A-Za-z0-9_.]+)").find(text)?.groupValues?.get(1)

    suspend fun run(ctx: Context) {
        val app = ctx.applicationContext
        var fails = 0
        fun pass(m: String) = Log.i(TAG, "PASS $m")
        fun fail(m: String) { fails++; Log.w(TAG, "FAIL $m") }
        try {
            if (com.openminis.app.accessibility.MinisAccessibilityService.getInstance() == null) {
                Log.w(TAG, "SKIP accessibility service not running"); return
            }
            front(app, Intent(android.provider.Settings.ACTION_SETTINGS))
            delay(3000)
            val r1 = call(app, JSONObject().put("action", "read")).output
            val p1 = pkgOf(r1)
            val ownLeak = r1.contains(app.packageName)
            if (p1 != null && p1 != app.packageName && !r1.contains("app=?")) pass("read covers one app window: $p1") else fail("read app=$p1: ${r1.take(200)}")
            if (!ownLeak) pass("no Omega text in the read") else fail("Omega package in the read")
            val idx = Regex("""\[(\d+)] [^\n]*\{c""").find(r1)?.groupValues?.get(1)?.toIntOrNull() ?: 1

            // Second app in front (dialer / contacts / calculator if present, else Omega itself).
            val second = listOf(Intent(Intent.ACTION_DIAL), Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALCULATOR),
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CONTACTS))
                .firstOrNull { it.resolveActivity(app.packageManager)?.packageName?.let { p -> p != p1 } == true }
                ?: app.packageManager.getLaunchIntentForPackage(app.packageName)!!
            front(app, second)
            delay(2500)
            val fgBefore = pkgOf(call(app, JSONObject().put("action", "status")).output + " ") // status has no app=; read later
            val t = call(app, JSONObject().put("action", "tap").put("index", idx))
            if (!t.success && t.output.startsWith("wrong_window")) pass("tap [$idx] from the $p1 snapshot refused: ${t.output.lineSequence().first().take(160)}")
            else fail("tap after a window change was NOT refused: success=${t.success} ${t.output.take(200)}")
            val r2 = call(app, JSONObject().put("action", "read")).output
            val p2 = pkgOf(r2)
            if (p2 != p1) pass("foreground still the second app ($p2), Settings got no tap") else fail("Settings is in front again after a refused tap ($p2)")
            Log.i(TAG, "INFO second=${second.component ?: second.action} fgStatus=$fgBefore")

            // Positive: back to Settings, read, tap a clickable element → accepted.
            front(app, Intent(android.provider.Settings.ACTION_SETTINGS))
            delay(2500)
            val r3 = call(app, JSONObject().put("action", "read")).output
            val idx3 = Regex("""\[(\d+)] [^\n]*\{c""").find(r3)?.groupValues?.get(1)?.toIntOrNull()
            if (idx3 != null) {
                val t3 = call(app, JSONObject().put("action", "tap").put("index", idx3))
                if (t3.success && (pkgOf(r3) == p1)) pass("tap [$idx3] on the current Settings snapshot accepted") else fail("positive tap: ${t3.output.take(200)}")
            } else fail("no clickable element in Settings read: ${r3.take(200)}")
            // Stale snapshot id
            val t4 = call(app, JSONObject().put("action", "tap").put("index", 1).put("snapshot", "s0"))
            if (!t4.success && t4.output.startsWith("stale_snapshot")) pass("stale snapshot id refused") else fail("stale snapshot accepted: ${t4.output.take(160)}")
        } catch (t: Throwable) {
            fail("probe crashed: ${t.javaClass.simpleName}: ${t.message}")
        } finally {
            runCatching { app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            Log.i(TAG, "DONE fails=$fails")
        }
    }
}
