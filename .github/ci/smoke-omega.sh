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
#  - screenshots of the 4 bottom tabs, onboarding, settings, 权限 and a new chat;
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
scroll_find() {  # scroll down until text $1 is in the dump (max 10 swipes; 外观 grew in 1.0.5)
  local tag="$2"
  for i in 1 2 3 4 5 6 7 8 9 10; do dump "$tag"; has "$tag" "$1" && return 0; adb shell input swipe 540 1700 540 900 350; sleep 1; done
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
elif has 00-first-screen "对话" && has 00-first-screen "我的"; then note "PASS first screen is the Omega home"
else bad "first screen is neither the Omega onboarding nor the Omega home"; fi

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

# 4) [1.0.6] OpenBot layout: no bottom tab bar. 对话 · 任务 · 设备 · 我的 open directly (ci_tab), and the
#    sidebar reaches 任务 (checked below).
i=2
for t in 对话 任务 设备 我的; do
  case "$t" in 对话) k=chat;; 任务) k=tasks;; 设备) k=devices;; *) k=me;; esac
  launch --es ci_tab "$k"; shot "0$i-tab-$t" 3
  i=$((i+1))
done
has 05-tab-我的 "外观" || has 05-tab-我的 "人格" || bad "我的 tab shows neither 人格 nor 外观"
python3 - "$OUT/xml/02-tab-对话.xml" <<'PY' && note "PASS no bottom tab bar on the home (OpenBot layout)" || note "WARN a bottom 我的 label is still on the home"
import re,sys,xml.etree.ElementTree as ET
r=ET.parse(sys.argv[1]).getroot()
ys=[int(re.findall(r"\d+",n.get("bounds"))[1]) for n in r.iter("node") if n.get("text","").strip()=="我的" or n.get("content-desc","").strip()=="我的"]
sys.exit(1 if any(y>2050 for y in ys) else 0)
PY
launch --es ci_tab chat; sleep 2
if tap desc "会话列表"; then
  sleep 2; dump 02b-drawer
  # [1.0.8] Drawer = 新对话 + conversation list only (任务 / 设备 / 外观 / 记忆 / MCP moved to 我的).
  shot 02c-drawer-108 1
  has 02b-drawer '"新对话"' && has 02b-drawer '"全部对话"' && note "PASS sidebar has 新对话 + 全部对话" || bad "sidebar lacks 新对话 / 全部对话"
  has 02b-drawer '"任务与计划"' && bad "sidebar still lists 任务与计划 (1.0.8 drawer should be 新对话 + conversations)" || note "PASS sidebar menu trimmed (no 任务与计划 / 外观 / MCP)"
  adb shell input keyevent KEYCODE_BACK; sleep 2
else bad "sidebar button (会话列表) not found on the home"; fi
for gone in 伙伴 多屏 更多; do
  python3 - "$OUT/xml/02-tab-对话.xml" "$gone" <<'PY' && bad "old bottom tab $gone still present"
import re,sys,xml.etree.ElementTree as ET
r=ET.parse(sys.argv[1]).getroot(); v=sys.argv[2]
ys=[int(re.findall(r"\d+",n.get("bounds"))[1]) for n in r.iter("node") if n.get("text","").strip()==v or n.get("content-desc","").strip()==v]
sys.exit(0 if any(y>1900 for y in ys) else 1)
PY
done
has 02-tab-对话 "omega_engine_orb" || has 02-tab-对话 "引擎" || note "WARN engine orb not found in 对话 dump"

# 5) Settings (我的 › 全部设置) and 权限.
launch --es ci_tab me; sleep 3
if tap desc "搜索设置" || { scroll_find "全部设置" 06-me-scroll && tap text "全部设置"; }; then
  shot 07-settings 3
  if scroll_find "权限" 07b-settings-scroll; then
    adb exec-out screencap -p > "$OUT/07b-settings-scrolled.png"
    if has 07b-settings-scroll "诊断日志" || scroll_find "诊断日志" 07c-settings-diag; then
      note "PASS settings has a 诊断日志 entry"
      adb exec-out screencap -p > "$OUT/07c-settings-diag.png"
    else bad "settings has no 诊断日志 entry"; fi
    for i in 1 2 3 4 5 6; do dump 07d-settings-up; has 07d-settings-up '"权限"' && break; adb shell input swipe 540 900 540 1700 350; sleep 1; done
    if tap text "权限"; then shot 08-permissions 4
      has 08-permissions "手机控制" || bad "权限 screen does not show 手机控制"
    else bad "settings row 权限 not tappable"; fi
  else bad "settings row 权限 not found"; fi
else bad "settings entry not found on 我的"; fi
adb shell input keyevent KEYCODE_BACK; sleep 1; adb shell input keyevent KEYCODE_BACK; sleep 2
front || { launch; sleep 8; tap text "跳过" >/dev/null 2>&1; }

# 6) 对话 tab is the chat: the composer placeholder must say Omega.
if launch --es ci_tab chat; then
  shot 09-chat-home 3
  if grep -o 'text="[^"]*发消息给[^"]*"' "$OUT/xml/09-chat-home.xml" | head -1 | tee -a "$RES" | grep -q "Omega"; then note "PASS composer placeholder names Omega"
  else note "WARN composer placeholder not found in dump (checked for Mibot anyway)"; fi
else note "WARN could not open 对话"; fi

# 6b) 外观 › 导航栏 picker: switch to 极简深色, screenshot the home, switch back (best effort).
if launch --es ci_tab me && sleep 3 && scroll_find "外观" 10-me-appearance && tap text "外观"; then
  sleep 2
  if scroll_find "极简深色" 10-appearance-nav; then
    adb exec-out screencap -p > "$OUT/10-appearance-nav.png"; note "PASS 外观 shows the 导航栏 picker"
    if tap text "极简深色"; then
      sleep 2; adb shell input keyevent KEYCODE_BACK; sleep 3
      adb exec-out screencap -p > "$OUT/11-nav-minimal-dark.png"; dump 11-nav-minimal-dark
      alive || bad "app died after switching the nav style"
      has 11-nav-minimal-dark '"我的"' || note "WARN 我的 tab not found with 极简深色"
    else note "WARN 极简深色 not tappable"; fi
  else note "WARN 导航栏 picker not found in 外观"; adb shell input keyevent KEYCODE_BACK; sleep 2; fi
else note "WARN could not open 外观"; fi
launch --es ci_nav_style openbot; sleep 2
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

# 8) [1.0.4] Screenshot gallery (best effort, never fails by itself; the crash /
#    Mibot checks above still apply).
gal() { sleep "${2:-3}"; alive || { bad "app died before gallery shot $1"; return 1; }; adb exec-out screencap -p > "$OUT/g-$1.png"; dump "g-$1"; note "GALLERY g-$1.png"; }
deeplink() { adb shell am start -W -a android.intent.action.VIEW -d "$1" "$PKG" > /dev/null 2>&1 || note "WARN deep link $1 failed"; }
home() { for k in 1 2 3; do adb shell input keyevent KEYCODE_BACK; sleep 1; done; front || launch; sleep 2; launch --es ci_tab chat; sleep 1; }
route() { home; launch --es ci_route "$1"; gal "$2" "${3:-4}"; }
# [1.0.4b] page check: the dump must show the page title and a back button (not the 我的 tab).
expect_page() {  # $1 gallery name, $2 title
  if has "g-$1" "text=\"$2\"" && has "g-$1" 'content-desc="返回"'; then note "PASS page $1 opened ($2)"; else note "WARN page $1: title '$2' / back button not in dump"; fi
}
home
gal home-empty 2
launch --es ci_engine_demo idle --ei ci_engine_unread 0 --ez ci_open_engine true; gal engine-sheet 3
home
launch --es ci_engine_demo running --ei ci_engine_unread 128; gal home-engine-badge 3
launch --es ci_engine_demo running --ei ci_engine_unread 128 --ez ci_open_engine true; gal engine-sheet-badge 3
home
launch --es ci_engine_demo unavailable --ei ci_engine_unread 0; gal home-model-unavailable 3
launch --es ci_engine_demo none
home
launch --ez ci_seed_sessions true; sleep 3
home
# [1.0.5] OpenBot-style home (pinned agents + 对话 / 任务 lists + bottom pill) and chat screen.
gal home-list 3
has g-home-list "发消息给" && note "PASS home shows the bottom pill (发消息给 …)" || note "WARN home pill not found in dump"
has g-home-list 'content-desc="新对话"' && note "PASS home has the separate new-chat button" || note "WARN new-chat button not in dump"
has g-home-list '"动态"' && note "PASS home shows the pinned agents" || note "WARN pinned agents not found in dump"
launch --ez ci_open_chat true; gal chat 4
has g-chat 'content-desc="返回"' && note "PASS chat screen has the back button" || note "WARN chat back button not in dump"
home
launch --ez ci_open_drawer true; gal drawer 3
home
launch --ez ci_open_drawer true --ez ci_drawer_menu true; gal drawer-menu 4
home
# [1.0.6] sidebar › 全部对话 (the full session list behind the menu), the home with the drawer open as a card.
launch --ez ci_open_drawer true; sleep 2; tap text "全部对话" >/dev/null 2>&1 && gal drawer-sessions 2
home
launch --es ci_tab tasks; gal tasks 3
launch --es ci_tab devices; gal devices 3
launch --es ci_tab me; gal me 3
adb shell input swipe 540 1700 540 700 300; gal me-scrolled 1
route soul persona; expect_page persona "人格"
route skills skills; expect_page skills "技能"
route memory memory; expect_page memory "记忆"
route mcp mcp; expect_page mcp "MCP 集成"
route omega_appearance appearance; expect_page appearance "外观"
home; launch --es ci_appearance_anchor icons --es ci_route omega_appearance; gal appearance-icons 4; expect_page appearance-icons "外观"
has g-appearance-icons "图标风格" && note "PASS 外观 shows 图标风格" || note "WARN 图标风格 section not in dump"
home; launch --es ci_appearance_anchor size --es ci_route omega_appearance; gal appearance-size 4
for k in 1 2; do adb shell input swipe 540 1700 540 800 300; sleep 1; done; gal appearance-2 1
for k in 1 2 3; do adb shell input swipe 540 1700 540 800 300; sleep 1; done; gal appearance-3 1
route omega_voice_test voice-test; expect_page voice-test "语音自检"
# [1.0.5] 外观 › 聊天颜色 / 背景场景 + the home with each scene.
home; launch --es ci_appearance_anchor chat --es ci_route omega_appearance; gal appearance-chat 4
has g-appearance-chat "聊天颜色" && note "PASS 外观 shows 聊天颜色" || note "WARN 聊天颜色 not in dump"
for sc in dunes night aurora; do home; launch --es ci_scene "$sc"; sleep 2; gal "home-scene-$sc" 2; done
launch --es ci_scene none; sleep 1
# [1.0.4b] 图标风格: home + nav in each of the six sets (Omega 签名 is the default and is restored last).
for ic in lucide tabler phosphor material classic omega; do
  home; launch --es ci_icon_style "$ic"; sleep 2
  launch --es ci_tab chat; gal "icons-$ic-home" 2
  launch --es ci_tab me; gal "icons-$ic-me" 3
done
# [1.0.4b] Omega face: launcher icon (app drawer) + notification small icon (shade, while the engine demo runs).
home; adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS > /dev/null 2>&1; launch --ez ci_demo_notification true; sleep 3
adb shell input keyevent KEYCODE_HOME; sleep 2
adb shell cmd statusbar expand-notifications > /dev/null 2>&1; sleep 2
adb exec-out screencap -p > "$OUT/g-notification-shade.png"; note "GALLERY g-notification-shade.png"
adb shell cmd statusbar collapse > /dev/null 2>&1; sleep 1
adb shell input keyevent KEYCODE_HOME; sleep 1
adb shell input swipe 540 1900 540 500 300; sleep 3
adb exec-out screencap -p > "$OUT/g-launcher-drawer.png"; note "GALLERY g-launcher-drawer.png"
adb shell input keyevent KEYCODE_HOME; sleep 1
launch --es ci_engine_demo none; sleep 2
home; launch --es ci_tab me; gal me-font-standard 3
# The optional tab bar (外观 › 导航栏 › 显示底部标签栏) in each style, then back to the OpenBot layout (off).
for st in openbot gradient_capsule glass minimal_dark floating_capsule sliding_line; do
  home; launch --ez ci_tab_bar true --es ci_nav_style "$st"; sleep 2
  launch --es ci_tab chat; gal "nav-$st" 2
done
launch --ez ci_tab_bar false --es ci_nav_style openbot; sleep 1
home
launch --ez ci_activity_demo true; gal activity-panel-home 3
launch --ez ci_activity_demo false; sleep 1
# [1.0.7] Image generation self test: the real OpenAIProvider.generateImage against a local mock
#   Agnes /v1/images/generations (b64) → decoded PNG in a seeded chat → markdown image bubble.
home
launch --ez ci_image_demo true; sleep 8
gal chat-image 3
if adb logcat -d -s OmegaImageCI:V | grep -q "PASS"; then note "PASS image generation mock: $(adb logcat -d -s OmegaImageCI:V | grep -o 'PASS.*' | head -1 | cut -c1-160)"
else bad "image generation mock did not pass: $(adb logcat -d -s OmegaImageCI:V | tail -3 | tr '\n' ' ' | cut -c1-300)"; fi
python3 - "$OUT/xml/g-chat-image.xml" <<'PY' && note "PASS chat-image dump has an image node in the reply" || note "WARN no image node found in g-chat-image dump"
import sys,xml.etree.ElementTree as ET
r=ET.parse(sys.argv[1]).getroot()
ok=any(("Image" in n.get("class","") or "生成的图片" in n.get("content-desc","")) for n in r.iter("node"))
sys.exit(0 if ok else 1)
PY
[ -f "$HERE/smoke-ux107.sh" ] && . "$HERE/smoke-ux107.sh"
[ -f "$HERE/smoke-108.sh" ] && . "$HERE/smoke-108.sh"
[ -f "$HERE/smoke-110.sh" ] && . "$HERE/smoke-110.sh"
[ -f "$HERE/smoke-111.sh" ] && . "$HERE/smoke-111.sh"
[ -f "$HERE/smoke-112.sh" ] && . "$HERE/smoke-112.sh"
note "INFO gallery: $(ls "$OUT"/g-*.png 2>/dev/null | wc -l) screenshots"

alive || bad "app died during the smoke test"
exit $fail
