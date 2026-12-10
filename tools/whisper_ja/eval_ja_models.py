#!/usr/bin/env python3
"""Japanese CER of candidate Whisper models on the same utterances (magi.240, Ken 12-10: the aim is better
Japanese recognition; is kotoba-whisper or large-v3-turbo worth bringing into the app?).

    python eval_ja_models.py --wavdir fleurs/test --tsv fleurs/test.tsv --n 100 \
        --models openai/whisper-small openai/whisper-large-v3-turbo kotoba-tech/kotoba-whisper-v2.0 --out ja.json

Each model: Hugging Face transformers, CPU fp32, language=ja, task=transcribe, greedy, no timestamps, no prompt
(the app's prompt and post-processing are not reproduced: this compares the models alone).

Normalization: NFKC, drop punctuation (Unicode P*) and symbols (S*), drop whitespace. CER = corpus-level
character edit distance / reference characters. Time = wall seconds for the whole set (encoder + decoding),
for relative speed only (a 4-core CI runner, not the phone).
"""
import argparse
import csv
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


def load(wavdir, tsv, n):
    rows = []
    with open(tsv, encoding="utf-8") as f:
        for r in csv.reader(f, delimiter="\t", quoting=csv.QUOTE_NONE):
            if len(r) < 3:
                continue
            path = os.path.join(wavdir, r[1])
            if os.path.exists(path):
                rows.append((r[1], r[2]))
            if len(rows) >= n:
                break
    return rows


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--wavdir", required=True)
    ap.add_argument("--tsv", required=True)
    ap.add_argument("--n", type=int, default=100)
    ap.add_argument("--models", nargs="+", required=True)
    ap.add_argument("--out", required=True)
    a = ap.parse_args()

    import torch
    from transformers import WhisperForConditionalGeneration, WhisperProcessor

    torch.set_num_threads(os.cpu_count() or 4)
    rows = load(a.wavdir, a.tsv, a.n)
    audio = []
    for name, _ in rows:
        x, sr = sf.read(os.path.join(a.wavdir, name), dtype="float32")
        if x.ndim > 1:
            x = x.mean(axis=1)
        if sr != 16000:  # FLEURS is 16 kHz; a plain resample otherwise
            idx = np.arange(0, len(x), sr / 16000.0)
            x = np.interp(idx, np.arange(len(x)), x).astype(np.float32)
        audio.append(x)
    print(f"{len(rows)} utterances, {sum(len(x) for x in audio) / 16000:.0f} s of audio", flush=True)

    result = {"n": len(rows), "audio_sec": sum(len(x) for x in audio) / 16000, "systems": {}}
    for model_id in a.models:
        proc = WhisperProcessor.from_pretrained(model_id)
        model = WhisperForConditionalGeneration.from_pretrained(model_id, torch_dtype=torch.float32).eval()
        params = sum(p.numel() for p in model.parameters())
        e = r = 0
        samples = []
        t0 = time.time()
        for i, ((name, ref), x) in enumerate(zip(rows, audio), 1):
            feats = proc(x, sampling_rate=16000, return_tensors="pt").input_features
            with torch.inference_mode():
                ids = model.generate(feats, language="ja", task="transcribe", num_beams=1, do_sample=False,
                                     return_timestamps=False, max_new_tokens=200)
            hyp = proc.batch_decode(ids, skip_special_tokens=True)[0]
            nr, nh = norm(ref), norm(hyp)
            d = edits(nr, nh)
            e += d
            r += len(nr)
            if len(samples) < 15 or d > len(nr) * 0.3:
                samples.append({"file": name, "ref": ref, "hyp": hyp, "cer": round(d / max(1, len(nr)), 3)})
            if i % 10 == 0 or i == len(rows):   #Ken 12-10: progress visible in the live log
                print(f"  {model_id}: {i}/{len(rows)}  CER so far {e / max(1, r) * 100:.1f}%  {time.time() - t0:.0f} s", flush=True)
        sec = time.time() - t0
        result["systems"][model_id] = {"cer": e / max(1, r), "sec": sec, "params_m": round(params / 1e6),
                                       "samples": samples[:40]}
        print(f"{model_id}: CER {e / max(1, r) * 100:.1f}%  {sec:.0f} s  {params / 1e6:.0f}M params", flush=True)
        del model
    with open(a.out, "w", encoding="utf-8") as f:
        json.dump(result, f, ensure_ascii=False, indent=1)


if __name__ == "__main__":
    main()
