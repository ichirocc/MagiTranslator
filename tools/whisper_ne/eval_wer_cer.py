#!/usr/bin/env python3
"""Mini WER/CER evaluation for the Nepali Whisper swap (SPEC §11.3-1).

    python eval_wer_cer.py --wavdir fleurs/wav --tsv fleurs/test.tsv --onnx-dir out_int8 \
        --allowed ../../app/src/main/res/raw/whisper_ne_allowed_tokens.bin --out results.json

Systems (same utterances for all):
  hf_base   openai/whisper-small, HF generate, language=ne, task=transcribe, greedy
  hf_ne     ilprl/Whisper-Small-Nepali-ASR-OSLR54, HF generate, same settings
  onnx_raw  exported split ONNX, app decoding loop (one token/step, plain argmax, no prompt)
  onnx_app  exported split ONNX, app loop + Recognizer.constrainedLogits (allowed-token bitset,
            repetition penalty 1.2, no-repeat 3-gram) + <|startofprev|> NE_PROMPT_IDS prefix
Not reproduced: dual-hypothesis keep-best, no-speech rejection, VAD/recorder, the ONNX detokenizer
(text is decoded with the HF tokenizer; contract equivalence is checked by verify_contract.py).

Normalization: Unicode NFC, Devanagari digits -> ASCII, drop all Unicode punctuation (category P*, includes danda U+0964/U+0965),
casefold, collapse whitespace. WER = word edit distance / ref words, CER = char edit distance
(spaces excluded) / ref chars, both corpus-level (sum of edits / sum of ref length).

Additional fields (wer/cer above are unchanged and stay the headline numbers):
  wer_norm / cer_norm  same scoring after spelling-variant normalisation only (norm_spelling): the above plus
                       ZWJ/ZWNJ/BOM removed, nukta U+093C dropped (also from the precomposed letters),
                       chandrabindu U+0901 -> anusvara U+0902. None when the references are empty after this.
                       No word is replaced: app/src/main/resources/jane/ne_word_fix.tsv swaps Hindi words for
                       Nepali ones (a vocabulary change, not a spelling variant) and is NOT applied here.
  hindi                share of words that are Hindi-only function forms (hindi_markers.tsv, rows with use=1),
                       for the hypotheses and for the references, and the count of marker words in a hypothesis
                       beyond what its own reference holds. The table is NOT verified by a native speaker.

Rescore stored hypotheses without any model or audio (pure Python, prints the table, writes only with --out):
    python eval_wer_cer.py --rescore results_fleurs_ne15.json [--out rescored.json]
"""
import argparse
import csv
import json
import os
import time
import unicodedata

try:
    import numpy as np
except ImportError:  # scoring and --rescore are pure Python; only the ONNX decoding needs numpy
    np = None

EOS, SOT, TRANSCRIBE, NOTS, SOP = 50257, 50258, 50359, 50363, 50361
NE_PROMPT_IDS = [48449, 8485, 101, 21981, 3941, 103, 17937, 46758, 31881, 8485, 105, 33926, 46758,
                 27099, 3941, 249, 8703, 223, 8703, 97]  # Recognizer.java NE_PROMPT_IDS
REP_PENALTY, NGRAM = 1.2, 3
MAX_TOKENS_PER_SECOND, MAX_TOKENS = 30, 445


DEV_DIGITS = {0x0966 + i: str(i) for i in range(10)}


def norm(s):
    s = unicodedata.normalize("NFC", s)
    s = s.translate(DEV_DIGITS)  # FLEURS refs mix ASCII and Devanagari digits
    s = "".join(" " if unicodedata.category(c).startswith("P") else c for c in s)
    return " ".join(s.casefold().split())


ZERO_WIDTH = {0x200C: None, 0x200D: None, 0xFEFF: None}  # ZWNJ, ZWJ, BOM
NUKTA, CHANDRABINDU, ANUSVARA = "\u093c", "\u0901", "\u0902"
MARKERS_TSV = os.path.join(os.path.dirname(os.path.abspath(__file__)), "hindi_markers.tsv")


def norm_spelling(s):
    """norm() plus spelling variants only: zero-width joiners, nukta, chandrabindu vs anusvara. No word changes."""
    # NFD first: NFC keeps the nukta inside the precomposed U+0929 / U+0931 / U+0934, where it could not be dropped
    s = unicodedata.normalize("NFD", s).translate(ZERO_WIDTH).replace(NUKTA, "")
    return norm(s).replace(CHANDRABINDU, ANUSVARA)


def load_markers(path=MARKERS_TSV):
    """hindi_markers.tsv: form TAB nepali TAB use TAB verified TAB comment. Only rows with use == 1 count."""
    out = set()
    with open(path, encoding="utf-8") as f:
        for n, line in enumerate(f, 1):
            line = line.rstrip("\r\n")
            if not line or line.startswith("#"):
                continue
            c = line.split("\t")
            if len(c) != 5 or c[2] not in ("0", "1") or not c[0].strip():
                raise ValueError(f"{path}:{n}: expected form, nepali, use (0/1), verified, comment")
            w = norm_spelling(c[0])
            if not w or " " in w:
                raise ValueError(f"{path}:{n}: the form must be one word")
            if c[2] == "1":
                out.add(w)
    return frozenset(out)


def hindi_forms(pairs, markers):
    """Marker words among all words, hypotheses and references, compared in norm_spelling form."""
    hw = hm = rw = rm = extra = 0
    for ref, hyp in pairs:
        r, h = norm_spelling(ref).split(), norm_spelling(hyp).split()
        rc, hc = {}, {}
        for words, cnt in ((r, rc), (h, hc)):
            for w in words:
                if w in markers:
                    cnt[w] = cnt.get(w, 0) + 1
        hw += len(h); hm += sum(hc.values())
        rw += len(r); rm += sum(rc.values())
        extra += sum(max(0, v - rc.get(w, 0)) for w, v in hc.items())  # per utterance, not netted across them
    return {"hyp_words": hw, "hyp_markers": hm, "hyp_ratio": hm / hw if hw else 0.0,
            "ref_words": rw, "ref_markers": rm, "ref_ratio": rm / rw if rw else 0.0,
            "extra_markers": extra, "marker_forms": len(markers), "markers_verified": False}


def ed(a, b):
    prev = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        cur = [i]
        for j, y in enumerate(b, 1):
            cur.append(min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (x != y)))
        prev = cur
    return prev[-1]


def _edits(pairs, normalise):
    we = wn = ce = cn = 0
    for ref, hyp in pairs:
        r, h = normalise(ref), normalise(hyp)
        we += ed(r.split(), h.split()); wn += len(r.split())
        rc, hc = r.replace(" ", ""), h.replace(" ", "")
        ce += ed(list(rc), list(hc)); cn += len(rc)
    return we, ce, wn, cn


def score(pairs, markers=None):
    """wer / cer / ref_words / ref_chars are the raw numbers (norm), unchanged; the other keys are additions."""
    pairs = list(pairs)
    we, ce, wn, cn = _edits(pairs, norm)
    we_n, ce_n, wn_n, cn_n = _edits(pairs, norm_spelling)
    # the raw pair divides as before (no reference text at all still raises ZeroDivisionError); the normalised pair is
    # None when the references hold nothing but zero-width characters or nukta, so the raw numbers are still returned
    return {"wer": we / wn, "cer": ce / cn, "ref_words": wn, "ref_chars": cn,
            "wer_norm": we_n / wn_n if wn_n else None, "cer_norm": ce_n / cn_n if cn_n else None,
            "ref_words_norm": wn_n, "ref_chars_norm": cn_n,
            "hindi": hindi_forms(pairs, load_markers() if markers is None else markers)}


def extra_lines(systems):
    """Printed after the unchanged WER/CER lines."""
    out = []
    for k, v in systems.items():
        h = v["hindi"]
        pct = ["   n/a " if x is None else f"{x*100:6.2f}%" for x in (v["wer_norm"], v["cer_norm"])]
        out.append(f"{k:9s} norm WER {pct[0]}  CER {pct[1]}  "
                   f"Hindi forms hyp {h['hyp_ratio']*100:5.2f}% ({h['hyp_markers']}/{h['hyp_words']})  "
                   f"ref {h['ref_ratio']*100:5.2f}% ({h['ref_markers']}/{h['ref_words']})  "
                   f"not in ref {h['extra_markers']}")
    if out:
        out.append("norm = spelling variants only; Hindi-form table (hindi_markers.tsv) is not verified by a native speaker")
    return out


def rescore(path, out=None):
    """Recompute every stored system from its hypotheses: no model, no audio. The input file is not modified."""
    with open(path, encoding="utf-8") as f:
        res = json.load(f)
    markers = load_markers()
    for v in res["systems"].values():
        if len(v["hyps"]) != len(res["refs"]):
            raise SystemExit(f"{path}: a system has {len(v['hyps'])} hypotheses for {len(res['refs'])} references")
        v.update(score(zip(res["refs"], v["hyps"]), markers))
    if out:
        with open(out, "w", encoding="utf-8") as f:
            json.dump(res, f, ensure_ascii=False, indent=1)
    for k, v in res["systems"].items():
        print(f"{k:9s} WER {v['wer']*100:6.2f}%  CER {v['cer']*100:6.2f}%")
    print("\n".join(extra_lines(res["systems"])))
    return res


def load_allowed(path):
    bits = np.frombuffer(open(path, "rb").read(), np.uint8)
    return np.unpackbits(bits, bitorder="little").astype(bool)  # bit i of byte i>>3 = (1 << (i & 7))


def constrained(raw, allowed, generated):
    """Port of Recognizer.constrainedLogits (languageCode == "ne")."""
    lg = raw.copy()
    ok = np.zeros(lg.shape[0], bool)
    n = min(len(allowed), lg.shape[0])
    ok[:n] = allowed[:n]
    ok[EOS] = True
    lg[~ok] = -np.inf
    start = min(3, len(generated))
    seen = set()
    for t in generated[start:]:
        if 0 <= t < lg.shape[0] and t != EOS and t not in seen:
            seen.add(t)
            lg[t] = lg[t] / REP_PENALTY if lg[t] > 0 else lg[t] * REP_PENALTY
    L = len(generated)
    if L - start >= NGRAM - 1:
        tail = generated[L - (NGRAM - 1):]
        for k in range(start, L - NGRAM + 1):
            if generated[k:k + NGRAM - 1] == tail:
                b = generated[k + NGRAM - 1]
                if 0 <= b < lg.shape[0] and b != EOS:
                    lg[b] = -np.inf
    return lg


class Onnx:
    def __init__(self, d):
        import onnxruntime as ort
        from onnxruntime_extensions import get_library_path
        def s(n):
            so = ort.SessionOptions()
            so.register_custom_ops_library(get_library_path())
            so.intra_op_num_threads = 4
            return ort.InferenceSession(os.path.join(d, n), so, providers=["CPUExecutionProvider"])
        self.init, self.enc = s("Whisper_initializer.onnx"), s("Whisper_encoder.onnx")
        self.c1, self.dec = s("Whisper_cache_initializer.onnx"), s("Whisper_decoder.onnx")
        self.L = sum(1 for o in self.c1.get_outputs()) // 2

    def decode(self, audio, lang_id, allowed=None, prompt=False):
        """Mirrors the Recognizer.java batch-1 loop (j, prefixLen, firstRecordedStep, maxTokens)."""
        feat = self.init.run(None, {"audio_pcm": audio[None, :]})[0]
        enc = self.enc.run(None, {"input_features": feat})[0]
        cross = dict(zip([o.name for o in self.c1.get_outputs()], self.c1.run(None, {"encoder_hidden_states": enc})))
        prefix = [SOT, lang_id, TRANSCRIBE, NOTS]
        if prompt:
            prefix = [SOP] + NE_PROMPT_IDS + prefix
        P = len(prefix)
        first_rec = P - 3
        max_tokens = min(int(len(audio) // 16000) * MAX_TOKENS_PER_SECOND, MAX_TOKENS)
        past = {f"present.{k}.decoder.{kv}": np.zeros((1, 12, 0, 64), np.float32)
                for k in range(self.L) for kv in ("key", "value")}
        out, j, mx = [], 1, -1
        while mx != EOS:
            ids = prefix[j - 1] if j <= P else mx
            feed = {"input_ids": np.array([[ids]], np.int64)}
            for k in range(self.L):
                for kv in ("key", "value"):
                    feed[f"past_key_values.{k}.decoder.{kv}"] = past[f"present.{k}.decoder.{kv}"]
                    feed[f"past_key_values.{k}.encoder.{kv}"] = cross[f"present.{k}.encoder.{kv}"]
            past = dict(zip([o.name for o in self.dec.get_outputs()], self.dec.run(None, feed)))
            raw = past["logits"][0, 0]
            lg = constrained(raw, allowed, out) if (allowed is not None and j >= P) else raw
            mx = int(np.argmax(lg))
            if j >= first_rec:
                out.append(mx)
            if j >= max_tokens + (P - 4):
                mx = EOS
            if j < P and mx == EOS:
                mx = -1
            j += 1
        # completeOutput layout: 3 prefix-step predictions, content..., EOS
        return [t for t in out[3:] if t != EOS and t >= 0]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--wavdir")
    ap.add_argument("--tsv")
    ap.add_argument("--onnx-dir")
    ap.add_argument("--allowed")
    ap.add_argument("--n", type=int, default=30)
    ap.add_argument("--out")
    ap.add_argument("--systems", default="hf_base,hf_ne,onnx_raw,onnx_app")
    ap.add_argument("--rescore", metavar="JSON",
                    help="rescore the hypotheses stored in a results file (no model, no audio); writes only with --out")
    a = ap.parse_args()
    if a.rescore:
        rescore(a.rescore, a.out)
        return
    missing = [f for f, v in (("--wavdir", a.wavdir), ("--tsv", a.tsv), ("--onnx-dir", a.onnx_dir),
                              ("--allowed", a.allowed)) if v is None]
    if missing:
        ap.error("the following arguments are required: " + ", ".join(missing))
    a.out = a.out or "results.json"

    import soundfile as sf
    import torch
    from transformers import WhisperForConditionalGeneration, WhisperProcessor
    torch.set_num_threads(4)

    refs = {r[1]: r[2] for r in csv.reader(open(a.tsv, encoding="utf-8"), delimiter="\t", quoting=csv.QUOTE_NONE)}
    files = sorted(f for f in os.listdir(a.wavdir) if f.endswith(".wav") and f in refs)[:a.n]
    audio = {}
    for f in files:
        x, sr = sf.read(os.path.join(a.wavdir, f), dtype="float32")
        assert sr == 16000 and x.ndim == 1, f
        audio[f] = x
    res = {"files": files, "refs": [refs[f] for f in files], "systems": {}}
    if os.path.exists(a.out):
        # earlier systems are kept only when they were scored on these same files and references: loading the old
        # file whole scored new hypotheses against its references (another TSV or --n), out of step with the files
        old = json.load(open(a.out, encoding="utf-8"))
        if old.get("files") != res["files"] or old.get("refs") != res["refs"]:
            raise SystemExit(f"{a.out} holds results for other inputs; choose another --out")
        res["systems"] = old.get("systems", {})
    want = a.systems.split(",")
    ne_proc = WhisperProcessor.from_pretrained("ilprl/Whisper-Small-Nepali-ASR-OSLR54")
    tok = ne_proc.tokenizer
    lang_id = tok.convert_tokens_to_ids("<|ne|>")

    for name, mid in (("hf_base", "openai/whisper-small"), ("hf_ne", "ilprl/Whisper-Small-Nepali-ASR-OSLR54")):
        if name not in want:
            continue
        proc = WhisperProcessor.from_pretrained(mid)
        model = WhisperForConditionalGeneration.from_pretrained(mid).eval()
        if mid != "openai/whisper-small":  # fine-tunes often ship an outdated generation_config
            from transformers import GenerationConfig
            model.generation_config = GenerationConfig.from_pretrained("openai/whisper-small")
        hyps, t0 = [], time.time()
        for f in files:
            feat = proc.feature_extractor(audio[f], sampling_rate=16000, return_tensors="pt").input_features
            with torch.no_grad():
                ids = model.generate(feat, language="ne", task="transcribe", num_beams=1, do_sample=False,
                                     max_new_tokens=440)
            hyps.append(proc.tokenizer.decode(ids[0], skip_special_tokens=True))
            print(name, f, hyps[-1][:60], flush=True)
        res["systems"][name] = {"hyps": hyps, "sec": time.time() - t0, **score(zip(res["refs"], hyps))}
        json.dump(res, open(a.out, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
        del model

    ox = Onnx(a.onnx_dir)
    allowed = load_allowed(a.allowed)
    for name, kw in (("onnx_raw", {}), ("onnx_app", {"allowed": allowed, "prompt": True})):
        if name not in want:
            continue
        hyps, t0 = [], time.time()
        for f in files:
            hyps.append(tok.decode(ox.decode(audio[f], lang_id, **kw), skip_special_tokens=True))
            print(name, f, hyps[-1][:60], flush=True)
        res["systems"][name] = {"hyps": hyps, "sec": time.time() - t0, **score(zip(res["refs"], hyps))}
        json.dump(res, open(a.out, "w", encoding="utf-8"), ensure_ascii=False, indent=1)

    for k, v in res["systems"].items():
        print(f"{k:9s} WER {v['wer']*100:6.2f}%  CER {v['cer']*100:6.2f}%  ({v['sec']:.0f}s)")
    # systems kept from an older results file have no added fields: only the ones scored with them are listed
    print("\n".join(extra_lines({k: v for k, v in res["systems"].items() if "hindi" in v})))


if __name__ == "__main__":
    main()
