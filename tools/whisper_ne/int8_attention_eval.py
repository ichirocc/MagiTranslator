"""The app's native Whisper encoder with its exact attention vs int8 attention (RTRANSLATOR_WHISPER_INT8_ATTN=1),
on FLEURS ja test sentences with the app's input length (spoken length + 1 s, at least 1000 frames). The encoder
runs in rtranslator-native (examples/whisper_enc_files), the rest (log-mel, cache initializer, greedy decoder) in
onnxruntime as in encoder_length_eval.py. Prints CER against the reference and the differences between the two.
usage: int8_attn_eval.py n_sentences [lang]"""
import sys, os, glob, re, subprocess, numpy as np, onnxruntime as ort
from scipy.io import wavfile
from transformers import WhisperTokenizer
S = os.environ.get('WORK', '.')   # holds wh/dl/*.onnx and fleurs/<lang>/{test.tsv,audio/}
D = S + '/wh/dl/'
BIN = os.environ.get('ENC_BIN', 'rtranslator-native/target/release/examples/whisper_enc_files')
N = int(sys.argv[1]); lang = sys.argv[2] if len(sys.argv) > 2 else 'ja'
code = {'ja': 'ja_jp', 'ne': 'ne_np'}[lang]
W = S + '/int8attn'; os.makedirs(W, exist_ok=True)
tok = WhisperTokenizer.from_pretrained('openai/whisper-small')
so = ort.SessionOptions(); so.intra_op_num_threads = 4
P = ['CPUExecutionProvider']
ini = ort.InferenceSession(D + 'Whisper_initializer.onnx', so, providers=P)
cin = ort.InferenceSession(D + 'Whisper_cache_initializer.onnx', so, providers=P)
dec = ort.InferenceSession(D + 'Whisper_decoder.onnx', so, providers=P)
SOT, EOT, TR, NOTS = 50258, 50257, 50359, 50363
LID = tok.convert_tokens_to_ids('<|%s|>' % lang)
dnames = [i.name for i in dec.get_inputs()]
cn = [o.name for o in cin.get_outputs()]
onames = [o.name for o in dec.get_outputs()]

def decode(h):
    ck = cin.run(None, {'encoder_hidden_states': h})
    encd = {n.replace('present', 'past_key_values'): v for n, v in zip(cn, ck)}
    past = {f'past_key_values.{i}.decoder.{t}': np.zeros((1, 12, 0, 64), np.float32) for i in range(12) for t in ('key', 'value')}
    prefix = [SOT, LID, TR, NOTS]; out = []
    for step in range(200):
        idx = prefix[step] if step < len(prefix) else out[-1]
        feed = {'input_ids': np.array([[idx]], np.int64), **past, **encd}
        r = dec.run(None, {k: feed[k] for k in dnames})
        for n, v in zip(onames[1:], r[1:]): past[n.replace('present', 'past_key_values')] = v
        if step >= len(prefix) - 1:
            t = int(r[0][0, -1].argmax())
            if t == EOT: break
            out.append(t)
    return tok.decode(out, skip_special_tokens=True).strip()

def norm(s): return re.sub(r'[\s、。,.!?！？「」]', '', s)

def ed(a, b):
    a, b = norm(a), norm(b)
    d = list(range(len(b) + 1))
    for i, c in enumerate(a, 1):
        p, d[0] = d[0], i
        for j, e in enumerate(b, 1):
            p, d[j] = d[j], min(d[j] + 1, d[j - 1] + 1, p + (c != e))
    return d[len(b)], max(1, len(b))

rows = [l.rstrip('\n').split('\t') for l in open(f'{S}/fleurs/{code}/test.tsv', encoding='utf-8')]
wav = {p.split('/')[-1]: p for p in glob.glob(f'{S}/fleurs/{code}/audio/*/*.wav')}
rows = [r for r in rows if r[1] in wav][:N]
lst = {m: [] for m in ('exact', 'int8')}
for k, r in enumerate(rows):
    sr, x = wavfile.read(wav[r[1]]); x = x.astype(np.float32)
    mel = ini.run(None, {'audio_pcm': x[None, :]})[0]
    n = len(x) * 100 // sr + 100
    n = max(1000, min(3000, n)) if lang == 'ja' else 3000
    n += n & 1
    np.ascontiguousarray(mel[0, :, :n]).astype('<f4').tofile(f'{W}/{k}.mel')
    for m in lst: lst[m].append(f'{W}/{k}.mel {n} {W}/{k}.{m}')
for m, env in (('exact', '0'), ('int8', '1')):
    open(f'{W}/{m}.txt', 'w').write('\n'.join(lst[m]) + '\n')
    subprocess.run([BIN, D + 'Whisper_encoder.onnx', f'{W}/{m}.txt'], env={**os.environ, 'RTRANSLATOR_WHISPER_INT8_ATTN': env}, check=True)
tot = {m: [0, 0] for m in lst}; differ = 0; dd = [0, 0]; maxabs = 0.0
for k, r in enumerate(rows):
    ref = r[2]
    hs = {m: np.fromfile(f'{W}/{k}.{m}', '<f4').reshape(1, -1, 768) for m in lst}
    maxabs = max(maxabs, float(np.abs(hs['exact'] - hs['int8']).max()))
    txt = {m: decode(hs[m]) for m in lst}
    for m in lst:
        e, n = ed(txt[m], ref); tot[m][0] += e; tot[m][1] += n
    if txt['exact'] != txt['int8']:
        differ += 1
        e, n = ed(txt['int8'], txt['exact']); dd[0] += e; dd[1] += n
        if differ <= 6: print(f"  exact: {txt['exact'][:70]}\n  int8 : {txt['int8'][:70]}")
for m in lst: print(f'{m}: CER {100 * tot[m][0] / tot[m][1]:.2f}%')
print(f'outputs differing: {differ}/{len(rows)}, character difference {100 * dd[0] / max(1, dd[1]):.2f}% of those; max |hidden diff| {maxabs:.3g}')
