package com.omegabot.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omegabot.core.OmegaBrowserPrefs
import com.omegabot.core.OmegaSandboxTools
import com.openminis.app.sandbox.PRootKernel
import kotlinx.coroutines.launch

/**
 * [omegabot 1.0.12] 功能自检 › 浏览器与沙箱: developer mode (verbose bridge logs), browser engine, cookie export
 * opt-in, sandbox system-proxy switch and one-tap installs (pip / Go / tzdata). Same switches as the `omega` CLI.
 */
@Composable
fun OmegaBridgeSettingsCard() {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val scope = rememberCoroutineScope()
    var dev by remember { mutableStateOf(OmegaBrowserPrefs.devMode(ctx)) }
    var mika by remember { mutableStateOf(OmegaBrowserPrefs.engine(ctx) == OmegaBrowserPrefs.ENGINE_MIKA) }
    var cookies by remember { mutableStateOf(OmegaBrowserPrefs.cookieExport(ctx)) }
    var proxy by remember { mutableStateOf(OmegaBrowserPrefs.sandboxProxy(ctx)) }
    var busy by remember { mutableStateOf<String?>(null) }

    @Composable
    fun row(title: String, sub: String, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = OmegaType.Row.copy(fontSize = 15.5.sp), color = s.ink)
                Text(sub, style = OmegaType.Caption, color = s.ink2)
            }
            Spacer(Modifier.width(10.dp))
            OmegaSwitch(checked, onChange)
        }
    }

    OmegaSectionTitle("浏览器与沙箱")
    OmegaCard(Modifier.fillMaxWidth()) {
        row("开发者模式", "浏览器桥逐条记录调用与结果（omega log 查看）", dev, "omega_dev_mode") { dev = it; OmegaBrowserPrefs.setDevMode(ctx, it) }
        OmegaDivider(start = 14.dp)
        row("Mika 浏览器引擎（实验）", if (mika) "CDP 引擎；部分动作可能不稳定" else "默认用内置 WebView 引擎（22 个动作全部可用）", mika, "omega_engine_mika") {
            mika = it; OmegaBrowserPrefs.setEngine(ctx, if (it) OmegaBrowserPrefs.ENGINE_MIKA else OmegaBrowserPrefs.ENGINE_BUILTIN)
        }
        OmegaDivider(start = 14.dp)
        row("允许导出 Cookie 到沙箱", "get_cookies export=true 时写入 /var/minis/offloads/cookies/（按站点、按需）", cookies, "omega_cookie_export") {
            cookies = it; OmegaBrowserPrefs.setCookieExport(ctx, it)
        }
        OmegaDivider(start = 14.dp)
        row("沙箱使用系统代理", "开：curl / pip 走 Android 系统代理（如 127.0.0.1 上的代理应用）", proxy, "omega_sandbox_proxy") {
            proxy = it; OmegaBrowserPrefs.setSandboxProxy(ctx, it)
            scope.launch { runCatching { com.openminis.app.sandbox.ExecutionCoordinator.broadcastProxyChange() }.onFailure { _ -> PRootKernel.updateProxy(ctx) } }
        }
        OmegaDivider(start = 14.dp)
        Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((label, what) in listOf("安装 pip" to "pip", "安装 Go" to "go", "安装时区数据" to "tzdata")) {
                OmegaPillButton(if (busy == what) "安装中…" else label, Modifier.weight(1f), enabled = busy == null) {
                    busy = what
                    scope.launch {
                        val msg = OmegaSandboxTools.install(ctx, what)
                        busy = null
                        Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }
}
