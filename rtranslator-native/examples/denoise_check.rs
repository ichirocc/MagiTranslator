//! Developer check of the noise reduction (src/denoise.rs).
//!
//! denoise_check MODEL LIST OUT_DIR [PIECE_MS]
//!     Each WAV (16 kHz mono) named in LIST as the recognizer would hear it, written to OUT_DIR (nothing written when nobody
//!     speaks). PIECE_MS: as in the app, the sound is handed over growing by that much, as while recording, and is taken as it is when
//!     the rest would take too long; the result must be the same otherwise.
//!     RT_PROFILE=1 adds the time by kind of calculation.
//!     Prints per file: FILE TAB raw | mixed | no voice TAB LENGTH_MS TAB MILLISECONDS in all TAB of them after the end.
use rtranslator_native::denoise::{Denoiser, Ear, Heard, Stream};

fn read_wav(path: &str) -> Vec<f32> {
    let b = std::fs::read(path).expect(path);
    b[44..].chunks_exact(2).map(|c| i16::from_le_bytes([c[0], c[1]]) as f32 / 32768.0).collect()
}

fn write_wav(path: &str, x: &[f32]) {
    let bytes = 2 * x.len() as u32;
    let mut b = Vec::with_capacity(44 + bytes as usize);
    b.extend(b"RIFF"); b.extend((36 + bytes).to_le_bytes()); b.extend(b"WAVEfmt "); b.extend(16u32.to_le_bytes());
    b.extend(1u16.to_le_bytes()); b.extend(1u16.to_le_bytes()); b.extend(16000u32.to_le_bytes()); b.extend(32000u32.to_le_bytes());
    b.extend(2u16.to_le_bytes()); b.extend(16u16.to_le_bytes()); b.extend(b"data"); b.extend(bytes.to_le_bytes());
    for v in x { b.extend(((v * 32767.0).round().clamp(-32768.0, 32767.0) as i16).to_le_bytes()); }
    std::fs::write(path, b).expect(path);
}

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let file = std::fs::read(&a[1]).expect("the model file");
    let (d, mut ear) = (Denoiser::load(&file).expect("the model"), Ear::load(&file).expect("the model"));
    let piece = a.get(4).map(|p| 16 * p.parse::<usize>().expect("PIECE_MS"));
    for f in std::fs::read_to_string(&a[2]).expect("the list").lines() {
        let x = read_wav(f);
        let t = std::time::Instant::now();
        if let Some(p) = piece {
            for end in (p..x.len()).step_by(p) { ear.feed(&x[..end]).expect("feed"); }
        }
        let end = std::time::Instant::now();
        let heard = if piece.is_some() { ear.heard(&x) } else { d.heard(&mut Stream::default(), &x) }.expect("heard");
        let (ms, after) = (t.elapsed().as_millis(), end.elapsed().as_millis());
        let name = f.rsplit('/').next().unwrap_or(f);
        let what = match heard {
            Heard::Raw => { write_wav(&format!("{}/{name}", a[3]), &x); "raw" }
            Heard::Mixed(y) => { write_wav(&format!("{}/{name}", a[3]), &y); "mixed" }
            Heard::NoVoice => "no voice",
            Heard::Repaired(y) => { write_wav(&format!("{}/{name}", a[3]), &y); "repaired" }
        };
        println!("{f}\t{what}\t{}\t{ms}\t{after}", x.len() / 16);
    }
    for (op, t) in rtranslator_native::onnx::profile_report().iter().take(12) { println!("  {op:<24} {t:8.3}s"); }   // with RT_PROFILE=1
}
