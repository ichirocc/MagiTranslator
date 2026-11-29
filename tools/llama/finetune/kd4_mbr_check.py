# MBR consensus as a reference-free teacher signal, checked on dev/A/B where the references are known (2026-11-29).
# Paths are those of the working machine; see docs/eval/2026-11-28_glossary-error-analysis.md.
import sys,itertools;sys.path.insert(0,'/home/user/magitranslator/tools/eval');import metrics as M
ref={}
for p in (l.rstrip('\n').split('\t') for l in open('/home/user/magitranslator/tools/llama/finetune/data/dev.tsv')):
    if p[0]=='ja': ref[('dev',p[1])]=p[2]
for f,k in [('refs.tsv','A'),('t80_ref.tsv','B')]:
    for l in open(f): p=l.rstrip('\n').split('\t'); ref[(k,p[1])]=p[2]
def load(f): return {a[1]:a[2] for a in (l.rstrip('\n').split('\t') for l in open(f)) if a[0]=='ja'}
sets={'dev':'dev_ja','A':'ja_testset','B':'ja_t80_in'}
sysmap={'app':'k3s0.3o_{}.tsv','2b':'b2_{}.tsv','kd3':'a_kd3_{}.tsv','dpo':'a_plamo-0.8b_personal-dict-4874-dpo_{}.tsv','noex':'exfo_{}.tsv'}
names=sys.argv[1].split(',') if len(sys.argv)>1 else list(sysmap)
for k,s in sets.items():
    C={n:load(sysmap[n].format(s)) for n in names}
    keys=list(C['app'])
    R=[ref[(k,x)] for x in keys]
    out={n:round(M.chrf_pp_corpus([C[n][x] for x in keys],R),1) for n in names}
    mbr=[];hardsafe=[]
    for x in keys:
        cand=[C[n][x] for n in names]
        sc=[sum(M.chrf_pp_sentence(c,o) for j,o in enumerate(cand) if j!=i) for i,c in enumerate(cand)]
        mbr.append(cand[max(range(len(cand)),key=lambda i:sc[i])])
        ok=[i for i,c in enumerate(cand) if not M.hard_count(M.validate(x,c,'ja-ne'))] or list(range(len(cand)))
        hardsafe.append(cand[max(ok,key=lambda i:sc[i])])
    orc=[max((C[n][x] for n in names),key=lambda h:M.chrf_pp_sentence(h,r)) for x,r in zip(keys,R)]
    print(k,out,'MBR',round(M.chrf_pp_corpus(mbr,R),1),'MBR+hard',round(M.chrf_pp_corpus(hardsafe,R),1),'oracle',round(M.chrf_pp_corpus(orc,R),1))
