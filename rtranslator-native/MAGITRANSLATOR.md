# rtranslator-native in MagiTranslator — status

Pure-Rust replacement of the app's native code (C++ NDK libraries and ONNX Runtime),
bit-exact with arm64 builds, targeting the Pixel 10 Pro XL (Tensor G5, SVE2 + i8mm).
**Build switch**: `./gradlew assembleRelease -Pnative=rust` builds the app on this library
(`librtranslator_native.so` only: no C++ libraries, no `onnxruntime-android`); the default
(`-Pnative=cpp`) is the C++ build as before. CI builds both (artifacts `MagiTranslator-apk` and
`MagiTranslator-rust-apk`); the C++ one stays the release until the Rust one is checked on the device.

| Part | Status |
|---|---|
| CacheContainer, SentencePiece (+ `destroyNative`), fastText, DictionaryTranslator, Bergamot/Marian | done, bit-exact vs the C++ code |
| ONNX: NLLB (4 models), Whisper (initializer, encoder, decoder, cache initializers) | done, bit-exact vs arm64 ORT 1.31.1 (cortex-a710 reference), EXTENDED_OPT / NO_OPT, any thread count |
| ONNX ops for MADLAD / HY-MT (MatMulNBits 4/8 bit, RMSNorm, ReduceMean, Tanh, Sigmoid, Sin, Cos, ...) | done per operator, bit-exact |
| MADLAD (encoder, decoder, cache initializer, embed) and HY-MT end to end | done: ORT's EXTENDED rewrites reproduced at load (`src/onnx/fuse.rs`), bit-exact vs arm64 ORT 1.31.1 |
| PLaMo (llama.cpp, `libplamo_engine.so`) | done: tokenizer, Q4_K/Q6_K i8mm GEMM / dotprod GEMV, YaRN RoPE, flash attention (one_chunk / tiled, fused kv_rows), SwiGLU, LoRA adapters, the two-slot engine with prefix reuse and the JNI layer; logits bit-identical to arm64 llama.cpp, engine output identical to `plamo_cli` (`src/plamo/`, references in `tools/plamo/`). Multithreaded, NEON integer dots |
| `ai.onnxruntime` Java drop-in (`java/`) | done, covers the API MagiTranslator uses: RunOptions.setTerminate (checked before every node), ThreadingOptions, OrtErrorCode |
| App integration | `-Pnative=rust` build (see above); `tools/NativeLibs` loads the Rust library when the APK has it. To do: check the Rust APK on the Pixel 10 Pro XL, then make it the default |

See `README.md` (native libraries) and `tools/README-ort.md` (how each ONNX Runtime kernel was matched).
