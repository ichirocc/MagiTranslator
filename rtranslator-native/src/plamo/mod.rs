//! PLaMo 3 Translate on the CPU: a Rust port of the llama.cpp code MagiTranslator runs
//! (libplamo_engine.so), reproducing its arm64 arithmetic.

pub mod gguf;
pub mod tokenizer;
pub mod quant;
pub mod matmul;
pub mod rope;
pub mod attn;
pub mod act;
pub mod model;
pub mod engine;
