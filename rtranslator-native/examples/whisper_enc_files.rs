//! Runs the app's Whisper encoder (native, as in the app) over log-mel files for an outside evaluation: each line of
//! the list is `input.f32 frames output.f32` (input [1, 80, frames] f32 little-endian; output [1, frames/2, 768]).
//! Usage: whisper_enc_files Whisper_encoder.onnx list.txt   (RTRANSLATOR_WHISPER_INT8_ATTN=1: int8 attention)
use rtranslator_native::onnx::tensor::Tensor;
use rtranslator_native::onnx::Session;
use std::collections::HashMap;

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let enc = Session::load(&a[1]).unwrap();
    let (mut total, mut n) = (0f64, 0);
    for l in std::fs::read_to_string(&a[2]).unwrap().lines() {
        let c: Vec<&str> = l.split_whitespace().collect();
        if c.len() < 3 { continue; }
        let frames: usize = c[1].parse().unwrap();
        let b = std::fs::read(c[0]).unwrap();
        let x: Vec<f32> = b.chunks_exact(4).map(|w| f32::from_le_bytes([w[0], w[1], w[2], w[3]])).collect();
        assert_eq!(x.len(), 80 * frames);
        let t0 = std::time::Instant::now();
        let out = enc.run(HashMap::from([("input_features".to_string(), Tensor::f32(vec![1, 80, frames], x))])).unwrap();
        total += t0.elapsed().as_secs_f64(); n += 1;
        let y: Vec<u8> = out[0].as_f32().unwrap().iter().flat_map(|v| v.to_le_bytes()).collect();
        std::fs::write(c[2], y).unwrap();
    }
    eprintln!("{n} inputs, encoder {:.0} ms each", total * 1000.0 / n.max(1) as f64);
}
