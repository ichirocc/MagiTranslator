import sys,re;sys.path.insert(0,'/home/user/magitranslator/tools/eval');import metrics as M
ref={}
for p in (l.rstrip('\n').split('\t') for l in open('/home/user/magitranslator/tools/llama/finetune/data/dev.tsv')):
    if p[0]=='ja': ref[('dev',p[1])]=p[2]
for f,k in [('refs.tsv','A'),('t80_ref.tsv','B')]:
    for l in open(f): p=l.rstrip('\n').split('\t'); ref[(k,p[1])]=p[2]
# person of the last Nepali verb
P1=re.compile(r'(छु|छौं|छौँ|थें|थेँ|थिएँ|एँ|ें|ेँ|औं|औँ|ऊँ|उँला|छु है|न्छु|न्छौं|दिनँ|दैनँ)\s*(है|नि|त|र)?\s*[।!?]?\s*$')
P2=re.compile(r'(नुहुन्छ|नुभयो|नुहोस्|नुहोला|नुभएको|नुहुन्न|नुहुँदैन|नुहुन्थ्यो|नुहुने)[^।!?]*[।!?]?\s*$')
P3=re.compile(r'(छ|छन्|थ्यो|भयो|हुन्छ|हो|हुन्)\s*(है|नि|त)?\s*[।!?]?\s*$')
def per(ne):
    ne=ne.strip()
    return '1' if P1.search(ne) else '2' if P2.search(ne) else '3' if P3.search(ne) else '?'
files={'dev':'k3s0.3o_dev_ja.tsv','A':'k3s0.3o_ja_testset.tsv','B':'k3s0.3o_ja_t80_in.tsv'}
from collections import Counter
cnt=Counter();ex=[]
for k,f in files.items():
    for l in open(f):
        a=l.rstrip('\n').split('\t'); r=ref[(k,a[1])]
        ph,pr=per(a[2]),per(r)
        if '?' in (ph,pr): cnt['unknown']+=1; continue
        cnt['same' if ph==pr else f'ref{pr}->hyp{ph}']+=1
        if ph!=pr: ex.append((k,pr,ph,a[1][:30],a[2][-35:],r[-35:]))
print(cnt)
for e in ex: print(e)
