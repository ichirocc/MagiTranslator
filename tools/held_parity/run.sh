#!/bin/sh
# HeldPart.java beside flow::held with made-up conversations: tools/held_parity/run.sh [EVENTS], from the repository's root
set -e
(cd rtranslator-native && cargo build --release --lib --features jni)
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
javac -encoding UTF-8 -d "$out" -sourcepath app/src/main/java tools/held_parity/HeldHarness.java
java -cp "$out:app/src/main/resources" nie.translator.rtranslator.voice_translation.neural_networks.voice.HeldHarness "$PWD/rtranslator-native/target/release/librtranslator_native.so" "${1:-1000000}"
