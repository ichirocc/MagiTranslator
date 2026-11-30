# rtranslator-native in MagiTranslator — status

Pure-Rust replacement of the app's native code (C++ NDK libraries and ONNX Runtime),
bit-exact with arm64 builds, targeting the Pixel 10 Pro XL (Tensor G5, SVE2 + i8mm).
**This directory is not wired into the app build yet**: `app/` still builds the C++ libraries
and uses `onnxruntime-android:1.31.1`. Nothing in the APK changes with this merge.

| Part | Status |
|---|---|
| CacheContainer, SentencePiece (+ `destroyNative`), fastText, DictionaryTranslator, Bergamot/Marian | done, bit-exact vs the C++ code |
| ONNX: NLLB (4 models), Whisper (initializer, encoder, decoder, cache initializers) | done, bit-exact vs arm64 ORT 1.31.1 (cortex-a710 reference), EXTENDED_OPT / NO_OPT, any thread count |
| ONNX ops for MADLAD / HY-MT (MatMulNBits 4/8 bit, RMSNorm, ReduceMean, Tanh, Sigmoid, Sin, Cos, ...) | done per operator, bit-exact |
| MADLAD (encoder, decoder, cache initializer, embed) and HY-MT end to end | done: ORT's EXTENDED rewrites reproduced at load (`src/onnx/fuse.rs`), bit-exact vs arm64 ORT 1.31.1 |
| PLaMo (llama.cpp, `libplamo_engine.so`) | in progress: GGUF reader and tokenizer done (token ids identical to llama.cpp on 6012 lines); embedding / RMSNorm bit-exact; next: i8mm Q4_K/Q6_K matmuls, RoPE, flash attention, SwiGLU (`src/plamo/`, references in `tools/plamo/`) |
| `ai.onnxruntime` Java drop-in (`java/`) | done (optimisation level passed to Rust); verified through Java for NLLB and MADLAD; to be adapted to MagiTranslator's Java code |
| App integration | TODO (`integration/` targets upstream RTranslator, not this repository) |

See `README.md` (native libraries) and `tools/README-ort.md` (how each ONNX Runtime kernel was matched).
