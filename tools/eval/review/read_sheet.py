"""Reads the filled native_review.tsv and writes ../testsets/ja_ne_altrefs_native.tsv (ja<TAB>ref...):
the original reference, each draft marked o, each fix, and the extra translation. Rows not yet reviewed
(ok1 and ok2 both empty) are left out, and counted.
"""
import os
here = os.path.dirname(os.path.abspath(__file__))
rows = [l.rstrip('\n').split('\t') for l in open(os.path.join(here, 'native_review.tsv'), encoding='utf-8')][1:]
out, todo, bad = [], 0, 0
for r in rows:
    r += [''] * (10 - len(r))
    _, ja, ref, a1, ok1, fix1, a2, ok2, fix2, extra = r[:10]
    if not ok1.strip() and not ok2.strip():
        todo += 1; continue
    refs = [ref]
    for a, ok, fix in [(a1, ok1, fix1), (a2, ok2, fix2)]:
        if ok.strip().lower() in ('o', '○', 'ok', 'yes'): refs.append(a)
        else:
            bad += 1
            if fix.strip(): refs.append(fix.strip())
    if extra.strip(): refs.append(extra.strip())
    out.append([ja] + refs)
with open(os.path.join(here, '..', 'testsets', 'ja_ne_altrefs_native.tsv'), 'w', encoding='utf-8') as fo:
    fo.write('# ja -> ne references checked by a native speaker (read_sheet.py). ja<TAB>ref<TAB>ref...\n')
    for r in out: fo.write('\t'.join(r) + '\n')
print(f'reviewed {len(out)}, not yet {todo}, drafts marked x {bad}')
