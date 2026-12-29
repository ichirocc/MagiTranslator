#!/bin/bash
# The recorder's automatic mode replayed on made-up scenes. Run from the repository's root; needs java, python3
# (numpy scipy soundfile pyarrow), about 2 GB in /tmp/mic_cut. The sounds are only measured with, never bundled.
set -euo pipefail
D=/tmp/mic_cut; HERE=tools/mic_cut; V=app/src/main/java/nie/translator/rtranslator/voice_translation/neural_networks/voice
mkdir -p $D/scenes $D/out
# speech: FLEURS dev (CC BY 4.0); household sounds: ESC-50 (CC BY-NC 3.0, measuring only)
for l in ja_jp ne_np vi_vn; do [ -d $D/fl/$l ] || { mkdir -p $D/fl/$l; curl -sfL https://huggingface.co/datasets/google/fleurs/resolve/main/data/$l/audio/dev.tar.gz | tar xz -C $D/fl/$l; }; done
[ -f $D/esc.parquet ] || curl -sfL -o $D/esc.parquet https://huggingface.co/datasets/ashraq/esc50/resolve/main/data/train-00000-of-00002-2f1ab7b824ec751f.parquet
# Silero v4 (inputs h, c), as the app's detector has; this faster-whisper wheel carries the file
[ -f $D/silero.onnx ] || { pip download -q --no-deps -d $D/whl faster-whisper==1.0.2; unzip -p $D/whl/*.whl faster_whisper/assets/silero_vad.onnx > $D/silero.onnx; }
[ -f $D/ort.jar ] || curl -sfL -o $D/ort.jar https://repo1.maven.org/maven2/com/microsoft/onnxruntime/onnxruntime/1.17.3/onnxruntime-1.17.3.jar
[ -n "$(ls -A $D/scenes)" ] || python3 $HERE/scenes.py
javac -d $D/out -cp $D/ort.jar $HERE/Sim.java $V/{NoiseGate,HighPass,Voicing,AutoCut}.java
# name : pre-roll ms : wait ms : samples a read : micSteadyCut : microphone sensitivity
java -cp $D/out:$D/ort.jar nie.translator.rtranslator.voice_translation.neural_networks.voice.Sim $D/silero.onnx \
  "${1:-now:1300:1000:1536:0:81,spec:350:500:1536:0:81,steady:1300:1000:1536:1:81}" $D/scenes "${2:-test}" $D/result.tsv
python3 $HERE/score.py $D/result.tsv
