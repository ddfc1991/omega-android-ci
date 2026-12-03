package com.omegabot.core

import android.content.Context
import android.util.Log
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

/**
 * [omegabot 1.0.8] Debug-only (CI extra `ci_phone_demo`) end-to-end check of the `phone_app`
 * tool on the emulator — the REAL tool code, no model: open 设置 (falls back to the main screen,
 * there is no Shizuku on CI) → read → tap an entry → back. Logcat tag OmegaPhoneCI: PASS / FAIL.
 * A chat is seeded with the request and the tool's real outputs so the gallery shows the
 * 操控手机 flow in a conversation.
 */
object OmegaPhoneDemo {
    private const val TAG = "OmegaPhoneCI"

    suspend fun run(ctx: Context, createSession: suspend (String) -> String, append: suspend (String, String, String) -> Unit) {
        fun a(vararg kv: Pair<String, Any>) = JSONObject().apply { put("tool_title", "CI"); kv.forEach { put(it.first, it.second) } }.toString()
        val open = OmegaPhoneApp.execute(ctx, null, a("action" to "open", "app" to "设置"))
        delay(1500)
        val read = OmegaPhoneApp.execute(ctx, null, a("action" to "read"))
        val candidates = listOf("Network & internet", "网络和互联网", "Display", "显示", "Storage", "存储", "Battery", "电池")
        val pick = candidates.firstOrNull { read.output.contains(it) }
        val tap = if (pick != null) OmegaPhoneApp.execute(ctx, null, a("action" to "tap", "text" to pick)) else null
        delay(800)
        val back = OmegaPhoneApp.execute(ctx, null, a("action" to "back"))
        val inSettings = read.output.contains("com.android.settings")
        val ok = open.success && read.success && inSettings && tap?.success == true
        if (ok) Log.i(TAG, "PASS open=${open.success} read=${read.output.lines().size} lines tap=$pick back=${back.success}")
        else Log.e(TAG, "FAIL open=${open.success}:${open.output.take(160)} read=${read.output.take(200)} tap=$pick:${tap?.output?.take(120)}")

        val sid = createSession("操控手机演示")
        append(sid, "user", part("打开设置，看看有哪些选项，再点进「${pick ?: "网络"}」看看"))
        fun block(title: String, out: String) = "**🔧 phone_app · $title**\n```\n" + out.lines().take(14).joinToString("\n").take(900) + "\n```"
        val body = listOf(
            "好的，我用「操控手机」工具来做（以下是 phone_app 在 CI 模拟器上的真实输出）：",
            block("open 设置", open.output),
            tap?.let { block("tap $pick", it.output) },
            block("back", back.output),
            if (ok) "设置已打开：主页有 ${read.output.lines().size - 1} 个可读元素，已点进「$pick」再返回。模拟器上没有 Shizuku，所以没有用虚拟屏，改在主屏操作。"
            else "这次没有完全成功（见上面的输出）。",
        ).filterNotNull().joinToString("\n\n")
        append(sid, "assistant", part(body))
    }

    private fun part(s: String) = JSONArray().put(JSONObject().put("type", "text").put("value", s)).toString()
}
