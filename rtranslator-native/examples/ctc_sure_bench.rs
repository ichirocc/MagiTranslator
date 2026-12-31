//! What the CTC head's sureness (parakeet::CTC_SURE) adds to the decoding of a part, and its value.
//! `ctc_sure_bench <model dir> <16 kHz mono f32 file>...`: the encoder once, the decoding 30 times each way in turns.
use rtranslator_native::parakeet::{Parakeet, CTC_SURE};
use std::sync::atomic::Ordering::Relaxed;
fn main() {
    let a: Vec<String> = std::env::args().collect();
    let p = Parakeet::load(&a[1]).unwrap();
    for file in &a[2..] {
        let mut pcm: Vec<f32> = std::fs::read(file).unwrap().chunks_exact(4).map(|c| f32::from_le_bytes([c[0], c[1], c[2], c[3]])).collect();
        pcm.resize(pcm.len() + 8000, 0.0);   // as the app pads
        let (mel, frames) = p.features(&pcm);
        let t = std::time::Instant::now();
        let (enc, d, len) = p.encode(mel, frames).unwrap();
        let encoded = t.elapsed().as_millis();
        let mut ms = [vec![], vec![]];
        let mut last = [None, None];
        for i in 0..60 {
            CTC_SURE.store(i % 2 == 1, Relaxed);
            let t = std::time::Instant::now();
            let o = p.transcribe_encoded(&enc, d, len, None).unwrap();
            ms[i % 2].push(t.elapsed().as_secs_f64() * 1e3);
            last[i % 2] = Some(o);
        }
        for v in ms.iter_mut() { v.sort_by(|a, b| a.total_cmp(b)); }
        let (off, on) = (last[0].take().unwrap(), last[1].take().unwrap());
        assert!(off.text == on.text && off.log_prob == on.log_prob && off.ctc_sure.is_none() && on.ctc_text.is_none());
        println!("{:.1} s: encoder {encoded} ms, decoding median {:.2} -> {:.2} ms, tokens {}, score {:.3}, sure {:?}",
            pcm.len() as f32 / 16000.0, ms[0][15], ms[1][15], on.tokens, on.log_prob, on.ctc_sure);
    }
}
