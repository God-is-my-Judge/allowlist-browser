#!/usr/bin/env python3
"""Put the Scripture cards' "…" marks back into the app's verse files.

Plain text extraction from the card PDFs drops the small "…" marks the cards use for gaps
between verses. This rebuilds each card's verse text from word positions (pdftotext -bbox),
with every "…" where it sits on the card, and replaces a verse only if, with the marks taken out,
it matches the current text word for word: nothing but the marks can change.

usage: tools/restore-card-ellipses.py app/src/main/assets/verses "…/Scripture Day.pdf" "…/Scripture Night.pdf" [--write]
"""
import re, subprocess, sys, html
from collections import defaultdict

def words(pdf):
    """{page: [(yMin, yMax, xMin, xMax, text)]} from pdftotext -bbox."""
    out = subprocess.run(["pdftotext", "-bbox", pdf, "-"], capture_output=True, text=True, check=True).stdout
    pages, page = {}, 0
    for line in out.splitlines():
        if line.strip().startswith("<page"):
            page += 1; pages[page] = []
        m = re.search(r'xMin="([\d.]+)" yMin="([\d.]+)" xMax="([\d.]+)" yMax="([\d.]+)">([^<]*)</word>', line)
        if m:
            x0, y0, x1, y1 = map(float, m.groups()[:4])
            pages[page].append((y0, y1, x0, x1, html.unescape(m.group(5))))
    return pages

def lines_of(ws):
    """Group words into lines: full-size words by their top; small marks into the line they sit in."""
    mark = lambda w: (w[1] - w[0]) <= 9 or w[4].strip() == "…"   # every "…", small or full-size
    full = [w for w in ws if not mark(w)]
    small = [w for w in ws if mark(w)]
    rows = []
    for w in sorted(full):
        for r in rows:
            if abs(r[0][0] - w[0]) < 3: r.append(w); break
        else:
            rows.append([w])
    for w in small:
        mid = (w[0] + w[1]) / 2
        hits = [r for r in rows if min(x[0] for x in r) - 1 <= mid <= max(x[1] for x in r) + 1]
        if hits: hits[0].append(w)
        else: rows.append([w])
    rows.sort(key=lambda r: min(x[0] for x in r))
    return [sorted(r, key=lambda w: w[2]) for r in rows]

def card(ws):
    """(reference, translation, verse text with marks) for one card page, or None."""
    rows = lines_of(ws)
    texts = [" ".join(w[4] for w in r) for r in rows]
    if not texts: return None
    m = re.match(r"^(.*\S)\s*\((CSB|LSB)\)$", texts[0])
    if not m: return None
    try:
        end = next(i for i, t in enumerate(texts) if t.startswith("Spiritual"))
    except StopIteration:
        return None
    seps = [i for i, t in enumerate(texts) if t.startswith("~~~")]
    if seps:
        start = seps[0] + 1
    else:
        # No divider in the text (it's drawn): the headline is in larger type than the verse text,
        # so the verse text starts at the first line, after the reference, in the body's size.
        def height(r):
            hs = sorted(w[1] - w[0] for w in r if (w[1] - w[0]) > 9)
            return hs[len(hs) // 2] if hs else 0
        hs = [round(height(r)) for r in rows[1:end] if height(r)]
        body = max(set(hs), key=hs.count)
        start = next((i for i in range(1, end) if height(rows[i]) and abs(height(rows[i]) - body) <= 1
                      and all(abs(height(rows[k]) - body) <= 1 for k in range(i, min(i + 3, end)) if height(rows[k]))), None)
        if start is None: return None
    body = " ".join(texts[start:end])
    body = re.sub(r"\s*…\s*", " … ", body)            # every mark as its own word, spaced
    body = re.sub(r"(\s*…)+\s*$", "", body)             # nothing after the last word (stray marks)
    body = re.sub(r"\s+", " ", body).strip()
    return m.group(1).strip(), m.group(2), body

def plain(t):
    return re.sub(r"\s+", " ", t.replace("…", " ")).strip()

def main():
    args = [a for a in sys.argv[1:] if a != "--write"]
    write = "--write" in sys.argv
    vdir, pdfs = args[0], args[1:]
    found = {}
    for pdf in pdfs:
        for page, ws in words(pdf).items():
            c = card(ws)
            if c: found.setdefault((c[0], c[1]), c[2])
    path = vdir + "/verses.md"          # the combined file: "## CSB", then "### reference" + text
    lines = open(path, encoding="utf-8").read().split("\n")
    report = defaultdict(list)
    tr = None
    for i in range(len(lines) - 1):
        line = lines[i].strip()
        if line.startswith("## "):
            tr = line[3:].split()[0].upper(); continue
        if not line.startswith("### ") or tr not in ("CSB", "LSB"): continue
        ref, text = line[4:].strip(), lines[i + 1]
        if not text.strip() or text.lstrip().startswith(("#", "<!--")): continue   # waiting for text
        new = found.get((ref, tr))
        if new is None: report["no card found"].append(f"{tr} {ref}"); continue
        if plain(new) != plain(text):
            report["words differ (left alone)"].append(f"{tr} {ref}\n   app:  {plain(text)[:160]}\n   card: {plain(new)[:160]}"); continue
        if new == text: report["already the same"].append(f"{tr} {ref}"); continue
        report["marks restored"].append(f"{tr} {ref}: {text.count('…')} -> {new.count('…')}")
        lines[i + 1] = new
    if write: open(path, "w", encoding="utf-8").write("\n".join(lines))
    for k in ("marks restored", "already the same", "words differ (left alone)", "no card found"):
        print(f"== {k}: {len(report[k])}")
        for r in report[k]: print("  ", r)

main()
