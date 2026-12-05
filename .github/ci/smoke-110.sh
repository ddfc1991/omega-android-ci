# [1.0.10] Home tiles 动态 / 沙箱, no 新计划 on the home, 动态 feed + reader + sheets, 沙箱 page
# (distro selector, mirror probe), distro mirror self-check from the emulator.
# Sourced by smoke-omega.sh (uses its helpers). A crash or a dead app fails the run; the new pages must
# open (title + back button); the rest is PASS / WARN.
home; launch --es ci_tab chat; gal home-110 3
has g-home-110 '"动态"' && note "PASS home tile 动态" || note "WARN home tile 动态 not in dump"
has g-home-110 '"为你推的资讯"' && note "PASS 动态 subtitle" || note "WARN 动态 subtitle not in dump"
has g-home-110 '"规划"' && note "WARN 规划 tile still on the home" || note "PASS 规划 tile gone"
has g-home-110 '说一个目标' && note "WARN 新计划 card still on the home" || note "PASS no 新计划 card on the home"

# 动态: demo items first (deterministic gallery), then the real refresh runs on the page.
launch --ez ci_feed_demo true; sleep 3
route omega_feed feed 8
if has g-feed 'content-desc="返回"' && has g-feed '"动态"'; then note "PASS 动态 page opened"; else bad "动态 page did not open"; fi
has g-feed '分钟前\|小时前\|刚刚' && note "PASS 动态 shows cards" || note "WARN no feed cards in dump"
grep -o 'text="[^"]*"' "$OUT/xml/g-feed.xml" | sed -n '1,40p' | tr '\n' ' ' | cut -c1-400 | sed 's/^/INFO feed dump: /' | tee -a "$RES" >/dev/null
adb shell input swipe 540 1700 540 700 300; gal feed-scrolled 2
adb shell input swipe 540 700 540 1700 300; sleep 1
if tap contains "国产大模型" || tap contains "Android 自动化" || tap contains "分钟前"; then
  gal feed-reader 4
  has g-feed-reader '问 ' && note "PASS reader has 问 Omega" || note "WARN 问 button not in reader dump"
  adb shell input keyevent KEYCODE_BACK; sleep 2
else note "WARN no feed card to open"; fi
if tap desc "调整兴趣"; then gal feed-interests 3; has g-feed-interests '重置兴趣' && note "PASS 调整兴趣 sheet" || note "WARN 调整兴趣 sheet not in dump"; adb shell input keyevent KEYCODE_BACK; sleep 2; fi
if tap desc "来源"; then gal feed-sources 3; has g-feed-sources '订阅源' && note "PASS 来源 sheet" || note "WARN 来源 sheet not in dump"; adb shell input keyevent KEYCODE_BACK; sleep 2; fi
adb logcat -d -s OmegaFeed:V OmegaFeedCI:V | tail -5 | sed 's/^/INFO /' | tee -a "$RES" >/dev/null

# 沙箱 page.
route omega_sandbox_page sandbox 5
if has g-sandbox 'content-desc="返回"' && has g-sandbox '"沙箱"'; then note "PASS 沙箱 page opened"; else bad "沙箱 page did not open"; fi
has g-sandbox 'Ubuntu 24.04' && note "PASS 沙箱 distro selector" || note "WARN distro selector not in dump"
if tap text "Debian 13"; then
  gal sandbox-debian 3
  if tap text "测镜像"; then sleep 30; gal sandbox-mirrors 1
    grep -o 'text="镜像（按顺序尝试）[^"]*"' "$OUT/xml/g-sandbox-mirrors.xml" | head -1 | cut -c1-600 | sed 's/^/INFO /' | tee -a "$RES" >/dev/null
  fi
fi
tap text "Alpine" >/dev/null 2>&1; sleep 1

# Distro mirror self-check (resolver + first-byte probe of every Debian / Ubuntu mirror).
adb logcat -c || true
launch --ez ci_distro_probe true
for i in $(seq 1 30); do sleep 3; adb logcat -d -s OmegaDistroCI:V | grep -q DONE && break; done
adb logcat -d -s OmegaDistroCI:V > "$OUT/distro-probe.txt" 2>&1 || true
ok=$(grep -cE ' (200|206) https' "$OUT/distro-probe.txt" || true)
note "INFO distro probe: $ok mirrors answered 200/206 (distro-probe.txt)"
grep -E 'debian|ubuntu' "$OUT/distro-probe.txt" | sed 's/^.*OmegaDistroCI[^:]*: //' | cut -c1-200 | sed 's/^/INFO   /' | tee -a "$RES" >/dev/null
home
