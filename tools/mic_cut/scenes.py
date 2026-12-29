# scenes: 16 kHz mono int16 raw + truth (turns with their clean speech frames)
import numpy as np, soundfile as sf, glob, io, json, random, os
from scipy.signal import resample_poly
import pyarrow.parquet as pq
SR=16000
fl={l:sorted(glob.glob(f'/tmp/mic_cut/fl/{l}/**/*.wav',recursive=True)) for l in ('ja_jp','ne_np','vi_vn')}
t=pq.read_table('/tmp/mic_cut/esc.parquet').to_pydict()
ev=['door_wood_knock','door_wood_creaks','footsteps','clapping','can_opening','mouse_click','keyboard_typing','glass_breaking','water_drops','pouring_water','brushing_teeth','drinking_sipping','sneezing','coughing','breathing','snoring','toilet_flush','clock_alarm','cat','dog']
esc={}
for c,a in zip(t['category'],t['audio']):
    if c in ev or c in('washing_machine','vacuum_cleaner','rain'):
        x,sr=sf.read(io.BytesIO(a['bytes']))
        if x.ndim>1:x=x.mean(1)
        esc.setdefault(c,[]).append(resample_poly(x,160,441) if sr==44100 else x)
def frames(x):  # clean speech frames (10 ms): over -32 dB of the loud level
    n=len(x)//160; r=np.sqrt((x[:n*160].reshape(n,160)**2).mean(1)+1e-12)
    return r>np.percentile(r,95)*10**(-32/20)
def runs(m,gap):  # runs of True, gaps under `gap` frames closed
    out=[];s=None;last=None
    for i,v in enumerate(m):
        if v:
            if s is None:s=i
            last=i
        elif s is not None and i-last>gap: out.append((s,last+1));s=None
    if s is not None: out.append((s,last+1))
    return out
def load(p):
    x,_=sf.read(p); m=frames(x); r=[q for q in runs(m,12) if q[1]-q[0]>=5]
    x=x[max(0,r[0][0]*160-800):r[-1][1]*160+800]; return x/np.sqrt((x**2).mean())
def slow(x):
    m=frames(x);out=[];prev=0
    for a,b in runs(~m,0):
        if a>0 and b<len(m) and 10<=b-a:
            mid=(a+b)//2*160; out+=[x[prev:mid],np.zeros(int(SR*0.5))]; prev=mid   # each breath half a second longer
    return np.concatenate(out+[x[prev:]])
def short(x,rnd):
    c=[(a,b) for a,b in runs(frames(x),6) if 25<=b-a<=90]
    if not c:return None
    a,b=rnd.choice(c); return np.concatenate([np.zeros(480),x[a*160:b*160],np.zeros(480)])
SPEECH=1500.
def make(name,seed,kind,bg,voice,minutes=5):
    rnd=random.Random(seed);nr=np.random.RandomState(seed)
    n=int(minutes*60*SR);y=np.zeros(n);turns=[];events=[]
    half=seed%2
    if bg=='quiet':y+=nr.randn(n)*35
    elif bg=='machine':
        b=np.concatenate([rnd.choice(esc[rnd.choice(['washing_machine','vacuum_cleaner','rain'])]) for _ in range(n//80000+1)])[:n]
        b=b/ (np.sqrt((b**2).mean())+1e-9);y+=b*250+nr.randn(n)*35
    elif bg=='tv':
        b=np.concatenate([load(rnd.choice(fl['ja_jp'][half::2])) for _ in range(60)]);b=np.tile(b,3)[:n]
        y+=b*220+nr.randn(n)*35
    i=int(3*SR)
    while True:
        i+=int(rnd.uniform(1.5,7)*SR)
        r=rnd.random()
        if r<(0.45 if kind!='noise' else 1.1):
            x=rnd.choice(esc[rnd.choice(ev)]).copy()
            x=x/(np.sort(np.abs(x))[-160]+1e-6)*10**rnd.uniform(np.log10(600),np.log10(12000))
            if i+len(x)>=n:break
            y[i:i+len(x)]+=x;events.append((i,i+len(x)));i+=len(x);continue
        l=rnd.choice(list(fl));x=load(rnd.choice(fl[l][half::2]))
        k='long'
        if voice=='slow':x=slow(x)
        elif rnd.random()<0.45:
            s=short(x,rnd)
            if s is not None:x=s;k='short'
        lev=SPEECH*(0.25 if voice=='quiet' else 1)*10**(rnd.uniform(-3,3)/20)
        if i+len(x)>=n:break
        m=frames(x); y[i:i+len(x)]+=x*lev
        turns.append(dict(s=i,k=k,l=l,m=''.join('1' if v else '0' for v in m)));i+=len(x)
    np.clip(np.round(y),-32768,32767).astype('<i2').tofile(f'/tmp/mic_cut/scenes/{name}.raw')
    json.dump(dict(turns=turns,events=events,n=n),open(f'/tmp/mic_cut/scenes/{name}.json','w'))
s=0
for part in ('tune','test'):
  for kind,bg,voice in [('talk','quiet','normal'),('talk','quiet','quiet'),('talk','quiet','slow'),('talk','machine','normal'),('talk','machine','quiet'),('talk','tv','normal'),('noise','quiet','none'),('noise','machine','none')]:
    for rep in range(3):
      make(f'{part}-{kind}-{bg}-{voice}-{rep}',s*2+(part=='test'),kind,bg,voice);s+=1
