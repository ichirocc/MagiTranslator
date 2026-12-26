"""アプリの聞き取りモデル（Parakeet_ja_v5）に抑揚の見本を聞かせ、地域ごとの読みの誤りを数える。

例: python listen_v5.py --model <Parakeet_ja_v5.zip を開いた Parakeet_ja> --accents <出力先> [--snr -3 --seed 100]
必要なもの: numpy、scipy、soundfile、onnxruntime、pyopenjtalk-plus。名前や言葉の後押し（Hotwords）と直しの表は使わない
"""
import argparse, json, re, sys
from collections import Counter
from pathlib import Path
import numpy as np, onnxruntime as ort, pyopenjtalk, soundfile as sf
from scipy.signal import resample_poly
from accents import TEXTS
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "parakeet_ja"))
import reference_decode as ref


def load(d):
    s = lambda n: ort.InferenceSession(str(d / f"{n}.int8.onnx"), providers=["CPUExecutionProvider"])
    m = ref.Parakeet.__new__(ref.Parakeet)      # v5 には decoder_joint が無いので、分けた形だけを読む
    m.enc, m.split = s("encoder"), (s("decoder"), s("joint"))
    m.c = json.loads((d / "config.json").read_text())
    m.vocab = (d / "vocab.txt").read_text(encoding="utf-8").split("\n")
    m.ei = [i.name for i in m.enc.get_inputs()]
    return m, ref.Features(str(d))


def pink(n, rng):
    f = np.fft.rfft(rng.standard_normal(n))
    y = np.fft.irfft(f / np.sqrt(np.maximum(np.arange(len(f)), 1)), n)
    return y / np.sqrt((y ** 2).mean())


def yomi(t):
    return re.sub("[^ァ-ヶー]", "", pyopenjtalk.g2p(re.sub("[。、？?]", "", t), kana=True))


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--model", required=True, type=Path)
    ap.add_argument("--accents", required=True, type=Path)
    ap.add_argument("--snr", type=float)
    ap.add_argument("--seed", type=int, default=0)
    a = ap.parse_args()
    model, features = load(a.model)
    err, total = Counter(), Counter()
    for f in sorted(a.accents.glob("[fm]*/*.wav")):
        region, no = f.stem.split("_")
        x, sr = sf.read(f)
        assert sr == 24000
        x = resample_poly(x, 2, 3)
        if a.snr is not None:                   # 同じ文には、どの声と地域でも同じ雑音
            level = np.sqrt((x[np.abs(x) > .01] ** 2).mean())
            x = x + pink(len(x), np.random.default_rng(int(no) + a.seed)) * level * 10 ** (-a.snr / 20)
        said = model.split_decode(features(x.astype("float32")))
        want, got = yomi(TEXTS[int(no)]), yomi(said)
        e = ref.edits(want, got)
        for k in (f.parent.name, region):
            err[k] += e
            total[k] += len(want)
        print(f"{f.parent.name}/{f.stem}", e, said, sep="\t")
    for k in total:
        print(f"{k}\t{err[k]}/{total[k]}\t{100 * err[k] / total[k]:.1f}%")
