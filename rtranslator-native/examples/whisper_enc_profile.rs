//! Where the Whisper encoder spends its time (RT_PROFILE=shape). Usage: whisper_enc_profile Whisper_encoder.onnx [mel frames]
use rtranslator_native::onnx::{tensor::Tensor, Session};
fn main() {
    let a: Vec<String> = std::env::args().collect();
    let frames: usize = a.get(2).map_or(600, |s| s.parse().unwrap());
    let s = Session::load(&a[1]).unwrap();
    let mel: Vec<f32> = (0..80 * frames).map(|i| ((i * 7919) % 97) as f32 / 97.0 - 0.6).collect();
    let mut m = std::collections::HashMap::new();
    m.insert("input_features".to_string(), Tensor::f32(vec![1, 80, frames], mel));
    let t = std::time::Instant::now();
    let o = s.run(m).unwrap();
    let mut d = 0u64; for v in o[0].as_f32().unwrap() { d = (d ^ v.to_bits() as u64).wrapping_mul(0x100000001b3); }
    println!("encoder {frames} frames: {:.0} ms digest {d:016x}", t.elapsed().as_secs_f64() * 1000.0);
    let rep = rtranslator_native::onnx::profile_report();
    let sum: f64 = rep.iter().map(|r| r.1).sum();
    for (k, v) in rep.iter().take(14) { println!("  {k:44} {:7.1} ms {:4.1}%", v * 1000.0, 100.0 * v / sum); }
}
