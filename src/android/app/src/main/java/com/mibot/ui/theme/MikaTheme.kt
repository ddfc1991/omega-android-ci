package com.mibot.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * Mika 的 Compose 主题入口。cap 在 [com.mibot.cap.phone.a11y.ScreenShareConsent]
 * 里用 `MikaTheme { ... }` 包一层独立的 ComposeView（不在 MainActivity 的主题树里）。
 *
 * [omegabot 1.0.3] 以前这里直接透传 content，于是这个确认窗用的是 Material 默认紫色主题，
 * 和应用其它页面不统一。现在套上当前 Omega 皮肤的配色与 token。
 */
@Composable
fun MikaTheme(
    dark: Boolean = false,
    reduceMotion: Boolean = false,
    content: @Composable () -> Unit,
) {
    val ctx = LocalContext.current
    remember(ctx) { com.omegabot.ui.OmegaPrefs.init(ctx); 0 }
    val skin by com.omegabot.ui.OmegaPrefs.skin.collectAsState()
    MaterialTheme(colorScheme = com.omegabot.ui.omegaColorScheme(skin)) {
        CompositionLocalProvider(
            com.omegabot.ui.LocalOmegaSkin provides skin,
            com.omegabot.ui.LocalReduceMotion provides reduceMotion,
            content = content,
        )
    }
}
