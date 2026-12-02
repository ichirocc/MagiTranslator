"""False-alarm count: phrase pairs (assumed correct translations) that the checker flags with a hard error."""
import collections, json, sys
sys.path.insert(0, 'tools/eval')
import metrics
n = t = 0
cats = collections.Counter()
ex = collections.defaultdict(list)
for line in open('dictionaries/phrases.tsv', encoding='utf-8'):
    p = line.rstrip('\n').split('\t')
    if len(p) < 2 or line.startswith('#'):
        continue
    t += 1
    hit = False
    for a, b, d in ((p[0], p[1], 'ja-ne'), (p[1], p[0], 'ne-ja')):
        for i in metrics.validate(a, b, d):
            if metrics.hard_count([i]):
                hit = True
                k = d + ' ' + str(i).split(':')[0][:40]
                cats[k] += 1
                ex[k].append((a, b))
    n += hit
if '--json' in sys.argv:
    print(json.dumps({'fa': n, 'total': t, 'cats': dict(cats.most_common(15)),
                      'examples': {k: v[:15] for k, v in ex.items()}}, ensure_ascii=False))
else:
    print(n, t)
