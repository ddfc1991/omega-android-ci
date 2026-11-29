package com.openminis.app.mibot.v7

import androidx.compose.runtime.Composable
import com.omegabot.ui.OmegaEmptyState
import com.omegabot.ui.OmegaPage

/**
 * [omegabot 1.0.1] The V7 "56-screen design spec" stubs (DestinyV7Home, the
 * spec index, the placeholder queue / app-access pages) were removed from the
 * app; their routes now open real screens. Only this honest "not connected"
 * page remains, for old `destiny_not_wired/<which>` links.
 */
@Composable
fun DestinyV7NotWired(
    which: String,
    onBack: () -> Unit = {},
) {
    val name = when (which) {
        "wechat" -> "微信"
        "wallet" -> "钱包"
        else -> which
    }
    OmegaPage(name, onBack) {
        item { OmegaEmptyState("$name 还没有接入", "这个功能目前没有可用的后端，所以这里不显示任何账号或数据。", null) }
    }
}
