# [1.0.8] 功能自检 · 权限与自动化 · 我的 (6 groups) · ⋯ action sheet · plugin market (部分可用) · phone_app on the emulator.
# Sourced by smoke-omega.sh (uses its helpers). A crash or a dead app fails the run; layout checks are PASS / WARN
# except the ⋯ overlap check and the self-check page, which are the 1.0.8 fixes.
bounds_y() {  # $1 xml, $2 exact text or content-desc → "y1 y2" of the first match
  python3 - "$1" "$2" <<'PY'
import re,sys,xml.etree.ElementTree as ET
try: r=ET.parse(sys.argv[1]).getroot()
except Exception: sys.exit(1)
for n in r.iter("node"):
    if n.get("text","")==sys.argv[2] or n.get("content-desc","")==sys.argv[2]:
        b=list(map(int,re.findall(r"\d+",n.get("bounds")))); print(b[1],b[3]); sys.exit(0)
sys.exit(1)
PY
}

# 1) 功能自检 (quick probes first, then the deep run finishes in the background).
route omega_self_check selfcheck 30; expect_page selfcheck "功能自检"
has g-selfcheck '重新检测' && note "PASS 功能自检 shows 重新检测" || bad "功能自检 page did not render (no 重新检测)"
has g-selfcheck '无障碍服务' && note "PASS 功能自检 lists 无障碍服务" || note "WARN 功能自检 rows not in dump yet"
grep -o 'text="[^"]*项失败[^"]*"\|text="全部通过"\|text="可以用[^"]*"' "$OUT/xml/g-selfcheck.xml" | head -1 | sed 's/^/INFO self-check summary: /' | tee -a "$RES" >/dev/null
for k in 1 2; do adb shell input swipe 540 1800 540 700 300; sleep 1; done; gal selfcheck-2 1
for k in 1 2; do adb shell input swipe 540 1800 540 700 300; sleep 1; done; gal selfcheck-3 1
route omega_a11y_guide a11y-guide 4; expect_page a11y-guide "开启无障碍"
has g-a11y-guide '允许受限设置' && note "PASS 无障碍引导 explains 受限设置" || note "WARN 受限设置 step not in dump"
route omega_perms_hub perms-hub 4; expect_page perms-hub "权限与自动化"
has g-perms-hub '自治等级' && note "PASS 权限与自动化 hub has the single autonomy switch" || bad "权限与自动化 hub missing 自治等级"
route omega_pc_link pc-link 3; expect_page pc-link "连接电脑"

# 2) 我的 = settings in 6 groups.
home; launch --es ci_tab me; gal me-108 3
for g in 模型 账号 能力; do has g-me-108 "\"$g\"" && note "PASS 我的 group $g" || note "INFO 我的 group $g below the fold"; done
if scroll_find "功能自检" me-108-scroll; then adb exec-out screencap -p > "$OUT/g-me-108-2.png"; note "GALLERY g-me-108-2.png"; note "PASS 我的 has 功能自检"; else bad "我的 has no 功能自检 row"; fi
scroll_find "关于" me-108-end >/dev/null; adb exec-out screencap -p > "$OUT/g-me-108-3.png"; note "GALLERY g-me-108-3.png"
home; launch --es ci_route settings; gal settings-108 4
has g-settings-108 '"手机与电脑"' || scroll_find "手机与电脑" settings-108-s > /dev/null && note "PASS 全部设置 uses the 6 groups" || note "WARN 手机与电脑 group not found in 全部设置"

# 3) Home ⋯ → bottom action sheet with exactly 3 items, not covering the pinned agents.
home; launch --es ci_tab chat; sleep 2; dump h108
if tap desc "更多选项"; then
  sleep 2; gal home-more-sheet 1
  # [1.0.10] 新计划 left the home (planning lives in chat); the sheet's second item is 动态.
  n=0; for t in 新对话 动态 "Omega 引擎"; do has g-home-more-sheet "text=\"$t\"" && n=$((n+1)); done
  has g-home-more-sheet 'text="新计划"' && bad "⋯ still lists 新计划 (removed from the home in 1.0.10)"
  has g-home-more-sheet 'text="外观"' && bad "⋯ still lists 外观 (should be 3 items)"
  [ "$n" = 3 ] && note "PASS ⋯ sheet has 新对话 / 动态 / Omega 引擎" || bad "⋯ sheet items: $n/3"
  if dy=$(bounds_y "$OUT/xml/h108.xml" "设备") && sy=$(bounds_y "$OUT/xml/g-home-more-sheet.xml" "新对话"); then
    set -- $dy; dev_bottom=$2; set -- $sy; sheet_top=$1
    if [ "$sheet_top" -gt "$dev_bottom" ]; then note "PASS ⋯ sheet (y=$sheet_top) sits below the agents row (设备 bottom y=$dev_bottom): no overlap"
    else bad "⋯ sheet overlaps the agents row (sheet y=$sheet_top, 设备 bottom y=$dev_bottom)"; fi
  else note "WARN could not measure the ⋯ sheet vs the agents row"; fi
  adb shell input keyevent KEYCODE_BACK; sleep 1
else bad "home ⋯ button (更多选项) not found"; fi
home; launch --ez ci_open_drawer true; gal drawer-108 3

# 4) Plugin market: auto-load + 部分可用 section (network dependent → WARN only).
home; deeplink "minis://settings/plugins"; sleep 14; gal plugin-market 1
has g-plugin-market '部分可用' && note "PASS plugin market shows 部分可用" || note "WARN 部分可用 not visible (network / manifests)"
for k in 1 2 3; do adb shell input swipe 540 1800 540 500 250; sleep 2; done; gal plugin-market-2 3
grep -o 'SkillHub · 已载入 [0-9]* / [0-9,]*' "$OUT"/xml/g-plugin-market*.xml | head -2 | sed 's/^/INFO /' | tee -a "$RES" > /dev/null
home

# 5) phone_app end to end: enable Omega's accessibility service (adb is allowed to), run the CI demo.
A11Y="$PKG/com.openminis.app.accessibility.MinisAccessibilityService"
adb shell settings put secure enabled_accessibility_services "$A11Y"; adb shell settings put secure accessibility_enabled 1; sleep 4
home; adb logcat -c || true
launch --ez ci_phone_demo true; sleep 26
if adb logcat -d -s OmegaPhoneCI:V | grep -q "PASS"; then note "PASS phone_app on the emulator: $(adb logcat -d -s OmegaPhoneCI:V | grep -o 'PASS.*' | head -1 | cut -c1-160)"
elif adb logcat -d -s OmegaPhoneCI:V | grep -q "crashed"; then bad "phone_app demo crashed: $(adb logcat -d -s OmegaPhoneCI:V | tail -2 | tr '\n' ' ' | cut -c1-300)"
else note "WARN phone_app demo did not pass: $(adb logcat -d -s OmegaPhoneCI:V | tail -3 | tr '\n' ' ' | cut -c1-300)"; fi
launch --ez ci_open_chat true; sleep 4; gal chat-phone-app 2
has g-chat-phone-app 'phone_app' && note "PASS chat shows the phone_app flow" || note "WARN phone_app text not in the chat dump"
adb shell input swipe 540 1600 540 700 300; sleep 1; gal chat-phone-app-2 1
route omega_self_check selfcheck-a11y 25
has g-selfcheck-a11y '运行中' && note "PASS 功能自检 sees the accessibility service running" || note "WARN 无障碍 still not 通过 in 功能自检"
adb shell settings put secure enabled_accessibility_services '""' > /dev/null 2>&1; adb shell settings put secure accessibility_enabled 0 > /dev/null 2>&1
home
alive || bad "app died during the 1.0.8 checks"
