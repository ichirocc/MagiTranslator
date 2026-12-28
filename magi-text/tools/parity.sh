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

# compare <lines> [the user's files dir]: the lines through both sides
compare() {
    if [ $# -gt 1 ]; then
        mkdir -p "$work/merged"
        java -Dfile.encoding=UTF-8 -cp "$work" nie.translator.rtranslator.jane.Parity "$1" "$work/java.tsv" "$2" "$work/merged"
        "$here/../target/release/examples/parity" "$1" "$work/rust.tsv" "$work/merged"
    else
        java -Dfile.encoding=UTF-8 -cp "$work" nie.translator.rtranslator.jane.Parity "$1" "$work/java.tsv" &
        "$here/../target/release/examples/parity" "$1" "$work/rust.tsv"
        wait $!
    fi
    echo "$(wc -l < "$1") lines"
    diff "$work/java.tsv" "$work/rust.tsv" > "$work/diff" || true
    grep '^[<>]' "$work/diff" | grep -v 'phrvi.*[てで]くださ\(る\|った\)。\?	' >> "$work/left" || true
}
: > "$work/left"
compare "$work/in.tsv"

# the dictionaries as a user may have changed them in the settings: a row changed, removed, added, a spelling of
# another row, a pattern that cannot be read
mkdir -p "$work/user/user_dict/overlay"
row() { grep -v '^#' "$android/app/src/main/resources/jane/$1.tsv" | sed -n "$2p"; }
{
    printf '+%s\n' "$(row asr_care_fix 1 | cut -f1)	直した言葉"
    printf -- '-%s\n' "$(row asr_care_fix 2 | cut -f1)" "$(row asr_care_fix 40 | cut -f1)"
    printf '+(食事)を(お願い)	$2$1\n+(壊れた	x\n+です。	でした。\n'
} > "$work/user/user_dict/overlay/asr_care_fix.tsv"
{
    printf '+%s	पानी	nước	-	-	-\n' "$(row hint_words 1 | cut -f1)"
    printf '+お茶|水|薬|利用者さん	चिया	trà	-	-	-\n+-	-	-	お水	पानी|औषधि	nước|thuốc\n'
} > "$work/user/user_dict/overlay/hint_words.tsv"
grep '^heard\|^own' "$work/in.tsv" > "$work/changed.tsv"
compare "$work/changed.tsv" "$work/user"
cat "$work/left"
[ ! -s "$work/left" ]
