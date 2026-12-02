package com.openminis.app.debug

import android.content.Context
import com.openminis.app.browser.BrowserActionInput
import com.openminis.app.browser.MikaBrowserAdapter
import com.openminis.app.sandbox.ExecutionCoordinator
import com.openminis.app.sandbox.PRootKernel
import com.openminis.app.tools.FileReadTool
import com.openminis.app.tools.FileWriteTool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

/**
 * [omega 1.0.5] DEBUG-only (DEV_TOOLS) direct invocation of the agent's own tool
 * implementations, so the CI smoke run can prove on a real device image that
 *   - shell_execute runs (`echo`) through the same ExecutionCoordinator path the agent uses,
 *   - file_write then file_read round-trips through the rootfs (and survives a re-read),
 *   - browser_use navigate + find_elements work (page.js packaged and injected),
 *   - browser_use fetch saves bytes.
 *
 * `debug.tool.exec {tool, args, session?}` → {ok, output, exitCode?}
 * Release builds never reach this (DebugRPCHandler gates on BuildConfig.DEV_TOOLS).
 */
internal object ToolSmokeDebugMethods {
    private const val SESSION = "ci-tool-smoke"
    @Volatile private var browser: MikaBrowserAdapter? = null

    suspend fun exec(context: Context, params: JSONObject): JSONObject {
        val tool = params.optString("tool")
        val args = params.optJSONObject("args") ?: JSONObject()
        val session = params.optString("session").ifBlank { SESSION }
        val app = context.applicationContext
        return when (tool) {
            "shell_execute" -> {
                val cmd = args.optString("command").ifBlank { throw RPCException(-32602, "args.command required") }
                val r = runCatching {
                    withTimeout(args.optLong("timeout_ms", 180_000)) {
                        if (!PRootKernel.isBooted) PRootKernel.boot(app)
                        ExecutionCoordinator.execute(sessionId = session, command = cmd, timeout = args.optLong("timeout_ms", 120_000), fsSessionId = session)
                    }
                }
                r.fold(
                    { JSONObject().put("ok", it.exitCode == 0).put("exitCode", it.exitCode).put("output", it.output.take(16_000)) },
                    { JSONObject().put("ok", false).put("output", "Error: " + (it.message ?: it.javaClass.simpleName)) },
                )
            }
            "file_write" -> withContext(Dispatchers.IO) {
                val r = FileWriteTool.execute(args.toString(), session, app)
                JSONObject().put("ok", r.success).put("output", r.output)
            }
            "file_read" -> withContext(Dispatchers.IO) {
                val r = FileReadTool.execute(args.toString(), session, app)
                JSONObject().put("ok", r.success).put("output", r.output.take(16_000))
            }
            "browser_use" -> {
                val input = BrowserActionInput.parse(args.toString()) ?: throw RPCException(-32602, "bad browser_use args")
                val b = browser ?: MikaBrowserAdapter(app, taskId = "ci-smoke").also { browser = it }
                val r = withTimeout(args.optLong("timeout_ms", 90_000)) { b.execute(input) }
                JSONObject().put("ok", r.success).put("output", r.text.take(16_000))
                    .put("pageURL", r.pageURL ?: "").put("fetchedBytes", r.fetchedFileData?.size ?: -1).put("fetchedName", r.fetchedFileName ?: "")
            }
            else -> throw RPCException(-32602, "unknown tool: $tool (shell_execute | file_write | file_read | browser_use)")
        }
    }
}
