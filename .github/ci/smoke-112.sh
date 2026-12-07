# [1.0.12] Browser bridge (every action on a local fixture incl. a uni-app-like SPA), 功能自检 quick ⊂ full + JSON,
# sandbox fixes (exit codes, wrappers manifest, TZ, pip/pip3 + a real pip install, MCP ensure_pip, go shim),
# phone_app window pinning (taps never go to the wrong window). Sourced by smoke-omega.sh (uses its helpers).
# FAIL lines fail the run; WARN/INFO are reported only.
probe() {  # $1 extra, $2 logcat tag, $3 max seconds, $4 out file
  adb logcat -c || true
  launch --ez "$1" true
  local n=$(( $3 / 3 )); for i in $(seq 1 "$n"); do sleep 3; adb logcat -d -s "$2":V | grep -q DONE && break; done
  adb logcat -d -s "$2":V > "$OUT/$4" 2>&1 || true
  sed "s/^.*$2[^:]*: //" "$OUT/$4" | grep -E '^(PASS|FAIL|WARN|INFO|RESULT|SUMMARY|STEP|SKIP|HEADER|quick=)' | cut -c1-300 | sed "s/^/INFO $4: /" | tee -a "$RES" >/dev/null
  adb logcat -d -s "$2":V | grep -q DONE || bad "$2 probe did not finish within $3 s"
}
home
probe ci_browser_probe OmegaBrowserCI 600 browser-probe.txt
if grep -q 'RESULT builtin PASS' "$OUT/browser-probe.txt"; then note "PASS browser bridge: every action on the local fixture ($(grep -o 'SUMMARY engine=builtin.*' "$OUT/browser-probe.txt" | head -1 | cut -c1-160))"
else bad "browser bridge self-test failed: $(grep -o 'STEP FAIL.*' "$OUT/browser-probe.txt" | head -6 | tr '\n' ' ' | cut -c1-600)"; fi
grep -q 'STEP warn \[builtin\] real_input' "$OUT/browser-probe.txt" && note "WARN native real_input not effective on the off-screen WebView here: $(grep -o 'STEP warn \[builtin\] real_input.*' "$OUT/browser-probe.txt" | head -2 | tr '\n' ' ' | cut -c1-240)"
note "INFO mika engine: $(grep -o 'RESULT mika.*' "$OUT/browser-probe.txt" | head -1 | cut -c1-200)"
home
probe ci_selfcheck_probe OmegaSelfCheckCI 420 selfcheck-probe.txt
grep -q ': FAIL' "$OUT/selfcheck-probe.txt" && bad "功能自检 consistency: $(grep -o 'FAIL.*' "$OUT/selfcheck-probe.txt" | head -3 | tr '\n' ' ' | cut -c1-400)"
grep -q 'PASS quick is a strict subset' "$OUT/selfcheck-probe.txt" && note "PASS 功能自检 quick ⊂ full, same ids + wording, deterministic" || bad "功能自检 quick/full check missing"
grep -q 'PASS JSON export' "$OUT/selfcheck-probe.txt" && note "PASS 功能自检 JSON export (version + mode + timestamp)" || bad "功能自检 JSON export check missing"
home
probe ci_sandbox_probe OmegaSandboxCI 900 sandbox-probe.txt
if grep -q '^.*OmegaSandboxCI[^:]*: FAIL' "$OUT/sandbox-probe.txt"; then bad "sandbox checks: $(sed -n 's/^.*OmegaSandboxCI[^:]*: FAIL/FAIL/p' "$OUT/sandbox-probe.txt" | head -5 | tr '\n' ' ' | cut -c1-600)"
else note "PASS sandbox checks ($(grep -c ': PASS' "$OUT/sandbox-probe.txt") passed, $(grep -c ': WARN' "$OUT/sandbox-probe.txt") warnings)"; fi
# phone_app window pinning needs the accessibility service (adb may enable it on the emulator).
A11Y="$PKG/com.openminis.app.accessibility.MinisAccessibilityService"
adb shell settings put secure enabled_accessibility_services "$A11Y"; adb shell settings put secure accessibility_enabled 1; sleep 4
home
probe ci_phone_window_probe OmegaPhoneWinCI 120 phone-window-probe.txt
if grep -q 'SKIP' "$OUT/phone-window-probe.txt"; then note "WARN phone window probe skipped (accessibility service not running)"
elif grep -q ': FAIL' "$OUT/phone-window-probe.txt"; then bad "phone_app window pinning: $(sed -n 's/^.*OmegaPhoneWinCI[^:]*: FAIL/FAIL/p' "$OUT/phone-window-probe.txt" | head -4 | tr '\n' ' ' | cut -c1-500)"
else note "PASS phone_app: taps from a stale window are refused (wrong_window), reads cover one app window, no Omega text"; fi
adb shell settings put secure enabled_accessibility_services '""' > /dev/null 2>&1; adb shell settings put secure accessibility_enabled 0 > /dev/null 2>&1
route omega_self_check selfcheck-112 20
for k in 1 2 3 4 5; do adb shell input swipe 540 1800 540 600 300; sleep 1; done; gal selfcheck-112-bridge 2
has g-selfcheck-112-bridge '浏览器与沙箱' && note "PASS 功能自检 shows 浏览器与沙箱 switches" || note "WARN 浏览器与沙箱 card not in the dump"
home
alive || bad "app died during the 1.0.12 checks"
