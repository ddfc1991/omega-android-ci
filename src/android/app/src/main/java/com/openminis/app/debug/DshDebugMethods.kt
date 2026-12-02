package com.openminis.app.debug

import android.content.Context
import com.openminis.app.mibot.plugins.DshHostManager
import org.json.JSONArray
import org.json.JSONObject

/**
 * [omega 1.0.5] DEBUG-only (DEV_TOOLS) access to the DSH host for the CI smoke run.
 *
 * `debug.dsh.exec {op, ...}`:
 *  - `setup`                          → runs setup.sh in the sandbox (Node 24 + DSH): {ok, node, error, progress[]}
 *  - `add {spec, consent?, npmName?}`  → omega-dsh.mjs add (consent only when the caller passes it)
 *  - `remove {pkg}` / `probe`          → omega-dsh.mjs remove / probe
 *  - `log`                             → last lines of the DSH process log
 * Results are the raw `OMEGA_DSH` objects; nothing is faked. Release builds never reach this.
 */
internal object DshDebugMethods {
    suspend fun exec(context: Context, params: JSONObject): JSONObject {
        val app = context.applicationContext
        return when (val op = params.optString("op")) {
            "setup" -> {
                val progress = JSONArray()
                val node = DshHostManager.ensureRuntime(app) { progress.put(it) }
                JSONObject().put("ok", node != null).put("node", node ?: "").put("progress", progress)
                    .put("error", if (node == null) (DshHostManager.runtimeError ?: "") else "")
            }
            "add" -> {
                val spec = params.optString("spec").ifBlank { throw RPCException(-32602, "spec required") }
                val args = mutableListOf("add", spec, "--registry", params.optString("registry").ifBlank { "https://registry.npmmirror.com" })
                params.optString("npmName").takeIf { it.isNotBlank() }?.let { args += listOf("--npm-name", it) }
                if (params.optBoolean("consent")) args += "--consent"
                DshHostManager.debugOp(app, args, params.optLong("timeout_ms", 1_200_000))
            }
            "remove" -> DshHostManager.debugOp(app, listOf("remove", params.optString("pkg").ifBlank { throw RPCException(-32602, "pkg required") }), 300_000)
            "probe" -> DshHostManager.debugOp(app, listOf("probe", "--timeout", params.optLong("timeout_ms", 240_000).toString()), params.optLong("timeout_ms", 240_000) + 30_000)
            "log" -> JSONObject().put("ok", true).put("lines", JSONArray(DshHostManager.logs.value[DshHostManager.SERVER_LOG].orEmpty().takeLast(80)))
            else -> throw RPCException(-32602, "unknown op: $op (setup | add | remove | probe | log)")
        }
    }
}
