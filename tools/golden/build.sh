#!/bin/sh
# Compiles the app's plain-Java translation classes and Golden.java into $1. From the repository's root.
set -e
J=app/src/main/java/nie/translator/rtranslator
mkdir -p "$1" && cp -r app/src/main/resources/. "$1"/
javac -source 11 -nowarn -encoding UTF-8 -d "$1" $J/jane/*.java $J/jane/ir/*.java $J/jane/text/*.java $J/plamo/*.java \
  $J/tools/NativeLibs.java $J/voice_translation/neural_networks/translation/NanoViCheck.java tools/golden/Golden.java
