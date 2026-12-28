"""4つの声 × 5地域 × 5文の抑揚の見本を作り、できた音の高さを測って表と比べる。

例: python make_accents.py --voices ../../voices --ort <libvoicevox_onnxruntime.so> --vvm <vvmのフォルダー> --out ..
必要なもの: voices/make_voice.py と同じもの、praat-parselmouth
"""
import argparse, csv, subprocess, sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import numpy as np
from accents import KANA, P, QUESTION, TEXTS, VOICED

REGIONS = ("東", "西", "南", "北", "上伊那")
PLACE = {"東": "東京", "西": "大阪", "南": "鹿児島市", "北": "弘前", "上伊那": "上伊那"}


def marks(region, no):
    out, phrase = [], 0
    for c in P[region][no]:
        if c in "/|":
            phrase += 1
        else:
            out.append((c, phrase))
    return out


def contour(mk, durs, span):
    """高低の印から、平均からのずれ（高さの自然対数）を作る。文の終わりへ少しずつ下げる。"""
    y, t, total = [], 0, sum(durs)
    for i, (c, ph) in enumerate(mk):
        prev = mk[i - 1][0] if i and mk[i - 1][1] == ph else None
        if c == "H":
            alone = i + 1 == len(mk) or mk[i + 1] != ("H", ph)
            v = max(.40, y[-1][0] - .04) if prev == "H" else .65 if prev == "L" and alone else .55  # 1拍だけ高い所は強める
        elif any(m == ("H", ph) for m in mk[:i]):
            v = -.20 if prev == "H" else -.45
        else:
            v = -.30
        y.append((v, .30 * (.5 - t / total)))
        t += durs[i]
    return [(a + b) * span for a, b in y]


def length(m):
    return (m.consonant_length or 0) + m.vowel_length


def pause(a):
    p = a.pause_mora
    return 0 if not p else p["vowel_length"] if isinstance(p, dict) else p.vowel_length


def set_accent(q, no, region, swap=False):
    from voicevox_core import Mora
    ms = [m for a in q.accent_phrases for m in a.moras]
    pit = np.array([m.pitch for m in ms if m.pitch > 0])
    mean, span = float(pit.mean()), float(np.clip(2.6 * pit.std(), .30, .40))
    mk = marks(region, no)
    assert len(mk) == len(ms), (region, no, len(mk), len(ms))
    for m, v in zip(ms, contour(mk, [length(m) for m in ms], span)):
        if m.vowel == "cl":
            continue
        if (region in VOICED) != swap and m.vowel in "AIUEO":
            m.vowel = m.vowel.lower()
        m.pitch = 0.0 if m.vowel in "AIUEO" else mean + v
    k = QUESTION.get(no, {}).get(region, 0)
    if k:
        q.accent_phrases[-1].moras.append(Mora(
            text="ア", vowel="a", vowel_length=.16 if k > 0 else .12,
            pitch=ms[-1].pitch + (.75 if k > 0 else -.55) * span, consonant=None, consonant_length=None))
    return mk


def measure(x, sr, q, mk, formant):
    """高低が変わる所で、実際の音も 1 半音より大きく動いたか。"""
    import parselmouth
    ms = [m for a in q.accent_phrases for m in a.moras]
    mean = np.exp(np.mean([m.pitch for m in ms if m.pitch > 0]) * 2 ** q.pitch_scale) * formant
    p = parselmouth.Sound(x, sr).to_pitch_ac(.005, mean / 1.8, voicing_threshold=.35, pitch_ceiling=mean * 2)
    t, hz = p.xs(), p.selected_array["frequency"]
    total = q.pre_phoneme_length + q.post_phoneme_length + sum(map(length, ms)) + sum(map(pause, q.accent_phrases))
    k, pos, r = len(x) / sr / total, q.pre_phoneme_length, []
    for a in q.accent_phrases:
        for m in a.moras:
            h = hz[(t >= (pos + (m.consonant_length or 0)) * k) & (t < (pos + length(m)) * k)]
            h = h[h > 0]
            r.append(12 * np.log2(np.median(h)) if len(h) > 2 and m.pitch > 0 else None)
            pos += length(m)
        pos += pause(a)
    ok, bad = 0, []
    for i in range(1, len(mk)):
        if mk[i][1] == mk[i - 1][1] and mk[i][0] != mk[i - 1][0] and r[i] and r[i - 1]:
            g = (r[i] - r[i - 1]) * (1 if mk[i][0] == "H" else -1)
            if g > 1: ok += 1
            else: bad.append((i, round(float(g), 1)))
    v = [z for z in r if z]
    return ok, bad, max(v) - min(v)


def one(args):
    import make_voice as mv, soundfile as sf
    s = mv.open_synthesizer(args.ort)
    mv.load_voice(s, args.vvm, args.voice)
    f = mv.CONFIG["voices"][args.voice]["formant_ratio"]
    (args.out / args.voice).mkdir(parents=True, exist_ok=True)
    for region in REGIONS:
        for no in TEXTS:
            q = mv.make_query(s, args.voice, TEXTS[no])
            mk = set_accent(q, no, region, args.swap_voicing)
            x = mv.speak(s, args.voice, q)
            sf.write(args.out / args.voice / f"{region}_{no}.wav", x, mv.RATE, subtype="PCM_16")
            ok, bad, w = measure(x, mv.RATE, q, mk, f)
            print(args.voice, region, no, ok, len(bad), round(w, 1), round(len(x) / mv.RATE, 2), bad or "", sep="\t")


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    for a in ("--voices", "--vvm", "--out"):
        ap.add_argument(a, required=True, type=Path)
    ap.add_argument("--ort", required=True)
    ap.add_argument("--voice")
    ap.add_argument("--swap-voicing", action="store_true", help="母音をはっきり出す地域を入れ替える（抑揚との切り分け用）")
    args = ap.parse_args()
    sys.path.insert(0, str(args.voices))
    if args.voice:
        one(args)
        sys.exit()
    import json
    V = json.loads((args.voices / "voices.json").read_text(encoding="utf-8"))["voices"]
    run = lambda v: subprocess.run([sys.executable, *sys.argv, "--voice", v], check=True, stdout=subprocess.PIPE, text=True).stdout
    with ThreadPoolExecutor(4) as ex:
        res = "".join(ex.map(run, V))
    (args.out / "measured.tsv").write_text("voice\tregion\tno\tok\tng\trange_semitones\tseconds\tdetail\n" + res, encoding="utf-8")
    with open(args.out / "list.csv", "w", encoding="utf-8", newline="") as h:
        w = csv.writer(h)
        w.writerow(["file", "text", "voice", "region", "note"])
        for v, c in V.items():
            for r in REGIONS:
                for n, x in TEXTS.items():
                    w.writerow([f"{v}/{r}_{n}.wav", x, c["label"], r, f"合成 {c['credit']}。{PLACE[r]}の抑揚に似せたもの"])
