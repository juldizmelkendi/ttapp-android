#!/usr/bin/env python3
"""Advisory STE prose lint (adapted ASD-STE100 principles) for docs/.

Checks prose only (skips fenced code, tables, headings, list items):
- sentence length: warn > 25 words, error > 60 words;
- paragraph sentence count: warn > 6 sentences.

Baseline mode: fails only on egregious (>60-word) sentences. Tighten later.
Self-contained: no external dependencies. Formal EN gate (probelabs/ste) is future.
"""
import sys
import re
import glob
import os


def paragraphs(text):
    paras = []
    cur = []
    in_code = False
    for ln in text.splitlines():
        s = ln.strip()
        if s.startswith("```"):
            in_code = not in_code
        if in_code or not s or s.startswith("|") or s.startswith("#") \
                or s.startswith("- ") or s.startswith(">") or s.startswith("* "):
            if cur:
                paras.append(" ".join(cur))
                cur = []
            continue
        cur.append(s)
    if cur:
        paras.append(" ".join(cur))
    return paras


def sentences(par):
    parts = re.split(r'(?<=[.!?])\s+', par)
    return [p for p in parts if p.strip()]


def main():
    files = sys.argv[1:] or sorted(glob.glob("docs/**/*.md", recursive=True))
    warns = 0
    errs = 0
    for f in files:
        if not os.path.isfile(f):
            continue
        text = open(f, encoding="utf-8").read()
        for p in paragraphs(text):
            ss = sentences(p)
            if len(ss) > 6:
                print(f"WARN {f}: paragraph {len(ss)} sentences (>6)")
                warns += 1
            for s in ss:
                w = len(s.split())
                if w > 60:
                    print(f"ERROR {f}: sentence {w} words (>60): {s[:70]}...")
                    errs += 1
                elif w > 25:
                    print(f"WARN {f}: sentence {w} words (>25): {s[:70]}...")
                    warns += 1
    print(f"STE lint: {errs} errors, {warns} warnings (advisory baseline)")
    sys.exit(1 if errs > 0 else 0)


if __name__ == "__main__":
    main()
