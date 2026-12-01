#!/usr/bin/env bash
# Runs the Rust engines' benchmark on the phone over adb (Pixel 10 Pro XL), thread counts 4 / 5 / 6, workers
# pinned to the performance cores and not pinned. Writes one JSON line per configuration to device_bench.jsonl.
#
# Usage: tools/device_bench.sh MODEL_DIR_ON_PHONE
#   MODEL_DIR_ON_PHONE holds the models (e.g. /sdcard/Android/data/nie.translator.rtranslator/files):
#   plamo-*.gguf (the main path) and Whisper_encoder.onnx (synthetic 30 s input); other .onnx models only
#   with an onnx_check input dump next to them (<name>.in.bin). The benchmark binary comes from the CI artifact "device-bench" (same directory as this script).
set -euo pipefail
dir=${1:?model directory on the phone}
here=$(cd "$(dirname "$0")" && pwd)
bin="$here/device_bench"
[ -f "$bin" ] || bin="$here/../dist-bench/device_bench"
adb push "$bin" /data/local/tmp/device_bench >/dev/null
adb shell chmod 755 /data/local/tmp/device_bench
args=""
for f in $(adb shell "ls $dir/*.gguf 2>/dev/null" | tr -d '\r'); do args="$args --plamo $f"; done
for f in $(adb shell "ls $dir/*.onnx 2>/dev/null" | tr -d '\r'); do
  in="${f%.onnx}.in.bin"
  if adb shell "[ -f $in ]"; then args="$args --onnx $f $in"
  elif [ "$(basename "$f")" = Whisper_encoder.onnx ]; then args="$args --onnx $f -"   # synthetic 30 s input
  fi
done
[ -n "$args" ] || { echo "no models found in $dir"; exit 1; }
out=device_bench.jsonl
: > "$out"
for pin in 1 0; do
  for t in 4 5 6; do
    env=""; [ "$pin" = 0 ] && env="RTRANSLATOR_NO_PIN=1"
    echo "threads=$t pinned=$pin ..."
    adb shell "$env /data/local/tmp/device_bench --threads $t --runs 5 --tokens 48 $args" | tr -d '\r' | tail -1 >> "$out"
    sleep 30   # cool down between configurations
  done
done
echo "results in $out"
