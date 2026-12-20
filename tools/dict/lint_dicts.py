#!/usr/bin/env python3
"""Checks the jane dictionaries (dictionaries/*.tsv) for data accidents.

Errors (exit 1): a missing or wrong header, a line without exactly the expected columns, an empty side, a line in
the wrong script (no Japanese on the ja side, no Devanagari on the ne side), a phrase marker other than ja>ne / ne>ja.
Warnings (exit 0, listed with --warnings): the same key twice with different targets, and terms whose two
directions disagree (ja->ne X but ne->ja X -> another Japanese word). Warnings are often legitimate (synonyms).

Reviewed two-way disagreements: review/direction_synonyms.tsv lists pairs somebody has looked at
(japanese <TAB> nepali <TAB> japanese that comes back <TAB> class [<TAB> note]). Class "variant" (same word,
other spelling or register) and "synonym" (the word that comes back is acceptable) are no longer reported;
class "shift" (the word that comes back can mislead; waits for a native speaker) is still reported. A row only
counts while all three columns match the dictionaries, so a changed entry is reported again. The file is only
read by this script (the app does not load it).

Usage: python3 tools/dict/lint_dicts.py [dictionaries_dir] [--warnings] [--all]
  --warnings  list the warnings        --all  with --warnings, also list the reviewed pairs that are hidden
"""
import os
import re
import sys
import unicodedata
from collections import defaultdict

JA = re.compile(r"[぀-ヿ㐀-鿿]")
NE = re.compile(r"[ऀ-ॿ]")
FILES = {"ja_ne_terms.tsv": ("#!jane ja-ne-terms", "ja", "ne", 2),
         "ne_ja_terms.tsv": ("#!jane ne-ja-terms", "ne", "ja", 2),
         "phrases.tsv": ("#!jane phrases", "ja", "ne", 3)}
REVIEWED = os.path.join("review", "direction_synonyms.tsv")
HIDDEN, SHOWN = ("variant", "synonym"), ("shift",)


def script_ok(text, lang):
    if lang == "ja" and re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9 .\-]*", text):
        return True   # an abbreviation used as is in Japanese (BPSD, ADL)
    return bool((JA if lang == "ja" else NE).search(text))


def rows(path):
    with open(path, encoding="utf-8") as f:
        for n, line in enumerate(f, 1):
            line = line.rstrip("\n").rstrip("\r")
            yield n, line


def load_reviewed(d, warnings):
    """{(ja, ne, back): class} from review/direction_synonyms.tsv; a bad row is a warning and is not used."""
    out = {}
    path = os.path.join(d, REVIEWED)
    if not os.path.exists(path):
        return out
    for n, line in rows(path):
        if not line.strip() or line.startswith("#"):
            continue
        cols = [unicodedata.normalize("NFC", c.strip()) for c in line.split("\t")]
        if len(cols) < 4 or len(cols) > 5 or not all(cols[:4]) or cols[3] not in HIDDEN + SHOWN:
            warnings.append("%s:%d: not used (need japanese, nepali, back, class = %s)"
                            % (REVIEWED, n, " / ".join(HIDDEN + SHOWN)))
            continue
        if tuple(cols[:3]) in out:
            warnings.append("%s:%d: not used (the same pair twice)" % (REVIEWED, n))
            continue
        out[tuple(cols[:3])] = cols[3]
    return out


def lint(d):
    """(errors, warnings, reviewed): reviewed = two-way disagreements hidden by review/direction_synonyms.tsv."""
    errors, warnings, hidden = [], [], []
    terms = {}
    for name, (header, a, b, maxcols) in FILES.items():
        path = os.path.join(d, name)
        if not os.path.exists(path):
            errors.append("%s: missing" % name)
            continue
        seen = defaultdict(set)
        first = True
        for n, line in rows(path):
            if first:
                first = False
                if line.strip() != header:
                    errors.append("%s:%d: header must be '%s'" % (name, n, header))
                continue
            if not line.strip() or line.startswith("#"):
                continue
            cols = line.split("\t")
            if len(cols) < 2 or len(cols) > maxcols:
                errors.append("%s:%d: %d columns (expected 2%s)" % (name, n, len(cols), " or 3" if maxcols == 3 else ""))
                continue
            src, tgt = cols[0].strip(), cols[1].strip()
            if not src or not tgt:
                errors.append("%s:%d: empty side" % (name, n))
                continue
            if len(cols) == 3 and cols[2].strip() not in ("", "ja>ne", "ne>ja"):
                errors.append("%s:%d: third column must be ja>ne or ne>ja, not %r" % (name, n, cols[2]))
            if not script_ok(src, a):
                errors.append("%s:%d: %s side has no %s text: %r" % (name, n, a, a, src[:30]))
            if not script_ok(tgt, b):
                errors.append("%s:%d: %s side has no %s text: %r" % (name, n, b, b, tgt[:30]))
            key = unicodedata.normalize("NFC", src)
            seen[key].add(unicodedata.normalize("NFC", tgt))
        for k, v in seen.items():
            if len(v) > 1:
                warnings.append("%s: %r has %d targets: %s" % (name, k, len(v), " / ".join(sorted(v))[:120]))
        if name != "phrases.tsv":
            terms[(a, b)] = seen
    jn, nj = terms.get(("ja", "ne"), {}), terms.get(("ne", "ja"), {})
    reviewed = load_reviewed(d, warnings)
    used = set()
    for ja, nes in jn.items():
        for ne in nes:
            back = nj.get(ne)
            if back and ja not in back:
                text = "terms: %s -> %s, but %s -> %s" % (ja, ne, ne, " / ".join(sorted(back))[:80])
                key = (ja, ne, " / ".join(sorted(back)))
                cls = reviewed.get(key)
                if cls:
                    used.add(key)
                if cls in HIDDEN:
                    hidden.append("%s  [%s]" % (text, cls))
                else:
                    warnings.append(text + ("  [shift: native review]" if cls else ""))
    for key in reviewed:
        if key not in used:   # the dictionaries changed: the row no longer describes them
            warnings.append("%s: stale row (no such disagreement now): %s -> %s -> %s" % ((REVIEWED,) + key))
    return errors, warnings, hidden


def main(argv):
    args = [x for x in argv if not x.startswith("--")]
    d = args[0] if args else os.path.join(os.path.dirname(__file__), "..", "..", "dictionaries")
    errors, warnings, hidden = lint(d)
    for e in errors:
        print("ERROR", e)
    if "--warnings" in argv:
        for w in warnings:
            print("warn ", w)
        if "--all" in argv:
            for h in hidden:
                print("ok   ", h)
    print("%d errors, %d warnings%s" % (len(errors), len(warnings),
                                        " (%d reviewed two-way pairs not shown)" % len(hidden) if hidden else ""))
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
