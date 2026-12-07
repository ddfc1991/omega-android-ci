#!/usr/bin/env bash
# [omegabot 1.0.11] 内视 bundle: snapshot the prompt sources + the prompt-assembly code into APK assets
# omega/self/ (extracted read-only to /root/.omega/self/ in the sandbox; read by the omega_self_read tool).
# Generated at build time only (gitignored), so it always matches the commit being built.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
J="$ROOT/src/android/app/src/main/java"
A="$ROOT/src/android/app/src/main/assets"
OUT="$A/omega/self"
rm -rf "$OUT"; mkdir -p "$OUT/prompt" "$OUT/assembly" "$OUT/docs"
cp "$J/com/omegabot/core/OmegaScope.kt"        "$OUT/prompt/OmegaScope.kt"
cp "$J/com/omegabot/core/OmegaSelf.kt"         "$OUT/prompt/OmegaSelf.kt"
cp "$A/omega/TASTE.md"                         "$OUT/prompt/TASTE.md"
cp "$J/com/openminis/app/agent/SoulStore.kt"   "$OUT/assembly/SoulStore.kt"
cp "$J/com/openminis/app/agent/jobs/HelperRunner.kt" "$OUT/assembly/HelperRunner.kt"
cp "$J/com/omegabot/core/OmegaPlugins.kt"      "$OUT/assembly/OmegaPlugins.kt"
cp "$J/com/omegabot/core/OmegaPlanner.kt"      "$OUT/assembly/OmegaPlanner.kt"
cp "$J/com/openminis/app/tools/AgentTools.kt"  "$OUT/assembly/AgentTools.kt"
cp "$J/com/omegabot/core/OmegaControl.kt"     "$OUT/prompt/OmegaControl.kt"   # OmegaTaste + OmegaControl flags
# Only the system-prompt builder out of the 16k-line ChatViewModel.
awk '/private fun buildSystemPrompt\(\)/{on=1} on{print} on && /─── Legacy tool execution/{exit}' \
  "$J/com/openminis/app/ui/chat/ChatViewModel.kt" > "$OUT/assembly/ChatViewModel.buildSystemPrompt.kt"
test -s "$OUT/assembly/ChatViewModel.buildSystemPrompt.kt"
grep -q "OmegaSelf.tail" "$OUT/assembly/ChatViewModel.buildSystemPrompt.kt" || { echo "::error::buildSystemPrompt no longer appends OmegaSelf.tail (Tier-1 check)"; exit 1; }
# [omegabot 1.0.12] browser bridge + sandbox / offload sources (so the agent can read what it drives)
mkdir -p "$OUT/browser/fixture" "$OUT/sandbox" "$OUT/offload" "$OUT/phone"
B="$J/com/openminis/app/browser"
for f in BrowserTabPool BrowserUseManager BrowserUseJS MikaBrowserAdapter BrowserActionInput BrowserActionResult BrowserAction; do cp "$B/$f.kt" "$OUT/browser/$f.kt"; done
cp "$J/com/omegabot/core/OmegaBridge112.kt" "$J/com/omegabot/core/OmegaBrowserSelfTest.kt" "$OUT/browser/"
cp "$A/web/page.js" "$OUT/browser/page.js"
cp "$A/omega/browser-fixture/"* "$OUT/browser/fixture/"
cp "$J/com/openminis/app/sandbox/NativeOffload.kt" "$J/com/openminis/app/sandbox/HandlerStub.kt" "$OUT/sandbox/"
cp "$J/com/openminis/app/sandbox/offload/BrowserUseOffloadHandler.kt" "$OUT/offload/"
cp "$A/default_mount/usr/local/lib/minis-mcp-cli/utils/deps.py" "$OUT/sandbox/mcp-deps.py"
cp "$J/com/omegabot/core/OmegaPhoneApp.kt" "$J/com/omegabot/core/OmegaPhone112.kt" "$OUT/phone/"
for f in "$J"/com/omegabot/core/OmegaVault112*.kt; do [ -f "$f" ] && cp "$f" "$OUT/sandbox/"; done
[ -f "$ROOT/docs/fork/OMEGA_1_0_12.md" ] && cp "$ROOT/docs/fork/OMEGA_1_0_12.md" "$OUT/docs/OMEGA_1_0_12.md"
cp "$ROOT/PERSONA.md" "$OUT/docs/PERSONA.md"
cp "$ROOT/docs/fork/OMEGA_1_0_11.md" "$OUT/docs/OMEGA_1_0_11.md"
{
  echo "OmegaBot self bundle (read-only snapshot of this build)"
  echo "commit: ${GITHUB_SHA:-local}  built: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
  echo "Order of the system prompt: identity (SoulStore) + style + taste + Tier 2/3 scope (OmegaScope.PROMPT_BLOCK)"
  echo "  -> tools / memory / skills / MCP / runtime context / plugins (ChatViewModel.buildSystemPrompt)"
  echo "  -> positive_prompt.md -> negative_prompt.md -> compiled Tier-1 check (OmegaSelf.tail, always last)"
  echo
  (cd "$OUT" && find . -type f ! -name MANIFEST.txt | sort | while read -r f; do printf '%s  %s  %s\n' "$(sha256sum "$f" | cut -c1-16)" "$(stat -c%s "$f")" "${f#./}"; done)
} > "$OUT/MANIFEST.txt"
cat "$OUT/MANIFEST.txt"
