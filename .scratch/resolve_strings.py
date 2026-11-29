#!/usr/bin/env python3
"""Resolve the single conflict block in a translated strings.xml keeping both sides.

Upstream added real translations for its new keys; Devlopment added its own new
keys (lock gate, PIN, backup) as English placeholders. Both must survive:
upstream's translated entries win for any key both sides define, Devlopment-only
keys are appended afterwards so nothing is dropped.
"""
import re
import sys

ENTRY = re.compile(r'<(string|plurals|string-array)\b[^>]*\bname="([^"]+)"')


def entries(block):
    matches = list(ENTRY.finditer(block))
    out = []
    for i, m in enumerate(matches):
        start = m.start()
        end = matches[i + 1].start() if i + 1 < len(matches) else len(block)
        out.append((m.group(2), block[start:end]))
    return out


def resolve(path):
    text = open(path, encoding="utf-8").read()
    if "<<<<<<< HEAD\n" not in text:
        return None
    before, rest = text.split("<<<<<<< HEAD\n", 1)
    ours, rest = rest.split("=======\n", 1)
    theirs, after = rest.split(">>>>>>> upstream/main\n", 1)

    ours_entries = entries(ours)
    theirs_entries = entries(theirs)
    theirs_names = set(name for name, _ in theirs_entries)
    ours_only = [chunk for name, chunk in ours_entries if name not in theirs_names]

    merged = theirs.rstrip("\n")
    if ours_only:
        merged += "\n"
        for chunk in ours_only:
            merged += chunk.rstrip("\n") + "\n"
    merged = merged.rstrip("\n") + "\n"
    return before + merged + after


for p in sys.argv[1:]:
    out = resolve(p)
    if out is None:
        print("skip (no conflict)", p)
        continue
    open(p, "w", encoding="utf-8").write(out)
    print("resolved", p)
