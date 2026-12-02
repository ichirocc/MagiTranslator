"""Whisper (the app's ONNX split) greedy decoding with the full 30 s encoder input vs the input cut to the spoken
length (+ margin). usage: run.py lang(ja|ne) n_utts margin_frames"""
import sys, time, glob, csv, numpy as np, onnxruntime as ort
from scipy.io import wavfile
from transformers import WhisperTokenizer
import os
S=os.environ.get('WORK', '.')   # holds wh/dl/*.onnx (with Whisper_encoder_dynlen.onnx) and fleurs/<lang>/{test.tsv,audio/}
D=S+'/wh/dl/'
lang, N, MARGIN = sys.argv[1], int(sys.argv[2]), int(sys.argv[3])
code={'ja':'ja_jp','ne':'ne_np'}[lang]
tok=WhisperTokenizer.from_pretrained('openai/whisper-small')
so=ort.SessionOptions(); so.intra_op_num_threads=4
P=['CPUExecutionProvider']
ini=ort.InferenceSession(D+'Whisper_initializer.onnx',so,providers=P)
encF=ort.InferenceSession(D+'Whisper_encoder.onnx',so,providers=P)
encD=ort.InferenceSession(D+'Whisper_encoder_dynlen.onnx',so,providers=P)
cin=ort.InferenceSession(D+'Whisper_cache_initializer.onnx',so,providers=P)
dec=ort.InferenceSession(D+'Whisper_decoder.onnx',so,providers=P)
SOT,EOT,TR,NOTS=50258,50257,50359,50363
LANGID=SOT+1+tok.convert_tokens_to_ids('<|%s|>'%lang)-SOT-1
dnames=[i.name for i in dec.get_inputs()]
def decode(h):
    ck=cin.run(None,{'encoder_hidden_states':h}); cn=[o.name for o in cin.get_outputs()]
    enc={n.replace('present','past_key_values'):v for n,v in zip(cn,ck)}
    past={f'past_key_values.{i}.decoder.{t}':np.zeros((1,12,0,64),np.float32) for i in range(12) for t in ('key','value')}
    prefix=[SOT,LANGID,TR,NOTS]; out=[]
    for step in range(200):
        idx=prefix[step] if step<len(prefix) else out[-1]
        feed={'input_ids':np.array([[idx]],np.int64),**past,**enc}
        r=dec.run(None,{k:feed[k] for k in dnames}); names=[o.name for o in dec.get_outputs()]
        logits=r[0][0,-1]
        for n,v in zip(names[1:],r[1:]): past[n.replace('present','past_key_values')]=v
        if step>=len(prefix)-1:
            t=int(logits.argmax())
            if t==EOT: break
            out.append(t)
    return tok.decode(out,skip_special_tokens=True).strip()
def cer(h,r):
    import re
    h=re.sub(r'[\s、。,.!?！？「」]','',h); r=re.sub(r'[\s、。,.!?！？「」]','',r)
    d=list(range(len(r)+1))
    for i,c in enumerate(h,1):
        p,d[0]=d[0],i
        for j,e in enumerate(r,1):
            p,d[j]=d[j],min(d[j]+1,d[j-1]+1,p+(c!=e))
    return d[len(r)]/max(1,len(r))
rows=[l.rstrip('\n').split('\t') for l in open(f'{S}/fleurs/{code}/test.tsv',encoding='utf-8')]
wav={p.split('/')[-1]:p for p in glob.glob(f'{S}/fleurs/{code}/audio/*/*.wav')}
rows=[r for r in rows if r[1] in wav][:N]
res={'full':[], 'cut':[]}; tf=tc=0; nf=0
for r in rows:
    sr,x=wavfile.read(wav[r[1]]); x=x.astype(np.float32)
    mel=ini.run(None,{'audio_pcm':x[None,:]})[0]
    n=min(3000,int(len(x)/sr*100)+MARGIN); n+=n%2
    t=time.time(); hF=encF.run(None,{'input_features':mel})[0]; tf+=time.time()-t
    t=time.time(); hC=encD.run(None,{'input_features':mel[:,:,:n]})[0]; tc+=time.time()-t; nf+=n
    a,b=decode(hF),decode(hC)
    ref=r[2] if lang=='ja' else r[2]
    res['full'].append(cer(a,ref)); res['cut'].append(cer(b,ref))
    if a!=b and len(res["full"])<=4: print('  ref ',ref[:60],'\n  full',a[:60],'\n  cut ',b[:60])
k=len(rows)
print(f'{lang} n={k} margin={MARGIN} avg frames {nf/k:.0f}/3000  CER full {100*sum(res["full"])/k:.1f}%  cut {100*sum(res["cut"])/k:.1f}%  encoder s/utt full {tf/k:.2f} cut {tc/k:.2f}')
