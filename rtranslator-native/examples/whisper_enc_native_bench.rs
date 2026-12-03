//! Native Whisper encoder: time and output digest. Usage: whisper_enc_native_bench Whisper_encoder.onnx [mel frames] [runs]
//! WHISPER_NATIVE_PROFILE=1 prints the time per part; RTRANSLATOR_THREADS sets the threads.
use rtranslator_native::onnx::{tensor::Tensor, Session};
fn main() {
    let a: Vec<String> = std::env::args().collect();
    let frames: usize = a.get(2).map_or(600, |s| s.parse().unwrap());
    let runs: usize = a.get(3).map_or(3, |s| s.parse().unwrap());
    let s = Session::load(&a[1]).unwrap();
    let e = rtranslator_native::whisper_native::NativeEncoder::from_session(&s).unwrap();
    let mel: Vec<f32> = (0..80 * frames).map(|i| ((i * 7919) % 97) as f32 / 97.0 - 0.6).collect();
    let mut best = f64::MAX;
    let mut d = 0u64;
    for _ in 0..runs {
        let mut m = std::collections::HashMap::new();
        m.insert("input_features".to_string(), Tensor::f32(vec![1, 80, frames], mel.clone()));
        let t = std::time::Instant::now();
        let o = e.run(m).unwrap();
        best = best.min(t.elapsed().as_secs_f64());
        d = 0; for v in o[0].as_f32().unwrap() { d = (d ^ v.to_bits() as u64).wrapping_mul(0x100000001b3); }
    }
    println!("native encoder {frames} frames: best {:.0} ms of {runs}, digest {d:016x}", best * 1000.0);
}
