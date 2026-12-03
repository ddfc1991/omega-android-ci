#!/usr/bin/env bash
# OmegaBot emulator smoke test (1.0.5).
# Usage: smoke-omega.sh <apk> <outdir>
#
# Checks (any failure exits non-zero):
#  - the APK's applicationId is com.omegabot.app and it installs;
#  - cold launch lands on the Omega shell (first run: the onboarding over it), never in a chat;
#  - the phone-helper step shows a failure reason + 重试 within 20 s (no Shizuku on the emulator);
#  - screenshots, driven by debug-only OmegaDebug intents (--es omega_route / --ei omega_bar /
#    --ez omega_chat_menu / --ez omega_handoff / --ez omega_quick):
#      home, 会话, 任务, 我 tabs; 会话 with two seeded plans (--ez omega_seed_plans) + 内部运行; each of the 5 bottom bars (+ the 悬浮胶囊 quick panel);
#      a new chat, its ⋯ sheet; settings 服务商, 控制与授权, 活动, 路由, 用量, 底栏样式;
#      the app picker and the verification handoff sheet;
#  - no window dump contains "Mibot" or "Free AI ▾", and a chat screen shows no tab bar
#    (OCR of every PNG for the same strings runs in a later workflow step);
#  - the app process never dies and logcat has no FATAL EXCEPTION for it.
set -uo pipefail
APK="$1"; OUT="$2"
mkdir -p "$OUT/xml"
HERE="$(cd "$(dirname "$0")" && pwd)"
EXPECT_PKG="com.omegabot.app"
RES="$OUT/results.txt"; : > "$RES"
fail=0

note() { echo "$*" | tee -a "$RES"; }
bad() { note "FAIL $*"; echo "::error::$*"; fail=1; }

finish() {
  local result=$?
  trap - EXIT
  adb logcat -d -v time > "$OUT/logcat.txt" 2>&1 || true
  grep -E "FATAL EXCEPTION" -A40 "$OUT/logcat.txt" | grep -B2 -A38 "Process: $EXPECT_PKG" | head -160 > "$OUT/crash.txt" || true
  if [ -s "$OUT/crash.txt" ]; then
    echo "::error::app crash in logcat"; cat "$OUT/crash.txt"; note "FAIL crash in logcat (crash.txt)"; result=1
  fi
  if grep -rli "mibot" "$OUT/xml" > "$OUT/mibot-hits.txt" 2>/dev/null; then
    echo "::error::window dump contains Mibot:"; cat "$OUT/mibot-hits.txt"
    for f in $(cat "$OUT/mibot-hits.txt"); do grep -oi '[^"]*mibot[^"]*' "$f" | head -5; done
    note "FAIL Mibot in window dump: $(tr '\n' ' ' < "$OUT/mibot-hits.txt")"; result=1
  fi
  if grep -rl "Free AI ▾" "$OUT/xml" > "$OUT/freeai-hits.txt" 2>/dev/null; then
    note "FAIL 'Free AI ▾' in window dump: $(tr '\n' ' ' < "$OUT/freeai-hits.txt")"; result=1
  fi
  if ! python3 "$HERE/en_subtitles.py" "$OUT/xml" 4x-plugins 01-helper-poll > "$OUT/english-hits.txt" 2>&1; then
    note "FAIL English-only subtitles/labels in window dumps:"; cat "$OUT/english-hits.txt" | tee -a "$RES"; result=1
  else note "PASS no English-only subtitles in window dumps"; fi
  [ "$fail" -ne 0 ] && result=1
  if [ "$result" -ne 0 ]; then
    adb shell dumpsys activity activities > "$OUT/activities.txt" 2>&1 || true
    adb exec-out screencap -p > "$OUT/zz-failure.png" 2>/dev/null || true
  fi
  echo "=== results ==="; cat "$RES"
  exit "$result"
}
trap finish EXIT
abort() { bad "$*"; exit 1; }

AAPT2="$(command -v aapt2 || true)"
if [ -z "$AAPT2" ]; then
  for c in "${ANDROID_HOME:-}/build-tools/"*/aapt2; do [ -x "$c" ] && AAPT2="$c"; done
fi
[ -n "$AAPT2" ] || abort "aapt2 not found"
"$AAPT2" dump badging "$APK" > "$OUT/apk-badging.txt" 2>&1 || abort "cannot read APK metadata"
PKG="$(sed -n "s/^package: name='\([^']*\)'.*/\1/p" "$OUT/apk-badging.txt")"
grep -E "^package:|^application-label:" "$OUT/apk-badging.txt" | tee -a "$RES"
[ "$PKG" = "$EXPECT_PKG" ] || abort "applicationId is '$PKG', expected $EXPECT_PKG"
grep -qi "application-label.*mibot" "$OUT/apk-badging.txt" && bad "app label contains Mibot"

alive() { adb shell pidof "$PKG" >/dev/null 2>&1; }
dump() { adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb exec-out cat /sdcard/ui.xml > "$OUT/xml/$1.xml" 2>/dev/null || true; }
has() { grep -q "$2" "$OUT/xml/$1.xml" 2>/dev/null; }
shot() {
  sleep "${2:-3}"
  alive || abort "app died before screenshot $1"
  adb exec-out screencap -p > "$OUT/$1.png"; dump "$1"
  local sz; sz=$(stat -c%s "$OUT/$1.png")
  if [ "$sz" -lt 20000 ]; then bad "screenshot $1 looks blank ($sz bytes)"; else note "SHOT $1 ($sz bytes)"; fi
}
tap() { python3 "$HERE/tap.py" "$@"; }
front() { adb shell dumpsys window 2>/dev/null | grep -E "mCurrentFocus|mFocusedApp" | grep -Fq "$PKG"; }
launch() {
  adb shell am start -W -n "$PKG/com.openminis.app.MainActivity" --ez glass_demo true --es ci_lang zh-CN "$@" > "$OUT/start.txt" 2>&1 || { cat "$OUT/start.txt"; abort "am start failed"; }
  grep -qE '^Error|Exception|Status: (timeout|error)' "$OUT/start.txt" && { cat "$OUT/start.txt"; abort "launch rejected"; }
  return 0
}
# Debug-only OmegaDebug intent to the running activity (singleTask → onNewIntent).
omega() { adb shell am start -n "$PKG/com.openminis.app.MainActivity" "$@" > "$OUT/omega-start.txt" 2>&1 || true; }
route() { omega --es omega_route "$1"; }
home() { route home; sleep 2; }
# A chat screen must not carry the shell's tab bar: no node may be a bottom tab label.
no_tabbar() {
  local f="$OUT/xml/$1.xml" hits=0
  for t in 首页 任务 我; do
    grep -q "content-desc=\"$t\"" "$f" 2>/dev/null && hits=$((hits+1))
  done
  if [ "$hits" -ge 2 ]; then bad "$1: chat shows the bottom tab bar"; else note "PASS $1: no tab bar inside chat"; fi
}

# Scroll the current page to its end (several flings), one screenshot at the bottom.
WM_H=0
scroll_end() {
  [ "$WM_H" -gt 0 ] || WM_H=$(adb shell wm size | sed -n 's/.*x\([0-9]*\).*/\1/p' | tail -1 | tr -d '\r')
  [ -n "$WM_H" ] && [ "$WM_H" -gt 0 ] || WM_H=1920
  for k in 1 2 3 4 5 6 7 8; do adb shell input swipe 540 $((WM_H*3/4)) 540 $((WM_H/5)) 220; sleep 0.4; done
  shot "$1" 2
}
# Page: route, top screenshot, then (optional) scrolled-to-end screenshot.
page() { route "$2"; shot "$1" "${4:-3}"; [ "${3:-}" = "long" ] && scroll_end "$1-end"; home; }

adb shell getprop ro.product.cpu.abilist | tee "$OUT/abilist.txt"
SDK=$(adb shell getprop ro.build.version.sdk | tr -d '\r'); note "emulator SDK $SDK"
adb logcat -c || true
adb install -r -g "$APK" 2>&1 | tee "$OUT/install.txt"
grep -q '^Success' "$OUT/install.txt" || abort "install failed"
adb shell settings put system screen_off_timeout 1800000 || true
adb shell svc power stayon true || true
adb shell input keyevent KEYCODE_WAKEUP || true
adb shell wm dismiss-keyguard || true

# Seed the zh locale (applies from the next process start on API < 33), then cold start.
launch; sleep 15; adb shell am force-stop "$PKG"; sleep 2
launch; sleep 22
alive || abort "app not running after launch"

# 1) First screen: the Omega onboarding (fresh install, no model) over the Omega home.
shot 00-first-screen 1
if has 00-first-screen "几步配好 Omega" || has 00-first-screen "开始使用"; then note "PASS first screen is the Omega onboarding"
elif has 00-first-screen "首页" && has 00-first-screen "会话"; then note "PASS first screen is the Omega home"
else bad "first screen is neither the Omega onboarding nor the Omega home"; fi
has 00-first-screen "给 Omega 发消息" && bad "first screen is a chat composer, expected the Omega home"

# 2) Helper step: must end in an error + 重试 within 20 s (no Shizuku on the emulator).
if tap text "启动手机助手"; then
  sleep 1
  if tap text "一键启动" || tap text "重试"; then
    ok=0
    for i in $(seq 1 10); do
      sleep 2; dump 01-helper-poll
      if has 01-helper-poll "没能启动" && has 01-helper-poll "重试"; then ok=1; break; fi
    done
    shot 01-helper-step 0
    if [ "$ok" = 1 ]; then note "PASS helper step shows an error + 重试 after ~$((i*2)) s"
    elif has 01-helper-step "启动中"; then bad "helper step still on 启动中… after 20 s"
    else bad "helper step: no error text after 20 s"; fi
  else bad "helper step: 一键启动 button not found"; shot 01-helper-step 0; fi
else note "WARN onboarding step 启动手机助手 not found"; fi

# 3) Leave onboarding → Omega home (default bar).
tap text "跳过" || adb shell input keyevent KEYCODE_BACK
sleep 3
front || { launch; sleep 8; }
home
shot 02-home 3
has 02-home "Omega" || bad "home has no Omega header"
has 02-home "模型" && has 02-home "无障碍" && note "PASS home status ring shows real items" || bad "home status ring missing"
has 02-home "最近会话" && note "PASS home shows 最近会话 (real sessions or empty state)" || bad "home: 最近会话 section missing"

# 3b) Background-failure notice (1.0.5 rule): a REAL failed request (closed port 127.0.0.1:9) goes
# through OmegaIssues → 首页 card (Chinese reason + 重试 / 服务商) + one 活动 row. Then cleared.
omega --ez omega_issue_probe true; sleep 5; home
shot 02b-home-issue 2
has 02b-home-issue "CI 探测：后台请求失败" && note "PASS 首页 shows the background-failure notice" || bad "首页: background-failure notice missing"
has 02b-home-issue "原因：连" && note "PASS notice gives a concrete Chinese reason" || bad "notice: no concrete Chinese reason"
{ has 02b-home-issue "重试" && has 02b-home-issue "服务商"; } && note "PASS notice has its fix buttons" || bad "notice: fix buttons missing"
route activity; shot 02c-activity-issue 3
has 02c-activity-issue "CI 探测：后台请求失败" && note "PASS 活动 has one row for the notice" || bad "活动: no row for the notice"
grep -q 'text="失败"' "$OUT/xml/02c-activity-issue.xml" && bad "活动 shows a bare 失败 reason" || note "PASS 活动 has no bare 失败 reason"
omega --ez omega_issue_clear true; sleep 1; home

# 4) Tabs (4, centred on the agent).
i=3
for t in 会话 任务 我; do
  if tap bottom "$t"; then shot "0$i-tab-$t" 3; else bad "bottom tab $t not found"; fi
  i=$((i+1))
done
has 03-tab-会话 "内部运行" && note "PASS 会话 has the 内部运行 filter chip" || bad "会话 filter chips missing"
tap bottom "首页" >/dev/null; sleep 1

# 4b) 会话 with real plans: seed two finished plans (OmegaPlanner store + their step
#     sessions tagged omega_plan:<id>) and a scheduled job that ran three times.
omega --ez omega_seed_plans true; sleep 4
if tap bottom "会话"; then
  shot 06-sessions-plans 3
  has 06-sessions-plans "整理本周的快递和账单" && has 06-sessions-plans "订周六晚上两人的餐厅" && note "PASS 会话 shows the seeded plan cards" || bad "会话: seeded plan cards missing"
  has 06-sessions-plans "计划·" && bad "会话: plan step sessions leak as top-level rows" || note "PASS plan steps fold into their plan card"
  has 06-sessions-plans "每小时检查快递" && bad "会话: scheduled runs show under 全部" || note "PASS scheduled runs hidden under 全部"
  if tap text "内部运行"; then
    shot 07-sessions-internal 3
    has 07-sessions-internal "每小时检查快递" && note "PASS 内部运行 lists the scheduled job" || bad "内部运行: scheduled job missing"
    tap text "全部" >/dev/null
  fi
  # 4c) open a plan card → its plan page → one step's own session (a chat, no tab bar).
  sleep 1
  if tap contains "整理本周的快递和账单"; then
    shot 08-plan-card 3
    if has 08-plan-card "查看淘宝待收货"; then note "PASS plan card opens the plan with its steps"; else bad "plan card: steps not shown"; fi
    if tap contains "查看淘宝待收货"; then
      sleep 1; has 08-plan-card "查看淘宝待收货" && dump 08b-plan-after-tap
      if has 08b-plan-after-tap "打开对话" ; then tap contains "打开对话" >/dev/null; fi
      shot 09-plan-step-session 4
      if has 09-plan-step-session "3 个包裹在途" || has 09-plan-step-session "查看淘宝待收货"; then note "PASS step opens its session"; else bad "plan step: its session did not open"; fi
      no_tabbar 09-plan-step-session
    else bad "plan step row not found"; fi
    adb shell input keyevent KEYCODE_BACK; sleep 1; adb shell input keyevent KEYCODE_BACK; sleep 1
  else bad "plan card not found in 会话"; fi
else bad "bottom tab 会话 not found (seed)"; fi
tap bottom "首页" >/dev/null; sleep 1

# 5) The five bottom-bar styles (persisted the same way 设置 › 外观 › 底栏样式 does).
for n in 0 1 2 3 4; do
  omega --ei omega_bar "$n" --ei omega_tab 0; home
  shot "1$n-bar-$((n+1))" 3
done
omega --ez omega_quick true; shot 15-bar-capsule-quick 3
has 15-bar-capsule-quick "新会话" && has 15-bar-capsule-quick "虚拟屏开应用" && note "PASS capsule + opens the quick panel" || bad "capsule quick panel missing"
adb shell input keyevent KEYCODE_BACK; sleep 1
omega --ei omega_bar 1; home   # back to the default (悬浮胶囊)

# 6) Chat: new chat, composer, ⋯ sheet; no mibot chrome, no tab bar.
route newchat; shot 20-chat 5
has 20-chat "给 Omega 发消息" && note "PASS HQ composer placeholder" || bad "HQ chat composer not found"
no_tabbar 20-chat
omega --ez omega_chat_menu true; shot 21-chat-menu 3
has 21-chat-menu "活动记录" && note "PASS chat ⋯ sheet opens" || bad "chat ⋯ sheet not found"
adb shell input keyevent KEYCODE_BACK; sleep 1; home

# 7) Pages.
route providers; shot 30-providers 4
route control; shot 31-control 4
has 31-control "Shizuku" && has 31-control "使用情况访问" && note "PASS 控制与授权 lists per-item permissions" || bad "控制与授权 rows missing"
scroll_end 31-control-end
route activity; shot 32-activity 3
route router; shot 33-router 3
route usage; shot 34-usage 4
scroll_end 34-usage-cost-end
has 34-usage-cost-end "价格" || has 34-usage "费用" || has 34-usage-end "费用" && note "PASS 用量 shows cost / price rows" || note "WARN cost rows not seen on 用量"
route bars; shot 35-bar-style 3
route appearance; shot 36-appearance 3
route settings; shot 36b-settings-me 3
has 36b-settings-me "控制与授权" && note "PASS 设置 (我 tab) opens" || bad "设置 (我 tab) not shown"
scroll_end 36c-settings-me-end
has 36c-settings-me-end "欢迎使用 Mibot" && bad "我 tab: 欢迎使用 Mibot"
home
route apps; shot 37-app-picker 6
has 37-app-picker "选择应用" && note "PASS app picker opens with search" || bad "app picker not found"
adb shell input keyevent KEYCODE_BACK; sleep 1; home
omega --ez omega_handoff true; shot 38-handoff 3
has 38-handoff "继续" && note "PASS handoff sheet shows 继续" || bad "handoff sheet not shown"
adb shell input keyevent KEYCODE_BACK; sleep 1

# 7b) Every page reachable from 我 (unified in 1.0.4): top + end of each.
page 40-voice omega_voice_settings long
has 40-voice "MeloTTS" && note "PASS voice settings lists MeloTTS" || bad "voice settings: MeloTTS row missing"
has 40-voice "云" && note "INFO voice page mentions 云 (check it is only the 'all local' note)"
page 41-sidebar-settings omega_sidebar long
page 42-providers-add add_provider
page 43-model-groups model_groups
page 44-agent-loop agent_loop_models
page 45-skills skills long
page 46-skills-browser minis_skills_browser
page 47-memory memory long
page 48-mcp mcp
page 49-soul soul long
page 50-sub-agents sub_agents
page 51-agents agents long
page 52-agent-tools agent_tools long
page 53-bots glass_bots long
has 53-bots "伙伴" && note "PASS 伙伴 page" || bad "伙伴 page title missing"
page 4x-plugins mibot_plugins long 8
page 54-gateway mibot_gateway long
page 55-vault mibot_vault
page 56-mail mibot_mail
page 57-capabilities mibot_capabilities long
page 58-background background long
page 59-appearance-more appearance long
page 60-diagnostics mibot_diagnostics long
page 61-sandbox mibot_sandbox long
page 62-network network long
page 63-tailscale network_tailscale
page 64-proxies network_proxies
page 65-backup backup long
page 66-storage storage long
page 67-scheduled scheduled_tasks
page 68-permissions permissions long
page 69-shizuku shizuku long
page 70-system-perms system_permissions long
page 71-usage-stats usage_stats long
route about; shot 72-about 3
{ has 72-about "检查更新" && has 72-about "自动检查更新"; } && note "PASS 关于 has 检查更新 + 自动检查" || bad "关于: 检查更新 section missing"
if tap text "检查更新"; then
  sleep 8; shot 72b-about-check 1
  if has 72b-about-check "已经是最新版本" || has 72b-about-check "暂未发布任何版本" || has 72b-about-check "发现新版本" || has 72b-about-check "检查失败" || has 72b-about-check "GitHub" || has 72b-about-check "网络"; then note "PASS 检查更新 returns a result"; else bad "检查更新: no result shown"; fi
fi
scroll_end 72-about-end; home
page 73-logs logs
page 74-env env_vars
page 75-dns container_dns
page 76-rootfs rootfs_management long
page 77-proactive omega_proactive long
# 78) 网关 page against a CI-only magpie stand-in (magpie-fixture.py, version "ci-fixture").
python3 "$HERE/magpie-fixture.py" > "$OUT/magpie-fixture.log" 2>&1 &
FIXTURE=$!
sleep 1; adb reverse tcp:3425 tcp:3425 >/dev/null 2>&1 || note "WARN adb reverse failed"
route omega_magpie; shot 78-magpie 3
has 78-magpie "默认用第一个" && bad "网关: old 默认用第一个 heading still shown"
if tap text "连接并保存"; then
  sleep 8; shot 78b-magpie-models 2
  has 78b-magpie-models "已连接" && note "PASS 网关 connects to the fixture" || bad "网关: not connected to the fixture"
  { has 78b-magpie-models "全部" && has 78b-magpie-models "免费" && has 78b-magpie-models "已用过" && has 78b-magpie-models "已钉住"; } && note "PASS 网关 filter chips" || bad "网关: filter chips missing"
  has 78b-magpie-models "GPT-4o mini" && note "PASS 网关 lists models by display name" || bad "网关: model rows missing"
  has 78b-magpie-models "今日经网关" && note "PASS 网关 shows gateway usage" || bad "网关: gateway usage line missing"
  if tap contains "GPT-4o mini"; then
    sleep 2; shot 78c-magpie-sheet 1
    { has 78c-magpie-sheet "设为规划器默认" && has 78c-magpie-sheet "加入路由回退" && has 78c-magpie-sheet "openrouter/gpt-4o-mini"; } && note "PASS 网关 detail sheet" || bad "网关: detail sheet incomplete"
    if tap text "开始测速"; then sleep 4; shot 78d-magpie-ping 1; has 78d-magpie-ping "往返" && note "PASS 网关 ping shows latency" || bad "网关: ping result missing"; fi
    adb shell input keyevent KEYCODE_BACK; sleep 1
  else bad "网关: model row not tappable"; fi
  tap text "免费" && { sleep 1; shot 78e-magpie-free 1; has 78e-magpie-free "DeepSeek V3" && ! has 78e-magpie-free "Claude Sonnet 4" && note "PASS 网关 免费 chip filters" || bad "网关: 免费 filter wrong"; }
  scroll_end 78-magpie-end
else bad "网关: 连接并保存 button missing"; fi
home
kill "$FIXTURE" 2>/dev/null || true
page 79-taste omega_taste long
page 80-app-access omega_app_access long
page 81-memory-topics omega_memory_topics
page 82-licenses omega_licenses long
# 82b) 一键自检 (我 → 关于 → 一键自检): opens, lists every check, runs them on the emulator.
#      Some items are expected to be ⚠️/❌ here (no Shizuku, no a11y, no models); only the
#      screen and its item list are asserted, plus that results appear (no item stuck forever).
route omega_selfcheck; shot 82b-selfcheck 4
for k in 1 2 3 4; do adb shell input swipe 540 1500 540 500 250; sleep 0.6; dump "82b-selfcheck-s$k"; done
SC_MISS=""
for t in 一键自检 Shizuku 无障碍服务 通知权限 电池优化豁免 悬浮窗权限 "Linux 沙箱" "DSH 插件宿主" 模型服务商 "magpie 网关" 本机语音 网络 更新检查 存储空间 应用与设备 错误日志与崩溃; do
  cat "$OUT/xml/82b-selfcheck.xml" "$OUT"/xml/82b-selfcheck-s*.xml 2>/dev/null | grep -q "$t" || SC_MISS="$SC_MISS $t"
done
route omega_selfcheck; sleep 2
[ -z "$SC_MISS" ] && note "PASS 一键自检 lists all items" || bad "一键自检: items missing:$SC_MISS"
cat "$OUT/xml/82b-selfcheck.xml" "$OUT"/xml/82b-selfcheck-s*.xml 2>/dev/null | grep -o 'text="[^"]*"' | grep -qE '(^|[^a-zA-Z/])[Rr]oot([^a-zA-Z]|$)' && bad "一键自检 shows root"
for k in $(seq 1 24); do sleep 10; dump 82b-selfcheck-wait; grep -q "正在检查" "$OUT/xml/82b-selfcheck-wait.xml" || break; done
shot 82c-selfcheck-results 1
if has 82c-selfcheck-results "检查于"; then note "PASS 一键自检 finished: $(grep -o '正常 [0-9]* · 异常 [0-9]* · 未知 [0-9]*' "$OUT/xml/82c-selfcheck-results.xml" | head -1)"; else note "WARN 一键自检 still running after 240 s"; fi
{ has 82c-selfcheck-results "正常" || has 82c-selfcheck-results "异常" || has 82c-selfcheck-results "未知"; } && note "PASS 一键自检 shows item results" || bad "一键自检: no item results shown"
scroll_end 82d-selfcheck-end
# 82e) 授权渗透 (设置 → 权限): page renders with the record form and the scope note.
route omega_pentest; shot 82e-pentest 2
{ has 82e-pentest "登记授权" && has 82e-pentest "开始授权" && has 82e-pentest "授权编号"; } && note "PASS 授权渗透 page" || bad "授权渗透 page missing form"
home
page 83-accounts mikova_accounts
page 84-selfhost mikova_selfhost long
page 85-wechat mibot_wechat
page 86-wallet mibot_wallet
page 87-displays omega_displays
page 88-plan-new "omega_plan?goal=&id=" long

# 7c) Home mic entry + voice sheet.
home; shot 90-home-mic 2
if tap desc "语音" || tap desc "语音对话" || tap contains "语音"; then shot 91-voice-sheet 3; else note "WARN home mic button not found by desc 语音"; omega --ez omega_voice true; shot 91-voice-sheet 3; fi
has 91-voice-sheet "下载" || has 91-voice-sheet "语音" && note "PASS voice sheet opens" || bad "voice sheet not shown"
adb shell input keyevent KEYCODE_BACK; sleep 1; home

# 7d) Edge sidebar (overlay; debug intent) with overlay permission granted.
adb shell appops set "$PKG" SYSTEM_ALERT_WINDOW allow || true
omega --ez omega_sidebar true; shot 92-sidebar-open 3
adb shell input keyevent KEYCODE_HOME; sleep 2
omega --ez omega_sidebar true; sleep 1; adb exec-out screencap -p > "$OUT/93-sidebar-over-launcher.png"; note "SHOT 93-sidebar-over-launcher"
dump 93-sidebar-over-launcher
has 93-sidebar-over-launcher "新会话" || has 93-sidebar-over-launcher "Omega" && note "PASS edge sidebar panel shows" || bad "edge sidebar panel not found in window dump"
omega --ez omega_sidebar_close true; sleep 1
front || { launch; sleep 6; }

# 7e) Live Update / ongoing plan notification.
omega --ez omega_seed_running true; sleep 5
adb shell cmd statusbar expand-notifications || true; sleep 3
adb exec-out screencap -p > "$OUT/94-live-update-notification.png"; note "SHOT 94-live-update-notification"
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb exec-out cat /sdcard/ui.xml > "$OUT/xml/94-live-update-notification.xml" 2>/dev/null || true
{ has 94-live-update-notification "比较三家外卖的满减" || adb shell dumpsys notification --noredact 2>/dev/null | grep -q "比较三家外卖的满减"; } && note "PASS plan progress notification shows" || bad "plan progress notification not found"
adb shell cmd statusbar collapse || true; sleep 1
front || { launch; sleep 6; }
route "omega_live?id="; shot 95-live-view 3; home

# 8) Best effort: start the helper from "a computer" (adb shell, uid 2000) on API >= 31.
if [ "${SDK:-0}" -ge 31 ]; then
  SCRIPT="/sdcard/Android/data/$PKG/files/usb-start.sh"
  if adb shell ls "$SCRIPT" >/dev/null 2>&1; then
    adb shell sh "$SCRIPT" > "$OUT/usb-start-out.txt" 2>&1 || true
    sleep 4
    adb shell "ps -A -o USER,PID,NAME | grep -F ':helper'" > "$OUT/helper-ps.txt" 2>&1 || true
    if grep -q "$PKG:helper" "$OUT/helper-ps.txt"; then note "PASS helper process runs as $(awk '{print $1}' "$OUT/helper-ps.txt" | head -1)"
    else note "WARN helper process not seen after usb-start.sh"; fi
  else note "INFO usb-start.sh not written on this image; helper e2e skipped"; fi
else note "INFO API $SDK < 31: built-in helper is Android 12+ only; e2e skipped"; fi

# 9) [1.0.5] The agent's own tools on the device image, via the debug-only RPC (127.0.0.1:5321,
#    adb forward): shell echo, file write → read (and again after a cold restart), browser
#    navigate + find_elements. These are hard checks: shell / files / browser must work.
adb forward tcp:5321 tcp:5321 >/dev/null 2>&1 || true
rpc() { # rpc <method> <params-json> <timeout-s>
  curl -s -m "${3:-200}" -X POST -H 'Content-Type: application/json' \
    --data "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"$1\",\"params\":$2}" http://127.0.0.1:5321/ 2>/dev/null
}
jget() { python3 -c 'import json,sys
try: d=json.loads(sys.stdin.read() or "{}")
except Exception: print(""); sys.exit()
r=d.get("result") if isinstance(d.get("result"),dict) else {}
v=r.get(sys.argv[1]) if sys.argv[1] in r else (d.get("error") or {}).get("message","")
print(json.dumps(v,ensure_ascii=False) if not isinstance(v,str) else v)' "$1"; }
for k in $(seq 1 20); do rpc rpc.discover '{}' 10 | grep -q result && break; sleep 3; done
R=$(rpc debug.tool.exec '{"tool":"shell_execute","args":{"command":"echo omega-shell-$((6*7)) && uname -m && cat /etc/alpine-release"}}' 240)
echo "$R" > "$OUT/tool-shell.json"
SHELL_OK=0
PRIMARY_ABI=$(adb shell getprop ro.product.cpu.abi | tr -d '\r')
if echo "$R" | jget output | grep -q "omega-shell-42"; then SHELL_OK=1; note "PASS shell_execute echo ($(echo "$R" | jget output | tr '\n' ' ' | cut -c1-80))"
elif [ "$PRIMARY_ABI" != "arm64-v8a" ] && { echo "$R" | jget output | grep -q "proot" \
     || echo "$R" | jget output | grep -qE "ndk_translation|guest_signal_handling" \
     || { echo "$R" | jget output | grep -q "timed out" && sleep 5 && adb logcat -d 2>/dev/null | grep -qE "F/(libc|DEBUG).*libproot\.so"; }; }; then
  # API 31 (run 46840169310): the ARM translator itself aborts in the guest's signal handling
  # ("ndk_translation/runtime/guest_signal_handling.cc:132: CHECK failed") and the tool times out.
  # API 31 (run 46827258354): instead of crashing in the probe, the translated proot hangs until the
  # tool's 120 s timeout and is then reported by debuggerd as libproot.so under ndk_translation.
  # The app ships arm64-v8a only; on this $PRIMARY_ABI image ARM code runs under binary translation,
  # where ptrace-based proot crashes in its own startup probe. Not a pass: the native arm64 chain is
  # gated by the sandbox-arm64 job, and a real phone is still needed.
  note "UNVERIFIED shell_execute on $PRIMARY_ABI emulator (ARM proot under translation): $(echo "$R" | jget output | tr '\n' ' ' | cut -c1-200)"
else bad "shell_execute echo failed: $(echo "$R" | jget output | tr '\n' ' ' | cut -c1-300)"; fi
TOKEN="omega-file-$RANDOM$RANDOM"
R=$(rpc debug.tool.exec "{\"tool\":\"file_write\",\"args\":{\"path\":\"/root/ci-smoke/persist.txt\",\"content\":\"$TOKEN\",\"create_dirs\":true}}" 120); echo "$R" > "$OUT/tool-file-write.json"
R2=$(rpc debug.tool.exec '{"tool":"file_read","args":{"path":"/root/ci-smoke/persist.txt"}}' 120); echo "$R2" > "$OUT/tool-file-read.json"
if echo "$R2" | jget output | grep -q "$TOKEN"; then note "PASS file_write → file_read round trip"
else bad "file round trip failed: write=$(echo "$R" | jget output | cut -c1-160) read=$(echo "$R2" | jget output | cut -c1-160)"; fi
R=$(rpc debug.tool.exec '{"tool":"browser_use","args":{"action":"navigate","url":"https://example.com/"}}' 150); echo "$R" > "$OUT/tool-browser-nav.json"
if echo "$R" | jget ok | grep -q true; then note "PASS browser navigate ($(echo "$R" | jget pageURL))"; else bad "browser navigate failed: $(echo "$R" | jget output | tr '\n' ' ' | cut -c1-300)"; fi
R=$(rpc debug.tool.exec '{"tool":"browser_use","args":{"action":"find_elements","selector":"h1, a"}}' 120); echo "$R" > "$OUT/tool-browser-find.json"
if echo "$R" | jget ok | grep -q true && echo "$R" | jget output | grep -qi "example domain\|more information\|learn more"; then note "PASS browser find_elements"
else bad "browser find_elements failed: $(echo "$R" | jget output | tr '\n' ' ' | cut -c1-300)"; fi
# persistence: cold restart, read the same file again
adb shell am force-stop "$PKG"; sleep 2; launch; sleep 8
for k in $(seq 1 20); do rpc rpc.discover '{}' 10 | grep -q result && break; sleep 3; done
R2=$(rpc debug.tool.exec '{"tool":"file_read","args":{"path":"/root/ci-smoke/persist.txt"}}' 180); echo "$R2" > "$OUT/tool-file-reread.json"
if echo "$R2" | jget output | grep -q "$TOKEN"; then note "PASS file persists across an app restart"
else bad "file did not persist across restart: $(echo "$R2" | jget output | cut -c1-200)"; fi

# 10) [1.0.5] Real DSH inside the app's sandbox (informational on the emulator: Node 24 + DSH
#     under ARM translation is slow; the gating DSH check is the dsh-catalog job on arm64).
if [ "${OMEGA_SMOKE_DSH:-1}" = "1" ] && [ "$SHELL_OK" = "1" ]; then
  R=$(rpc debug.dsh.exec '{"op":"setup"}' 1200); echo "$R" > "$OUT/dsh-setup.json"
  if echo "$R" | jget ok | grep -q true; then
    note "PASS DSH runtime on device: Node $(echo "$R" | jget node)"
    R=$(rpc debug.dsh.exec '{"op":"add","spec":"@furongjun1999/dsh-memory"}' 1300); echo "$R" > "$OUT/dsh-add.json"
    R=$(rpc debug.dsh.exec '{"op":"probe","timeout_ms":300000}' 340); echo "$R" > "$OUT/dsh-probe.json"
    if echo "$R" | python3 -c 'import json,sys; r=json.load(sys.stdin).get("result",{}); sys.exit(0 if any(p.get("pkg")=="@furongjun1999/dsh-memory" and p.get("ok") for p in r.get("plugins",[])) else 1)' 2>/dev/null; then note "PASS DSH on device loaded @furongjun1999/dsh-memory"
    else note "WARN DSH on device: probe did not show dsh-memory ACTIVE (see dsh-probe.json)"; fi
  else note "WARN DSH runtime setup on the emulator did not finish: $(echo "$R" | jget error | cut -c1-200)"; fi
else note "INFO DSH on-device check skipped: the sandbox shell does not run on this emulator image (see sandbox-arm64 job)"
fi

alive || bad "app died during the smoke test"
exit $fail
