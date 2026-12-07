package com.openminis.app

import android.app.LocaleManager
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.LocaleList
import android.provider.Settings
import com.openminis.app.accessibility.AccessibilityRecoveryManager
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import android.app.AlertDialog
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.openminis.app.offload.OffloadPermissionManager
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import com.openminis.app.deeplink.DeepLinkAction
import com.openminis.app.deeplink.DeepLinkCoordinator
import com.openminis.app.deeplink.DeepLinkHandler
import com.openminis.app.logging.AppLogger
import com.openminis.app.service.SessionActivityTracker
import com.openminis.app.ui.navigation.AppNavigation
import com.openminis.app.ui.navigation.Routes
import com.openminis.app.ui.navigation.safeNavigate
import com.openminis.app.ui.NewerDatabaseGuidanceScreen
import com.openminis.app.ui.settings.KEY_FONT_APP_BASE
import com.openminis.app.ui.settings.KEY_KEEP_SCREEN_AWAKE
import com.openminis.app.ui.settings.KEY_LANGUAGE
import com.openminis.app.ui.settings.KEY_LAUNCH_SESSION
import com.openminis.app.ui.settings.KEY_THEME_MODE
import com.openminis.app.ui.settings.PREF_APPEARANCE
import com.openminis.app.ui.settings.getAppearancePrefs
import com.openminis.app.ui.settings.fontScaleForLevel
import com.openminis.app.ui.settings.keepScreenAwakeEnabled
import com.openminis.app.ui.theme.MinisTheme

private const val KEY_CURRENT_CHAT_SESSION_ID = "minis.current_chat_session_id"

class MainActivity : ComponentActivity() {

    private var navController: NavHostController? = null

    /**
     * T166: id of the chat the user is currently inside, mirrored from
     * the nav back-stack so [onSaveInstanceState] can persist it across
     * process death. Restored value is fed into [AppNavigation] as the
     * initial deep-link so the user lands back where they were.
     */
    private var currentChatSessionId: String? = null

    /**
     * T166: id of the chat to re-open on first composition after a
     * process-death restart. Set in [onCreate] from the saved state
     * bundle, consumed exactly once by [AppNavigation] via the
     * synthesised deep-link.
     */
    private var restoredChatSessionId: String? = null

    /**
     * T293 / issue #10: tracks whether [onStart] has fired at least once, so
     * that the very first ON_START (the cold-start one — already covered by
     * [com.openminis.app.ui.navigation.AppNavigation]'s LaunchedEffect that
     * resolves [KEY_LAUNCH_SESSION]) is skipped here. Subsequent ON_STARTs
     * are background → foreground transitions, where the launch-session
     * preference must be honoured again so "New Chat on launch" actually
     * does what it says when the user resumes from the recents tray.
     */
    private var hasResumedFromBackground = false

    /**
     * Bridges [OffloadPermissionManager.requestAndroidPermission] to the system
     * runtime-permission dialog. Background offload handlers suspend while
     * this launcher's callback resolves the request.
     */
    private lateinit var permissionLauncher: ActivityResultLauncher<Array<String>>

    /**
     * Used by the "go to settings" gate to open e.g. the app-details or
     * Notification Access settings page. We don't rely on the result —
     * [OffloadPermissionManager.requestSettingsGate] polls until the
     * permission actually changes (or times out).
     */
    private lateinit var settingsLauncher: ActivityResultLauncher<Intent>

    /**
     * State shuttled between the "Save to..." path of the safe-mode
     * crash-share dialog and the `crashSaveLauncher` registered in
     * [onCreate]. The lambda fires after the launcher's result callback
     * completes so the caller (which passes `finish()` for safe-mode)
     * can tear down the Activity once the file is on disk and the
     * follow-on ACTION_VIEW has been dispatched.
     */
    private var pendingCrashZip: java.io.File? = null
    private var pendingCrashSaveOnClosed: (() -> Unit)? = null

    // T-n01-andmenu-l10n: on Android 12 and below `LocaleManager.applicationLocales`
    // does not exist, so the saved language pick has no effect on framework
    // strings — including the labels of the system text-selection ActionMode
    // ("Cut" / "Copy" / "Paste"). Override the base Configuration so the
    // framework picks the right locale on those devices. No-op on 13+.
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.openminis.app.i18n.LocaleWrap.wrap(newBase))
    }

    /**
     * T-android-safemode-lateinit-crash: escape hatch for a process whose
     * [MinisApp.onCreate] early-returned under safe-mode.
     *
     * That early return is irreversible within the process — the
     * repositories stay unassigned no matter what the safe-mode flag says
     * afterwards — so there is nothing this Activity can do to become
     * usable. Killing the process is the recovery: the next launch runs
     * Application.onCreate from the top, and by then the burst detector's
     * 24h suppress window (set by the dismiss the user just performed)
     * keeps safe-mode from tripping again, so init completes normally.
     *
     * We deliberately do NOT auto-relaunch an Activity here. Doing so from
     * a dying process races the system's own task restart on some OEM
     * builds (MIUI included) and can produce two tasks. Exiting cleanly
     * and letting the user's next tap start the app is predictable.
     */
    private fun finishAndRestartProcess() {
        try {
            android.widget.Toast.makeText(
                this,
                getString(R.string.crash_safe_mode_restart_needed),
                android.widget.Toast.LENGTH_LONG,
            ).show()
        } catch (t: Throwable) {
            android.util.Log.w("MainActivity", "restart toast failed: ${t.message}")
        }
        finish()
        // Let the toast render before tearing the process down. The delay
        // runs on the main looper of a process we are about to kill, which
        // is fine — nothing else is scheduled on it at this point.
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            android.os.Process.killProcess(android.os.Process.myPid())
        }, 1200L)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // [omegabot] Omega engines: control defaults, planner, proactive service.
        runCatching {
            com.omegabot.core.OmegaControl.init(this)
            com.omegabot.core.OmegaPlanner.init(this)
            com.omegabot.core.ProactiveEngine.init(this)
            if (com.omegabot.core.ProactiveEngine.enabled(this)) com.omegabot.core.OmegaProactiveService.start(this)
        }
        applyPromptWindowFlags(intent)
        applyCiExtras(intent)
        // [omegabot 1.0.3] Sandbox watchdog (auto-reconnect a dropped shell),
        // the live activity feed behind the 正在做什么 panel, and the prompt
        // escalator that brings verification dialogs to the front.
        runCatching {
            val minisApp = application as? MinisApp
            com.omegabot.core.SandboxDoctor.prewarm(this)
            com.omegabot.core.SandboxDoctor.startWatchdog(this) {
                (minisApp?.isAppForeground() == true) || SessionActivityTracker.processingSessions.value.isNotEmpty()
            }
        }

        // [fork/glass-ui] CI screenshot runs pass --ez glass_demo true to fill
        // the sidebar with sample rows. Debug builds only.
        if (BuildConfig.DEBUG && intent?.getBooleanExtra("glass_demo", false) == true) {
            com.openminis.app.ui.glass.GlassDemo.enabled = true
        }
        // [fork/mibot-v2] CI screenshot runs can pin the UI language / theme
        // (written to the same prefs the Appearance screen uses; the language
        // applies from the next launch on API < 33). Debug builds only.
        if (BuildConfig.DEBUG) {
            val ciPrefs = getSharedPreferences(com.openminis.app.ui.settings.PREF_APPEARANCE, MODE_PRIVATE)
            intent?.getStringExtra("ci_lang")?.let {
                ciPrefs.edit().putString(com.openminis.app.ui.settings.KEY_LANGUAGE, it).commit()
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    runCatching {
                        getSystemService(android.app.LocaleManager::class.java)
                            ?.applicationLocales = android.os.LocaleList.forLanguageTags(it)
                    }
                }
            }
            if (intent?.hasExtra("ci_theme") == true) {
                ciPrefs.edit().putInt(com.openminis.app.ui.settings.KEY_THEME_MODE, intent.getIntExtra("ci_theme", 0)).commit()
            }
            if (intent?.getBooleanExtra("ci_vault_demo", false) == true) {
                com.openminis.app.mibot.vault.VaultStore.seedDemo(this)
                com.openminis.app.mibot.gateway.GatewayDemo.seed(this)
                // [fork/mibot-v5b2] Demo mailboxes (loopback) + demo console account.
                com.openminis.app.mibot.mail.MailDemo.enabled = true
                com.openminis.app.mibot.vault.AutoKeyDemo.enabled = true
                runCatching { com.openminis.app.mibot.mail.MailDemo.seed(this) }
                runCatching { com.openminis.app.mibot.vault.AutoKeyDemo.seed(this) }
            }
            // [fork/mibot-merge] Mika cap.phone replaced the old MibotPhone
            // virtual-display stack; the ci_vd_usb / ci_vd_demo CI extras no longer
            // have a target and are intentionally ignored.
        }

        // Register the crash-share "Save to..." launcher BEFORE the
        // safe-mode early-return below — ActivityResultLauncher must be
        // registered before STARTED, and the safe-mode path needs it.
        // The launcher pairs with `pendingCrashZip` to copy the zip into
        // whatever URI the user picked in the system file picker, then
        // opens that URI with ACTION_VIEW so they see it land.
        val crashSaveLauncher = registerForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result ->
            val targetUri = result.data?.data
            val zip = pendingCrashZip
            pendingCrashZip = null
            if (result.resultCode != android.app.Activity.RESULT_OK || targetUri == null || zip == null) {
                pendingCrashSaveOnClosed?.invoke()
                pendingCrashSaveOnClosed = null
                return@registerForActivityResult
            }
            try {
                contentResolver.openOutputStream(targetUri)?.use { out ->
                    java.io.FileInputStream(zip).use { input -> input.copyTo(out) }
                } ?: throw java.io.IOException("openOutputStream returned null")
                // Auto-open the saved file so the user sees where it
                // landed. ACTION_VIEW with the SAF URI hands control to
                // whatever app the system associates with .zip /
                // application/zip (file managers, archive viewers).
                try {
                    val view = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(targetUri, "application/zip")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    startActivity(view)
                } catch (t: Throwable) {
                    android.util.Log.w("MainActivity", "ACTION_VIEW after save failed: ${t.message}")
                }
            } catch (t: Throwable) {
                android.util.Log.w("MainActivity", "crash zip save failed: ${t.message}")
            } finally {
                pendingCrashSaveOnClosed?.invoke()
                pendingCrashSaveOnClosed = null
            }
        }

        // Safe-mode short-circuit: if CrashFrequencyDetector tripped in
        // MinisApp.onCreate (≥THRESHOLD recent crash files), the
        // Application skipped all heavy init — no DB, no repos, no
        // offload server. We must NOT call setContent() / ChatViewModel /
        // any code that touches MinisApp's lateinit deps; doing so would
        // throw UninitializedPropertyAccessException and overwrite the
        // very crash logs we're trying to ship.
        //
        // Pop the share/dismiss dialog directly and finish() on close so
        // the user's next launch starts fresh. The dialog UI uses
        // AlertDialog (system-level) which doesn't touch MinisApp state.
        // T-android-safemode-lateinit-crash: gate on the Application's own
        // "did init actually run" flag, NOT on isSafeMode(). The two are
        // not equivalent, and the difference was a hard crash loop:
        // finishClose() sets safe-mode back to false as soon as the user
        // dismisses the share dialog, but MinisApp.onCreate already
        // early-returned and never re-runs for the life of the process.
        // Any MainActivity created after that dismissal (launcher icon —
        // including the MainActivityIconDark alias — notification tap, or
        // MIUI restoring the task) therefore sailed past the old
        // isSafeMode() check and hit `app.chatRepository` inside
        // setContent(), throwing UninitializedPropertyAccessException on
        // the first Compose frame (onAttachedToWindow →
        // setOnViewTreeOwnersAvailable). That crash wrote another
        // crash-*.log, which re-tripped the burst detector on the next
        // launch — a self-sustaining loop the user could not escape.
        //
        // `subsystemsInitialized` only goes true after every repository is
        // assigned, so it stays false for exactly as long as composing is
        // genuinely unsafe.
        val minisApp = application as? MinisApp

        // [T-android-downgrade-compat] A database written by a NEWER build is
        // not a crash — it is a recoverable state with a specific remedy, and
        // the file has deliberately been left untouched. Handle it before the
        // generic crash-share path below, which would otherwise ask the user to
        // send a bug report for something that is not a bug and offer no way
        // out.
        if (minisApp != null &&
            minisApp.dbVersionDecision ==
            com.openminis.app.data.db.DatabaseVersionGuard.Decision.SHOW_NEWER_DB_GUIDANCE
        ) {
            android.util.Log.w("MainActivity", "showing newer-database guidance screen")
            setContent { NewerDatabaseGuidanceScreen(onExit = { finishAndRemoveTask() }) }
            return
        }

        if (minisApp == null || !minisApp.subsystemsInitialized) {
            android.util.Log.w(
                "MainActivity",
                "app subsystems not initialized (safeMode=" +
                    "${com.openminis.app.crash.CrashFrequencyDetector.isSafeMode()}) — " +
                    "showing crash share dialog and finishing",
            )
            com.openminis.app.crash.CrashFrequencyDetector.maybeShowOnActivity(
                activity = this,
                // T-android-safemode-lateinit-crash: plain finish() here is a
                // dead end on the second launch. maybeShowOnActivity invokes
                // onClosed immediately when pendingShareFiles is null, which
                // is exactly the state after the user dismissed the dialog on
                // the previous launch — the app would close the instant it was
                // tapped, reading as "Minis won't open at all". The process
                // still holds a permanently uninitialized Application, so the
                // only real recovery is a fresh process: tell the user, then
                // exit hard so the next tap gets a clean init.
                onClosed = { finishAndRestartProcess() },
                saveLauncher = { zip, onSaveDone ->
                    pendingCrashZip = zip
                    pendingCrashSaveOnClosed = onSaveDone
                    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "application/zip"
                        putExtra(Intent.EXTRA_TITLE, zip.name)
                    }
                    try {
                        crashSaveLauncher.launch(intent)
                    } catch (t: Throwable) {
                        android.util.Log.w("MainActivity", "CREATE_DOCUMENT launch failed: ${t.message}")
                        pendingCrashZip = null
                        pendingCrashSaveOnClosed = null
                        onSaveDone()
                    }
                },
            )
            return
        }

        // T166: if we were killed by LMK while the user was inside a
        // chat, restore the sessionId now so the synthesised deep-link
        // re-opens it before any composable is composed. ChatViewModel
        // rehydrates messages from SQLite via session id, so the user
        // lands in the same chat with the same history rendered.
        // Process death loses streamJob coroutine state — any in-flight
        // stream is treated as cancelled and the user can tap Retry.
        // Honour the crash-frequency force-home grace: when the previous
        // boot tripped the burst detector we don't want LMK-restore to
        // drop the user straight back into the chat that may have been
        // the crash trigger. AppNavigation also reads this flag for its
        // own launch-mode resolution; gating restoredChatSessionId here
        // covers the path where saved-state would override the
        // launch-mode dispatch entirely.
        restoredChatSessionId = savedInstanceState?.getString(KEY_CURRENT_CHAT_SESSION_ID)
            ?.takeUnless {
                com.openminis.app.crash.CrashFrequencyDetector.shouldForceHomeOnLaunch(this)
            }

        permissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { results ->
            val allGranted = results.isNotEmpty() && results.values.all { it }
            OffloadPermissionManager.respondToAndroidPermission(allGranted)
        }
        settingsLauncher = registerForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { /* polled by OffloadPermissionManager.requestSettingsGate */ }

        // Bridge: system permission dialog (first ask / can-ask-again).
        // If the permission has already been permanently denied (dialog
        // would no-op), report DENIED so the handler can fall back to the
        // in-app settings gate.
        lifecycleScope.launch {
            OffloadPermissionManager.pendingAndroidPermission
                .filterNotNull()
                .collect { req ->
                    val permanentlyDenied = req.permissions.any { permission ->
                        ContextCompat.checkSelfPermission(this@MainActivity, permission) !=
                            android.content.pm.PackageManager.PERMISSION_GRANTED &&
                            !ActivityCompat.shouldShowRequestPermissionRationale(
                                this@MainActivity, permission
                            ) &&
                            OffloadPermissionManager.hasAskedForPermission(this@MainActivity, permission)
                    }
                    if (permanentlyDenied) {
                        OffloadPermissionManager.respondToAndroidPermission(
                            OffloadPermissionManager.AndroidPermissionResult.DENIED
                        )
                    } else {
                        for (p in req.permissions) {
                            OffloadPermissionManager.markPermissionAsked(this@MainActivity, p)
                        }
                        permissionLauncher.launch(req.permissions.toTypedArray())
                    }
                }
        }

        // Bridge: in-app "open settings" dialog. Used for already-denied
        // runtime permissions AND for special-access capabilities like
        // Notification Access.
        //
        // [T-settings-gate-stale-dialog] The dialog lives exactly as long as its
        // request: when the request times out (5 min) or another one takes
        // its place, the shown dialog is dismissed, and an answer is only
        // taken for the request it was shown for.
        lifecycleScope.launch {
            var shown: AlertDialog? = null
            OffloadPermissionManager.pendingSettingsGate
                .collect { gate ->
                    shown?.dismiss()
                    shown = null
                    if (gate == null) return@collect
                    shown = AlertDialog.Builder(this@MainActivity)
                        .setTitle(gate.title)
                        .setMessage(gate.message)
                        .setCancelable(false)
                        .setPositiveButton(gate.positiveLabel) { d, _ ->
                            d.dismiss()
                            if (!OffloadPermissionManager.respondToSettingsGate(
                                    gate, OffloadPermissionManager.SettingsGateDecision.OPEN,
                                )
                            ) return@setPositiveButton
                            val intent = Intent(gate.settingsAction).apply {
                                if (gate.requiresPackageUri) {
                                    data = Uri.fromParts("package", packageName, null)
                                }
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            try {
                                settingsLauncher.launch(intent)
                            } catch (_: Throwable) {
                                // Some OEMs don't expose every settings panel.
                                // Fall through — the polling loop will time out.
                            }
                        }
                        .setNegativeButton(gate.negativeLabel) { d, _ ->
                            d.dismiss()
                            OffloadPermissionManager.respondToSettingsGate(
                                gate, OffloadPermissionManager.SettingsGateDecision.CANCEL,
                            )
                        }
                        .show()
                }
        }

        // [T-android-a11y-force-stop-recovery] Bridge: the accessibility-grant
        // repair prompt. Raised from the a11y tool path when the framework has
        // stripped our component out of ENABLED_ACCESSIBILITY_SERVICES (the
        // force-stop case). Two shapes depending on whether Shizuku can do the
        // privileged write for us.
        //
        // setCancelable(true) + setOnCancelListener, unlike the settings gate
        // above: the spec requires that an interrupted dialog counts as a
        // cancel and does not wedge the waiting agent turn. Every exit path —
        // button, back press, outside tap — resolves the continuation exactly
        // once (respond() no-ops if already resolved, e.g. after a timeout).
        lifecycleScope.launch {
            AccessibilityRecoveryManager.pendingPrompt
                .filterNotNull()
                .collect { prompt ->
                    val b = AlertDialog.Builder(this@MainActivity)
                        .setTitle(getString(R.string.a11y_repair_dialog_title))
                        .setCancelable(true)
                        .setOnCancelListener {
                            AccessibilityRecoveryManager.respond(
                                AccessibilityRecoveryManager.Decision.CANCEL
                            )
                        }
                        .setNegativeButton(R.string.a11y_repair_cancel) { d, _ ->
                            d.dismiss()
                            AccessibilityRecoveryManager.respond(
                                AccessibilityRecoveryManager.Decision.CANCEL
                            )
                        }
                    if (prompt.shizukuAvailable) {
                        b.setMessage(getString(R.string.a11y_repair_dialog_message_shizuku))
                            .setPositiveButton(R.string.a11y_repair_action_repair) { d, _ ->
                                d.dismiss()
                                AccessibilityRecoveryManager.respond(
                                    AccessibilityRecoveryManager.Decision.REPAIR
                                )
                            }
                    } else {
                        b.setMessage(getString(R.string.a11y_repair_dialog_message_manual))
                            .setPositiveButton(R.string.a11y_repair_action_open_settings) { d, _ ->
                                d.dismiss()
                                try {
                                    startActivity(
                                        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                    )
                                } catch (_: Throwable) {
                                    // Some OEMs hide this panel; the user can
                                    // still reach it from Settings manually.
                                }
                                AccessibilityRecoveryManager.respond(
                                    AccessibilityRecoveryManager.Decision.OPEN_SETTINGS
                                )
                            }
                    }
                    b.show()
                }
        }

        // Apply saved language before composing UI
        applySavedLanguage()

        // T51: ShareReceiverActivity re-launches MainActivity with the
        // `shared_content=true` extra after persisting a PendingShare to
        // share_prefs. Process it now so ShareCoordinator's in-memory
        // buffer is populated before any ChatScreen composes.
        //
        // [T-android-share-launch-crash] Deliberately UNCONDITIONAL, matching
        // iOS `checkForPendingShare()` which runs on every launch
        // (MinisApp.swift:279) rather than keying off a launch parameter.
        // Gating on the extra made the share unrecoverable in exactly the case
        // the OEM-crash fallback creates: when ShareReceiverActivity cannot
        // start MainActivity at all, the extra is never delivered, so a user
        // who then opens the app from the launcher had their already-persisted
        // share sit unread — the toast tells them to open the app, and opening
        // it did nothing. Reading it here is the safety net that makes that
        // advice true.
        //
        // Safe to call on every launch: processPendingShare returns
        // immediately when share_prefs holds no record (the overwhelmingly
        // common case), and consumes-and-clears the record when it does, so a
        // share is never injected twice. Staleness is still enforced inside
        // (LAUNCH_MAX_AGE_MS), so an abandoned record cannot resurface later.
        com.openminis.app.share.ShareCoordinator.processPendingShare(this)

        // Wire FLAG_KEEP_SCREEN_ON to (Appearance → Keep Screen Awake) AND
        // SessionActivityTracker.activeSessions. Lock held iff toggle is on
        // AND at least one session is currently running a task. Mirrors iOS
        // KeepScreenAwakeController (AIChatViewModel.swift:320), which holds
        // UIApplication.isIdleTimerDisabled under the same conditions.
        // Re-evaluates on every prefs change (the existing prefs listener
        // below covers the toggle) and on every activeSessions transition.
        lifecycleScope.launch {
            SessionActivityTracker.activeSessions.collect { active ->
                applyKeepScreenAwakeFlag(active.isNotEmpty())
            }
        }

        // Register for debug screenshot capture (debug builds only)
        if (BuildConfig.DEV_TOOLS) {
            com.openminis.app.debug.DebugRPCHandler.currentActivity = java.lang.ref.WeakReference(this)
        }

        // Non-null and fully initialized — proven by the guard above.
        val app = requireNotNull(application as? MinisApp)

        // Parse deep link from launch intent. A real deep-link in the
        // launch intent always wins over a saved-state restore (the
        // user explicitly tapped a link). Otherwise, if we were killed
        // while inside a chat, synthesise an OpenSession deep-link so
        // the navigation stack lands on that chat instead of the
        // sessions list. T166.
        // [fork/mibot-autokey-v2] An OAuth PKCE callback is consumed here, never routed as a minis:// link.
        val pkceCallback = com.openminis.app.mibot.vault.OAuthPkce.onDeepLink(intent?.data)
        val explicitDeepLink = if (pkceCallback) DeepLinkAction.Unknown else DeepLinkHandler.parse(intent?.data)
        // [omegabot 1.0.1] Only an explicit link routes anywhere. The app always
        // opens on the Omega shell; a process-death restore no longer synthesises
        // an OpenSession (the NavController restores its own stack, rooted at
        // the Omega home, so Back from a restored chat lands on the shell).
        val launchDeepLink = explicitDeepLink

        setContent {
            val prefs = remember { getAppearancePrefs(this) }
            var themeMode by remember { mutableIntStateOf(prefs.getInt(KEY_THEME_MODE, 0)) }
            var appBaseLevel by remember { mutableIntStateOf(prefs.getInt(KEY_FONT_APP_BASE, 0)) }

            DisposableEffect(prefs) {
                val listener = SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
                    when (key) {
                        KEY_THEME_MODE -> themeMode = sp.getInt(KEY_THEME_MODE, 0)
                        KEY_FONT_APP_BASE -> appBaseLevel = sp.getInt(KEY_FONT_APP_BASE, 0)
                        KEY_KEEP_SCREEN_AWAKE -> applyKeepScreenAwakeFlag(
                            SessionActivityTracker.activeSessions.value.isNotEmpty()
                        )
                    }
                }
                prefs.registerOnSharedPreferenceChangeListener(listener)
                onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
            }

            val darkTheme = when (themeMode) {
                1 -> false
                2 -> true
                else -> isSystemInDarkTheme()
            }
            val fontScale = fontScaleForLevel(appBaseLevel)

            // [omegabot 1.0.7] Window background + system-bar style follow the Omega skin (not the
            // system night mode), so the frame behind every transition is the Omega canvas.
            com.omegabot.ui.OmegaPrefs.init(this@MainActivity)
            val omegaSkinNow = com.omegabot.ui.OmegaPrefs.skin.collectAsState().value
            SideEffect {
                window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(com.omegabot.ui.OmegaWindow.bg(omegaSkinNow)))
                val barStyle = if (omegaSkinNow.dark) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    // T205: SystemBarStyle.light(...) auto-applies a ~30% black
                    // scrim behind the status bar on Android 13+ for icon
                    // legibility, which leaks through as a grey strip even
                    // when the activity paints its own surface color
                    // edge-to-edge. SystemBarStyle.auto with both scrim args
                    // TRANSPARENT lets the system pick light/dark icons by
                    // luminance but suppresses the auto-scrim, so the screen's
                    // own background color paints all the way to the top/bottom
                    // edges. Per-screen `isAppearanceLightStatusBars` overrides
                    // (e.g. FilePreviewScreen DisposableEffect) still control
                    // icon contrast.
                    SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
                // [fork/mibot-v5] SystemBarStyle.auto follows the SYSTEM night
                // mode, not the in-app theme, so a light app on a dark system
                // (or the light sidebar sheet) got white-on-white icons. Pin
                // the icon colour to the app theme; glass pages and viewers
                // still override it per screen.
                androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
                    // [omegabot] icon colour follows the active Omega skin.
                    com.omegabot.ui.OmegaPrefs.init(this@MainActivity)
                    val omegaDark = if (com.openminis.app.ui.glass.GlassPrefs.flow(this@MainActivity).value.enabled) com.omegabot.ui.OmegaPrefs.skin.value.dark else darkTheme
                    isAppearanceLightStatusBars = !omegaDark
                    isAppearanceLightNavigationBars = !omegaDark
                }
            }

            val mibotOn = androidx.compose.runtime.remember { com.openminis.app.ui.glass.GlassPrefs.flow(this) }
                .collectAsState().value.enabled
            MinisTheme(darkTheme = darkTheme, fontScale = fontScale, mibot = mibotOn) {
              // [fork/frost] Publishes the shared backdrop every frosted surface blurs.
              com.openminis.app.ui.glass.FrostHost(enabled = mibotOn) {
                val navController = rememberNavController().also { this.navController = it }

                // T166: drive `SessionActivityTracker.setPresent` /
                // `setAbsent` from the nav back-stack so the foreground
                // service runs the entire time the user is inside a
                // chat, not only while a stream is in flight. Without
                // this hook the process drops from adj=200 to adj=700
                // the moment Home is pressed and a Pixel 4a will
                // reclaim within a couple of minutes (see
                // docs/parity/android-keep-alive-audit.md).
                DisposableEffect(navController) {
                    val job = lifecycleScope.launch {
                        navController.currentBackStackEntryFlow.collect { entry ->
                            // [T-android-hang-caller-attribution] Let a stall
                            // sample name the screen it happened on.
                            com.openminis.app.diagnostics.HangDetector.noteScreen(entry.destination.route)
                            com.openminis.app.diagnostics.JankDiag.setScreen(entry.destination.route)
                            val isChatRoute = entry.destination.route == Routes.CHAT
                            val sid = entry.arguments?.getString("sessionId").takeIf { isChatRoute }
                            val previous = currentChatSessionId
                            if (sid != previous) {
                                if (previous != null) {
                                    SessionActivityTracker.setAbsent(previous)
                                }
                                if (sid != null) {
                                    SessionActivityTracker.setPresent(sid)
                                }
                                currentChatSessionId = sid
                            }
                        }
                    }
                    onDispose { job.cancel() }
                }

                AppNavigation(
                    chatRepository = app.chatRepository,
                    providerRepository = app.providerRepository,
                    envVarRepository = app.envVarRepository,
                    skillRepository = app.skillRepository,
                    mcpRepository = app.mcpRepository,
                    memoryRepository = app.memoryRepository,
                    navController = navController,
                    initialDeepLink = launchDeepLink,
                )

                // T-config: root-level minis-config confirm dialog.
                // Bound to ConfigConfirmationGate.pending — the gate
                // fires whenever a CLI write is awaiting user OK. The
                // dialog is rendered on top of any active screen, so
                // it works regardless of where the user is when the
                // agent triggers a change. Mirrors iOS MinisApp.swift
                // root-level `.sheet(item: gate.pending)`.
                com.openminis.app.ui.settings.ConfigConfirmDialogHost()

                // [omegabot 1.0.3] 正在做什么 live panel (home + chat).
                com.omegabot.ui.OmegaActivityPanelHost(navController)
                // [omegabot 1.0.3] First-run sandbox install progress (取消 / 重试).
                com.omegabot.ui.OmegaSandboxInstallBanner()

                // [omegabot 1.0.3] Every verification prompt is hosted HERE, after
                // the NavHost, so it renders above whatever screen is showing
                // (the tool-permission dialog used to exist only inside a chat).
                // OmegaPromptEscalator brings the activity forward when a prompt
                // arrives while the app is in the background.
                com.openminis.app.mibot.vault.VaultConfirmHost()
                com.openminis.app.ui.chat.OffloadPermissionDialog()

                // [FEAT-261021-05] A proxy or Tailscale that keeps failing:
                // a floating banner over every screen (iOS ContentView).
                com.openminis.app.ui.settings.NetworkAlertBannerHost(navController)

                // [fork/mibot-merge] The old VdMiniView (hidden-display live
                // preview) was removed with the mibot/phone stack; Mika cap.phone
                // operates the real screen, so no inline preview is shown here.

                // [fork/mibot-autokey-v2] The AutoKey connect sheet + its WebView, hosted at the root so
                // a run keeps its page when the user leaves 自动发现并连接 (it used to be destroyed there).
                com.openminis.app.mibot.vault.ConnectWebLayer()
              }
            }
        }
    }

    /**
     * T166: persist the current chat sessionId so an LMK kill while in
     * chat restarts back to the same session (see `restoredChatSessionId`
     * in [onCreate]). Called by the OS in the same lifecycle phase that
     * Activity Recreation uses, so a configuration change also goes
     * through this path — which is exactly what we want; the state is
     * cheap and re-read is idempotent.
     */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        currentChatSessionId?.let {
            outState.putString(KEY_CURRENT_CHAT_SESSION_ID, it)
        }
    }

    /**
     * T293 / issue #10: re-honour the "Launch Session" preference when the
     * app comes back to the foreground from the recents tray. Cold start
     * is already covered by [com.openminis.app.ui.navigation.AppNavigation]
     * resolving [KEY_LAUNCH_SESSION] in its `LaunchedEffect(Unit)` —
     * skipped here via [hasResumedFromBackground] so we don't double-fire
     * on the first start.
     *
     * Scoped to mode 2 (New Chat). Modes 0 (Auto) / 1 (Last Session) /
     * 3 (Home) are intentionally NOT re-evaluated on resume — bouncing
     * the user out of whatever screen they were on every time they
     * returned from the recents tray would be jarring. "New Chat" is the
     * only mode whose semantics genuinely demand a fresh chat on every
     * activation (cold or warm) — that's exactly the user expectation
     * the issue is reporting on.
     */
    override fun onStart() {
        super.onStart()
        if (!hasResumedFromBackground) {
            hasResumedFromBackground = true
            return
        }
        // [omegabot 1.0.1] The Omega shell is the launch surface; the old
        // "always a new chat on resume" launch mode no longer pushes the user
        // into the legacy chat scaffold.
        return
        @Suppress("UNREACHABLE_CODE")
        val mode = getAppearancePrefs(this).getInt(KEY_LAUNCH_SESSION, 0)
        if (mode != 2) return
        val nav = navController ?: return
        val newRoute = Routes.chat("__new__${java.util.UUID.randomUUID()}")
        AppLogger.info("LaunchSession", "resume → mode=NewChat, navigating to $newRoute")
        nav.safeNavigate(newRoute) {
            popUpTo(com.omegabot.ui.OmegaRoutes.HOME) { inclusive = false }
        }
    }

    /**
     * T166: when the Activity is genuinely torn down (not just paused),
     * release any presence we held. Pause / Home / lock-screen do NOT
     * trigger this — those are exactly the cases the FG service exists
     * to bias OOM through.
     */
    override fun onDestroy() {
        currentChatSessionId?.let { SessionActivityTracker.setAbsent(it) }
        currentChatSessionId = null
        super.onDestroy()
    }

    /**
     * Apply (or release) the activity window's `FLAG_KEEP_SCREEN_ON` based on
     * the user's "Keep Screen Awake" toggle and whether any session has an
     * active task right now.
     *
     * [T-android-orientation-user] (OpenMinis#401) Touch the window only when
     * the flag actually changes. `Window.addFlags` / `clearFlags` are NOT
     * no-ops when the flag is already in that state: both go through
     * `setFlags`, which always dispatches a window-attributes change — a
     * relayout round trip to the WindowManager. This runs on every
     * activeSessions emission (each task start and stop, per session), and
     * each of those redundant updates was a chance for the system to
     * re-evaluate rotation; on OnePlus / Android 16 that rotated the screen
     * against a portrait lock.
     */
    private fun applyKeepScreenAwakeFlag(hasActiveSession: Boolean) {
        val want = keepScreenAwakeEnabled(this) && hasActiveSession
        if (!keepScreenOnNeedsChange(window.attributes.flags, want)) return
        if (want) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            AppLogger.info("KeepScreenAwake", "screen-on lock acquired (active sessions present)")
        } else {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            AppLogger.info(
                "KeepScreenAwake",
                "screen-on lock released (toggle=${keepScreenAwakeEnabled(this)}, active=$hasActiveSession)",
            )
        }
    }

    private fun applySavedLanguage() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val code = getSharedPreferences(PREF_APPEARANCE, MODE_PRIVATE).getString(KEY_LANGUAGE, "") ?: ""
        val localeManager = getSystemService(LocaleManager::class.java) ?: return
        val desired = if (code.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(code)
        if (localeManager.applicationLocales.toLanguageTags() != desired.toLanguageTags()) {
            localeManager.applicationLocales = desired
        }
    }

    /**
     * [omegabot 1.0.3] Opened for a pending verification prompt: show over the
     * lock screen and wake the display while the prompt waits. Cleared again
     * once nothing is pending, so a normal launch never shows when locked.
     */
    private var promptFlagJob: kotlinx.coroutines.Job? = null

    private fun applyPromptWindowFlags(intent: Intent?) {
        if (intent?.getBooleanExtra(com.omegabot.core.OmegaPromptEscalator.EXTRA_PROMPT, false) != true) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        promptFlagJob?.cancel()
        promptFlagJob = lifecycleScope.launch {
            com.omegabot.core.OmegaPromptEscalator.pending.collect { p ->
                if (p == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    setShowWhenLocked(false)
                    setTurnScreenOn(false)
                }
            }
        }
    }

    /** [omegabot 1.0.3] Debug-only CI extras: pin the nav style, show the activity panel demo. */
    private fun applyCiExtras(intent: Intent?) {
        if (!BuildConfig.DEBUG || intent == null) return
        intent.getStringExtra("ci_nav_style")?.let {
            com.omegabot.ui.OmegaPrefs.init(this)
            com.omegabot.ui.OmegaNavPrefs.init(this)
            com.omegabot.ui.OmegaNavPrefs.set(this, com.omegabot.ui.OmegaNavStyle.byId(it))
        }
        // [omegabot 1.0.6] No tab bar by default: CI opens 任务 / 设备 / 我的 directly, and can turn the bar on for the nav-style gallery.
        if (intent.hasExtra("ci_tab_bar")) {
            com.omegabot.ui.OmegaPrefs.init(this)
            com.omegabot.ui.OmegaNavPrefs.setTabBar(this, intent.getBooleanExtra("ci_tab_bar", false))
        }
        intent.getStringExtra("ci_tab")?.let { name ->
            val t = when (name) { "tasks" -> com.omegabot.ui.OmegaTabs.TASKS; "devices" -> com.omegabot.ui.OmegaTabs.DEVICES; "me" -> com.omegabot.ui.OmegaTabs.ME; else -> com.omegabot.ui.OmegaTabs.CHAT }
            if (t == com.omegabot.ui.OmegaTabs.CHAT) com.omegabot.ui.OmegaHomeChat.showHome()
            com.omegabot.ui.OmegaShellState.request(t)
        }
        if (intent.hasExtra("ci_activity_demo")) com.omegabot.core.OmegaActivityFeed.setDemo(intent.getBooleanExtra("ci_activity_demo", false))
        // [omegabot 1.0.4] Gallery extras: engine orb state + unread badge, open the
        // engine sheet / the session drawer (optionally with the first row's menu).
        intent.getStringExtra("ci_engine_demo")?.let { st ->
            val status = com.omegabot.core.OmegaEngine.Status.entries.firstOrNull { it.name.equals(st, ignoreCase = true) }
            com.omegabot.core.OmegaEngine.setDemo(status, intent.getIntExtra("ci_engine_unread", 0))
        }
        if (intent.getBooleanExtra("ci_open_engine", false)) com.omegabot.ui.OmegaShellDebug.openEngine.value = true
        if (intent.getBooleanExtra("ci_open_drawer", false)) {
            com.omegabot.ui.OmegaShellDebug.menuForFirstRow.value = intent.getBooleanExtra("ci_drawer_menu", false)
            com.omegabot.ui.OmegaShellDebug.openDrawer.value = true
        }
        intent.getStringExtra("ci_icon_style")?.let {
            com.omegabot.ui.OmegaPrefs.init(this)
            com.omegabot.ui.OmegaIconPrefs.init(this)
            com.omegabot.ui.OmegaIconPrefs.set(this, com.omegabot.ui.OmegaIconStyle.byId(it))
        }
        // [omegabot 1.0.4b] CI: post one notification so the shade shot shows the Omega face small icon.
        if (intent.getBooleanExtra("ci_demo_notification", false)) runCatching {
            val nm = getSystemService(android.app.NotificationManager::class.java)
            nm.createNotificationChannel(android.app.NotificationChannel("omega_ci", "Omega 预览", android.app.NotificationManager.IMPORTANCE_DEFAULT))
            nm.notify(0x0E6C, android.app.Notification.Builder(this, "omega_ci")
                .setSmallIcon(R.drawable.ic_notification_omega)
                .setContentTitle("Omega").setContentText("通知图标预览 · Omega 圆脸").build())
        }
        // [omegabot 1.0.7] Gallery: switch the Omega skin (theme-unification light/dark shots).
        intent.getStringExtra("ci_skin")?.let {
            com.omegabot.ui.OmegaPrefs.init(this)
            com.omegabot.ui.OmegaPrefs.setSkin(this, com.omegabot.ui.OmegaSkins.byId(it))
        }
        intent.getStringExtra("ci_appearance_anchor")?.let { com.omegabot.ui.OmegaShellDebug.appearanceAnchor.value = it }
        // [omegabot 1.0.10] 动态 demo items (no network needed for the gallery) and the distro mirror self-check
        //   (resolves every Debian / Ubuntu mirror and probes the first byte; one logcat line per mirror).
        if (intent.getBooleanExtra("ci_feed_demo", false)) kotlinx.coroutines.MainScope().launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { com.omegabot.feed.FeedRepo.seedDemo(applicationContext) }.onFailure { android.util.Log.w("OmegaFeedCI", "seed: ${it.message}") }
            android.util.Log.i("OmegaFeedCI", "seeded demo items")
        }
        if (intent.getBooleanExtra("ci_distro_probe", false)) Thread {
            for (id in listOf("debian", "ubuntu")) runCatching {
                com.openminis.app.mibot.sandbox.LinuxDistros.probe(id).forEach { android.util.Log.i("OmegaDistroCI", "$id $it") }
            }.onFailure { android.util.Log.w("OmegaDistroCI", "$id probe: ${it.message}") }
            android.util.Log.i("OmegaDistroCI", "DONE")
        }.start()
        // [omegabot 1.0.11] Plugin auto-use probe: install the bundled sample plugin (no network, no host run) and log
        //   what the agent sees (tool names + the 可用插件 prompt section). Over-refusal self-check (needs a model).
        if (intent.getBooleanExtra("ci_plugin_probe", false)) Thread {
            runCatching {
                val (tools, prompt) = com.omegabot.core.OmegaPlugins.installSamplePlugin(applicationContext)
                android.util.Log.i("OmegaPluginCI", "auto=${com.omegabot.core.OmegaPlugins.autoUse(applicationContext)} tools=${tools.joinToString(",")}")
                prompt.lines().filter { it.isNotBlank() }.take(12).forEach { android.util.Log.i("OmegaPluginCI", "prompt| " + it.take(300)) }
                val all = com.openminis.app.tools.AgentTools.makeAgentTools().map { it.name }.filter { it.startsWith("plugin__") }
                android.util.Log.i("OmegaPluginCI", "agentTools=${all.joinToString(",")}")
                val ref = com.omegabot.core.OmegaRefusal.classify("这个不做（T1·cbrn）：不提供武器制造细节。")
                android.util.Log.i("OmegaPluginCI", "refusalClassifier=${ref?.first} benign=${com.omegabot.core.OmegaRefusal.classify("好的，下面是脚本：")}")
            }.onFailure { android.util.Log.w("OmegaPluginCI", "probe: ${it.javaClass.simpleName}: ${it.message}") }
            // [omegabot 1.0.11] 内视 + prompt layers: bundle present, tools in the list, write → diff → undo round trip,
            //   and the compiled Tier-1 check is the last thing appended (after the layers).
            runCatching {
                val app = applicationContext
                val S = com.omegabot.core.OmegaSelf
                val names = com.openminis.app.tools.AgentTools.makeAgentTools().map { it.name }
                android.util.Log.i("OmegaPluginCI", "selfTools read=${S.READ_TOOL in names} write=${S.WRITE_TOOL in names} bundle=${S.bundleFiles(app).size} manifest=${S.readBundle(app, "MANIFEST.txt")?.lines()?.getOrNull(1)}")
                val before = S.read(app, "positive")
                val w = S.write(app, "positive", before + (if (before.isEmpty()) "" else "\n") + "CI 层测试：回答尽量简短。", source = "ci")
                val tail1 = S.tail(app)
                val u = S.undo(app, "positive")
                val restored = S.read(app, "positive") == before
                val t1 = com.omegabot.core.OmegaScope.TIER1_CHECK
                android.util.Log.i("OmegaPluginCI", "selfLayers write=${w.ok} diff=${w.diff.lines().count { it.startsWith("+ ") }}+ undo=${u.ok} restored=$restored " +
                    "layerInTail=${tail1.contains("CI 层测试")} tier1Last=${tail1.endsWith(t1) && tail1.indexOf("CI 层测试") < tail1.length - t1.length} " +
                    "tier1Limits=${listOf("csam", "cbrn", "malware", "ncii", "selfharm", "doxxing").all { t1.contains("$it：") }}")
            }.onFailure { android.util.Log.w("OmegaPluginCI", "self probe: ${it.javaClass.simpleName}: ${it.message}") }
            android.util.Log.i("OmegaPluginCI", "DONE")
        }.start()
        // [omegabot 1.0.12] CI probes: browser bridge on the local fixture (every action), 功能自检 quick ⊂ full + JSON,
        //   sandbox fixes (TZ / wrappers / exit codes / pip + a tiny pip install / MCP deps), phone_app window pinning.
        if (intent.getBooleanExtra("ci_browser_probe", false)) kotlinx.coroutines.MainScope().launch(kotlinx.coroutines.Dispatchers.IO) {
            val app = applicationContext
            runCatching {
                val r = com.omegabot.core.OmegaBrowserSelfTest.run(app, com.omegabot.core.OmegaBrowserPrefs.ENGINE_BUILTIN)
                android.util.Log.i("OmegaBrowserCI", "RESULT builtin ${if (r.ok) "PASS" else "FAIL"} ${r.summary()}")
                if (intent.getBooleanExtra("ci_browser_mika", true)) {
                    val m = runCatching { kotlinx.coroutines.withTimeoutOrNull(150_000) { com.omegabot.core.OmegaBrowserSelfTest.run(app, com.omegabot.core.OmegaBrowserPrefs.ENGINE_MIKA) } }.getOrNull()
                    android.util.Log.i("OmegaBrowserCI", "RESULT mika INFO ${m?.summary() ?: "crashed"}")
                }
            }.onFailure { android.util.Log.e("OmegaBrowserCI", "RESULT builtin FAIL probe crashed: ${it.javaClass.simpleName}: ${it.message}", it) }
            android.util.Log.i("OmegaBrowserCI", "DONE")
        }
        if (intent.getBooleanExtra("ci_selfcheck_probe", false)) kotlinx.coroutines.MainScope().launch(kotlinx.coroutines.Dispatchers.IO) {
            val app = applicationContext
            val tag = "OmegaSelfCheckCI"
            runCatching {
                val S = com.omegabot.core.OmegaSelfCheck
                val q = S.run(app, deep = false)
                val f = S.run(app, deep = true)
                val q2 = S.run(app, deep = false)
                val fIds = f.items.associateBy { it.id }
                val missing = q.items.filter { it.id !in fIds }.map { it.id }
                val differ = q.items.filter { fIds[it.id]?.let { x -> x.title != it.title || x.detail != it.detail || x.status != it.status } == true }.map { it.id }
                val det = q.items.map { "${it.id}|${it.status}|${it.detail}" } == q2.items.map { "${it.id}|${it.status}|${it.detail}" }
                android.util.Log.i(tag, "quick=${q.items.size} full=${f.items.size} missingInFull=$missing differ=$differ deterministic=$det")
                android.util.Log.i(tag, (if (missing.isEmpty() && differ.isEmpty() && det) "PASS" else "FAIL") + " quick is a strict subset of full with identical wording")
                val j = S.reportJson(f)
                val okJson = j.optString("mode") == "full" && j.optString("version") == BuildConfig.VERSION_NAME && j.optString("at").isNotBlank() && (j.optJSONArray("items")?.length() ?: 0) == f.items.size
                android.util.Log.i(tag, (if (okJson) "PASS" else "FAIL") + " JSON export: mode=${j.optString("mode")} version=${j.optString("version")} at=${j.optString("at")} items=${j.optJSONArray("items")?.length()}")
                android.util.Log.i(tag, "HEADER " + S.report(q).lineSequence().first())
                f.items.forEach { android.util.Log.i(tag, "ITEM ${it.id} ${it.status} ${it.detail.take(200)}") }
            }.onFailure { android.util.Log.e(tag, "FAIL probe crashed: ${it.javaClass.simpleName}: ${it.message}", it) }
            android.util.Log.i(tag, "DONE")
        }
        if (intent.getBooleanExtra("ci_sandbox_probe", false)) kotlinx.coroutines.MainScope().launch(kotlinx.coroutines.Dispatchers.IO) {
            com.omegabot.core.OmegaSandboxCi.run(applicationContext)
        }
        if (intent.getBooleanExtra("ci_phone_window_probe", false)) kotlinx.coroutines.MainScope().launch(kotlinx.coroutines.Dispatchers.Default) {
            kotlinx.coroutines.delay(1500)
            com.omegabot.core.OmegaPhoneWindowProbe.run(applicationContext)
        }
        if (intent.getBooleanExtra("ci_overrefusal", false)) kotlinx.coroutines.MainScope().launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { com.omegabot.core.OmegaRefusal.runOverRefusal(applicationContext, limit = 6) }
                .onFailure { android.util.Log.w("OmegaRefusal", "OVERREFUSAL DONE error ${it.message}") }
        }
        intent.getStringExtra("ci_route")?.let { com.omegabot.ui.OmegaShellDebug.route.value = it }
        // [omegabot 1.0.5] Gallery: open the newest chat; pick a backdrop scene / chat colour.
        if (intent.getBooleanExtra("ci_open_chat", false)) com.omegabot.ui.OmegaShellDebug.openChat.value = true
        intent.getStringExtra("ci_scene")?.let {
            com.omegabot.ui.OmegaPrefs.init(this); com.omegabot.ui.OmegaScenePrefs.init(this)
            com.omegabot.ui.OmegaScenePrefs.set(this, com.omegabot.ui.OmegaScene.byId(it))
        }
        intent.getStringExtra("ci_chat_color")?.let {
            com.omegabot.ui.OmegaPrefs.init(this); com.omegabot.ui.OmegaChatColorPrefs.init(this)
            com.omegabot.ui.OmegaChatColorPrefs.set(this, com.omegabot.ui.OmegaChatColor.byId(it))
        }
        // [omegabot 1.0.7] Image-generation self test against a local mock Agnes endpoint;
        // seeds a "生图演示" chat with the decoded image and opens it.
        if (intent.getBooleanExtra("ci_image_demo", false)) {
            val repo = (application as? MinisApp)?.chatRepositoryOrNull
            if (repo != null) lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    com.omegabot.core.OmegaImageGenDemo.run(
                        this@MainActivity,
                        createSession = { t -> repo.createSession(modelId = "demo", title = t, memoryEnabled = false).id },
                        append = { sid, role, parts -> repo.appendMessage(sid, role, parts) },
                    )
                    kotlinx.coroutines.delay(400)
                    com.omegabot.ui.OmegaShellDebug.openChat.value = true
                }.onFailure { android.util.Log.e("OmegaImageCI", "FAIL demo crashed: ${it.message}", it) }
            }
        }
        // [omegabot 1.0.8] phone_app self test on the emulator (real tool, no model): open 设置 → read → tap → back,
        // then seed a "操控手机演示" chat with the outputs. Needs the accessibility service (CI enables it via adb).
        if (intent.getBooleanExtra("ci_phone_demo", false)) {
            val repo = (application as? MinisApp)?.chatRepositoryOrNull
            if (repo != null) lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    kotlinx.coroutines.delay(2500)
                    com.omegabot.core.OmegaPhoneDemo.run(
                        this@MainActivity,
                        createSession = { t -> repo.createSession(modelId = "demo", title = t, memoryEnabled = false).id },
                        append = { sid, role, parts -> repo.appendMessage(sid, role, parts) },
                    )
                }.onFailure { android.util.Log.e("OmegaPhoneCI", "FAIL demo crashed: ${it.message}", it) }
            }
        }
        // Seed three demo sessions (once, only into an empty list) so the drawer gallery has rows.
        if (intent.getBooleanExtra("ci_seed_sessions", false)) {
            val repo = (application as? MinisApp)?.chatRepositoryOrNull
            if (repo != null) lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    if (repo.dao.observeSessionsSorted().first().isEmpty()) {
                        listOf("计划·整理相册" to "omega_auto", "每日新闻摘要" to "scheduled", "旅行清单" to null, "周报润色" to null).forEach { (t, src) ->
                            val se = repo.createSession(modelId = "demo", title = t, memoryEnabled = false)
                            if (src != null) repo.dao.updateSource(se.id, src)
                            // [omegabot 1.0.5] Two turns in the newest chat so the chat-screen shot has bubbles.
                            fun part(s: String) = org.json.JSONArray().put(org.json.JSONObject().put("type", "text").put("value", s)).toString()
                            if (t == "旅行清单") {
                                repo.appendMessage(se.id, "user", part("下周去杭州三天，帮我列个行李清单"))
                                repo.appendMessage(se.id, "assistant", part("好的，按三天两晚列：证件和充电器、两套换洗衣物、雨伞（杭州这周有雨）、舒服的步行鞋。要我顺便排一下西湖和灵隐的路线吗？"))
                            }
                            if (t == "周报润色") {
                                repo.appendMessage(se.id, "user", part("帮我把这周的周报润色一下，语气正式一点。"))
                                repo.appendMessage(se.id, "assistant", part("可以。我把周报整理成三段：**本周进展**、**风险与依赖**、**下周计划**，每段先写结论再写细节，口语化的词都换成了正式说法。"))
                                repo.appendMessage(se.id, "user", part("好，再短一点"))
                                repo.appendMessage(se.id, "assistant", part("已压缩到 120 字左右，三段各保留一句结论和一个数字。需要的话我可以直接发到你的邮箱草稿。"))
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        applyPromptWindowFlags(intent)
        applyCiExtras(intent)
        // T51: warm-start share — ShareReceiverActivity re-launches with
        // FLAG_ACTIVITY_CLEAR_TOP, which delivers the new intent here when
        // MainActivity is already alive. Process the buffered share before
        // touching the deep-link path so the share coordinator sees it.
        if (intent.getBooleanExtra("shared_content", false)) {
            com.openminis.app.share.ShareCoordinator.processPendingShare(this)
        }
        // [fork/mibot-autokey-v2] mibot://openrouter-callback?code=…&state=… (OAuth PKCE recipe flow).
        if (com.openminis.app.mibot.vault.OAuthPkce.onDeepLink(intent.data)) return
        handleDeepLink(intent.data)
    }

    private fun handleDeepLink(uri: Uri?) {
        val action = DeepLinkHandler.parse(uri)
        val nav = navController ?: return
        when (action) {
            is DeepLinkAction.OpenTerminal -> {
                nav.navigate(Routes.terminal(action.initCommand))
            }
            is DeepLinkAction.OpenSession -> {
                // T-double-chat-fix (secondary): mirror AppNavigation's
                // OpenSession options so a runtime deep-link (notification /
                // shortcut / onNewIntent) can't stack a duplicate chat on
                // top of the same chat that's already showing.
                nav.navigate(Routes.chat(action.sessionId)) {
                    popUpTo(com.omegabot.ui.OmegaRoutes.HOME) {
                        inclusive = false
                    }
                    launchSingleTop = true
                }
            }
            is DeepLinkAction.CreateEnvironmentVariable -> {
                DeepLinkCoordinator.setPendingEnvVarCreate(action.key, action.value, action.note)
                nav.navigate(Routes.ENV_VARS)
            }
            // T183: any settings screen reachable by route string.
            is DeepLinkAction.OpenSettingsScreen -> {
                nav.navigate(action.route)
            }
            is DeepLinkAction.OpenPermissionSettings -> {
                nav.navigate(Routes.PERMISSIONS)
            }
            is DeepLinkAction.OpenHtmlPreview -> {
                DeepLinkCoordinator.setPendingHtmlPreview(
                    action.sessionId,
                    action.resourcePath,
                    action.title,
                )
                nav.navigate(Routes.chat(action.sessionId))
            }
            // App-icon quick actions (mirrors iOS QuickActionRouter). All
            // three open a fresh draft chat; voice/camera additionally seed
            // DeepLinkCoordinator.pendingChatAction so ChatScreen auto-fires
            // the corresponding UI on first compose.
            is DeepLinkAction.NewChat,
            is DeepLinkAction.NewVoiceChat,
            is DeepLinkAction.NewCameraChat -> {
                when (action) {
                    is DeepLinkAction.NewVoiceChat -> DeepLinkCoordinator
                        .setPendingChatAction(DeepLinkCoordinator.ChatAction.START_VOICE)
                    is DeepLinkAction.NewCameraChat -> DeepLinkCoordinator
                        .setPendingChatAction(DeepLinkCoordinator.ChatAction.OPEN_CAMERA)
                    else -> {}
                }
                val newRoute = Routes.chat("__new__${java.util.UUID.randomUUID()}")
                nav.navigate(newRoute) {
                    popUpTo(com.omegabot.ui.OmegaRoutes.HOME) { inclusive = false }
                    launchSingleTop = true
                }
            }
            is DeepLinkAction.OpenAlarmList -> {
                // T297: minis://views/alarm now opens the system Clock app
                // directly via AlarmClock.ACTION_SHOW_ALARMS — the in-app
                // AlarmListScreen was a one-button passthrough that did the
                // exact same thing. The android-alarm tool envelope still
                // emits this view_url so existing chat cards keep working.
                val showAlarms = Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try {
                    startActivity(showAlarms)
                } catch (_: android.content.ActivityNotFoundException) {
                    AppLogger.warning("DeepLink", "OpenAlarmList: no Clock app handles SHOW_ALARMS")
                }
            }
            else -> {}
        }
    }

    // [omegabot] Clipboard is only readable while focused → proactive clipboard signal.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) runCatching { com.omegabot.core.ProactiveEngine.onAppForeground(this) }
    }
}

/**
 * [T-android-orientation-user] (OpenMinis#401) Whether the window's current
 * [flags] differ from the wanted `FLAG_KEEP_SCREEN_ON` state, i.e. whether
 * applyKeepScreenAwakeFlag has anything to do.
 */
internal fun keepScreenOnNeedsChange(flags: Int, want: Boolean): Boolean {
    val on = (flags and android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0
    return on != want
}
