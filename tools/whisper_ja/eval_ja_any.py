#!/usr/bin/env python3
"""Japanese CER of one ASR model on a small hard set (magi.240, Ken 12-10: about 20 utterances, past mistakes first,
quick, progress visible).

    python eval_ja_any.py --engine whisper --model openai/whisper-small --wavdir fleurs/test --tsv fleurs/test.tsv \
        [--ids hard.txt | --n 60] --out r.json [--dump-per-utt]

Engines: whisper (HF transformers, greedy, ja), nemo (NeMo ASRModel.transcribe), sherpa-transducer (sherpa-onnx
zipformer: --model is the unpacked dir), sherpa-sensevoice (sherpa-onnx SenseVoice: --model is the dir).
One line per utterance in the log (Ken: progress visible): i/n, running CER, seconds.
Normalization: NFKC, drop punctuation / symbols / spaces. CER corpus-level.
"""
import argparse
import csv
import glob
import json
import os
import time
import unicodedata

import numpy as np
import soundfile as sf


def norm(s):
    s = unicodedata.normalize("NFKC", s)
    return "".join(c for c in s if not unicodedata.category(c).startswith(("P", "S", "Z")) and not c.isspace())


def edits(a, b):
    prev = list(range(len(b) + 1))
    for i, ca in enumerate(a, 1):
        cur = [i] + [0] * len(b)
        for j, cb in enumerate(b, 1):
            cur[j] = min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (ca != cb))
        prev = cur
    return prev[-1]


def rows_of(wavdir, tsv, ids, n):
    rows = {}
    order = []
    with open(tsv, encoding="utf-8") as f:
        for r in csv.reader(f, delimiter="\t", quoting=csv.QUOTE_NONE):
            if len(r) < 3 or not os.path.exists(os.path.join(wavdir, r[1])) or r[1] in rows:
                continue
            rows[r[1]] = r[2]
            order.append(r[1])
    if ids:
        names = [l.strip() for l in open(ids, encoding="utf-8") if l.strip()]
    else:
        names = order[:n]
    return [(nm, rows[nm]) for nm in names if nm in rows]


def read16k(path):
    x, sr = sf.read(path, dtype="float32")
    if x.ndim > 1:
        x = x.mean(axis=1)
    if sr != 16000:
        idx = np.arange(0, len(x), sr / 16000.0)
        x = np.interp(idx, np.arange(len(x)), x).astype(np.float32)
    return x


def make(engine, model):
    if engine == "whisper":
        import torch
        from transformers import WhisperForConditionalGeneration, WhisperProcessor
        torch.set_num_threads(os.cpu_count() or 4)
        proc = WhisperProcessor.from_pretrained(model)
        m = WhisperForConditionalGeneration.from_pretrained(model, torch_dtype=torch.float32).eval()

        def run(path, x):
            feats = proc(x, sampling_rate=16000, return_tensors="pt").input_features
            with torch.inference_mode():
                ids = m.generate(feats, language="ja", task="transcribe", num_beams=1, do_sample=False, max_new_tokens=200)
            return proc.batch_decode(ids, skip_special_tokens=True)[0]
        return run
    if engine == "nemo":
        import nemo.collections.asr as nemo_asr
        m = nemo_asr.models.ASRModel.from_pretrained(model)
        m.eval()

        def run(path, x):
            out = m.transcribe([path], batch_size=1, verbose=False)
            if isinstance(out, tuple):
                out = out[0]
            h = out[0]
            return h.text if hasattr(h, "text") else str(h)
        return run
    import sherpa_onnx
    threads = os.cpu_count() or 4
    if engine == "sherpa-transducer":
        def pick(kind):
            c = sorted(glob.glob(os.path.join(model, f"{kind}*.int8.onnx"))) or sorted(glob.glob(os.path.join(model, f"{kind}*.onnx")))
            return c[0]
        rec = sherpa_onnx.OfflineRecognizer.from_transducer(encoder=pick("encoder"), decoder=pick("decoder"), joiner=pick("joiner"),
                                                            tokens=os.path.join(model, "tokens.txt"), num_threads=threads)
    else:
        mp = sorted(glob.glob(os.path.join(model, "model.int8.onnx"))) or sorted(glob.glob(os.path.join(model, "model*.onnx")))
        rec = sherpa_onnx.OfflineRecognizer.from_sense_voice(model=mp[0], tokens=os.path.join(model, "tokens.txt"),
                                                             language="ja", use_itn=True, num_threads=threads)

    def run(path, x):
        s = rec.create_stream()
        s.accept_waveform(16000, x)
        rec.decode_stream(s)
        return s.result.text
    return run


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--engine", required=True)
    ap.add_argument("--model", required=True)
    ap.add_argument("--label", default=None)
    ap.add_argument("--wavdir", required=True)
    ap.add_argument("--tsv", required=True)
    ap.add_argument("--ids", default=None)
    ap.add_argument("--n", type=int, default=20)
    ap.add_argument("--out", required=True)
    a = ap.parse_args()
    label = a.label or a.model
    rows = rows_of(a.wavdir, a.tsv, a.ids, a.n)
    t_load = time.time()
    run = make(a.engine, a.model)
    print(f"{label}: loaded in {time.time() - t_load:.0f} s, {len(rows)} utterances", flush=True)
    e = r = 0
    per = []
    t0 = time.time()
    for i, (name, ref) in enumerate(rows, 1):
        path = os.path.join(a.wavdir, name)
        x = read16k(path)
        t = time.time()
        hyp = run(path, x)
        sec = time.time() - t
        nr, nh = norm(ref), norm(hyp)
        d = edits(nr, nh)
        e += d
        r += len(nr)
        per.append({"file": name, "ref": ref, "hyp": hyp, "cer": round(d / max(1, len(nr)), 3), "sec": round(sec, 2),
                    "audio_sec": round(len(x) / 16000, 1)})
        print(f"  [{label}] {i}/{len(rows)}  CER so far {e / max(1, r) * 100:.1f}%  this {d / max(1, len(nr)) * 100:.0f}% "
              f"{sec:.1f} s  | {hyp[:40]}", flush=True)
    total = time.time() - t0
    res = {"label": label, "engine": a.engine, "cer": e / max(1, r), "sec": total, "n": len(rows),
           "audio_sec": sum(p["audio_sec"] for p in per), "per": per}
    json.dump(res, open(a.out, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    print(f"{label}: CER {res['cer'] * 100:.1f}%  {total:.0f} s for {res['audio_sec']:.0f} s of audio", flush=True)


if __name__ == "__main__":
    main()
