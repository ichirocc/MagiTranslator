#!/usr/bin/env python3
"""The app's Parakeet pipeline in numpy + onnxruntime, checked against NeMo (magi.240).

    python reference_decode.py --dir out --wavdir fleurs/test --tsv fleurs/test.tsv --ids hard.txt \
        [--int8] [--nemo MODEL_ID] --out ref.json

1. preprocessing from config.json / mel_fb.bin / window.bin (what the Java code will do); with --nemo, compared
   with NeMo's own preprocessor on the first utterance (max abs difference printed)
2. encoder(.int8).onnx, then greedy TDT decoding with decoder_joint(.int8).onnx, one frame at a time
3. CER (NFKC, punctuation/symbols/spaces dropped) per utterance, one log line each (Ken: progress visible);
   with --nemo also NeMo transcribe() on the same files for the parity check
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


class Features:
    def __init__(self, d):
        c = json.load(open(os.path.join(d, "config.json")))
        self.c = c
        self.fb = np.fromfile(os.path.join(d, "mel_fb.bin"), dtype=np.float32).reshape(c["features"], c["n_fft"] // 2 + 1)
        w = np.fromfile(os.path.join(d, "window.bin"), dtype=np.float32)
        self.win = np.zeros(c["n_fft"], dtype=np.float32)
        off = (c["n_fft"] - len(w)) // 2
        self.win[off:off + len(w)] = w

    def __call__(self, x):
        c = self.c
        x = x.astype(np.float32)
        if c["preemph"]:
            x = np.concatenate([x[:1], x[1:] - c["preemph"] * x[:-1]])
        pad = c["n_fft"] // 2
        xp = np.pad(x, (pad, pad), mode="reflect" if c["pad_mode"] == "reflect" else "constant")
        n = 1 + (len(xp) - c["n_fft"]) // c["hop"]
        idx = np.arange(c["n_fft"])[None, :] + c["hop"] * np.arange(n)[:, None]
        spec = np.fft.rfft(xp[idx] * self.win[None, :], axis=1)
        p = np.abs(spec) ** c["mag_power"]
        mel = np.log(self.fb @ p.T.astype(np.float32) + c["log_zero_guard"])
        t = len(x) // c["hop"] + 1
        mel = mel[:, :t]
        if c["normalize"] == "per_feature":
            mean = mel.mean(axis=1, keepdims=True)
            std = np.sqrt(((mel - mean) ** 2).sum(axis=1, keepdims=True) / max(1, t - 1)) + 1e-5
            mel = (mel - mean) / std
        return mel.astype(np.float32)


class Hotwords:
    """mirror of ParakeetHotwords.java (magi.240): names favoured in the greedy decoding"""
    START, CONTINUE, MIN_CHARS = 1.0, 2.5, 2

    MAX_TERMS, MAX_ACTIVE = 800, 64

    def __init__(self, names, vocab, terms=()):
        ids = {}
        for i, v in enumerate(vocab):
            if v and not v.startswith("<"):
                ids.setdefault(v, i)
        longest = max(len(v) for v in ids)
        self.seqs, self.alt = [], []
        for n in names:
            n = n.strip()
            if len(n) < self.MIN_CHARS:
                continue
            seq, i = [], 0
            while i < len(n):
                for l in range(min(longest, len(n) - i), 0, -1):
                    if n[i:i + l] in ids:
                        seq.append(ids[n[i:i + l]]); i += l; break
                else:
                    seq = None; break
            if not seq:
                continue
            self.seqs.append(seq)
            self.alt.append(ids.get("\u2581" + vocab[seq[0]], -1))
        self.prog = [0] * len(self.seqs)
        # magi.242: terms, continued only (their first piece is never pushed)
        self.by_first, self.active, seen, count = {}, [], set(names), 0
        for t in terms:
            t = t.strip()
            if count >= self.MAX_TERMS:
                break
            if len(t) < self.MIN_CHARS or t in seen:
                continue
            seen.add(t)
            seq = self._cut(t, ids, longest)
            if not seq or len(seq) < 2:
                continue
            self.by_first.setdefault(seq[0], []).append(seq)
            alt = ids.get("\u2581" + vocab[seq[0]])
            if alt is not None:
                self.by_first.setdefault(alt, []).append(seq)
            count += 1

    @staticmethod
    def _cut(n, ids, longest):
        seq, i = [], 0
        while i < len(n):
            for l in range(min(longest, len(n) - i), 0, -1):
                if n[i:i + l] in ids:
                    seq.append(ids[n[i:i + l]]); i += l; break
            else:
                return None
        return seq

    def boosted(self, logits):
        b = logits.copy()
        for k, s in enumerate(self.seqs):
            p = self.prog[k]
            add = self.START if p == 0 else self.CONTINUE
            b[s[p]] += add
            if p == 0 and self.alt[k] >= 0:
                b[self.alt[k]] += add
        for seq, pos in self.active:
            b[seq[pos]] += self.CONTINUE
        return b

    def emitted(self, tok):
        self.active = [(q, p + 1) for q, p in self.active if q[p] == tok and p + 1 < len(q)]
        for q in self.by_first.get(tok, []):
            if len(self.active) >= self.MAX_ACTIVE:
                break
            self.active.append((q, 1))
        for k, s in enumerate(self.seqs):
            p = self.prog[k]
            if s[p] == tok or (p == 0 and self.alt[k] == tok):
                p += 1
                self.prog[k] = 0 if p == len(s) else p
            else:
                self.prog[k] = (0 if len(s) == 1 else 1) if (s[0] == tok or self.alt[k] == tok) else 0


class Parakeet:
    def __init__(self, d, int8):
        import onnxruntime as ort
        so = ort.SessionOptions()
        so.intra_op_num_threads = os.cpu_count() or 4
        sfx = ".int8.onnx" if int8 else ".onnx"
        self.enc = ort.InferenceSession(os.path.join(d, "encoder" + sfx), so, providers=["CPUExecutionProvider"])
        self.dj = ort.InferenceSession(os.path.join(d, "decoder_joint" + sfx), so, providers=["CPUExecutionProvider"])
        # magi.248: the split prediction network / joint, when exported (the app's path for Parakeet_ja_v3)
        dec = os.path.join(d, "decoder" + sfx)
        self.split = None
        if os.path.exists(dec):
            self.split = (ort.InferenceSession(dec, so, providers=["CPUExecutionProvider"]),
                          ort.InferenceSession(os.path.join(d, "joint" + sfx), so, providers=["CPUExecutionProvider"]))
        self.c = json.load(open(os.path.join(d, "config.json")))
        self.vocab = [l.rstrip("\n") for l in open(os.path.join(d, "vocab.txt"), encoding="utf-8")]
        self.ei = [i.name for i in self.enc.get_inputs()]
        self.di = [i.name for i in self.dj.get_inputs()]
        self.do = [o.name for o in self.dj.get_outputs()]
        print("encoder", self.ei, [o.name for o in self.enc.get_outputs()], "| decoder_joint", self.di, self.do, flush=True)
        shp = [i.shape for i in self.dj.get_inputs()]
        print("decoder_joint shapes", shp, flush=True)

    def split_decode(self, feats):
        """magi.248: greedy TDT with the prediction network run once per emitted token (decoder.onnx) and the joint
        once per frame (joint.onnx): the app's path. Same rules as __call__."""
        c = self.c
        dec, joint = self.split
        enc, enc_len = self.enc.run(None, {self.ei[0]: feats[None], self.ei[1]: np.array([feats.shape[1]], dtype=np.int64)})
        T = int(enc_len[0])
        blank, V = c["blank"], c["vocab_size"]
        durations = c["durations"] or [0, 1, 2, 3, 4]
        L, H = c["pred_layers"], c["pred_hidden"]
        h = np.zeros((L, 1, H), dtype=np.float32)
        cc = np.zeros((L, 1, H), dtype=np.float32)
        g, h2, c2 = dec.run(None, {"targets": np.array([[blank]], dtype=np.int32), "h_in": h, "c_in": cc})
        toks, t, emitted, calls = [], 0, 0, 1
        while t < T:
            f = enc[:, :, t:t + 1].transpose(0, 2, 1)
            logits = joint.run(None, {"encoder_frame": f, "pred": g})[0].reshape(-1)
            tok = int(np.argmax(logits[:V + 1]))
            step = durations[int(np.argmax(logits[V + 1:]))] if len(logits) > V + 1 else 0
            if tok != blank:
                toks.append(tok)
                h, cc = h2, c2
                g, h2, c2 = dec.run(None, {"targets": np.array([[tok]], dtype=np.int32), "h_in": h, "c_in": cc})
                calls += 1
                emitted += 1
            if step > 0:
                t += step
                emitted = 0
            elif tok == blank or emitted >= 10:
                t += 1
                emitted = 0
        self.split_calls = calls
        return "".join(self.vocab[i] for i in toks).replace("▁", " ").strip()

    def __call__(self, feats, hotwords=None, terms=()):
        c = self.c
        hw = Hotwords(hotwords or [], self.vocab, terms) if (hotwords or terms) else None
        enc, enc_len = self.enc.run(None, {self.ei[0]: feats[None], self.ei[1]: np.array([feats.shape[1]], dtype=np.int64)})
        T = int(enc_len[0])
        blank, V = c["blank"], c["vocab_size"]
        durations = c["durations"] or [0, 1, 2, 3, 4]
        L, H = c["pred_layers"], c["pred_hidden"]
        s1 = np.zeros((L, 1, H), dtype=np.float32)
        s2 = np.zeros((L, 1, H), dtype=np.float32)
        last, toks, t, emitted = blank, [], 0, 0
        while t < T:
            out = self.dj.run(None, {self.di[0]: enc[:, :, t:t + 1], self.di[1]: np.array([[last]], dtype=np.int32),
                                     self.di[2]: np.array([1], dtype=np.int32), self.di[3]: s1, self.di[4]: s2})
            logits = out[0].reshape(-1)
            pick = logits[:V + 1] if hw is None else hw.boosted(logits[:V + 1])
            tok = int(np.argmax(pick))
            step = durations[int(np.argmax(logits[V + 1:]))] if len(logits) > V + 1 else 0
            if tok != blank:
                toks.append(tok)
                if hw is not None:
                    hw.emitted(tok)
                last = tok
                s1, s2 = out[2], out[3]
                emitted += 1
            if step > 0:
                t += step
                emitted = 0
            elif tok == blank or emitted >= 10:
                t += 1
                emitted = 0
        return "".join(self.vocab[i] for i in toks).replace("▁", " ").strip()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", required=True)
    ap.add_argument("--wavdir", required=True)
    ap.add_argument("--tsv", required=True)
    ap.add_argument("--ids", required=True)
    ap.add_argument("--int8", action="store_true")
    ap.add_argument("--nemo", default=None)
    ap.add_argument("--out", required=True)
    a = ap.parse_args()
    refs = {}
    with open(a.tsv, encoding="utf-8") as f:
        for r in csv.reader(f, delimiter="\t", quoting=csv.QUOTE_NONE):
            if len(r) >= 3:
                refs.setdefault(r[1], r[2])
    names = [l.strip() for l in open(a.ids) if l.strip() and l.strip() in refs]
    feat = Features(a.dir)
    model = Parakeet(a.dir, a.int8)
    nemo = None
    if a.nemo:
        import torch
        import nemo.collections.asr as nemo_asr
        nemo = nemo_asr.models.ASRModel.from_pretrained(a.nemo)
        nemo.eval()
        if hasattr(nemo, "ctc_decoder"):
            nemo.change_decoding_strategy(decoder_type="rnnt")
        nemo.preprocessor.featurizer.dither = 0.0
        x, _ = sf.read(os.path.join(a.wavdir, names[0]), dtype="float32")
        with torch.inference_mode():
            nf, nl = nemo.preprocessor(input_signal=torch.from_numpy(x)[None], length=torch.tensor([len(x)]))
        mine = feat(x)
        nf = nf[0, :, :int(nl[0])].numpy()
        k = min(nf.shape[1], mine.shape[1])
        print(f"features: NeMo {nf.shape} mine {mine.shape} max abs diff {np.abs(nf[:, :k] - mine[:, :k]).max():.5f}", flush=True)
    e = r = en = 0
    per = []
    t0 = time.time()
    for i, name in enumerate(names, 1):
        x, sr = sf.read(os.path.join(a.wavdir, name), dtype="float32")
        t = time.time()
        fx = feat(x)
        hyp = model(fx)
        sec = time.time() - t
        split_same = None
        if model.split is not None:
            t2 = time.time()
            hs = model.split_decode(fx)
            split_same = hs == hyp
            split_sec = time.time() - t2
        nr, nh = norm(refs[name]), norm(hyp)
        d = edits(nr, nh)
        e += d
        r += len(nr)
        row = {"file": name, "ref": refs[name], "hyp": hyp, "cer": round(d / max(1, len(nr)), 3), "sec": round(sec, 2),
               "audio_sec": round(len(x) / 16000, 1)}
        line = f"  [app pipeline{' int8' if a.int8 else ''}] {i}/{len(names)}  CER so far {e / max(1, r) * 100:.1f}%  {sec:.2f} s for {len(x) / 16000:.1f} s"
        if split_same is not None:
            row["split_same"] = split_same
            row["split_sec"] = round(split_sec, 2)
            line += f"  | split: same={split_same} {split_sec:.2f} s ({model.split_calls} prediction runs)"
        if nemo is not None:
            out = nemo.transcribe([os.path.join(a.wavdir, name)], batch_size=1, verbose=False)
            if isinstance(out, tuple):
                out = out[0]
            nh2 = out[0].text if hasattr(out[0], "text") else str(out[0])
            en += edits(nr, norm(nh2))
            row["nemo"] = nh2
            line += f"  | NeMo CER so far {en / max(1, r) * 100:.1f}%  same={nh == norm(nh2)}"
        per.append(row)
        print(line + f"  | {hyp[:30]}", flush=True)
    if any("split_same" in p for p in per):
        diff = [p["file"] for p in per if p.get("split_same") is False]
        print(f"split decoder: {len(per) - len(diff)}/{len(per)} identical to decoder_joint", flush=True)
        if diff and os.environ.get("REQUIRE_SPLIT_SAME"):
            raise SystemExit(f"split decoder differs on {diff}")
    res = {"cer": e / max(1, r), "nemo_cer": (en / max(1, r)) if nemo is not None else None, "sec": time.time() - t0,
           "audio_sec": sum(p["audio_sec"] for p in per), "per": per}
    json.dump(res, open(a.out, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    print(f"app pipeline{' int8' if a.int8 else ''}: CER {res['cer'] * 100:.1f}%"
          + (f" (NeMo {res['nemo_cer'] * 100:.1f}%)" if nemo is not None else "")
          + f", {res['sec']:.0f} s for {res['audio_sec']:.0f} s of audio", flush=True)


if __name__ == "__main__":
    main()
