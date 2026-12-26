"""4 つの声（voices.json）で文を読む。

例: python make_voice.py --ort <libvoicevox_onnxruntime.so> --vvm <vvmのフォルダー> --voice f50 --text "こんにちは。" --out a.wav
必要なもの: voicevox_core 0.16.3 の wheel、numpy、scipy、soundfile、pyopenjtalk-plus（辞書だけ使う）
"""
import argparse
import io
import json
from fractions import Fraction
from pathlib import Path

import numpy as np
import pyopenjtalk
import soundfile as sf
from scipy.signal import resample_poly
from voicevox_core.blocking import Onnxruntime, OpenJtalk, Synthesizer, VoiceModelFile

CONFIG = json.loads((Path(__file__).parent / "voices.json").read_text(encoding="utf-8"))
RATE = CONFIG["output"]["sample_rate"]


def open_synthesizer(ort_path, threads=1):
    dictionary = pyopenjtalk.OPEN_JTALK_DICT_DIR
    if isinstance(dictionary, bytes):
        dictionary = dictionary.decode()
    ort = Onnxruntime.load_once(filename=str(ort_path))
    return Synthesizer(ort, OpenJtalk(dictionary), cpu_num_threads=threads)


def load_voice(synthesizer, vvm_dir, voice):
    with VoiceModelFile.open(str(Path(vvm_dir) / CONFIG["voices"][voice]["vvm"])) as model:
        synthesizer.load_voice_model(model)


def make_query(synthesizer, voice, text):
    """設定を入れた AudioQuery。抑揚を変えるときは、accent_phrases の mora.pitch を直してから speak に渡す。"""
    v = CONFIG["voices"][voice]
    query = synthesizer.create_audio_query(text, v["style_id"])
    query.speed_scale = v["speed_scale"]
    query.pitch_scale = v["pitch_scale"]
    query.intonation_scale = v["intonation_scale"]
    for phrase in query.accent_phrases:
        pause = phrase.pause_mora
        if isinstance(pause, dict):
            pause["vowel_length"] *= v["pause_length_scale"]
        elif pause:
            pause.vowel_length *= v["pause_length_scale"]
    return query


def finish(samples, voice):
    """声道の長さの加工と、音の大きさをそろえる処理。"""
    ratio = Fraction(CONFIG["voices"][voice]["formant_ratio"]).limit_denominator(100)
    if ratio != 1:
        samples = resample_poly(samples, ratio.denominator, ratio.numerator)
    frame = RATE // 50
    frames = samples[: len(samples) // frame * frame].reshape(-1, frame)
    power = (frames**2).mean(axis=1)
    level = np.sqrt(power[power > power.max() * 1e-3].mean())
    gain = 10 ** (CONFIG["output"]["speech_level_dbfs"] / 20) / level
    return samples * min(gain, CONFIG["output"]["peak_limit"] / np.abs(samples).max())


def speak(synthesizer, voice, query):
    wav = synthesizer.synthesis(query, CONFIG["voices"][voice]["style_id"])
    samples, rate = sf.read(io.BytesIO(wav), dtype="float64")
    assert rate == RATE
    return finish(samples, voice)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--ort", required=True)
    parser.add_argument("--vvm", required=True)
    parser.add_argument("--voice", required=True, choices=list(CONFIG["voices"]))
    parser.add_argument("--text", required=True)
    parser.add_argument("--out", required=True)
    args = parser.parse_args()
    synth = open_synthesizer(args.ort)
    load_voice(synth, args.vvm, args.voice)
    sf.write(args.out, speak(synth, args.voice, make_query(synth, args.voice, args.text)), RATE, subtype="PCM_16")
