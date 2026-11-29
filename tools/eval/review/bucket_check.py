import sys,re;sys.path.insert(0,'/home/user/magitranslator/tools/eval');import metrics as M
ref={}
for p in (l.rstrip('\n').split('\t') for l in open('/home/user/magitranslator/tools/llama/finetune/data/dev.tsv')):
    if p[0]=='ja': ref[('dev',p[1])]=p[2]
for f,k in [('refs.tsv','A'),('t80_ref.tsv','B')]:
    for l in open(f): p=l.rstrip('\n').split('\t'); ref[(k,p[1])]=p[2]
files={'dev':'k3s0.3o_dev_ja.tsv','A':'k3s0.3o_ja_testset.tsv','B':'k3s0.3o_ja_t80_in.tsv'}
if len(sys.argv)>1: files={k:v.replace('k3s0.3o',sys.argv[1]) for k,v in files.items()}
rows=[]
for k,f in files.items():
    for l in open(f):
        a=l.rstrip('\n').split('\t'); rows.append((a[1],a[2],ref[(k,a[1])]))
def b(ja):
    t=[]
    n=len(re.sub(r'[。、！？!?…・~〜ー\s]','',ja))
    t.append('short<=8' if n<=8 else 'long>40' if n>40 else 'mid')
    if re.search(r'[ァ-ヶ]{2,}',ja): t.append('katakana')
    if re.search(r'[「」『』]',ja): t.append('quote')
    if re.search(r'(ね|よ|な|かな|よね)[。！？!?]?$',ja.strip()): t.append('particle')
    if re.search(r'[0-9０-９一二三四五六七八九十百千]',ja): t.append('number')
    return t
from collections import defaultdict
G=defaultdict(list)
for ja,h,r in rows:
    for t in b(ja)+['ALL']: G[t].append((h,r))
tot=M.chrf_pp_corpus([h for _,h,_ in rows],[r for *_,r in rows])
print('overall',round(tot,1),len(rows))
for t,v in sorted(G.items(),key=lambda x:-len(x[1])):
    c=M.chrf_pp_corpus([h for h,_ in v],[r for _,r in v])
    print(f'{t:10s} n={len(v):3d} chrF={c:5.1f}')
