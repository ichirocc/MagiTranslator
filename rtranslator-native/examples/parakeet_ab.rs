//! magi.276: A/B of the boost over blank. `parakeet_ab <model dir> <terms file> <f32 files...>` with NAMES=a,b
//! prints one line per file and mode (0 off, 1 step cap, 2 blank margin, 3 both)
use rtranslator_native::parakeet::{Hotwords, Parakeet, AB_MODE};
fn main() {
    let a: Vec<String> = std::env::args().collect();
    let p = Parakeet::load(&a[1]).unwrap();
    let terms: Vec<String> = std::fs::read_to_string(&a[2]).unwrap().lines().filter(|l| !l.is_empty()).map(String::from).collect();
    let names: Vec<String> = std::env::var("NAMES").unwrap_or_default().split(',').filter(|s| !s.is_empty()).map(String::from).collect();
    for f in &a[3..] {
        let b = std::fs::read(f).unwrap();
        let pcm: Vec<f32> = b.chunks_exact(4).map(|c| f32::from_le_bytes([c[0], c[1], c[2], c[3]])).collect();
        let (mel, fr) = p.features(&pcm);
        let (enc, d, len) = p.encode(mel, fr).unwrap();
        let mut outs = Vec::new();
        for m in [0u32, 1, 2, 3] {
            AB_MODE.store(m, std::sync::atomic::Ordering::Relaxed);
            let mut hw = Hotwords::new(&names, &terms, &p.vocab);
            let r = p.decode(&enc, d, len, Some(&mut hw)).unwrap();
            outs.push(r.0);
        }
        AB_MODE.store(0, std::sync::atomic::Ordering::Relaxed);
        let r = p.decode(&enc, d, len, None).unwrap();
        let name = std::path::Path::new(f).file_name().unwrap().to_string_lossy().to_string();
        println!("{name}\tnone={}\toff={}\tcap={}\tmargin={}\tboth={}", r.0, outs[0], outs[1], outs[2], outs[3]);
    }
}
