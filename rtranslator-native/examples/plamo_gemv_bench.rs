//! Time of one-row (GEMV) Q4_K and Q6_K matrix products of PLaMo 0.8B's sizes on random blocks, and a checksum of
//! the results (to compare kernel versions: the same checksum, less time).
//! Usage: plamo_gemv_bench [reps] [threads]
use rtranslator_native::plamo::matmul::{matmul_mt, Weights};
fn main() {
    let a: Vec<String> = std::env::args().collect();
    let reps: usize = a.get(1).map_or(20, |s| s.parse().unwrap());
    let nth: usize = a.get(2).map_or(1, |s| s.parse().unwrap());
    let mut seed = 0x2545F4914F6CDD1Du64;
    let mut rnd = || { seed ^= seed << 13; seed ^= seed >> 7; seed ^= seed << 17; seed };
    let k = 1536;
    for (name, n, bb) in [("q4k 1536x4096", 4096usize, 144usize), ("q6k 1536x4096", 4096, 210)] {
        let mut w: Vec<u8> = (0..n * k / 256 * bb).map(|_| rnd() as u8).collect();
        for blk in w.chunks_exact_mut(bb) {   // sane f16 scales
            let off = if bb == 144 { 0 } else { 208 };
            blk[off] = 0; blk[off + 1] = 0x24;
            if bb == 144 { blk[2] = 0; blk[3] = 0x20; }
        }
        let x: Vec<f32> = (0..k).map(|_| (rnd() % 2001) as f32 / 1000.0 - 1.0).collect();
        let wt = if bb == 144 { Weights::Q4K(&w) } else { Weights::Q6K(&w) };
        let mut y = matmul_mt(&wt, n, k, &x, 1, nth);
        let t = std::time::Instant::now();
        for _ in 0..reps { y = matmul_mt(&wt, n, k, &x, 1, nth); }
        let ms = t.elapsed().as_secs_f64() * 1000.0 / reps as f64;
        let sum = y.iter().fold(0u64, |h, v| (h ^ v.to_bits() as u64).wrapping_mul(0x100000001b3));
        println!("{name}: {ms:.2} ms, checksum {sum:016x}");
    }
}
