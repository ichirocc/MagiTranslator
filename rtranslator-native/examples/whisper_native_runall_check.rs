//! The app's path (Session::run_all from JNI, the encoder output passed as a shared native input) must reach the
//! native Whisper encoder / cache initializer and give the interpreter's outputs bit for bit.
//! Usage: whisper_native_runall_check <dir with Whisper_encoder / Whisper_cache_initializer.onnx> [mel frames]
use rtranslator_native::onnx::{tensor::Tensor, Session};
use std::collections::HashMap;
use std::sync::Arc;

fn bits(t: &Tensor) -> Vec<u32> { t.as_f32().unwrap().iter().map(|v| v.to_bits()).collect() }

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let frames: usize = a.get(2).map_or(1000, |s| s.parse().unwrap());
    let enc = Session::load(&format!("{}/Whisper_encoder.onnx", a[1])).unwrap();
    let init = Session::load(&format!("{}/Whisper_cache_initializer.onnx", a[1])).unwrap();
    let mel: Vec<f32> = (0..80 * frames).map(|i| ((i * 7919) % 97) as f32 / 97.0 - 0.6).collect();
    let mel_t = Tensor::f32(vec![1, 80, frames], mel);
    // the app's path
    let t0 = std::time::Instant::now();
    let mut m = HashMap::new();
    m.insert("input_features".to_string(), mel_t.clone());
    let h_app = Arc::new(enc.run_all(m).unwrap().remove("last_hidden_state").unwrap());
    let enc_ms = t0.elapsed().as_secs_f64() * 1000.0;
    let mut shared = HashMap::new();
    shared.insert("encoder_hidden_states".to_string(), h_app.clone());
    let t0 = std::time::Instant::now();
    let kv_app = rtranslator_native::onnx::with_shared_inputs(&shared, || init.run_all(HashMap::new())).unwrap();
    let init_ms = t0.elapsed().as_secs_f64() * 1000.0;
    // the interpreter
    std::env::set_var("RTRANSLATOR_NO_NATIVE_WHISPER", "1");
    let enc2 = Session::load(&format!("{}/Whisper_encoder.onnx", a[1])).unwrap();
    let init2 = Session::load(&format!("{}/Whisper_cache_initializer.onnx", a[1])).unwrap();
    let mut m = HashMap::new();
    m.insert("input_features".to_string(), mel_t);
    let t0 = std::time::Instant::now();
    let h_ref = enc2.run(m).unwrap().remove(0);
    let enc_ref_ms = t0.elapsed().as_secs_f64() * 1000.0;
    let mut m = HashMap::new();
    m.insert("encoder_hidden_states".to_string(), h_ref.clone());
    let kv_ref = init2.run(m).unwrap();
    let mut ok = bits(&h_app) == bits(&h_ref);
    for (name, t) in init2.output_names().iter().zip(&kv_ref) { ok &= kv_app.get(name).map(bits) == Some(bits(t)); }
    println!("encoder app {enc_ms:.0} ms vs interpreter {enc_ref_ms:.0} ms, cache init app {init_ms:.0} ms: {}", if ok { "IDENTICAL" } else { "DIFFERENT" });
    std::process::exit(if ok { 0 } else { 1 });
}
