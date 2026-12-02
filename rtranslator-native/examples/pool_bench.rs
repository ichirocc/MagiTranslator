//! Cost of one dispatch to the resident pool: many runs of `threads` trivial tasks, then of tasks the size of a
//! PLaMo decode matmul slice (~20 us each).
//! Usage: pool_bench [threads] [runs]
use std::sync::atomic::{AtomicU64, Ordering};
fn main() {
    let a: Vec<String> = std::env::args().collect();
    let nth: usize = a.get(1).map_or(4, |s| s.parse().unwrap());
    let runs: usize = a.get(2).map_or(20000, |s| s.parse().unwrap());
    let sink = AtomicU64::new(0);
    for (name, work) in [("empty tasks", 0u64), ("~20 us tasks", 20_000)] {
        let t = std::time::Instant::now();
        for r in 0..runs {
            rtranslator_native::onnx::pool::run(nth, nth, &|i| {
                let mut x = (i + r) as u64;
                for _ in 0..work { x = x.wrapping_mul(6364136223846793005).wrapping_add(1); }
                sink.fetch_add(x & 1, Ordering::Relaxed);
            });
        }
        println!("{name}: {:.2} us per run ({nth} threads)", t.elapsed().as_secs_f64() * 1e6 / runs as f64);
    }
    println!("{}", sink.load(Ordering::Relaxed) > u64::MAX - 1);
}
