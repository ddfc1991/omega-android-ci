#!/usr/bin/env python3
"""Report English-only phrases (subtitles / labels) in window dumps. Usage: en_subtitles.py <xmldir> [skip-substr ...]
A hit is a text/content-desc of >= 3 Latin words with no CJK, no digits and no path/model punctuation.
Brand / technical names that are legitimately English are allowed.
Only the app's own nodes count: Android system UI (status bar, notification shade) is not app text."""
import os, re, sys, xml.etree.ElementTree as ET
d = sys.argv[1]; skip = sys.argv[2:]
ALLOW = re.compile(r"(?i)^(sense ?voice|silero|melo ?tts|kokoro|matcha|character card|android|google|github|skill ?hub|open ?ai|claude|gemini|deep ?seek|tailscale|shizuku|omega|cloudflare|azure|amazon|aws|mistral|groq|together|fireworks|perplexity|hugging ?face|ollama|lm ?studio|open ?router)\b")
WORD = re.compile(r"^[A-Za-z][A-Za-z'’-]*$")
hits = []
for f in sorted(os.listdir(d)):
    if not f.endswith(".xml") or any(s in f for s in skip): continue
    try: root = ET.parse(os.path.join(d, f)).getroot()
    except Exception: continue
    for n in root.iter("node"):
        pkg = n.get("package") or ""
        if pkg and not pkg.startswith("com.omegabot"): continue
        for a in ("text", "content-desc"):
            t = (n.get(a) or "").strip()
            if not t or re.search(r"[\u3400-\u9fff]", t) or re.search(r"[0-9/:_@.=]", t): continue
            words = [w for w in re.split(r"[\s,·—–()]+", t) if w]
            if len(words) >= 3 and all(WORD.match(w) for w in words) and not ALLOW.match(t):
                hits.append(f"{f}: {t}")
for h in sorted(set(hits)): print(h)
sys.exit(1 if hits else 0)
