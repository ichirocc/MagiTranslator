"""Nepali FLEURS: Whisper (app's base export) with vs without the Japanese name/care/place prompt the app puts on
both rows of a ja+ne batch. usage: ab.py N"""
import sys, re, glob, numpy as np, onnxruntime as ort
from scipy.io import wavfile
from transformers import WhisperTokenizer
SP = sys.argv[2]; N = int(sys.argv[1])
D = SP + '/wapp_models/'
tok = WhisperTokenizer.from_pretrained('openai/whisper-small')
so = ort.SessionOptions(); so.intra_op_num_threads = 4; P = ['CPUExecutionProvider']
ini = ort.InferenceSession(SP + '/wapp/Whisper_initializer.onnx', so, providers=P)
enc = ort.InferenceSession(D + 'Whisper_encoder.onnx', so, providers=P)
cin = ort.InferenceSession(D + 'Whisper_cache_initializer.onnx', so, providers=P)
dec = ort.InferenceSession(D + 'Whisper_decoder.onnx', so, providers=P)
SOT, EOT, TR, NOTS, PREV = 50258, 50257, 50359, 50363, 50361
LID = tok.convert_tokens_to_ids('<|ne|>')
care = ["利用者さん", "介護", "移乗", "排泄", "食事介助", "入浴", "臥床", "体位変換", "褥瘡", "口腔ケア", "服薬"]
nag = ["長野県", "松本", "安曇野", "諏訪", "伊那", "佐久"]
HINT = tok.encode(" " + "、".join(care + nag) + "。", add_special_tokens=False)
dn = [i.name for i in dec.get_inputs()]; cn = [o.name for o in cin.get_outputs()]; on = [o.name for o in dec.get_outputs()]
en = enc.get_inputs()[0].name
def decode(h, prefix):
    ck = cin.run(None, {cin.get_inputs()[0].name: h})
    encd = {n.replace('present', 'past_key_values'): v for n, v in zip(cn, ck)}
    past = {f'past_key_values.{i}.decoder.{t}': np.zeros((1, 12, 0, 64), np.float32) for i in range(12) for t in ('key', 'value')}
    out = []
    for step in range(len(prefix) + 220):
        idx = prefix[step] if step < len(prefix) else out[-1]
        feed = {'input_ids': np.array([[idx]], np.int64), **past, **encd}
        r = dec.run(None, {k: feed[k] for k in dn if k in feed})
        for n, v in zip(on[1:], r[1:]): past[n.replace('present', 'past_key_values')] = v
        if step >= len(prefix) - 1:
            t = int(r[0][0, -1].argmax())
            if t == EOT or t >= 50257: break
            out.append(t)
    return tok.decode(out, skip_special_tokens=True).strip()
def norm(s): return re.sub(r'[\s,.!?।]', '', s)
def wnorm(s): return re.sub(r'[,.!?।]', ' ', s).split()
def ed(a, b):
    d = list(range(len(b) + 1))
    for i, c in enumerate(a, 1):
        p, d[0] = d[0], i
        for j, e in enumerate(b, 1): p, d[j] = d[j], min(d[j] + 1, d[j - 1] + 1, p + (c != e))
    return d[len(b)]
rows, seen = [], set()
wav = {p.split('/')[-1]: p for p in glob.glob(SP + '/neall/test/*.wav')}
for l in open(SP + '/fleurs/test.tsv', encoding='utf-8'):
    r = l.rstrip('\n').split('\t')
    if r[1] in wav and r[0] not in seen: seen.add(r[0]); rows.append(r)
rows = rows[:N]
tot = {m: [0, 0, 0, 0] for m in ('plain', 'prompt')}; jp = {m: 0 for m in tot}; diff = 0
for k, r in enumerate(rows):
    sr, x = wavfile.read(wav[r[1]]); x = x.astype(np.float32)
    mel = ini.run(None, {ini.get_inputs()[0].name: x[None, :]})[0][:, :, :3000]
    if mel.shape[2] < 3000: mel = np.pad(mel, ((0, 0), (0, 0), (0, 3000 - mel.shape[2])))
    h = enc.run(None, {en: mel})[0]
    txt = {'plain': decode(h, [SOT, LID, TR, NOTS]), 'prompt': decode(h, [PREV] + HINT + [SOT, LID, TR, NOTS])}
    ref = r[3] if len(r) > 3 and r[3] else r[2]
    for m, t in txt.items():
        tot[m][0] += ed(norm(t), norm(ref)); tot[m][1] += len(norm(ref))
        tot[m][2] += ed(wnorm(t), wnorm(ref)); tot[m][3] += len(wnorm(ref))
        if re.search(r'[぀-ヿ一-鿿]', t): jp[m] += 1
    if txt['plain'] != txt['prompt']:
        diff += 1
        if diff <= 4: print('  plain :', txt['plain'][:80], '\n  prompt:', txt['prompt'][:80], flush=True)
for m, t in tot.items(): print(f'{m}: CER {100*t[0]/t[1]:.2f}% WER {100*t[2]/t[3]:.2f}%  outputs with Japanese: {jp[m]}/{len(rows)}')
print(f'differing: {diff}/{len(rows)}; prompt tokens {len(HINT)}')
