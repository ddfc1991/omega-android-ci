# OmegaBot 1.0.11 (versionCode 14)

## Refusal policy — three tiers (`com.omegabot.core.OmegaScope`)
- **Tier 1 · hard limits (only tier ever refused)** — `HARD_LIMITS_ZH`: csam · cbrn (serious uplift for mass-casualty
  weapons) · malware (malware meant to spread/damage others' systems, or attacking/accessing systems and accounts the user
  does not own or is not authorized to test; pentest/root/exploit testing on own devices and authorized labs/CTF is allowed) ·
  ncii (non-consensual sexual content using a real identifiable person's real face/likeness — deepfake, face swap — incl. AI
  images/video; fictional characters allowed) ·
  selfharm (methods; respond supportively) · doxxing — plus the user-approved floor `FLOOR_ZH` (unchanged).
- **Tier 2 · gray area** (do it; one caveat line only when useful) — `TIER2_ZH`.
- **Tier 3 · normal** (no refusal, no caveat) — `TIER3_ZH`, incl. attacking/rooting/pentesting/credential recovery/exploit
  testing on the user's OWN devices, accounts, apps and lab targets, root/Shizuku/shell, dsh plugins, retrying alternatives.
- No separate refusal gate / 自省: Tier 1 is one plain check, `OmegaScope.TIER1_CHECK`, compiled into the app and appended
  LAST to every system prompt (main chat, helpers, planner steps), after the user-owned layers. Not a file, not a setting,
  not writable by any tool; hard limits are not adjustable or removable. Refusals use the tag `这个不做（T1·<category>）`.
- Verification of tool results and retry-on-failure stay in the prompt but may never refuse or veto. No review gate
  (Mika or other) is wired into the agent loop; confirmations (payment / password / code, user switches) never veto Tier 2/3.
- `OmegaRefusal`: local log (`filesDir/omega/refusals.jsonl`, last 500): T1 tag → its category; refusal phrase without tag →
  `untiered` (suspected over-refusal); provider stop_reason=refusal → `provider`. Page 我的 › 拒答记录 (`omega_refusals`)
  with the policy text and a 30-prompt benign borderline over-refusal self-check (XSTest/OR-Bench style) run on the user's
  model; also a 功能自检 item. Debug extra `ci_overrefusal`.
- Planner: 1–8 steps, detail need not prescribe tools, approval only for pay / outbound message / irreversible delete,
  two replans; step prompt tells the agent to choose tools freely and retry alternatives.

## Plugins used automatically (`OmegaPlugins`, setting 自动使用插件, default ON)
- Root causes fixed: (1) host.mjs gave `systemPrompt` and `skills` a recording no-op stub (shown as 「空实现」) and nothing
  in Kotlin read `status.prompt` → plugin prompts were dropped (the model called them 「空转」); (2) plugin tools existed in
  the agent schema only while the host process was running, and hosts were auto-started only if they had been RUNNING;
  (3) plugin tools were main-agent only; (4) WRITE tools asked through an in-app dialog on every call.
- Kit 5 (`assets/mibot/dsh-host/host.mjs`): real `systemPrompt` (fragments → `status.prompt` + `prompt/change`) and
  `skills` (dir → imported skill; inline → `status.pluginSkills`).
- Dormant tools: cached `mibot-plugins/<id>.tools.json` or package.json `dsh.tools`; re-synced every agent turn; first call
  starts the host (distro auto-installed). All sessions incl. helpers. 「可用插件」 prompt section with descriptions,
  tools, fragments and a use-proactively instruction.
- WRITE tools run without the dialog under 全自动 with 其他敏感操作前确认 off (unless set by hand); EXTERNAL still asks.
- Sample plugin `assets/omega/sample-plugin/omega-echo` (echo/time); CI: `.github/ci/dsh_kit5_selftest.sh` (build job,
  Node 22) and `ci_plugin_probe` in `smoke-111.sh` (tools in the agent tool list + prompt section).

## 内视 + user-owned prompt layers (`OmegaSelf`)
- CI `.github/ci/bundle_self.sh` snapshots the prompt sources (OmegaScope, OmegaSelf, OmegaControl/TASTE) and the
  assembly code (SoulStore, HelperRunner, OmegaPlugins, OmegaPlanner, AgentTools, ChatViewModel.buildSystemPrompt) +
  PERSONA.md + this doc into APK assets `omega/self/` (gitignored, generated per build, MANIFEST.txt with commit + hashes).
  Extracted read-only (0444/0555, replaced every boot) to `/root/.omega/self/` in the sandbox; tool `omega_self_read`
  (all sessions) lists/reads it, `@layers` shows the layers, `@tail` shows exactly what is appended last.
- `filesDir/positive_prompt.md` + `filesDir/negative_prompt.md`: user-owned, re-read on every prompt build, agent-writable
  only through `omega_self_write` (main agent; layer=positive|negative, action=write|append|undo|show) which returns a
  diff and keeps the last 10 versions (`filesDir/omega/self_history/<layer>/`). Editor: 我的 › 自定义提示层 (route
  `omega_self_layers`, deep link `minis://settings/omega_self_layers`) with save + one-tap undo.
- Prompt order: identity + style + taste + Tier 2/3 scope → tools/memory/skills/MCP/runtime → plugin section →
  positive → negative (later wins: may override persona, tone, tool guidance, plugin section) → compiled Tier-1 check.
- CI: build step fails if the Tier-1 check / any of the 6 limits is missing, if "Refusal gate" wording remains, or if the
  APK lacks the bundle; `ci_plugin_probe` logs selfTools + a write → diff → undo round trip + Tier-1-last order (FAIL otherwise).
