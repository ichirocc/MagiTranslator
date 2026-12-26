"""地域を続けて聞く mp3 を作る。地域の前に「東」などの案内、頭と終わりに合成の印が入る。

例: python make_compare.py --accents <make_accents.py の出力先> --out <出力先>
必要なもの: mark.py と同じもの（ffmpeg、pyopenjtalk-plus、numpy）
"""
import argparse, json, tempfile, wave
from pathlib import Path
import numpy as np
from accents import TEXTS
from mark import SR, decode, mark, notice, rms

HERE = Path(__file__).parent
VOICES = json.loads((HERE / "voices.json").read_text(encoding="utf-8"))["voices"]
SAY = {"東": "ひがし。", "西": "にし。", "南": "みなみ。", "北": "きた。", "上伊那": "かみいな。"}
quiet = lambda s: np.zeros(int(SR * s), np.float32)


def say(text, level):
    x = notice(text)
    return x * (level / rms(x))


def build(accents, out, name, items, credit):
    """items: (案内の言葉, 音声ファイル または None) の列"""
    parts = []
    for label, f in items:
        body = decode(accents / f) if f else quiet(.2)
        parts += [say(label, .07), quiet(.25), body, quiet(.5)]
    x = np.clip(np.concatenate(parts), -1, 1)
    with tempfile.TemporaryDirectory() as t:
        p = Path(t) / f"{name}.wav"
        with wave.open(str(p), "wb") as w:
            w.setnchannels(1); w.setsampwidth(2); w.setframerate(SR)
            w.writeframes((x * 32767).astype("<i2").tobytes())
        print(mark(p, out, credit=credit), f"{len(x) / SR:.0f} 秒")


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--accents", required=True, type=Path)
    ap.add_argument("--out", required=True, type=Path)
    a = ap.parse_args()
    for v, c in VOICES.items():
        items = []
        for n in TEXTS:
            items += [(f"文、{n}。", None)] + [(SAY[r], f"{v}/{r}_{n}.wav") for r in SAY]
        build(a.accents, a.out, f"抑揚の聞きくらべ_{c['label']}", items, c["credit"])
    items = []
    for n in (2, 3, 5):                      # 東と上伊那で高低が違う文だけ
        for v, c in VOICES.items():
            items += [(c["label"].replace("30代", "、さんじゅうだい").replace("50代", "、ごじゅうだい") + "。", None)]
            items += [(SAY[r], f"{v}/{r}_{n}.wav") for r in ("東", "上伊那")]
    build(a.accents, a.out, "東と上伊那の聞きくらべ", items, "、".join(c["credit"] for c in VOICES.values()))
