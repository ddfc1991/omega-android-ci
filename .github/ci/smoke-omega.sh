#!/usr/bin/env bash
# OmegaBot emulator smoke test.
# Usage: smoke-omega.sh <apk> <outdir>
#
# Checks (any failure exits non-zero):
#  - the APK's applicationId is com.omegabot.app and it installs;
#  - cold launch lands on the Omega shell (first run: the onboarding over the
#    Omega home), never straight in a chat;
#  - the phone-helper step (Shizuku is not on the emulator) shows a failure
#    reason and a 重试 button within 20 s instead of spinning on 启动中…;
#  - screenshots of the 5 bottom tabs, onboarding, settings, 权限 and a new chat;
#  - best effort: 外观 › 导航栏 picker, home with the 极简深色 bar;
#  - no window dump contains "Mibot" (OCR of the PNGs runs in a later workflow step);
#  - the app process never dies and logcat has no FATAL EXCEPTION for it.
# Best effort (reported, never fails): on API >= 31 the "start from a computer"
# script is run as adb shell (uid 2000) to see the helper process come up.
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
grep -E "^package:|^application-label" "$OUT/apk-badging.txt" | tee -a "$RES"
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
scroll_find() {  # scroll down until text $1 is in the dump (max 6 swipes)
  local tag="$2"
  for i in 1 2 3 4 5 6; do dump "$tag"; has "$tag" "$1" && return 0; adb shell input swipe 540 1700 540 900 350; sleep 1; done
  return 1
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
elif has 00-first-screen "伙伴" && has 00-first-screen "多屏"; then note "PASS first screen is the Omega home"
else bad "first screen is neither the Omega onboarding nor the Omega home"; fi
has 00-first-screen "发消息给" && bad "first screen is a chat composer, expected the Omega home"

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
    if [ "$ok" = 1 ]; then note "PASS helper step shows an error + 重试 ($(grep -o '没能启动[^"]*' "$OUT/xml/01-helper-poll.xml" | head -1)) after ~$((i*2)) s"
    elif has 01-helper-step "启动中"; then bad "helper step still on 启动中… after 20 s"
    else bad "helper step: no error text after 20 s"; fi
  else bad "helper step: 一键启动 button not found"; shot 01-helper-step 0; fi
else bad "onboarding step 启动手机助手 not found"; fi

# 3) Leave onboarding → Omega home.
tap text "跳过" || adb shell input keyevent KEYCODE_BACK
sleep 3
front || { launch; sleep 8; }

# 4) The 5 bottom tabs.
i=2
for t in 伙伴 会话 多屏 任务 更多; do
  if tap bottom "$t"; then shot "0$i-tab-$t" 3; else bad "bottom tab $t not found"; fi
  i=$((i+1))
done
has 02-tab-伙伴 "Omega" || bad "伙伴 tab has no Omega header"

# 5) Settings (from the 伙伴 header gear) and 权限.
tap bottom "伙伴" >/dev/null; sleep 2
if tap desc "设置"; then
  shot 07-settings 3
  if scroll_find "权限" 07b-settings-scroll; then
    adb exec-out screencap -p > "$OUT/07b-settings-scrolled.png"
    # 诊断日志 sits below 权限: look for it while still on the settings page
    # (run 46258811905 looked only after tapping 权限, i.e. on the permissions screen).
    if has 07b-settings-scroll "诊断日志" || scroll_find "诊断日志" 07c-settings-diag; then
      note "PASS settings has a 诊断日志 entry"
      adb exec-out screencap -p > "$OUT/07c-settings-diag.png"
    else bad "settings has no 诊断日志 entry"; fi
    # scroll back up until 权限 is on screen again, then open it
    for i in 1 2 3 4 5 6; do dump 07d-settings-up; has 07d-settings-up '"权限"' && break; adb shell input swipe 540 900 540 1700 350; sleep 1; done
    if tap text "权限"; then shot 08-permissions 4
      has 08-permissions "手机控制" || bad "权限 screen does not show 手机控制"
    else bad "settings row 权限 not tappable"; fi
  else bad "settings row 权限 not found"; fi
else bad "settings gear not found on 伙伴"; fi
adb shell input keyevent KEYCODE_BACK; sleep 1; adb shell input keyevent KEYCODE_BACK; sleep 2
front || { launch; sleep 8; tap text "跳过" >/dev/null 2>&1; }

# 6) A new chat: the composer placeholder must say Omega.
if tap bottom "会话" && tap desc "新会话"; then
  shot 09-new-chat 5
  if grep -o 'text="[^"]*发消息给[^"]*"' "$OUT/xml/09-new-chat.xml" | head -1 | tee -a "$RES" | grep -q "Omega"; then note "PASS composer placeholder names Omega"
  else note "WARN composer placeholder not found in dump (checked for Mibot anyway)"; fi
  adb shell input keyevent KEYCODE_BACK; sleep 2
else note "WARN could not open a new chat"; fi

# 6b) [1.0.3] 外观 › 导航栏 picker: switch to 极简深色, screenshot the home, switch back.
#     Best effort (WARN only): the picker sits low in a long list.
if tap bottom "更多" && sleep 2 && tap text "外观与皮肤"; then
  sleep 2
  if scroll_find "极简深色" 10-appearance-nav; then
    adb exec-out screencap -p > "$OUT/10-appearance-nav.png"; note "PASS 外观 shows the 导航栏 picker"
    if tap text "极简深色"; then
      sleep 2; adb shell input keyevent KEYCODE_BACK; sleep 3
      adb exec-out screencap -p > "$OUT/11-nav-minimal-dark.png"; dump 11-nav-minimal-dark
      alive || bad "app died after switching the nav style"
      if tap bottom "更多" && sleep 2 && tap text "外观与皮肤" && sleep 2 && scroll_find "玻璃胶囊" 12-appearance-back; then
        tap text "玻璃胶囊" >/dev/null; sleep 1; note "INFO nav style switched back to 玻璃胶囊"
      else note "WARN could not switch the nav style back"; fi
      adb shell input keyevent KEYCODE_BACK; sleep 2
    else note "WARN 极简深色 not tappable"; fi
  else note "WARN 导航栏 picker not found in 外观"; adb shell input keyevent KEYCODE_BACK; sleep 2; fi
else note "WARN could not open 外观与皮肤"; fi
front || { launch; sleep 8; tap text "跳过" >/dev/null 2>&1; }

# 7) Best effort: start the helper from "a computer" (adb shell, uid 2000) on API >= 31.
if [ "${SDK:-0}" -ge 31 ]; then
  SCRIPT="/sdcard/Android/data/$PKG/files/usb-start.sh"
  if adb shell ls "$SCRIPT" >/dev/null 2>&1; then
    adb shell sh "$SCRIPT" > "$OUT/usb-start-out.txt" 2>&1 || true
    sleep 4
    adb shell "ps -A -o USER,PID,NAME | grep -F ':helper'" > "$OUT/helper-ps.txt" 2>&1 || true
    note "INFO usb-start.sh: $(tr '\n' ' ' < "$OUT/usb-start-out.txt" | cut -c1-200)"
    if grep -q "$PKG:helper" "$OUT/helper-ps.txt"; then note "PASS helper process runs as $(awk '{print $1}' "$OUT/helper-ps.txt" | head -1) (entry class com.mibot.shell.HelperMain loads)"
    else note "WARN helper process not seen after usb-start.sh (see usb-start-out.txt, logcat)"; fi
    adb logcat -d -v time | grep -E "MikaHelper|MikaShizuku|OmegaDiag|ClassNotFound.*HelperMain" > "$OUT/helper-log.txt" || true
  else note "INFO usb-start.sh not written on this image; helper e2e skipped"; fi
else note "INFO API $SDK < 31: built-in helper is Android 12+ only; e2e skipped"; fi

# 8) [1.0.3] Screenshot gallery for comparing styles (best effort, never fails by
#    itself; the crash / Mibot checks above still apply): home with each of the
#    6 nav styles, 外观 (skins + 导航栏), settings, sandbox, AI 网关 (servers),
#    the 正在做什么 panel (debug demo) and a chat.
gal() { sleep "${2:-3}"; alive || { bad "app died before gallery shot $1"; return 1; }; adb exec-out screencap -p > "$OUT/g-$1.png"; dump "g-$1"; note "GALLERY g-$1.png"; }
deeplink() { adb shell am start -W -a android.intent.action.VIEW -d "$1" "$PKG" > /dev/null 2>&1 || note "WARN deep link $1 failed"; }
home() { for k in 1 2 3; do adb shell input keyevent KEYCODE_BACK; sleep 1; done; front || launch; sleep 2; tap bottom "伙伴" >/dev/null 2>&1 || true; }
home
for st in glass minimal_dark floating_capsule grouped_capsule sliding_line gradient_expand; do
  launch --es ci_nav_style "$st"; sleep 2
  tap bottom "伙伴" >/dev/null 2>&1 || true
  gal "home-nav-$st" 2
  tap bottom "会话" >/dev/null 2>&1 && gal "sessions-nav-$st" 2
done
launch --es ci_nav_style glass; sleep 2
deeplink "minis://settings/omega-appearance"; gal appearance 3
if scroll_find "极简深色" g-appearance-scroll; then gal appearance-navbars 1; else note "WARN 导航栏 picker not found"; fi
for k in 1 2 3; do adb shell input swipe 540 1700 540 700 300; sleep 1; done; gal appearance-navbars-2 1
home
deeplink "minis://settings"; gal settings 3
deeplink "minis://settings/sandbox"; gal sandbox 5
deeplink "minis://settings/gateway"; gal servers-gateway 4
home
launch --ez ci_activity_demo true; gal activity-panel-home 3
if tap bottom "会话" && tap desc "新会话"; then gal chat 4; gal activity-panel-chat 0; adb shell input keyevent KEYCODE_BACK; sleep 2; fi
launch --ez ci_activity_demo false; sleep 1
note "INFO gallery: $(ls "$OUT"/g-*.png 2>/dev/null | wc -l) screenshots"

alive || bad "app died during the smoke test"
exit $fail
