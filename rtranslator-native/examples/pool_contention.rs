//! Two callers at once, as PLaMo generation and Whisper recognition overlap on the phone: caller A posts many
//! small jobs (a decode step: ~80 jobs of `threads` ~20 us tasks per token), caller B a few large ones (an encoder).
//! Prints each caller's time alone and together. Usage: pool_contention [threads] [tokens]
use std::sync::atomic::{AtomicU64, Ordering};
static SINK: AtomicU64 = AtomicU64::new(0);
fn spin(work: u64, seed: u64) { let mut x = std::hint::black_box(seed); for _ in 0..work { x = std::hint::black_box(x.wrapping_mul(6364136223846793005).wrapping_add(1)); } SINK.fetch_add(x & 1, Ordering::Relaxed); }
fn decoder(nth: usize, tokens: usize) { for t in 0..tokens { for j in 0..80 { rtranslator_native::onnx::pool::run(4 * nth, nth, &|i| spin(5_000, (t * 80 + j + i) as u64)); } } }
fn encoder(nth: usize, layers: usize) { for l in 0..layers { rtranslator_native::onnx::pool::run(16 * nth, nth, &|i| spin(200_000, (l + i) as u64)); } }
fn main() {
    let a: Vec<String> = std::env::args().collect();
    let nth: usize = a.get(1).map_or(4, |s| s.parse().unwrap());
    let tokens: usize = a.get(2).map_or(20, |s| s.parse().unwrap());
    let layers = 12;
    rtranslator_native::onnx::pool::set_split(std::env::var_os("SPLIT").is_some());   // SPLIT=1: two lanes + budget
    rtranslator_native::onnx::pool::set_adaptive_share(std::env::var_os("ADAPTIVE").is_some());
    rtranslator_native::onnx::pool::set_hearing_first(std::env::var_os("HEARING_FIRST").is_some());
    let t = std::time::Instant::now(); decoder(nth, tokens); let da = t.elapsed().as_secs_f64();
    let t = std::time::Instant::now(); encoder(nth, layers); let ea = t.elapsed().as_secs_f64();
    let t = std::time::Instant::now();
    let (dt, et) = std::thread::scope(|s| {
        let d = s.spawn(|| { let t = std::time::Instant::now(); rtranslator_native::onnx::pool::working_on(rtranslator_native::onnx::pool::Work::Translation, || decoder(nth, tokens)); t.elapsed().as_secs_f64() });
        let e = s.spawn(|| { let t = std::time::Instant::now(); encoder(nth, layers); t.elapsed().as_secs_f64() });
        // THIRD=1: an overlap heard again at the same time
        if std::env::var_os("THIRD").is_some() { s.spawn(|| rtranslator_native::onnx::pool::working_on(rtranslator_native::onnx::pool::Work::Rehearing, || encoder(nth, 2 * layers))); }
        (d.join().unwrap(), e.join().unwrap())
    });
    let both = t.elapsed().as_secs_f64();
    println!("alone: decoder {:.0} ms, encoder {:.0} ms | together: decoder {:.0} ms, encoder {:.0} ms, wall {:.0} ms (sum alone {:.0})",
        da * 1e3, ea * 1e3, dt * 1e3, et * 1e3, both * 1e3, (da + ea) * 1e3);
    println!("{}", SINK.load(Ordering::Relaxed) > u64::MAX - 1);
}
