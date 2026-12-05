#!/usr/bin/env python3
"""Safe correction candidates from a correction_dict_candidates.json (misrecognized / correct sentence pairs).

Why (2026-12-05 analysis): the raw file proposes whole sentences (92% occur once, so they never reapply) and its
most frequent diff (語 -> 後) comes from contrast sentences whose reference is misspelled on purpose.
This script
  1. drops contrast / artifact sentences (AとBは違います, A と B, 百千 / 十〇十 style numerals),
  2. normalizes punctuation, ? / 。, full-width digits and kanji numerals before a counter, なんと/何と,
  3. diffs at the word level (character runs between equal parts),
  4. drops pairs that are wording variants, not errors (いつ/何時, 行き/来, ...),
  5. keeps a pair only if it occurs in >= --min-sentences different correct sentences.

usage: python3 -I tools/eval/dict_candidates.py candidates.json [--min-sentences 2] [--safe-corpus refs.txt]
--safe-corpus: one correct Japanese sentence per line; a candidate whose wrong form occurs in any of them is
dropped (applying it would break a correct sentence).
"""
import argparse, collections, difflib, json, re, sys

ARTIFACT = re.compile(r"は違います|^[^、。]{1,8}と[^、。]{1,8}。?$|百千|[二三]十千|(十|百|千|二十|三十)〇\1")
VARIANTS = {("いつ", "何時"), ("行き", "来"), ("い", "来"), ("き", "来"), ("なんと", "何と"), ("ここ", "こ"),
            ("一", "1")}
KANJI = "〇一二三四五六七八九"
COUNTER = "時分個錠度円番号日月回人歳階"

def kanji_number(m):
    v = cur = 0
    for ch in m.group():
        if ch in KANJI:
            cur = KANJI.index(ch)
        else:
            v += (cur or 1) * {"十": 10, "百": 100, "千": 1000}[ch]
            cur = 0
    return str(v + cur)

def norm(s):
    s = s.translate(str.maketrans("０１２３４５６７８９", "0123456789"))
    s = re.sub("[一二三四五六七八九十百千]+(?=[" + COUNTER + "])", kanji_number, s)
    s = s.replace("なんと", "何と")
    return re.sub(r"[。、？?！!\s「」,，]", "", s)

def pairs(wrong, right):
    sm = difflib.SequenceMatcher(None, wrong, right, autojunk=False)
    for op, a, b, c, d in sm.get_opcodes():
        if op != "equal":
            #a 1-letter diff alone (語 -> 後) is no safe rule: keep a letter of context on each side (食語 -> 食後)
            if max(b - a, d - c) < 2:
                p, q = min(a, 1), min(len(wrong) - b, 1)
                a, b, c, d = a - p, b + q, c - p, d + q
            yield wrong[a:b], right[c:d]

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("json")
    ap.add_argument("--min-sentences", type=int, default=2)
    ap.add_argument("--safe-corpus")
    a = ap.parse_args()
    d = json.load(open(a.json, encoding="utf-8"))
    rows = d.get("correction_dictionary_candidates") or [e for v in d["categories"].values() for e in v]
    safe = [norm(l) for l in open(a.safe_corpus, encoding="utf-8")] if a.safe_corpus else []
    seen = collections.defaultdict(set)
    count = collections.Counter()
    dropped = collections.Counter()
    for e in rows:
        if ARTIFACT.search(e["correct"]):
            dropped["artifact"] += e["count"]; continue
        w, r = norm(e["misrecognized"]), norm(e["correct"])
        if w == r:
            dropped["same after normalizing"] += e["count"]; continue
        for x, y in pairs(w, r):
            if (x, y) in VARIANTS or not x:
                continue
            seen[(x, y)].add(r)
            count[(x, y)] += e["count"]
    out = []
    for k, n in count.most_common():
        if len(seen[k]) < a.min_sentences:
            dropped["< min sentences"] += 1; continue
        if any(k[0] in s for s in safe):
            dropped["breaks a correct sentence"] += 1; continue
        out.append(k)
        print(f"{k[0]}\t{k[1]}\t{n}\t{len(seen[k])}")
    print(f"# {len(out)} candidates; dropped {dict(dropped)}", file=sys.stderr)

if __name__ == "__main__":
    main()
