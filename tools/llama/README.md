# PLaMo 3 Translate on the phone (llama.cpp)

Built with PLaMo. Japanese ⇄ Nepali with [PLaMo 3 Translate](https://huggingface.co/pfnet/plamo-3-translate-0.8b)
(Preferred Networks, PLaMo Community License) running on the phone's CPU in the app's own Rust engine, written after llama.cpp (the measurements below are of the C++ engine it replaced on 2026-12-01). Madlad stays the
fallback: when PLaMo is not installed, its license is not accepted, the CPU cannot run the engine or a call
fails, the translation goes through the existing Madlad pipeline.

## Pieces

| Part | File |
|---|---|
| engine: load, greedy decoding, prefix cache per direction | `rtranslator-native/src/plamo/` |
| JNI layer | `rtranslator-native/src/jni_plamo.rs` |
| Java wrapper, CPU check, model files + license | `app/src/main/java/.../plamo/` |
| PFML3 prompts, glossary terms, history, review | `jane/PlamoPrompt.java`, `jane/PlamoTranslator.java`, `jane/Glossary.termsJaNe/termsNeJa` |
| test without the model | `app/src/test/java/.../plamo/PlamoTest.java` (run by the release workflow) |
| command-line check and speed | `rtranslator-native/examples/plamo_cli.rs`, `plamo_speed.rs` |

## Phone-specific choices

- **CPU code for Armv8.6-A + dotprod + i8mm + fp16** (`GGML_CPU_ARM_ARCH`). Tensor G3/G4/G5 have these; llama.cpp
  repacks the Q4_K weights at load time for its i8mm matrix kernels (`q4_K_8x8`). `CpuFeatures` reads
  `/proc/cpuinfo` before loading the library, so a CPU without i8mm never executes it.
- **Threads = cores outside the slowest cluster** (Tensor G4: 1 × X4 + 3 × A720 = 4). The A520 little cores would
  make every matrix product wait for the slowest thread.
- **Two cache slots, one per direction.** A conversation alternates ja→ne and ne→ja; each direction keeps the
  keys/values of its previous prompt and recomputes only from the first different token. The history grows to 6 turns
  and is then cut back to 3, so most prompts extend the previous one (measured: the 4th turn of a scene reused 164 of
  327 prompt tokens).
- **Greedy decoding** (the model card uses `do_sample=False`): the same input gives the same translation.
- `-O3` for llama.cpp in every build variant; memory-mapped model file.

## What the translator adds to the model (measured on a PC, 0.8B, Q4_K_M)

| | ja→ne chrF | ne→ja chrF |
|---|---|---|
| model alone (llama-cpp-python) | 45.3 | 34.1 |
| this engine, same prompt | 44.6 | 34.4 |
| + dictionary terms as PFML3 glossary | 51.4 | 37.0 |

40 + 40 sentences from the private phrase file, references = the official translations. The glossary was built partly
from the same teaching material, so its gain is an upper bound. The differences between the first two rows are
float rounding (another cache layout), not a different prompt: token ids are identical.

Conversation history fixed the bathing sentence that every model got wrong alone: 「麻痺がある場合には、健側からかけます」
→ स्वस्थ भागबाट **हालिन्छ** ("pour", alone: प्रहार "hit"); the Nepali sentence back to Japanese →
「麻痺がある場合は、健側から水をかけます。」 (alone: an invented bandage). One scene: encouraging, not a proof.

## Checks run

- x86-64: engine through JNI from Java, 80 sentences + the device sentences; `PlamoTest` (no model).
- aarch64: llama.cpp + engine cross-compiled with the phone flags (284 i8mm `smmla` instructions in the CPU backend) and
  run under `qemu-aarch64 -cpu max`: same translations as on x86. The app CMake block builds `libplamo_engine.so`
  with the cross compiler.
- Not run here: the Android (NDK) build and the phone itself. The release workflow builds the APK.
