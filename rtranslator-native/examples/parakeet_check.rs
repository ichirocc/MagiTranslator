//! magi.265: native Parakeet on a host. `cargo run --release --example parakeet_check -- <model dir> <f32le 16k file>`
//! prints the text, the timings and the runs, with windows and with one frame per joint run (must be the same text).
use rtranslator_native::parakeet::{Hotwords, Parakeet};
fn main() {
    let a: Vec<String> = std::env::args().collect();
    let t = std::time::Instant::now();
    let p = Parakeet::load(&a[1]).unwrap();
    println!("loaded {} ms", t.elapsed().as_millis());
    let b = std::fs::read(&a[2]).unwrap();
    let pcm: Vec<f32> = b.chunks_exact(4).map(|c| f32::from_le_bytes([c[0], c[1], c[2], c[3]])).collect();
    println!("audio {:.1} s", pcm.len() as f64 / 16000.0);
    let names: Vec<String> = std::env::var("NAMES").unwrap_or_default().split(',').filter(|s| !s.is_empty()).map(String::from).collect();
    let mut hw = Hotwords::new(&names, &[], &p.vocab);
    for _ in 0..2 {
        let o = p.transcribe(&pcm, Some(&mut hw)).unwrap();
        println!("window: {:?}", o);
    }
    let (mel, f) = p.features(&pcm);
    if let Ok(o) = std::env::var("MEL_OUT") { std::fs::write(o, mel.iter().flat_map(|v| v.to_le_bytes()).collect::<Vec<u8>>()).unwrap(); }
    let (enc, d, len) = p.encode(mel, f).unwrap();
    for (k, v) in rtranslator_native::onnx::profile_report().iter().take(15) { println!("prof {k} {v:.3}"); }
    println!("window check diff {:?}", p.check_window(&enc, d, len));
    let t = std::time::Instant::now();
    let r = p.decode(&enc, d, len, Some(&mut hw), false).unwrap();
    println!("one frame per run: {:?} {} ms", r, t.elapsed().as_millis());
}
// MEL_OUT=<file>: the features (f32 le, [80][frames]) for a comparison with ParakeetFeatures.java
#[allow(dead_code)]
fn _unused() {}
