package com.omegabot.core

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.omegabot.ui.LocalOmegaSkin
import com.omegabot.ui.OmegaPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.abs

/**
 * [omegabot 1.0.4] Edge sidebar (侧边栏): a thin handle on the screen edge; tap it or swipe in
 * from it and a panel slides out with quick actions (新会话 / 新计划 / 语音 / 多屏 / 打开 Omega) and
 * the running plans with 停止. Drawn with plain Views (an overlay window has no Compose host)
 * in the active Omega skin's colours, HqKit geometry (18dp groups, 52dp rows, pill buttons).
 *
 * Needs 「显示在其他应用上层」(SYSTEM_ALERT_WINDOW). [permissionOk] is the real check; the 侧边栏
 * settings page shows it and links to the system page that grants it. Off by default.
 *
 * Not to be confused with the tool-status capsule ([com.openminis.app.service.ToolOverlayController]):
 * that one only mirrors the tool a background agent session is running — its first line is the
 * model-written tool title (e.g. a coding task titled 「侧边栏缺少…」), its second the tool status.
 */
object OmegaEdgeSidebar {
    private const val PREFS = "omega_sidebar"
    val enabledFlow = MutableStateFlow(false)
    val rightSideFlow = MutableStateFlow(true)
    /** Last reason the sidebar could not be shown, for the settings page. */
    val problem = MutableStateFlow<String?>(null)

    private var wm: WindowManager? = null
    private var handle: View? = null
    private var panel: View? = null
    @Volatile private var loaded = false

    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        enabledFlow.value = p(ctx).getBoolean("on", false)
        rightSideFlow.value = p(ctx).getBoolean("right", true)
    }

    fun permissionOk(ctx: Context): Boolean = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(ctx)

    fun permissionIntent(ctx: Context): Intent =
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:" + ctx.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun setEnabled(ctx: Context, on: Boolean) {
        load(ctx)
        enabledFlow.value = on
        p(ctx).edit().putBoolean("on", on).apply()
        apply(ctx)
    }

    fun setRightSide(ctx: Context, right: Boolean) {
        load(ctx)
        rightSideFlow.value = right
        p(ctx).edit().putBoolean("right", right).apply()
        removeAll(); apply(ctx)
    }

    /** Show or hide the handle to match the setting and the permission. Safe to call any time. */
    fun apply(ctx: Context) {
        val app = ctx.applicationContext
        load(app)
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            if (!enabledFlow.value) { removeAll(); problem.value = null; return@post }
            if (!permissionOk(app)) { removeAll(); problem.value = "没有「显示在其他应用上层」权限"; return@post }
            runCatching { if (handle == null) addHandle(app) }.onFailure { problem.value = "系统拒绝显示侧边栏：${it.message ?: it.javaClass.simpleName}" }
                .onSuccess { problem.value = null }
        }
    }

    private fun dp(ctx: Context, v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.resources.displayMetrics).toInt()

    private fun overlayType() = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    private fun argb(c: androidx.compose.ui.graphics.Color, a: Float = c.alpha) = Color.argb((a * 255).toInt(), (c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt())

    @SuppressLint("ClickableViewAccessibility")
    private fun addHandle(ctx: Context) {
        val w = ctx.getSystemService(WindowManager::class.java) ?: return
        wm = w
        val skin = OmegaPrefs.skin.value
        val right = rightSideFlow.value
        val bar = View(ctx).apply {
            background = GradientDrawable().apply { cornerRadius = dp(ctx, 3f).toFloat(); setColor(argb(skin.ink2, 0.55f)) }
            contentDescription = "Omega 侧边栏"
        }
        val box = FrameLayout(ctx).apply {
            addView(bar, FrameLayout.LayoutParams(dp(ctx, 5f), dp(ctx, 64f), (if (right) Gravity.END else Gravity.START) or Gravity.CENTER_VERTICAL).apply {
                if (right) marginEnd = dp(ctx, 3f) else marginStart = dp(ctx, 3f)
            })
        }
        var downX = 0f
        box.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; true }
                MotionEvent.ACTION_UP -> {
                    val dx = e.rawX - downX
                    if (abs(dx) < dp(ctx, 8f) || (right && dx < 0) || (!right && dx > 0)) openPanel(ctx)
                    true
                }
                else -> true
            }
        }
        val lp = WindowManager.LayoutParams(
            dp(ctx, 18f), dp(ctx, 96f), overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = (if (right) Gravity.END else Gravity.START) or Gravity.CENTER_VERTICAL; y = -dp(ctx, 80f) }
        w.addView(box, lp)
        handle = box
    }

    fun openPanel(ctx: Context) {
        val app = ctx.applicationContext
        if (!permissionOk(app)) { problem.value = "没有「显示在其他应用上层」权限"; return }
        val w = app.getSystemService(WindowManager::class.java) ?: return
        wm = w
        closePanel()
        val skin = OmegaPrefs.skin.value
        val right = rightSideFlow.value
        val ink = argb(skin.ink); val ink2 = argb(skin.ink2)
        val fill = argb(if (skin.dark) skin.surface else androidx.compose.ui.graphics.Color.White)
        val fill2 = argb(skin.surface2)

        fun label(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(app).apply {
            this.text = text; setTextColor(color); setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 2
        }
        fun row(title: String, sub: String?, onClick: () -> Unit) = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = dp(app, 52f)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(app, 16f), dp(app, 10f), dp(app, 16f), dp(app, 10f))
            addView(label(title, 16f, ink))
            if (sub != null) addView(label(sub, 13f, ink2))
            isClickable = true
            background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(argb(skin.ink, 0.12f)), null, null)
            setOnClickListener { onClick() }
        }
        fun group(vararg rows: View) = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { cornerRadius = dp(app, 18f).toFloat(); setColor(fill2) }
            clipToOutline = true
            rows.forEachIndexed { i, r ->
                addView(r)
                if (i < rows.lastIndex) addView(View(app).apply { setBackgroundColor(argb(skin.edge, 0.7f)) }, LinearLayout.LayoutParams(-1, 1).apply { marginStart = dp(app, 16f) })
            }
        }
        fun go(action: String) {
            closePanel()
            app.startActivity(Intent(app, com.openminis.app.MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_ACTION, action))
        }

        val col = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(app, 14f), dp(app, 16f), dp(app, 14f), dp(app, 16f))
            addView(label("Omega", 22f, ink, bold = true), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(app, 6f); bottomMargin = dp(app, 12f) })
            addView(group(
                row("新会话", "直接开始对话") { go("chat") },
                row("新计划", "说一个目标，Omega 拆成步骤去做") { go("plan") },
                row("语音", "本机离线识别，说完自动发送") { go("voice") },
                row("多屏", "后台虚拟屏里开应用") { go("displays") },
            ))
            val running = OmegaPlanner.plans.value.filter { it.state == PlanState.RUNNING }
            addView(label("正在执行", 14f, ink2, bold = true), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(app, 8f); topMargin = dp(app, 18f); bottomMargin = dp(app, 8f) })
            if (running.isEmpty()) addView(label("没有正在执行的计划", 13f, ink2), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(app, 8f) })
            else addView(group(*running.take(4).map { pl ->
                val (n, what) = OmegaPlanLive.progressLine(pl)
                LinearLayout(app).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    val texts = row(pl.goal.take(18), "$n · $what") { go("live:${pl.id}") }
                    addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(label("停止", 14f, argb(skin.bad), bold = true).apply {
                        setPadding(dp(app, 14f), dp(app, 8f), dp(app, 14f), dp(app, 8f))
                        background = GradientDrawable().apply { cornerRadius = dp(app, 22f).toFloat(); setColor(argb(skin.bad, 0.16f)) }
                        setOnClickListener { OmegaPlanner.cancel(app, pl.id); closePanel() }
                    }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(app, 12f) })
                }
            }.toTypedArray()))
            addView(label("打开 Omega", 15f, argb(skin.onAccent), bold = true).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(app, 12f), 0, dp(app, 12f))
                background = GradientDrawable().apply { cornerRadius = dp(app, 22f).toFloat(); setColor(argb(skin.accent)) }
                setOnClickListener { go("home") }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(app, 18f) })
        }
        val sheet = ScrollView(app).apply {
            background = GradientDrawable().apply {
                val r = dp(app, 28f).toFloat()
                cornerRadii = if (right) floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r) else floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
                setColor(fill)
            }
            elevation = dp(app, 12f).toFloat()
            addView(col)
        }
        val scrim = FrameLayout(app).apply {
            setBackgroundColor(Color.argb(90, 0, 0, 0))
            setOnClickListener { closePanel() }
            val wpx = minOf(dp(app, 300f), (app.resources.displayMetrics.widthPixels * 0.82f).toInt())
            addView(sheet, FrameLayout.LayoutParams(wpx, -2, (if (right) Gravity.END else Gravity.START) or Gravity.CENTER_VERTICAL))
            sheet.translationX = if (right) wpx.toFloat() else -wpx.toFloat()
            sheet.animate().translationX(0f).setDuration(220).start()
            isFocusableInTouchMode = true
            setOnKeyListener { _, code, ev -> if (code == android.view.KeyEvent.KEYCODE_BACK && ev.action == android.view.KeyEvent.ACTION_UP) { closePanel(); true } else false }
        }
        val lp = WindowManager.LayoutParams(-1, -1, overlayType(), WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT)
        w.addView(scrim, lp)
        scrim.requestFocus()
        panel = scrim
    }

    fun closePanel() {
        panel?.let { v -> runCatching { wm?.removeView(v) } }
        panel = null
    }

    private fun removeAll() {
        closePanel()
        handle?.let { v -> runCatching { wm?.removeView(v) } }
        handle = null
    }

    const val EXTRA_ACTION = "omega_sidebar_action"
}
