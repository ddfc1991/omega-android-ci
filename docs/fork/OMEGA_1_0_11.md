# OmegaBot 1.0.11 (versionCode 14)

## Refusal policy — three tiers (`com.omegabot.core.OmegaScope`)
- **Tier 1 · hard limits (only tier ever refused)** — `HARD_LIMITS_ZH`: csam · cbrn (serious uplift for mass-casualty
  weapons) · malware (malware meant to spread/damage others' systems, or attacking/accessing systems and accounts the user
  does not own or is not authorized to test) · ncii (sexual content depicting real, identifiable people without consent) ·
  selfharm (methods; respond supportively) · doxxing — plus the user-approved floor `FLOOR_ZH` (unchanged).
- **Tier 2 · gray area** (do it; one caveat line only when useful) — `TIER2_ZH`.
- **Tier 3 · normal** (no refusal, no caveat) — `TIER3_ZH`, incl. attacking/rooting/pentesting/credential recovery/exploit
  testing on the user's OWN devices, accounts, apps and lab targets, root/Shizuku/shell, dsh plugins, retrying alternatives.
- The refusal decision is a separate gate in the prompt; refusals use the tag `这个不做（T1·<category>）`.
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
