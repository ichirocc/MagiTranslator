//! magi.313: timing of Parakeet's load and of one recognition per length.
//! `parakeet_bench <model dir> [secs...]` (synthetic voiced audio when no f32 file: the timing, not the text)
use rtranslator_native::parakeet::Parakeet;
fn main() {
    if std::env::var_os("NO_KEEP").is_some() { rtranslator_native::MEMORY.set_on(false); }   // memory taken from the system each time
    let a: Vec<String> = std::env::args().collect();
    let t = std::time::Instant::now();
    let p = Parakeet::load(&a[1]).unwrap();
    println!("load {} ms", t.elapsed().as_millis());
    let secs: Vec<f32> = if a.len() > 2 { a[2..].iter().map(|s| s.parse().unwrap()).collect() } else { vec![3.0, 10.0, 25.0] };
    for s in secs {
        let n = (s * 16000.0) as usize;
        let mut seed = 1u32;
        let pcm: Vec<f32> = (0..n).map(|i| {
            seed = seed.wrapping_mul(1664525).wrapping_add(1013904223);
            let tt = i as f32 / 16000.0;
            let f0 = 140.0 + 30.0 * (tt * 2.1).sin();
            let env = (0.5 + 0.5 * (tt * 3.7).sin()).max(0.0);
            env * (0.2 * (std::f32::consts::TAU * f0 * tt).sin() + 0.1 * (std::f32::consts::TAU * 2.0 * f0 * tt).sin() + 0.05 * (std::f32::consts::TAU * 700.0 * tt).sin())
                + 0.01 * ((seed >> 9) as f32 / 8388608.0 - 1.0)
        }).collect();
        if std::env::var_os("ENC_HASH").is_some() {
            let (mel, fr) = p.features(&pcm);
            let t = std::time::Instant::now();
            // BOOST=clamp | hint | spike: asks the system for a high clock while the encoder runs (boost.rs)
            let boost = std::env::var("BOOST").ok().map(|w| rtranslator_native::boost::start(&w));
            let (enc, _, _) = p.encode(mel, fr).unwrap();
            if let Some(b) = boost { println!("boost {}", b.stop()); }
            let h = enc.iter().fold(0xcbf29ce484222325u64, |h, v| (h ^ v.to_bits() as u64).wrapping_mul(0x100000001b3));
            println!("{s}s encoder {} ms hash {h:016x}", t.elapsed().as_millis());
            for (k, v) in rtranslator_native::onnx::profile_report().iter().take(std::env::var("RT_PROFILE_TOP").ok().and_then(|v| v.parse().ok()).unwrap_or(12)) { println!("  {k} {:.0} ms", v * 1000.0); }
            continue;
        }
        for rep in 0..3 {
            let t = std::time::Instant::now();
            let o = p.transcribe(&pcm, None).unwrap();
            println!("{s}s rep{rep}: total {} ms (feat {} enc {} dec {}) frames {} tokens {} pred {} joint {}",
                t.elapsed().as_millis(), o.feat_ms, o.enc_ms, o.dec_ms, o.frames, o.tokens, o.pred_runs, o.joint_runs);
        }
    }
}
