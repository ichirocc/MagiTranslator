//! magi.266: tail padding (500 ms) with the normalisation over all frames (magi.259) or the speech's frames only.
//! `parakeet_pad <model dir> <f32 files...>`: text and score for none / pad / pad with normalisation over speech.
use rtranslator_native::parakeet::Parakeet;
fn main() {
    let a: Vec<String> = std::env::args().collect();
    let p = Parakeet::load(&a[1]).unwrap();
    for f in &a[2..] {
        let b = std::fs::read(f).unwrap();
        let pcm: Vec<f32> = b.chunks_exact(4).map(|c| f32::from_le_bytes([c[0], c[1], c[2], c[3]])).collect();
        let mut padded = pcm.clone();
        padded.extend(std::iter::repeat(0f32).take(8000));
        let run = |x: &[f32], valid: usize| {
            let (mel, fr) = p.features_valid(x, valid);
            let (enc, d, len) = p.encode(mel, fr).unwrap();
            let r = p.decode(&enc, d, len, None, false).unwrap();
            format!("{} ({:.2})", r.0, r.1)
        };
        println!("{} {:.1}s\n  none : {}\n  pad  : {}\n  pad/n: {}", f.rsplit('/').next().unwrap(), pcm.len() as f64 / 16000.0,
            run(&pcm, usize::MAX), run(&padded, usize::MAX), run(&padded, pcm.len()));
    }
}
