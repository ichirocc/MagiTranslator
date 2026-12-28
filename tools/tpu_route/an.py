import statistics as st,math
R=[l.rstrip().split('\t')[1:] for l in open('/tmp/h/rows.tsv')][1:]
R=[(m,s,int(c),int(t),int(r),int(n)) for m,s,c,t,r,n in R]
idle=[(14,93),(25,124),(46,210),(91,504)]; busy=[(14,197),(25,342),(46,653),(91,904)]
def f(c,n):
    if n<=14: return c[0][1]*n/14
    for (a,x),(b,y) in zip(c,c[1:]):
        if n<=b: return x+(y-x)*(n-a)/(b-a)
    (a,x),(b,y)=c[-2:]; return y+(y-x)/(b-a)*(n-b)
def show(name,x):
    if not x: return
    n=[r[5] for r in x]; t=[r[3] for r in x]
    q=lambda v,p: sorted(v)[int(p*(len(v)-1))]
    out=[name,len(x),'total',st.median(t),q(t,.9),'new',st.median(n),q(n,.9)]
    for lab,c,k,th in(('idle',idle,260,55),('busy',busy,300,24)):
        cpu=[f(c,r[5]) for r in x]; tpu=[k*math.ceil(r[3]/128) for r in x]
        win=sum(a>b for a,b in zip(cpu,tpu))
        rule=[r[3]>=(68 if lab=='idle' else 36) for r in x]
        rulebad=sum(b and a<c2 for b,a,c2 in zip(rule,cpu,tpu))
        rn=[r[5]>=th for r in x]; bad2=sum(b and a<c2 for b,a,c2 in zip(rn,cpu,tpu))
        out+=[lab,'tpuwins',win,'cpu/tpu med',round(st.median(cpu)),st.median(tpu),'gain mean when win',round(st.mean([a-b for a,b in zip(cpu,tpu) if a>b] or [0])),'totalrule->tpu',sum(rule),'slower',rulebad,'newrule->tpu',sum(rn),'slower',bad2]
    print(*out)
for m in('conversation','busy'):
    for s in('ja','ne'):
        x=[r for r in R if r[0]==m and r[1]==s]
        show(f'{m} {s} all',x)
        if s=='ja':
            show(f'{m} ja <=9',[r for r in x if r[2]<10]); show(f'{m} ja 10-25',[r for r in x if 10<=r[2]<=25]); show(f'{m} ja 26+',[r for r in x if r[2]>25])
