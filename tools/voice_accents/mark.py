#!/usr/bin/env python3
"""合成音声に「合成」の印を付ける。

使い方: python3 mark.py 入力(ファイルかフォルダー) 出力フォルダー [クレジット]
要るもの: ffmpeg、pip install pyopenjtalk-plus numpy

付ける印（音声だけが渡っても分かるように 3 重にする）
  1. 声: 頭に「合成音声です。」、終わりに「合成音声でした。」
  2. ファイル名: 頭に「合成_」
  3. ファイルの情報: 題名、作者、コメントに「合成音声」
元のファイルは変えない。
"""
import re, subprocess, sys
from pathlib import Path
import numpy as np

SR = 48000
EXT = {".wav", ".mp3", ".m4a", ".ogg", ".opus", ".flac"}
NOTE = "合成音声（AI・機械が作った声）。本物の人の録音ではありません。 / SYNTHETIC VOICE, not a human recording"
_cache = {}


def decode(path):
    raw = subprocess.run(["ffmpeg", "-v", "error", "-i", str(path), "-ac", "1", "-ar", str(SR),
                          "-f", "f32le", "-"], check=True, capture_output=True).stdout
    return np.frombuffer(raw, np.float32)


def rms(x):
    """声のある所だけの大きさ"""
    n = SR // 50
    f = np.sqrt((x[: len(x) // n * n].reshape(-1, n) ** 2).mean(1)) if len(x) >= n else np.array([0.0])
    f = f[f > f.max() * 0.1]
    return float(f.mean()) if len(f) else 0.0


def notice(text):
    if text not in _cache:
        import pyopenjtalk
        x, sr = pyopenjtalk.tts(text)
        x = np.asarray(x, np.float64) / 32768
        t = np.arange(int(len(x) * SR / sr)) * sr / SR
        x = np.interp(t, np.arange(len(x)), x).astype(np.float32)
        loud = np.flatnonzero(np.abs(x) > 0.01)
        _cache[text] = x[loud[0]: loud[-1] + SR // 20]
    return _cache[text]


def mark(src, out_dir, stem=None, credit=""):
    src, out_dir = Path(src), Path(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    body = decode(src)
    level = min(max(rms(body), 0.03), 0.2)          # 案内の声を本文と同じ大きさに
    head, tail = (n * (level / rms(n)) for n in (notice("合成音声です。"), notice("合成音声でした。")))
    gap = np.zeros(int(SR * 0.4), np.float32)
    x = np.concatenate([head, gap, body, gap, tail])
    x = x * min(1.0, 0.97 / max(float(np.abs(x).max()), 1e-9))
    name = re.sub(r"^合成_", "", stem or src.stem)
    dst = out_dir / f"合成_{name}.mp3"
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "f32le", "-ar", str(SR), "-ac", "1", "-i", "-",
                    "-c:a", "libmp3lame", "-b:a", "96k", "-id3v2_version", "3",
                    "-metadata", f"title=【合成】{name}", "-metadata", f"artist=合成音声{credit and f'（{credit}）'}",
                    "-metadata", "album=声の見本（合成）", "-metadata", f"comment={NOTE}{credit and f' / {credit}'}", str(dst)],
                   input=x.astype(np.float32).tobytes(), check=True)
    return dst


if __name__ == "__main__":
    if len(sys.argv) not in (3, 4):
        sys.exit(__doc__)
    s = Path(sys.argv[1])
    files = [s] if s.is_file() else sorted(p for p in s.rglob("*") if p.suffix.lower() in EXT)
    for f in files:
        rel = f.parent.relative_to(s) if s.is_dir() else Path()
        print(mark(f, Path(sys.argv[2]) / rel, credit="".join(sys.argv[3:])))
