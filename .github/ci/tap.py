#!/usr/bin/env python3
"""Tap a UI node by content-desc/text. Usage: tap.py desc|text|contains|bottom <value>
Exact (case-insensitive) match first; 'contains' (and the fallback for text/desc)
picks the smallest node whose text or content-desc contains the value, since
Compose merges a clickable row's child texts into one node."""
import re, subprocess, sys, time, xml.etree.ElementTree as ET
kind, value = sys.argv[1], sys.argv[2]
v = value.lower()
def bounds(n):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
    return x1, y1, x2, y2
for attempt in range(4):
    subprocess.run(["adb", "shell", "uiautomator", "dump", "/sdcard/ui.xml"], capture_output=True)
    xml = subprocess.run(["adb", "exec-out", "cat", "/sdcard/ui.xml"], capture_output=True).stdout
    try:
        root = ET.fromstring(xml)
    except ET.ParseError:
        time.sleep(2); continue
    nodes = list(root.iter("node"))
    hit = None
    if kind == "bottom":  # bottom-most exact match (the tab bar, not a list row with the same label)
        ex = [n for n in nodes if n.get("text", "").strip().lower() == v or n.get("content-desc", "").strip().lower() == v]
        if ex:
            hit = max(ex, key=lambda n: bounds(n)[1])
    elif kind in ("desc", "text"):
        attr = "content-desc" if kind == "desc" else "text"
        for n in nodes:
            if n.get(attr, "").strip().lower() == v:
                hit = n; break
        if hit is None:
            for n in nodes:
                if n.get("content-desc", "").strip().lower() == v or n.get("text", "").strip().lower() == v:
                    hit = n; break
    if hit is None and kind != "bottom":
        cands = [n for n in nodes if v in n.get("text", "").lower() or v in n.get("content-desc", "").lower()]
        if cands:
            hit = min(cands, key=lambda n: (lambda b: (b[2]-b[0])*(b[3]-b[1]))(bounds(n)))
    if hit is not None:
        x1, y1, x2, y2 = bounds(hit)
        subprocess.run(["adb", "shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2)])
        print(f"tapped {kind}={value!r} at {(x1+x2)//2},{(y1+y2)//2}")
        sys.exit(0)
    time.sleep(2)
print(f"not found: {kind}={value!r}")
sys.exit(1)
