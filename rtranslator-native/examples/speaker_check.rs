//! Developer check of the voice comparison (src/speaker.rs).
//!
//! speaker_check cuts MODEL LIST
//!     The places where another voice begins in each WAV (16 kHz mono) named in LIST. Beside it stands WAV.speech, a
//!     1 or 0 for every 32 ms (somebody speaks); without that file all of it counts as speech. Prints per file: FILE TAB LENGTH_MS
//!     TAB the cuts in ms, commas between TAB MILLISECONDS.
//! speaker_check pauses MODEL LIST
//!     The same without the look inside long parts, as on a device that is behind.
//! speaker_check voice MODEL WAV
//!     The voice vector of the whole file, one number per line (to compare with ONNX Runtime).
//! speaker_check fixed MODEL LIST
//!     The cuts with voices from windows of one length (cuts_fixed), worked out by MODEL in place of the TPU's; then the
//!     milliseconds without the model's own.
use rtranslator_native::speaker::{self, Speaker, FIXED_BATCH, FIXED_FRAMES, FRAME};

fn read_wav(path: &str) -> Vec<f32> {
    let b = std::fs::read(path).expect(path);
    b[44..].chunks_exact(2).map(|c| i16::from_le_bytes([c[0], c[1]]) as f32 / 32768.0).collect()
}

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let s = Speaker::load(&a[2]).expect("the model");
    if a[1] == "voice" {
        for v in s.voice(&read_wav(&a[3])).expect("the voice") { println!("{v}"); }
        return;
    }
    for f in std::fs::read_to_string(&a[3]).expect("the list").lines() {
        let x = read_wav(f);
        let speech = std::fs::read_to_string(format!("{f}.speech")).map(|s| s.trim().bytes().map(|b| b == b'1').collect())
            .unwrap_or_else(|_| vec![true; x.len() / FRAME]);
        let t = std::time::Instant::now();
        if a[1] == "fixed" {
            let mut model = std::time::Duration::ZERO;
            let cuts = speaker::cuts_fixed(&x, &speech, true, &mut |x| {
                let m = std::time::Instant::now();
                let y = x.chunks_exact(FIXED_FRAMES * 80).map(|w| s.features_voice(w.to_vec())).collect::<Result<Vec<_>, _>>()?.concat();
                debug_assert_eq!(x.len(), FIXED_BATCH * FIXED_FRAMES * 80);
                model += m.elapsed();
                Ok(y)
            }).expect("the cuts");
            let ms: Vec<String> = cuts.iter().map(|c| (c / 16).to_string()).collect();
            println!("{f}\t{}\t{}\t{}", x.len() / 16, ms.join(","), (t.elapsed() - model).as_millis());
            continue;
        }
        let cuts = s.cuts(&x, &speech, a[1] != "pauses").expect("the cuts");
        let ms: Vec<String> = cuts.iter().map(|c| (c / 16).to_string()).collect();
        println!("{f}\t{}\t{}\t{}", x.len() / 16, ms.join(","), t.elapsed().as_millis());
    }
}
