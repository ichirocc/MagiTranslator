# rtranslator-native in MagiTranslator — status

**Rust only (user decision 2026-12-01)**: the app's native code is this library alone; the C++ / onnxruntime-android
build is discontinued (`app/src/main/cpp` is kept as the reference the port is checked against, not built), and
improvements made on the C++ side are ported here with the same bit-exact checks.

Pure-Rust replacement of the app's native code (C++ NDK libraries and ONNX Runtime),
bit-exact with arm64 builds, targeting the Pixel 10 Pro XL (Tensor G5, SVE2 + i8mm).
**Default since 2026-12-01**: `./gradlew assembleRelease` builds the app on this library
(`librtranslator_native.so` only: no C++ libraries, no `onnxruntime-android`); `-Pnative=cpp` builds the
previous C++ version. CI publishes the Rust APK as the release (`MagiTranslator-apk`) and keeps the C++ one as
a fallback artifact (`MagiTranslator-cpp-apk`). Not yet checked on the Pixel 10 Pro XL: if the Rust APK fails
there, install the `-cpp.apk` artifact.

| Part | Status |
|---|---|
| CacheContainer, SentencePiece (+ `destroyNative`), fastText, DictionaryTranslator, Bergamot/Marian | done, bit-exact vs the C++ code |
| ONNX: NLLB (4 models), Whisper (initializer, encoder, decoder, cache initializers) | done, bit-exact vs arm64 ORT 1.31.1 (cortex-a710 reference), EXTENDED_OPT / NO_OPT, any thread count |
| ONNX ops for MADLAD / HY-MT (MatMulNBits 4/8 bit, RMSNorm, ReduceMean, Tanh, Sigmoid, Sin, Cos, ...) | done per operator, bit-exact |
| MADLAD (encoder, decoder, cache initializer, embed) and HY-MT end to end | done: ORT's EXTENDED rewrites reproduced at load (`src/onnx/fuse.rs`), bit-exact vs arm64 ORT 1.31.1 |
| PLaMo (llama.cpp, `libplamo_engine.so`) | done: tokenizer, Q4_K/Q6_K i8mm GEMM / dotprod GEMV, YaRN RoPE, flash attention (one_chunk / tiled, fused kv_rows), SwiGLU, LoRA adapters, the two-slot engine with prefix reuse and the JNI layer; logits bit-identical to arm64 llama.cpp, engine output identical to `plamo_cli` (`src/plamo/`, references in `tools/plamo/`). Multithreaded, NEON integer dots |
| `ai.onnxruntime` Java drop-in (`java/`) | done, covers the API MagiTranslator uses: RunOptions.setTerminate (checked before every node), ThreadingOptions, OrtErrorCode |
| App integration | `-Pnative=rust` build (see above); `tools/NativeLibs` loads the Rust library when the APK has it. Default build since 2026-12-01. To do: check it on the Pixel 10 Pro XL (the C++ APK stays as a fallback) |

See `README.md` (native libraries) and `tools/README-ort.md` (how each ONNX Runtime kernel was matched).

## Threading notes (2026-12-01)

- `par::serial()` restores its flag through a guard, also when the closure panics; `par::set_threads()` is bounded
  (at most 2x the cores, 64).
- `ai.onnxruntime.OrtSession`: runs share a read lock and `close()` takes the write lock, so closing a session
  (model switch) waits for running runs instead of freeing the native session under them.
- A persistent worker pool in place of a thread scope per operator was built and measured: no gain on the PC
  (MADLAD decoder step 0.86 s with the pool, 0.90 s without, median of 5, within noise; a scope of 4 threads
  costs ~140 us, ~500 per step). Not kept. Worth re-measuring on the Pixel (thread start-up is dearer there) and
  when two sessions run at once (each spawns its own threads).
