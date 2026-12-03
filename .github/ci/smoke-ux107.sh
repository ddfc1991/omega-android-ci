# [1.0.7] Interaction smoke (sourced by smoke-omega.sh; uses its helpers). Best effort: PASS / WARN lines,
# a crash or a dead app still fails the run through finish().
bounds_of() {  # $1 xml, $2 exact text or content-desc → "x1 y1 x2 y2" of the first match
  python3 - "$1" "$2" <<'PY'
import re,sys,xml.etree.ElementTree as ET
try: r=ET.parse(sys.argv[1]).getroot()
except Exception: sys.exit(1)
for n in r.iter("node"):
    if n.get("text","")==sys.argv[2] or n.get("content-desc","")==sys.argv[2] or sys.argv[2] in n.get("text",""):
        print(" ".join(re.findall(r"\d+",n.get("bounds")))); sys.exit(0)
sys.exit(1)
PY
}
ux_screenrec() {  # $1 name, $2 seconds — interaction clip (mp4) when screenrecord works
  adb shell screenrecord --time-limit "$2" --bit-rate 4000000 "/sdcard/$1.mp4" > /dev/null 2>&1 &
  echo $!
}

# 1) Home row swipe: left reveals 归档 · 删除 (seeded session 旅行清单).
home; launch --ez ci_seed_sessions true; sleep 3; home; dump ux-home
if b=$(bounds_of "$OUT/xml/ux-home.xml" "旅行清单"); then
  set -- $b; y=$(( ($2 + $4) / 2 ))
  rp=$(ux_screenrec ux-swipe 6)
  sleep 1; adb shell input swipe 900 "$y" 380 "$y" 350; sleep 2
  gal swipe-row 1
  has g-swipe-row '"删除"' && has g-swipe-row '"归档"' && note "PASS home row swipe reveals 归档 + 删除" || note "WARN swipe actions not in dump"
  adb shell input swipe 300 "$y" 1000 "$y" 300; sleep 2
  gal swipe-row-pin 1
  has g-swipe-row-pin '置顶' && note "PASS right swipe reveals 置顶" || note "WARN 置顶 action not in dump"
  adb shell input swipe 900 "$y" 600 "$y" 200; sleep 1
  wait "$rp" 2>/dev/null; adb pull /sdcard/ux-swipe.mp4 "$OUT/ux-swipe.mp4" > /dev/null 2>&1 && note "INFO ux-swipe.mp4 recorded"
else note "WARN seeded row 旅行清单 not found on home"; fi

# 2) Pull to refresh on the home list.
home; adb shell input swipe 540 700 540 1500 500; sleep 0.4
adb exec-out screencap -p > "$OUT/g-pull-refresh.png"; note "GALLERY g-pull-refresh.png"; sleep 2
alive && note "PASS pull-to-refresh did not crash" || bad "app died on pull-to-refresh"

# 3) Composer: + outside the pill, toggles in the + menu, no icon chips in the card.
home; launch --ez ci_open_chat true; sleep 3
rp=$(ux_screenrec ux-composer 8)
gal composer-pill 1
has g-composer-pill 'content-desc="添加"' && note "PASS composer has the outside + (添加)" || note "WARN + button (添加) not in dump"
has g-composer-pill '联网（已' && note "WARN old 联网 chip still in the composer card" || note "PASS 联网 chip moved out of the card"
tap desc "添加" > /dev/null 2>&1; sleep 2
gal composer-menu 1
has g-composer-menu '联网：' && has g-composer-menu '深度思考：' && note "PASS + menu holds 联网 / 深度思考" || note "WARN toggles not in + menu"
adb shell input keyevent KEYCODE_BACK; sleep 1
if b=$(bounds_of "$OUT/xml/g-composer-pill.xml" "添加"); then
  set -- $b; adb shell input tap $(( $3 + 300 )) $(( ($2 + $4) / 2 )); sleep 1
  adb shell input text "hello"; sleep 2
  gal composer-typed 1
  has g-composer-typed 'hello' && note "PASS composer accepts text (send morph shot g-composer-typed)" || note "WARN typed text not in dump"
  for i in 1 2 3 4 5; do adb shell input keyevent KEYCODE_DEL; done
  adb shell input keyevent KEYCODE_BACK; sleep 1
fi
wait "$rp" 2>/dev/null; adb pull /sdcard/ux-composer.mp4 "$OUT/ux-composer.mp4" > /dev/null 2>&1 && note "INFO ux-composer.mp4 recorded"

# 4) Long-press a reply → selection bar with 重新生成 / 删除 / 分享.
dump ux-chat
lp=$(python3 - "$OUT/xml/ux-chat.xml" <<'PY'
import re,sys,xml.etree.ElementTree as ET
try: r=ET.parse(sys.argv[1]).getroot()
except Exception: sys.exit(1)
best=None
for n in r.iter("node"):
    t=n.get("text","")
    if len(t)>=8 and n.get("class","").endswith("View"):
        x1,y1,x2,y2=map(int,re.findall(r"\d+",n.get("bounds")))
        if 250<y1<2000 and (best is None or y1>best[1]): best=((x1+min(x2,x1+300))//2,(y1+y2)//2)
if best: print(best[0],best[1])
PY
)
if [ -n "$lp" ]; then
  set -- $lp; adb shell input swipe "$1" "$2" "$1" "$2" 900; sleep 2
  gal reply-menu 1
  has g-reply-menu '重新生成' && note "PASS long-press menu has 重新生成" || note "WARN 重新生成 not in long-press menu (dump g-reply-menu)"
  adb shell input keyevent KEYCODE_BACK; sleep 1
else note "WARN no reply text found to long-press"; fi

# 5) Illustrated empty states (任务 / 设备) — best effort, real data may hide them.
home; launch --es ci_tab tasks; gal tasks-empty 3
has g-tasks-empty '还没有任务' && note "PASS 任务 illustrated empty state" || note "INFO 任务 not empty (no empty state)"
home; launch --es ci_tab devices; gal devices-empty 3
home

# 6) [1.0.7] Theme unification: the same screens in the light Omega skin (OpenBot 昼), then back to 夜.
for sk in openbot_light; do
  home; launch --es ci_skin "$sk" --es ci_tab chat; gal "theme-$sk-home" 3
  home; launch --ez ci_open_chat true; gal "theme-$sk-chat" 3
  home; launch --ez ci_open_drawer true; gal "theme-$sk-drawer" 3
  home; launch --es ci_tab me; gal "theme-$sk-me" 3
  home; launch --es ci_route settings; gal "theme-$sk-settings" 3
done
home; launch --es ci_skin openbot --es ci_tab chat; sleep 2
home; launch --es ci_route settings; gal theme-openbot-settings 3
home; launch --es ci_route providers; gal theme-openbot-providers 3
note "PASS theme gallery (light skin) captured"
home
alive || bad "app died during the 1.0.7 interaction checks"
