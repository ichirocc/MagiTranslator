//! Pure-Rust replacement for RTranslator's C++ NDK layer.
//!
//! Each module is a port of one native component of the base app. The JNI
//! entry points (feature `jni`) keep the exact symbol names of the C++
//! originals, so the Java side of RTranslator works unchanged.

// Constants and loops mirror the C/C++ sources they reproduce bit for bit (Marian, MLAS, ggml, fastText):
// their literals keep the source's digits and their index loops the source's order.
#![allow(clippy::excessive_precision, clippy::needless_range_loop, clippy::too_many_arguments, clippy::type_complexity)]

pub mod keep_alloc;
pub mod boost;
/// Large blocks stay with the library between the steps of a model (keep_alloc).
#[global_allocator]
#[cfg(not(keep_alloc_off))]
pub static MEMORY: keep_alloc::KeepAlloc = keep_alloc::KeepAlloc::new();
/// `--cfg keep_alloc_off` (the sanitizer runs): nothing kept, every block goes back to the system
#[global_allocator]
#[cfg(keep_alloc_off)]
pub static MEMORY: keep_alloc::KeepAlloc = keep_alloc::KeepAlloc::off();

pub mod cache_container;
pub mod proto;
pub mod sentencepiece;
pub mod fasttext;
pub mod sqlite;
pub mod dictionary;

#[cfg(feature = "jni")]
pub mod jni_ort;
#[cfg(feature = "jni")]
pub mod jni_api;
#[cfg(feature = "jni")]
pub mod jni_plamo;
#[cfg(feature = "jni")]
pub mod jni_npu;
#[cfg(feature = "jni")]
pub mod jni_parakeet;
#[cfg(feature = "jni")]
pub mod jni_zipformer;
#[cfg(feature = "jni")]
pub mod jni_speaker;
#[cfg(feature = "jni")]
pub mod jni_denoise;
#[cfg(feature = "jni")]
pub mod jni_text;
#[cfg(feature = "jni")]
pub mod jni_mic;
#[cfg(feature = "jni")]
pub mod jni_flow;
pub mod marian;
pub mod bergamot;
pub mod onnx;
pub mod plamo;
pub mod handles;
pub mod whisper_decode;
pub mod whisper_native;
pub mod parakeet;
pub mod my_words;
pub mod sound_repair;
pub mod sound_language;
pub mod char_model;
pub mod sound_reader;
pub mod sentence_repair;
pub mod zipformer;
pub mod speaker;
pub mod denoise;
pub mod mic;
pub mod flow;
pub mod coordinator;
pub mod nnapi;
pub mod log;
