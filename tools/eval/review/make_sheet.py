"""Sheet for a native Nepali speaker: the 80 ja->ne test sentences with the reference and the two draft extra
references. Fill ok1/ok2 with o (correct and natural) or x, put a correction in fix1/fix2 when x, and optionally
one more good translation in extra. Then read_sheet.py writes the official multi-reference file.
  python3 make_sheet.py <refs A tsv> <refs B tsv>   -> native_review.tsv (UTF-8, opens in Excel/Sheets)
"""
import os, sys
here = os.path.dirname(os.path.abspath(__file__))
alt = {}
for l in open(os.path.join(here, '..', 'testsets', 'ja_ne_altrefs_draft.tsv'), encoding='utf-8'):
    if l.startswith('#'): continue
    p = l.rstrip('\n').split('\t'); alt[p[0]] = p[1:3]
rows = []
for f, tag in zip(sys.argv[1:3], 'AB'):
    for l in open(f, encoding='utf-8'):
        p = l.rstrip('\n').split('\t')
        if p[0] != 'ja': continue
        a1, a2 = alt[p[1]]
        rows.append(['%s%02d' % (tag, len([r for r in rows if r[0].startswith(tag)]) + 1), p[1], p[2], a1, '', '', a2, '', '', ''])
with open(os.path.join(here, 'native_review.tsv'), 'w', encoding='utf-8') as fo:
    fo.write('id\t日本語 / जापानी\t参照訳 / सन्दर्भ\t案1 / विकल्प१\tok1 (o/x)\tfix1 सच्याउने\t案2 / विकल्प२\tok2 (o/x)\tfix2 सच्याउने\textra थप अनुवाद\n')
    for r in rows: fo.write('\t'.join(r) + '\n')
print(len(rows), 'rows')
