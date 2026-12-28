# magi-text

The text rules shared by the phone app and the Windows version (ichirocc/MPtranslation `core-rs`):
what is rewritten before and after the translation model, the glossary hints, the number and
negation checks. Pure Rust (fancy-regex, unicode-normalization).

- Began as the Windows version's copy of `app/src/main/java/nie/translator/rtranslator/jane`
  (MPtranslation main 93819ad, magi.565 + the narrowed `ONLY_HERE` of PR 332).
- `src/rules/*.tsv` are written from the Java by `tools/sync_rules.sh` while the Java is still
  the source.
- `use_table` gives a rule, name, glossary or phrase table as the user changed it in the app's settings
  (`DictOverlay`). Not here yet: the surnames and given names (`JapaneseSurnames`) and the tables of `NameHints`.
- `tools/parity.sh` puts every text of the repository (about half a million lines) through both sides
  and fails on a difference; `JaRequests.KIND` is left out of the Rust on purpose,
  and 錠=viên (ja -> vi, 2錠) is in the Rust only.
- `src/rewrite/java_parity.tsv`, `src/check/java_parity.tsv`: the same lines through the Java
  (`tools/Parity.java`) and through Rust; `cargo test` fails on any difference. The kinds of
  Parity.java are the entry points the app will call through JNI.
- The Windows version uses this crate by a git dependency fixed to a commit.
