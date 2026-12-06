#!/usr/bin/env bash
# [omegabot 1.0.11] Offline DSH host kit 5 self-test (runner Node 22, no network): loads the bundled sample
# plugin (assets/omega/sample-plugin/omega-echo) through assets/mibot/dsh-host exactly as the app does and
# asserts: ACTIVE, both tools listed + executable, the systemPrompt fragment is REAL (status.prompt, not a
# 「空实现」 stub: systemPrompt/skills are not in `degraded`), and a plugin-registered prompt reaches status.
set -euo pipefail
A="src/android/app/src/main/assets"
W="${RUNNER_TEMP:-/tmp}/dshkit5"; rm -rf "$W"; mkdir -p "$W/p/echo/node_modules"
cp -r "$A/mibot/dsh-host" "$W/kit"
cp -r "$A/omega/sample-plugin/omega-echo" "$W/p/echo/node_modules/omega-echo"
P="$W/p/echo"
printf '{"id":"echo","pkg":"omega-echo","profile":"%s","locale":"zh-CN"}' "$P" > "$P/host.json"
{ echo '{"jsonrpc":"2.0","id":1,"method":"status"}'
  echo '{"jsonrpc":"2.0","id":2,"method":"tools.list"}'
  echo '{"jsonrpc":"2.0","id":3,"method":"tools.execute","params":{"name":"echo","args":{"text":"hi omega"},"callId":"c1"}}'
  echo '{"jsonrpc":"2.0","id":4,"method":"tools.execute","params":{"name":"time","args":{}}}'
  sleep 3; echo '{"jsonrpc":"2.0","id":9,"method":"shutdown"}'; } |
  NODE_PATH="$W/kit/node_modules" timeout 60 node --import "$W/kit/bootstrap.mjs" "$W/kit/host.mjs" "$P/host.json" > "$P/out.ndjson"
python3 - "$P/out.ndjson" <<'PY'
import json, sys
out = [json.loads(l) for l in open(sys.argv[1]) if l.strip().startswith("{")]
r = {x["id"]: x for x in out if "id" in x and "method" not in x}
st = r[1]["result"]
print("status:", json.dumps({k: st.get(k) for k in ("kit", "state", "missing", "degraded", "prompt", "tools")}, ensure_ascii=False))
assert st["kit"] == 5 and st["state"] == "ACTIVE", st
assert "systemPrompt" not in st["degraded"] and "skills" not in st["degraded"], st["degraded"]
assert "systemPrompt" in st["provided"] and "skills" in st["provided"], st["provided"]
assert any("plugin__omega-echo__echo" in p for p in st["prompt"]), st["prompt"]
names = sorted(t["name"] for t in r[2]["result"]); assert names == ["echo", "time"], names
e = r[3]["result"]; assert e["ok"] and json.loads(e["output"]) == {"echoed": "hi omega"}, e
t = r[4]["result"]; assert t["ok"] and "now" in json.loads(t["output"]), t
assert any(x.get("method") == "prompt/change" for x in out), "no prompt/change notification"
print("DSH kit 5 self-test OK: sample plugin ACTIVE, tools echo+time run, systemPrompt fragment is live (not a stub)")
PY
