//! Why more threads do not make a phone faster (Pixel 10, 12-28: the encoder takes 1.4 s on 1 thread and 0.9 s on 4,
//! an ARM server 0.94 s and 0.31 s). Four causes, each alone, on 1, 2, 4 and 6 threads of the app's pool:
//!   compute   arithmetic in registers only: cores and clock
//!   read      one 64 MB block read: memory bandwidth
//!   fresh     1 MB per task allocated, written and freed, as the operators' outputs are: page faults
//!   kept      the same writes into memory kept between the calls
//! Work per second over the first 60 ms after a pause of 300 ms ("start"), and from 400 ms on ("warm"): a low start is
//! the clock still rising. Page faults per call and the clock of each core at the end are printed too. About 15 s, no
//! model needed. Usage: scale_bench
use rtranslator_native::onnx::pool;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::Mutex;
use std::time::{Duration, Instant};

const TASK: usize = 1 << 20;

fn compute() -> u64 {
    let mut x = std::hint::black_box(1u64);
    for _ in 0..200_000 { x = std::hint::black_box(x.wrapping_mul(6364136223846793005).wrapping_add(1)); }
    x
}

/// minor page faults of this process so far
fn faults() -> u64 {
    let s = std::fs::read_to_string("/proc/self/stat").unwrap_or_default();
    s.rsplit(')').next().and_then(|r| r.split_whitespace().nth(7)).and_then(|v| v.parse().ok()).unwrap_or(0)
}

/// calls per second of `f` in the two stretches, faults per call
fn rate(f: &dyn Fn()) -> (f64, f64, f64) {
    std::thread::sleep(Duration::from_millis(300));
    let (t0, before) = (Instant::now(), faults());
    let (mut early, mut late, mut calls) = (0u32, 0u32, 0u32);
    let (mut early_end, mut late_start) = (0f64, None);
    while t0.elapsed() < Duration::from_millis(700) {
        let s = t0.elapsed().as_secs_f64();
        f();
        calls += 1;
        if s < 0.06 { early += 1; early_end = t0.elapsed().as_secs_f64(); }
        if s >= 0.4 { late_start.get_or_insert(s); late += 1; }
    }
    let end = t0.elapsed().as_secs_f64();
    (early as f64 / early_end, late as f64 / (end - late_start.unwrap_or(0.0)), (faults() - before) as f64 / calls as f64)
}

fn main() {
    if std::env::var_os("NO_KEEP").is_some() { rtranslator_native::MEMORY.set_on(false); }   // memory taken from the system each time
    let sink = AtomicU64::new(0);
    let big: Vec<u64> = (0..(64 << 20) / 8).map(|i| i as u64).collect();
    let kept: Vec<Mutex<Vec<u8>>> = (0..24).map(|_| Mutex::new(vec![1u8; TASK])).collect();
    println!("cores used by the pool: {:?}", pool::active_cpus());
    println!("work\tthreads\tstart\twarm\tfaults/call\t(start and warm: tasks per ms)");
    for name in ["compute", "read", "fresh", "kept"] {
        for th in [1usize, 2, 4, 6] {
            let n = 4 * th;
            let part = big.len() / n;
            let task = |i: usize| match name {
                "compute" => { sink.fetch_add(compute() & 1, Ordering::Relaxed); }
                "read" => { sink.fetch_add(big[i * part..(i + 1) * part].iter().fold(0u64, |a, &b| a ^ b) & 1, Ordering::Relaxed); }
                "fresh" => { let mut v = vec![0u8; TASK]; std::hint::black_box(&mut v).fill(i as u8 + 1); std::hint::black_box(&v); }
                _ => { let mut v = kept[i].lock().unwrap(); std::hint::black_box(&mut *v).fill(i as u8 + 1); }
            };
            let (start, warm, pf) = rate(&|| pool::run(n, th, &task));
            // "read" splits one block: its unit is a megabyte
            let unit = if name == "read" { 64.0 } else { n as f64 } / 1000.0;
            println!("{name}\t{th}\t{:.2}\t{:.2}\t{pf:.0}", start * unit, warm * unit);
        }
        let mhz: Vec<String> = (0..pool::cpu_count()).map(|c| std::fs::read_to_string(format!("/sys/devices/system/cpu/cpu{c}/cpufreq/scaling_cur_freq"))
            .ok().and_then(|s| s.trim().parse::<u64>().ok()).map_or("?".into(), |k| (k / 1000).to_string())).collect();
        println!("  clock of each core, MHz: {}", mhz.join(" "));
    }
    println!("{}", sink.load(Ordering::Relaxed) > u64::MAX - 1);
}
