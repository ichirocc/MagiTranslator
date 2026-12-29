import json,sys,collections,numpy as np,glob
rows=collections.defaultdict(list)
for l in open(sys.argv[1]):
    p=l.rstrip().split('\t');rows[(p[0],p[1])].append((int(p[2]),int(p[3]),int(p[4]),int(p[5]),float(p[6]),int(p[7]),int(p[8])))
def drop(r,rule):   # the recorder's own verdict (AutoCut.noVoice), or a trial rule given as the second argument
    if r[6]: return True
    return rule is not None and eval(rule,{'sr':r[2],'vr':r[3],'mv':r[4],'ms':(r[1]-r[0])/16})
rule=sys.argv[2] if len(sys.argv)>2 and sys.argv[2] else None
T={}
def truth(s):
    if s not in T:
        d=json.load(open(f'/tmp/mic_cut/scenes/{s}.json'));m=np.zeros(d['n']//160+1,bool)
        for t in d['turns']:
            a=t['s']//160;b=np.frombuffer(t['m'].encode(),'u1')==49;m[a:a+len(b)]|=b[:len(m)-a]
        T[s]=(d,m)
    return T[s]
agg=collections.defaultdict(lambda:collections.defaultdict(list))
for (v,s),rs in rows.items():
    g=s.split('-',1)[1].rsplit('-',1)[0];d,m=truth(s);A=agg[(g,v)]
    kept=[r for r in rs if not drop(r,rule)]
    cov=np.zeros(len(m),bool)
    for r in kept: cov[r[0]//160:r[1]//160]=True
    A['rec'].append(len(kept));e=0
    for r in kept:
        L=(r[1]-r[0])/16000;A['len'].append(L)
        if m[r[0]//160:r[1]//160].sum()<8: e+=1;A['esec'].append(L)
    A['empty'].append(e);A['dropreal'].append(sum(m[r[0]//160:r[1]//160].sum()>=8 for r in rs if drop(r,rule)))
    A['sp'].append(m.sum());A['lost'].append((m&~cov).sum())
    ends=[r[5]//160 for r in kept]
    for t in d['turns']:
        a=t['s']//160;q=np.flatnonzero(np.frombuffer(t['m'].encode(),'u1')==49)+a;c=cov[q]
        k=t['k'];A['turn'+k].append(1);A['miss'+k].append(not c.any())
        if c.any():
            A['head'].append(np.argmax(c)>=10 )
            if k=='long':A['split'].append(sum(q[0]<r[1]//160<q[-1] for r in kept))
print(f"{'scene':22}{'variant':12} rec empty  e_sec mean p95  max >10s lost% headcut% missS% missL% splits/turn dropreal")
for (g,v),A in sorted(agg.items()):
    L=np.array(A['len'] or [0]);mean=lambda k:100*np.mean(A[k]) if A[k] else 0
    print(f"{g:22}{v:12}{sum(A['rec']):4}{sum(A['empty']):6}{sum(A['esec']):7.0f}{L.mean():5.1f}{np.percentile(L,95):5.1f}{L.max():6.1f}{(L>10).sum():4}{100*sum(A['lost'])/max(1,sum(A['sp'])):6.1f}{mean('head'):8.1f}{mean('missshort'):8.1f}{mean('misslong'):7.1f}{np.mean(A['split']) if A['split'] else 0:8.2f}{sum(A['dropreal']):7}")

print()
tot=collections.defaultdict(lambda:collections.defaultdict(list))
for (g,v),A in agg.items():
    if 'tv' in g: v+=' (tv)'
    for k,x in A.items(): tot[v][k]+=x
for v,A in sorted(tot.items()):
    L=np.array(A['len']);print(f"{v:20} rec {sum(A['rec'])} empty {sum(A['empty'])} esec {sum(A['esec']):.0f} asec {L.sum():.0f} p95 {np.percentile(L,95):.1f} >10s {(L>10).sum()} lost {100*sum(A['lost'])/max(1,sum(A['sp'])):.1f}% head {100*np.mean(A['head']):.0f}% splits {np.mean(A['split']):.2f} real dropped {sum(A['dropreal'])}")
