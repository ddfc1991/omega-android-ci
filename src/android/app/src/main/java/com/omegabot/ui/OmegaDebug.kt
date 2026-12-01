package com.omegabot.ui

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * [omegabot 1.0.3] Debug-only intent hooks for the CI smoke run. Release builds
 * ignore every extra (the caller passes BuildConfig.DEBUG).
 *
 *   --es omega_route <route>     open a named route (see [routeFor])
 *   --ei omega_tab <0..3>        switch the shell tab
 *   --ei omega_bar <0..4>        set the bottom-bar style (persisted, same as 设置 › 外观)
 *   --ez omega_handoff true      open the verification handoff demo sheet
 *   --ez omega_chat_menu true    open the chat ⋯ sheet on the next chat shown
 *   --ez omega_quick true        open the 悬浮胶囊 quick panel
 */
object OmegaDebug {
    /** Route the NavHost should open next (consumed once by AppNavigation). */
    val pendingRoute = MutableStateFlow<String?>(null)
    /** One-shot request for HqChatScreen to open its ⋯ sheet. */
    val openChatMenu = MutableStateFlow(false)
    /** One-shot request to open the quick (+) panel of the floating-capsule bar. */
    val openQuickPanel = MutableStateFlow(false)

    fun routeFor(name: String): String = when (name.lowercase()) {
        "home" -> OmegaRoutes.HOME
        "activity", "活动" -> OmegaRoutes.ACTIVITY
        "router", "路由" -> OmegaRoutes.ROUTER
        "control", "权限", "授权" -> OmegaRoutes.CONTROL
        "providers", "服务商" -> com.openminis.app.ui.navigation.Routes.PROVIDER_LIST
        "settings", "设置" -> OmegaRoutes.SETTINGS
        "appearance", "外观" -> OmegaRoutes.APPEARANCE
        "bars", "底栏" -> OmegaRoutes.BAR_STYLE
        "apps", "picker" -> OmegaRoutes.APP_PICKER
        "usage", "用量" -> OmegaRoutes.USAGE
        "newchat", "chat" -> com.openminis.app.ui.navigation.Routes.chat("__new__ci")
        else -> name
    }

    fun handle(ctx: Context, intent: Intent?, debug: Boolean) {
        if (intent == null) return
        // Not debug-only: the handoff notification's 去处理 opens the sheet.
        if (intent.getBooleanExtra(com.omegabot.core.OmegaHandoff.EXTRA_HANDOFF, false)) OmegaHandoffUi.open.value = true
        if (!debug) return
        runCatching {
            if (intent.hasExtra("omega_bar")) OmegaBarPrefs.set(ctx, intent.getIntExtra("omega_bar", 0))
            if (intent.hasExtra("omega_tab")) OmegaShellState.request(intent.getIntExtra("omega_tab", 0))
            intent.getStringExtra("omega_route")?.takeIf { it.isNotBlank() }?.let { pendingRoute.value = routeFor(it) }
            if (intent.getBooleanExtra("omega_chat_menu", false)) openChatMenu.value = true
            if (intent.getBooleanExtra("omega_quick", false)) openQuickPanel.value = true
            if (intent.getBooleanExtra("omega_handoff", false)) com.omegabot.core.OmegaHandoff.demo(ctx)
        }
    }
}

/** Bottom-bar style, user-selectable under 设置 › 外观 › 底栏样式. */
enum class OmegaBarStyle(val label: String, val desc: String) {
    MINIMAL("极简深色", "图标在上、文字在下，未读用红点"),
    CAPSULE("悬浮胶囊", "中间一个大「+」，快速新建"),
    SPLIT("分组胶囊", "左边标签，右边通知和头像"),
    LINE("滑动指示线", "选中项下方一条会滑动的线"),
    EXPAND("渐变展开", "只有图标，「⋯」原地展开更多"),
}

object OmegaBarPrefs {
    private const val P = "omega_ui"
    private const val K = "bar_style"
    /** Default: 悬浮胶囊 — closest to HQ's floating glass tab pill. */
    val DEFAULT = OmegaBarStyle.CAPSULE
    val style = MutableStateFlow(DEFAULT)
    @Volatile private var loaded = false

    fun load(ctx: Context): OmegaBarStyle {
        if (!loaded) {
            loaded = true
            val i = ctx.applicationContext.getSharedPreferences(P, Context.MODE_PRIVATE).getInt(K, DEFAULT.ordinal)
            style.value = OmegaBarStyle.entries.getOrElse(i) { DEFAULT }
        }
        return style.value
    }

    fun set(ctx: Context, i: Int) = set(ctx, OmegaBarStyle.entries.getOrElse(i.coerceIn(0, OmegaBarStyle.entries.lastIndex)) { DEFAULT })

    fun set(ctx: Context, st: OmegaBarStyle) {
        loaded = true
        style.value = st
        ctx.applicationContext.getSharedPreferences(P, Context.MODE_PRIVATE).edit().putInt(K, st.ordinal).apply()
    }
}
