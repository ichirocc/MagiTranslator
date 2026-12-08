//! magi.210: the Nepali Whisper encoder (Whisper_ne: the plain dynamic int8 export) native against the interpreter.
//! Usage: whisper_ne_enc_check <dir with Whisper_encoder.onnx> [mel frames]
use rtranslator_native::onnx::tensor::Tensor;
use rtranslator_native::onnx::Session;
use std::collections::HashMap;

fn run(s: &Session, t: Tensor, native: bool) -> (Tensor, f64) {
    if native { std::env::remove_var("RTRANSLATOR_NO_NATIVE_WHISPER"); } else { std::env::set_var("RTRANSLATOR_NO_NATIVE_WHISPER", "1"); }
    let mut m = HashMap::new();
    m.insert("input_features".to_string(), t);
    let t0 = std::time::Instant::now();
    let out = s.run(m).unwrap().into_iter().next().unwrap();
    std::env::remove_var("RTRANSLATOR_NO_NATIVE_WHISPER");
    (out, t0.elapsed().as_secs_f64() * 1000.0)
}

fn main() {
    std::env::set_var("RTRANSLATOR_WHISPER_INT8_ATTN", "0");
    let a: Vec<String> = std::env::args().collect();
    let frames: usize = a.get(2).map_or(1000, |s| s.parse().unwrap());
    let enc = Session::load(&format!("{}/Whisper_encoder.onnx", a[1])).unwrap();
    rtranslator_native::whisper_native::prepare(&enc);
    let mut s = 7u64;
    let mut rnd = || { s = s.wrapping_mul(6364136223846793005).wrapping_add(1442695040888963407); (s >> 33) as f32 / (1u64 << 31) as f32 };
    let mut mel = vec![0f32; 80 * frames];
    for t in 0..frames { for b in 0..80 {
        let f1 = 10.0 + 6.0 * ((t as f32) * 0.02).sin();
        let e = (-((b as f32 - f1).powi(2)) / 8.0).exp();
        mel[b * frames + t] = -0.6 + 1.2 * e * if (t / 40) % 3 == 2 { 0.1 } else { 1.0 } + 0.1 * rnd();
    } }
    let feat = Tensor::f32(vec![1, 80, frames], mel);
    let (ei, ti) = run(&enc, feat.clone(), false);
    let (en, tn) = run(&enc, feat, true);
    assert_eq!(ei.shape, en.shape);
    let (x, y) = (ei.as_f32().unwrap(), en.as_f32().unwrap());
    let max = x.iter().zip(y).fold(0f32, |m, (p, q)| m.max((p - q).abs()));
    let (mut ab, mut aa, mut bb) = (0f64, 0f64, 0f64);
    for (p, q) in x.iter().zip(y) { ab += (*p as f64) * (*q as f64); aa += (*p as f64).powi(2); bb += (*q as f64).powi(2); }
    println!("encoder ({frames} frames, shape {:?}): max |diff| {max:e}, cosine {:.7}; interpreter {ti:.0} ms, native {tn:.0} ms ({:.2}x)", ei.shape, ab / (aa.sqrt() * bb.sqrt()), ti / tn);
}
