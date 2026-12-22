//! Parakeet's memory over load, recognition and release, with a fingerprint of the encoder output and of the text
//! (the same in every round and after a change that must not alter the results).
//! `parakeet_memory <model dir> <rounds> <16 kHz mono f32 file>...`
use rtranslator_native::parakeet::Parakeet;
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering::Relaxed};
use std::time::{Duration, Instant};

/// anonymous memory in MB (what the app's process holds; the mapped model file does not count)
fn anon() -> usize {
    let s = std::fs::read_to_string("/proc/self/status").unwrap();
    s.lines().find_map(|l| l.strip_prefix("RssAnon:")).unwrap().trim().trim_end_matches(" kB").parse::<usize>().unwrap() / 1024
}

static PEAK: AtomicUsize = AtomicUsize::new(0);
static STOP: AtomicBool = AtomicBool::new(false);

fn hash(b: impl Iterator<Item = u8>) -> u64 { b.fold(0xcbf29ce484222325, |h, x| (h ^ x as u64).wrapping_mul(0x100000001b3)) }

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let clips: Vec<Vec<f32>> = a[3..].iter().map(|f| std::fs::read(f).unwrap().chunks_exact(4).map(|c| f32::from_le_bytes(c.try_into().unwrap())).collect()).collect();
    let watch = std::thread::spawn(|| while !STOP.load(Relaxed) { PEAK.fetch_max(anon(), Relaxed); std::thread::sleep(Duration::from_millis(5)); });
    let peak = || PEAK.swap(0, Relaxed).max(anon());
    println!("start: {} MB", anon());
    for round in 1..=a[2].parse::<usize>().unwrap() {
        let t = Instant::now();
        let p = Parakeet::load(&a[1]).unwrap();
        println!("round {round}: loaded in {} ms, {} MB (peak {})", t.elapsed().as_millis(), anon(), peak());
        for pcm in &clips {
            let (mel, frames) = p.features(pcm);
            let enc = p.encode(mel, frames).unwrap().0;
            peak();
            let t = Instant::now();
            let o = p.transcribe(pcm, None).unwrap();
            println!("  {:.1} s: {} ms, {} MB (peak {}), encoder {:016x}, text {:016x}", pcm.len() as f32 / 16000.0, t.elapsed().as_millis(), anon(), peak(),
                hash(enc.iter().flat_map(|x| x.to_le_bytes())), hash(o.text.bytes()));
        }
        drop(p);
        println!("  released: {} MB", anon());
        peak();
    }
    STOP.store(true, Relaxed);
    watch.join().unwrap();
}
