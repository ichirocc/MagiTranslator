# rtranslator-native in MagiTranslator — status

**Rust only (user decision 2026-12-01).** The app's native code is this library alone (`librtranslator_native.so`):
no C++ NDK libraries, no `onnxruntime-android`. The C++ sources the port was checked against left the repository after
magi.657 (`docs/VENDORED.md` has the upstream commits). Improvements are made here, with the bit-exact checks below. Target: Pixel 10 Pro XL
(Tensor G5: Cortex-X4 / A725 / A520, Armv9.2, SVE2, i8mm, dotprod, fp16).

## The loop every change goes through

1. **PC**: `cargo test --release --lib`; `examples/onnx_check` / `plamo_check` / `plamo_gen` against the dumps.
2. **aarch64 (qemu `-cpu cortex-a710`)**: the same checks on an arm64 build: graph outputs identical to arm64
   ORT 1.31.1 / llama.cpp (NEON / SDOT paths only run here). qemu timings are not device timings (it emulates
   SIMD slowly): speed is judged on the device only.
3. **CI** (`release-build.yml`, one job): pure-Java + Python tests, Rust host tests, the Rust release APK, checks
   (only `librtranslator_native.so`, no ONNX Runtime, 16 KB pages, JNI exports).
4. **Device**: install the release, speak once, Settings > show log. The log is an in-app ring buffer (newest
   2000 lines, frequent tags such as the microphone volume left out, the 300 lines before a crash saved), so the
   timings stay in it: `Encoder done in`, `execution of Nth word done in`, `SPEECH RECOGNITION DONE IN`, translation.
   A change that is not faster (or not identical) is reverted.

## Device results

| Date / build | Finding | Action |
|---|---|---|
| 2026-12-01, magi.25 (Rust) | Whisper encoder 48.3 s, 0.85-0.97 s per decoder token, speech recognition 55.3 s; app stuck at the splash screen | release briefly back on C++ (magi.26), then Rust only (magi.27) with NEON kernels |
| 2026-12-01, magi.25 (Rust) | Silero VAD: `NoClassDefFoundError ai.onnxruntime.OnnxTensorLike`, speech never detected | `OnnxTensorLike` added to the drop-in (fixed from magi.26) |
| magi.27 (Rust, NEON) | to be measured | next loop |

| Part | Status |
|---|---|
| CacheContainer, SentencePiece (+ `destroyNative`), fastText, DictionaryTranslator, Bergamot/Marian | done, bit-exact vs the C++ code |
| ONNX: NLLB (4 models), Whisper (initializer, encoder, decoder, cache initializers) | done, bit-exact vs arm64 ORT 1.31.1 (cortex-a710 reference), EXTENDED_OPT / NO_OPT, any thread count |
| ONNX ops for MADLAD / HY-MT (MatMulNBits 4/8 bit, RMSNorm, ReduceMean, Tanh, Sigmoid, Sin, Cos, ...) | done per operator, bit-exact |
| MADLAD (encoder, decoder, cache initializer, embed) and HY-MT end to end | done: ORT's EXTENDED rewrites reproduced at load (`src/onnx/fuse.rs`), bit-exact vs arm64 ORT 1.31.1 |
| PLaMo (after llama.cpp) | done: tokenizer, Q4_K/Q6_K i8mm GEMM / dotprod GEMV, YaRN RoPE, flash attention (one_chunk / tiled, fused kv_rows), SwiGLU, LoRA adapters, the two-slot engine with prefix reuse and the JNI layer; logits bit-identical to arm64 llama.cpp, engine output identical to `plamo_cli` (`src/plamo/`, references in `tools/plamo/`). Multithreaded, NEON integer dots |
| `ai.onnxruntime` Java drop-in (`java/`) | done, covers the API MagiTranslator uses: RunOptions.setTerminate (checked before every node), ThreadingOptions, OrtErrorCode |
| Silero VAD (android-vad) | done: Conv (1-D, groups), LSTM, Squeeze, Identity, inner-axis ReduceMean; bit-exact vs ORT 1.31.1 (16 kHz and 8 kHz) |
| JNI handles | ids in a registry (`src/handles.rs`), not raw pointers: no use after free on a concurrent release, one handle's calls serialised, different handles parallel |
| Speed (aarch64) | SDOT integer GEMM (DynamicQuantizeMatMul / MatMulIntegerToFloat / ConvInteger, weights packed once), NEON 4x16 float SGEMM, ConvInteger im2col, MatMulNBits threading, batched MatMul per batch, parallel element-wise / Softmax / LayerNorm; outputs unchanged. Device speed of magi.27 still to be measured |
| App integration | the only build; `tools/NativeLibs` loads the Rust library. To do: device speed (see the loop) |

See `README.md` (native libraries) and `tools/README-ort.md` (how each ONNX Runtime kernel was matched).

## Desk check (2026-12-01, qemu cortex-a710, 4 threads, same emulator for both)

| Model | ORT 1.31.1 arm64 | Rust | Outputs |
|---|---|---|---|
| Whisper encoder | 112.8 s | 116.4 s | identical |
| Whisper decoder (1 step) | 13.6 s | 2.1 s | identical |

The encoder is at ORT's level (magi.25's 48 s on the device was before the NEON kernels); the decoder step is
about 5x cheaper. Thread scope start-up (PC): 81 us per parallel operator with 4 threads.

## Decision: Pixel 10 Pro XL only (2026-12-01)

Parallelism is rebuilt for Tensor G5 alone (1x X4, 5x A725, 2x A520; SVE2, i8mm). Other CPUs are no longer
optimised for; the portable code stays only as the reference for tests.

## Next steps (in order)

1. magi.27 device log: find the slowest stage (Whisper encoder / decoder token / translation) and work on it
   through the loop above.
2. Thread start-up on the device (a scope per operator costs ~140 us on the PC): re-measure a persistent pool there.
3. Whisper / translation decode loops (Java today) could move into Rust once the kernels are fast.

## Threading notes (2026-12-01)

- `par::serial()` restores its flag through a guard, also when the closure panics; `par::set_threads()` is bounded
  (at most 2x the cores, 64).
- `ai.onnxruntime.OrtSession`: runs share a read lock and `close()` takes the write lock, so closing a session
  (model switch) waits for running runs instead of freeing the native session under them.
- A persistent worker pool in place of a thread scope per operator was built and measured: no gain on the PC
  (MADLAD decoder step 0.86 s with the pool, 0.90 s without, median of 5, within noise; a scope of 4 threads
  costs ~140 us, ~500 per step). Not kept. Worth re-measuring on the Pixel (thread start-up is dearer there) and
  when two sessions run at once (each spawns its own threads).

## Pixel 10 Pro XL only (user decision 2026-12-01)

Target: Tensor G5, 1 big + 5 mid + 2 little cores (reported ~3.78 / 3.05 / 2.25 GHz), 16 GB LPDDR5X. Other CPUs and
OSes are no longer developed for.
- Thread count: the ONNX interpreter's default is the capable cores (EAS `cpu_capacity` >= half of the fastest)
  minus one for audio / UI = 5 on the Tensor G5; Java passes 0 (the generic policy gave 4). An operator split in equal
  parts over all 8 cores waits for the two little ones. PLaMo already used the big + mid cores.
- `-C target-cpu=cortex-x4`: outputs bit-identical (MADLAD encoder / decoder fingerprints under qemu `-cpu max`),
  speed unknown (qemu emulates SVE slowly: not a device timing). Not enabled until measured on the device.
- Whisper encoder profile on arm64 (qemu cortex-a710, app model): FusedMatMul + MatMul (float attention) 55%,
  DynamicQuantizeMatMul (SDOT) 21%, Softmax 9%, MatMulIntegerToFloat 5%.
- MatMulNBits (MADLAD / HY-MT) on arm64: SDOT block sums (f28aa76), and for decoder steps (1-2 rows) SDOT straight on
  the packed 4-bit bytes (4c46067: qemu MatMulNBits per step 5.36 -> 2.39 s). An SMMLA (i8mm) 2x2 variant for the
  encoders is bit-identical but showed no gain under qemu (17.9 vs 17.3 s); it waits on branch
  `feat/matmulnbits-smmla` for a device A/B.
