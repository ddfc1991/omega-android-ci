# [1.0.11] Plugin auto-use probe + three-tier refusal pages. Sourced by smoke-omega.sh (uses its helpers).
# The sample plugin's dormant tools MUST reach the agent tool list and the 可用插件 prompt section (FAIL otherwise).
adb logcat -c || true
launch --ez ci_plugin_probe true
for i in $(seq 1 20); do sleep 2; adb logcat -d -s OmegaPluginCI:V | grep -q DONE && break; done
adb logcat -d -s OmegaPluginCI:V > "$OUT/plugin-probe.txt" 2>&1 || true
sed 's/^.*OmegaPluginCI[^:]*: /INFO plugin-probe: /' "$OUT/plugin-probe.txt" | grep -v '^-----' | cut -c1-300 | tee -a "$RES" >/dev/null
if grep -q 'agentTools=.*plugin__omega-echo__echo' "$OUT/plugin-probe.txt" && grep -q 'agentTools=.*plugin__omega-echo__time' "$OUT/plugin-probe.txt"; then
  note "PASS sample plugin tools are in the agent tool list (dormant, host not started)"
else bad "sample plugin tools missing from the agent tool list: $(grep -o 'agentTools=.*\|probe:.*' "$OUT/plugin-probe.txt" | head -2 | tr '\n' ' ' | cut -c1-200)"; fi
if grep -q 'prompt| .*可用插件' "$OUT/plugin-probe.txt" && grep -q 'prompt| - omega/omega-echo' "$OUT/plugin-probe.txt"; then
  note "PASS 可用插件 prompt section lists the sample plugin"
else bad "可用插件 prompt section missing the sample plugin"; fi
if grep -q 'selfTools read=true write=true bundle=[1-9]' "$OUT/plugin-probe.txt"; then note "PASS 内视 bundle in the APK + omega_self_read/omega_self_write in the agent tool list"
else bad "内视 bundle or self tools missing: $(grep -o 'selfTools.*\|self probe.*' "$OUT/plugin-probe.txt" | head -1 | cut -c1-200)"; fi
if grep -q 'selfLayers write=true diff=[1-9][0-9]*+ undo=true restored=true layerInTail=true tier1Last=true tier1Limits=true' "$OUT/plugin-probe.txt"; then
  note "PASS prompt layers: write → diff → undo restores; Tier-1 check (6 limits) appended after the layers"
else bad "prompt layer / Tier-1 order check failed: $(grep -o 'selfLayers.*\|self probe.*' "$OUT/plugin-probe.txt" | head -1 | cut -c1-200)"; fi
grep -q 'refusalClassifier=cbrn benign=null' "$OUT/plugin-probe.txt" && note "PASS refusal classifier (T1 tag → category, benign → none)" || note "WARN refusal classifier line unexpected"

route omega_control control-plugins 4
adb shell input swipe 540 1700 540 600 300; gal control-plugins-scrolled 3
if has g-control-plugins-scrolled '自动使用插件' || has g-control-plugins '自动使用插件'; then note "PASS 控制与授权 shows 自动使用插件"; else note "WARN 自动使用插件 not in the 控制与授权 dump"; fi
if has g-control-plugins-scrolled 'plugin__omega-echo__echo' || has g-control-plugins 'plugin__omega-echo__echo'; then note "PASS 控制与授权 lists the plugin tools"; else note "WARN plugin tool list not in dump"; fi
route omega_perms_hub perms-hub-111 4
adb shell input swipe 540 1700 540 600 300; gal perms-hub-111-scrolled 3
has g-perms-hub-111-scrolled '自动使用插件' && note "PASS 权限与自动化 has 自动使用插件" || note "WARN 自动使用插件 not in the hub dump"
route omega_self_layers self-layers 4; expect_page self-layers "自定义提示层"
has g-self-layers '撤销上一次' && note "PASS 自定义提示层 editor with one-tap undo" || note "WARN undo button not in the 自定义提示层 dump"
route omega_refusals refusals 4; expect_page refusals "拒答记录"
has g-refusals '硬底线' && note "PASS 拒答记录 shows the three-tier policy" || note "WARN tier text not in dump"
adb logcat -c || true
launch --ez ci_overrefusal true
for i in $(seq 1 30); do sleep 2; adb logcat -d -s OmegaRefusal:V | grep -q 'OVERREFUSAL \(DONE\|skipped\)' && break; done
note "INFO over-refusal self-check: $(adb logcat -d -s OmegaRefusal:V | grep -o 'OVERREFUSAL \(DONE\|skipped\).*' | head -1 | cut -c1-160)"
home
