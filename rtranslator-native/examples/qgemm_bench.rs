//! Parakeet encoder's DynamicQuantizeMatMul shapes on arm64: the whole operator (quantize, dots, scale) on the
//! worker threads, and the dot kernel alone on one thread with its MAC rate, to see what part of the product is the
//! kernel. Usage: RTRANSLATOR_THREADS=4 qgemm_bench [rows]
#[cfg(target_arch = "aarch64")]
fn main() {
    use rtranslator_native::onnx::{model::Node, qgemm_neon as q, quant, tensor::{Data, Tensor}};
    use std::time::Instant;
    let m: usize = std::env::args().nth(1).and_then(|v| v.parse().ok()).unwrap_or(126);
    let mut seed = 7u32;
    let mut rnd = move || { seed = seed.wrapping_mul(1103515245).wrapping_add(12345); seed >> 8 };
    let node = Node { name: "q".into(), op_type: "DynamicQuantizeMatMul".into(), domain: "com.microsoft".into(), inputs: vec![], outputs: vec![], attrs: Default::default(), const_inputs: vec![] };
    for &(k, n) in &[(1024usize, 4096usize), (4096, 1024), (1024, 1024), (1024, 2048)] {
        let a = Tensor::f32(vec![1, m, k], (0..m * k).map(|_| (rnd() % 2000) as f32 / 100.0 - 10.0).collect());
        let mut b = Tensor { shape: vec![k, n], data: Data::I8((0..k * n).map(|_| rnd() as i8).collect()) };
        quant::pack_only(&mut b);
        let bs = Tensor::f32(vec![n], (0..n).map(|j| 0.001 + j as f32 * 1e-6).collect());
        let ins = [Some(&a), Some(&b), Some(&bs)];
        let reps = 20;
        let _ = quant::dynamic_quantize_matmul(&node, &ins, 0).unwrap();
        let t = Instant::now();
        for _ in 0..reps { std::hint::black_box(quant::dynamic_quantize_matmul(&node, &ins, 0).unwrap()); }
        let whole = t.elapsed().as_secs_f64() / reps as f64 * 1e3;
        let Data::Packed(pb, _) = &b.data else { panic!("not packed") };
        let a8: Vec<i8> = (0..m * pb.kp).map(|_| rnd() as i8).collect();
        let ai = q::interleave(&a8, m, pb.kp);
        let mut d = vec![0i32; m * n];
        let t = Instant::now();
        for _ in 0..reps { unsafe { q::dots_pre(&a8, &ai, m, pb, 0, n, &mut d) }; }
        let kern = t.elapsed().as_secs_f64() / reps as f64 * 1e3;
        let gmac = (m * k * n) as f64 / (kern * 1e-3) / 1e9;
        // trial: B as column pairs ([j/2][t/8][col 2p, col 2p+1] 16 bytes), one 128-bit load per pair
        let bi = exp::interleave_b(pb);
        let mut e = vec![0i32; m * n];
        let t = Instant::now();
        for _ in 0..reps { unsafe { exp::dots_bi(&ai, m, pb.kp, &bi, n, 0, n, &mut e, false) }; }
        let k1 = t.elapsed().as_secs_f64() / reps as f64 * 1e3;
        assert!(d == e, "pair-interleaved B differs");
        let t = Instant::now();
        for _ in 0..reps { unsafe { exp::dots_bi(&ai, m, pb.kp, &bi, n, 0, n, &mut e, true) }; }
        let k2 = t.elapsed().as_secs_f64() / reps as f64 * 1e3;
        assert!(d == e, "columns-outer differs");
        println!("   trial B pairs {k1:.2} ms, B pairs columns outer {k2:.2} ms");
        println!("m {m} k {k} n {n}: operator {whole:.2} ms ({} threads) | kernel 1 thread {kern:.2} ms = {gmac:.1} GMAC/s", rtranslator_native::onnx::par::threads());
    }
}
#[cfg(target_arch = "aarch64")]
mod exp {
    use std::arch::aarch64::*;
    use rtranslator_native::onnx::tensor::PackedB;

    #[inline]
    #[target_feature(enable = "i8mm")]
    unsafe fn smmla(acc: int32x4_t, a: int8x16_t, b: int8x16_t) -> int32x4_t {
        let mut r = acc;
        std::arch::asm!("smmla {r:v}.4s, {a:v}.16b, {b:v}.16b", r = inout(vreg) r, a = in(vreg) a, b = in(vreg) b, options(pure, nomem, nostack));
        r
    }

    pub fn interleave_b(pb: &PackedB) -> Vec<i8> {
        let (n, kp) = (pb.n, pb.kp);
        let pairs = n.div_ceil(2);
        let mut bi = vec![0i8; pairs * 2 * kp];
        for p in 0..pairs { for r in 0..2 { let j = 2 * p + r; if j >= n { continue; }
            for tb in 0..kp / 8 { let d = p * 2 * kp + tb * 16 + r * 8; bi[d..d + 8].copy_from_slice(&pb.data[j * kp + tb * 8..j * kp + tb * 8 + 8]); } } }
        bi
    }

    /// 8 x 8 tiles from interleaved A and B; j0 even. cols_outer: for each 8 columns, all row groups (B tile stays in L1).
    #[target_feature(enable = "i8mm")]
    pub unsafe fn dots_bi(ai: &[i8], m: usize, kp: usize, bi: &[i8], n: usize, j0: usize, j1: usize, out: &mut [i32], cols_outer: bool) {
        let w = j1 - j0;
        let pairs = m.div_ceil(2);
        let zpair = vec![0i8; 2 * kp];
        let bpairs = n.div_ceil(2);
        let tile = |p0: usize, j: usize, out: &mut [i32]| {
            let ap: [*const i8; 4] = std::array::from_fn(|q| if p0 + q < pairs { ai.as_ptr().add((p0 + q) * 2 * kp) } else { zpair.as_ptr() });
            let bp: [*const i8; 4] = std::array::from_fn(|c| if j / 2 + c < bpairs && j + 2 * c < j1 { bi.as_ptr().add((j / 2 + c) * 2 * kp) } else { zpair.as_ptr() });
            let mut acc = [[vdupq_n_s32(0); 4]; 4];
            let mut t = 0;
            while t < kp {
                let a: [int8x16_t; 4] = std::array::from_fn(|q| vld1q_s8(ap[q].add(2 * t)));
                let b: [int8x16_t; 4] = std::array::from_fn(|c| vld1q_s8(bp[c].add(2 * t)));
                for q in 0..4 { for c in 0..4 { acc[q][c] = smmla(acc[q][c], a[q], b[c]); } }
                t += 8;
            }
            for q in 0..4 { for c in 0..4 {
                let mut l = [0i32; 4];
                vst1q_s32(l.as_mut_ptr(), acc[q][c]);
                for (e, &x) in l.iter().enumerate() {
                    let (i, jj) = (2 * (p0 + q) + e / 2, j + 2 * c + e % 2);
                    if i < m && jj < j1 { *out.get_unchecked_mut(i * w + (jj - j0)) = x; }
                }
            } }
        };
        if cols_outer {
            let mut j = j0; while j < j1 { let mut p0 = 0; while p0 < pairs { tile(p0, j, out); p0 += 4; } j += 8; }
        } else {
            let mut p0 = 0; while p0 < pairs { let mut j = j0; while j < j1 { tile(p0, j, out); j += 8; } p0 += 4; }
        }
    }
}

#[cfg(not(target_arch = "aarch64"))]
fn main() { eprintln!("arm64 only"); }
