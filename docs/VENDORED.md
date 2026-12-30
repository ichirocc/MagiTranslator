# C++ libraries the Rust was written after

The app's native code is `rtranslator-native` (Rust) only. Parts of it reproduce the arithmetic of these C++ libraries.
Their source was in `app/src/main/cpp` until magi.657, last built in the app on 2026-12-01; it is taken from upstream, or
from the git history, when a comparison is needed. Their licences are in `rtranslator-native/licenses/`.

| Library | Rust | Upstream | Commit | Licence |
|---|---|---|---|---|
| bergamot translator (text handling, service) | `rtranslator-native/src/bergamot` | https://github.com/niedev/bergamot-translator | `2e059c32c4a4238811d3eb1b8ea3feec87b3faca` | `bergamot-translator-LICENSE.txt` |
| marian-dev (the translation model) | `rtranslator-native/src/marian` | https://github.com/niedev/marian-dev | `2781d735d4a10dca876d61be587afdab2726293c` | `marian-LICENSE.txt` |
| ssplit-cpp (sentence splitting) | `rtranslator-native/src/bergamot/ssplit.rs` | https://github.com/niedev/ssplit-cpp | `33db900f52e0411ada00c90b5a2d1b39e90f6e1a` | `ssplit-cpp-LICENSE.txt` |
| fastText (language detection) | `rtranslator-native/src/fasttext.rs` | https://github.com/niedev/fastText | `1142dc4c4ecbc19cc16eee5cdd28472e689267e6` | `fastText-LICENSE.txt` |
| SentencePiece (with darts-clone) | `rtranslator-native/src/sentencepiece` | https://github.com/niedev/sentencepiece | `d4fd0d230394f9ba3a6544fdcf61aef08c08d716` | `sentencepiece-LICENSE.txt` |
| llama.cpp (PLaMo) | `rtranslator-native/src/plamo` | https://github.com/ggml-org/llama.cpp, as shipped in the PyPI sdist `llama_cpp_python-0.3.38.tar.gz` (sha256 `0570c973…1e23f`) | `f5e6915c2` | `llama.cpp-LICENSE.txt` |
