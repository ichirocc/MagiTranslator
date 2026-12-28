#!/bin/sh
# The same lines (tools/corpus.py, about half a million) through the app's Java and through Rust: parity.sh.
# Prints what differs and fails on it. JDK 17 or later, Rust, Python 3; a few minutes on four cores.
# Left out on purpose: JaRequests.KIND (テーブル拭きを手伝ってくださる -> ご本人が…, src/rewrite/requests.rs).
set -eu
here=$(cd "$(dirname "$0")" && pwd)
android=$(cd "$here/../.." && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
java=$android/app/src/main/java
cp -r "$android/app/src/main/resources/." "$work/"
javac -nowarn -encoding UTF-8 -d "$work" -sourcepath "$java" "$here/Parity.java" \
    $(find "$java/nie/translator/rtranslator/jane" -name '*.java')
(cd "$here/.." && cargo build --release --locked --example parity)
(cd "$android" && python3 "$here/corpus.py" "$work/in.tsv")
java -Dfile.encoding=UTF-8 -cp "$work" nie.translator.rtranslator.jane.Parity "$work/in.tsv" "$work/java.tsv" &
"$here/../target/release/examples/parity" "$work/in.tsv" "$work/rust.tsv"
wait $!
echo "$(wc -l < "$work/in.tsv") lines"
diff "$work/java.tsv" "$work/rust.tsv" > "$work/diff" || true
grep '^[<>]' "$work/diff" | grep -v 'phrvi.*[てで]くださ\(る\|った\)。\?	' | tee "$work/left"
[ ! -s "$work/left" ]
