"""asr_eval: score a filled sheet (file, hyp, ref). Usage: score.py SHEET.tsv"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import sys, unicodedata
from make_sheet import read_sheet

DROP = set('、。，．,.!?！？「」『』（）()・ 　…〜~')   # magi.432: no 'ー' (カード is not カド)


def norm(s):
    s = unicodedata.normalize('NFKC', s or '')
    return ''.join(c for c in s if c not in DROP).lower()


def edits(a, b):
    """(substitutions, deletions, insertions) turning ref a into hyp b (Levenshtein, one best path)"""
    n, m = len(a), len(b)
    d = [[0] * (m + 1) for _ in range(n + 1)]
    for i in range(n + 1): d[i][0] = i
    for j in range(m + 1): d[0][j] = j
    for i in range(1, n + 1):
        for j in range(1, m + 1):
            d[i][j] = min(d[i-1][j] + 1, d[i][j-1] + 1, d[i-1][j-1] + (a[i-1] != b[j-1]))
    s = de = ins = 0
    i, j = n, m
    while i or j:
        if i and j and d[i][j] == d[i-1][j-1] + (a[i-1] != b[j-1]):
            s += a[i-1] != b[j-1]; i -= 1; j -= 1
        elif i and d[i][j] == d[i-1][j] + 1:
            de += 1; i -= 1
        else:
            ins += 1; j -= 1
    return s, de, ins


def tail_lost(r, h, k=2):
    """the last k characters said are not at the end of the recognised text"""
    return len(r) >= k and r[-k:] not in h   # magi.432: words added after the text are no loss


def head_lost(r, h, k=2):
    return len(r) >= k and r[:k] not in h   # magi.432: words added before the text are no loss


def score(rows):
    rows = [(x['file'], norm(x.get('ref')), norm(x.get('hyp'))) for x in rows if norm(x.get('ref'))]
    tot = sub = dl = ins = 0
    tails = heads = added = 0
    per = []
    for f, r, h in rows:
        s, d, i = edits(r, h)
        tot += len(r); sub += s; dl += d; ins += i
        tails += tail_lost(r, h); heads += head_lost(r, h); added += i > 0 and i >= 2
        per.append(((s + d + i) / len(r), f, r, h))
    return dict(n=len(rows), chars=tot, cer=(sub + dl + ins) / tot if tot else 0.0, sub=sub, dele=dl, ins=ins,
                tail_lost=tails, head_lost=heads, added=added, worst=sorted(per, reverse=True)[:10])


def main(argv):
    if len(argv) < 2:
        print(__doc__); return 2
    s = score(read_sheet(argv[1]))
    print(f"{s['n']} recordings, {s['chars']} characters: CER {s['cer']:.1%} (substituted {s['sub']}, dropped {s['dele']}, added {s['ins']})")
    print(f"end lost {s['tail_lost']}, start lost {s['head_lost']}, 2+ characters added {s['added']}")
    for e, f, r, h in s['worst']:
        print(f'{e:.0%}\t{f}\tref={r}\thyp={h}')
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv))
