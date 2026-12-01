#!/usr/bin/env bash
# OmegaBot emulator smoke test (1.0.3).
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
route activity; shot 32-activity 3
route router; shot 33-router 3
route usage; shot 34-usage 4
route bars; shot 35-bar-style 3
route appearance; shot 36-appearance 3
route settings; shot 36b-settings-me 3
has 36b-settings-me "控制与授权" && note "PASS 设置 (我 tab) opens" || bad "设置 (我 tab) not shown"
home
route apps; shot 37-app-picker 6
has 37-app-picker "选择应用" && note "PASS app picker opens with search" || bad "app picker not found"
adb shell input keyevent KEYCODE_BACK; sleep 1; home
omega --ez omega_handoff true; shot 38-handoff 3
has 38-handoff "继续" && note "PASS handoff sheet shows 继续" || bad "handoff sheet not shown"
adb shell input keyevent KEYCODE_BACK; sleep 1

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

alive || bad "app died during the smoke test"
exit $fail
