#!/usr/bin/env python3
"""CI-only stand-in for a magpie gateway (github.com/yetone/magpie) on 127.0.0.1:3425.

It answers the read endpoints the Omega 网关 page calls, in magpie's own JSON shapes
(gateway.go modelObject/modelRows, usageapi State): /api/hello, /v1/models,
/v1/magpie/usage, and a one-token /v1/chat/completions for the 测速 button.
The version string is "ci-fixture" so a screenshot can never pass for a real gateway.
Reached from the emulator through `adb reverse tcp:3425 tcp:3425`."""
import json, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

MODELS = [
    {"id": "openrouter/gpt-4o-mini", "owned_by": "openrouter", "display_name": "GPT-4o mini", "context_length": 128000,
     "pricing": {"prompt": "0.00000015", "completion": "0.0000006"}, "modalities": {"input": ["text", "image"]}},
    {"id": "openrouter/deepseek-chat-v3:free", "owned_by": "openrouter", "display_name": "DeepSeek V3", "context_length": 163840,
     "pricing": {"prompt": "0", "completion": "0"}},
    {"id": "anthropic/claude-sonnet-4", "owned_by": "anthropic", "display_name": "Claude Sonnet 4", "context_length": 200000,
     "reasoning": True, "pricing": {"prompt": "0.000003", "completion": "0.000015"}},
    {"id": "zhipu/glm-4.6", "owned_by": "zhipu", "display_name": "GLM-4.6", "context_length": 200000},
]
USAGE = {"period": "today", "calls": 3, "cost": 0.0021, "timed": 3, "ttft_ms": 2460,
         "models": [{"id": "openrouter/gpt-4o-mini", "provider": "openrouter", "model": "gpt-4o-mini",
                     "calls": 3, "errors": 0, "input": 1200, "output": 300, "cost": 0.0021, "timed": 3, "ttft_ms": 2460}]}

class H(BaseHTTPRequestHandler):
    def _j(self, code, obj):
        b = json.dumps(obj).encode()
        self.send_response(code); self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(b))); self.end_headers(); self.wfile.write(b)
    def do_GET(self):
        p = self.path.split("?")[0]
        if p == "/api/hello": return self._j(200, {"name": "magpie", "version": "ci-fixture"})
        if p in ("/v1/models", "/models"): return self._j(200, {"object": "list", "data": [dict(m, object="model") for m in MODELS]})
        if p == "/v1/magpie/usage": return self._j(200, USAGE)
        return self._j(404, {"error": {"message": "not found"}})
    def do_POST(self):
        n = int(self.headers.get("Content-Length") or 0); req = json.loads(self.rfile.read(n) or b"{}")
        if self.path.startswith("/v1/chat/completions"):
            time.sleep(0.12)
            return self._j(200, {"id": "ci", "object": "chat.completion", "model": req.get("model"),
                                 "choices": [{"index": 0, "message": {"role": "assistant", "content": "好"}, "finish_reason": "length"}],
                                 "usage": {"prompt_tokens": 1, "completion_tokens": 1, "total_tokens": 2}})
        return self._j(404, {"error": {"message": "not found"}})
    def log_message(self, *a): pass

ThreadingHTTPServer(("127.0.0.1", 3425), H).serve_forever()
