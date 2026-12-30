//! Integer GEMM on arm64 with the dotprod extension (SDOT), for DynamicQuantizeMatMul /
//! MatMulIntegerToFloat / ConvInteger. Integer sums are exact in any order, so this gives the same
//! integers as the portable loop:
//!   sum((a - za)(b - zb)) = sum(a8 * b) - zb * sum(a8) - za8 * sum(b) + k * za8 * zb
//! with a8 = a - 128, za8 = za - 128 (u8 activations shifted to i8 for SDOT; b is i8 already, or u8 shifted
//! the same way with zb - 128). The weights are packed once per initializer ([n][k], k padded to 16).

#![cfg(target_arch = "aarch64")]

use std::arch::aarch64::*;
use std::collections::{BTreeMap, HashMap};
use std::sync::{Arc, Mutex, MutexGuard, OnceLock};

pub fn available() -> bool {
    static A: OnceLock<bool> = OnceLock::new();
    *A.get_or_init(|| std::arch::is_aarch64_feature_detected!("dotprod") && std::env::var_os("RTRANSLATOR_NO_SDOT").is_none())
}

pub use super::tensor::PackedB;

pub fn pack(b: &[i8], k: usize, n: usize) -> PackedB {
    let kp = (k + 15) / 16 * 16;
    let mut data = vec![0i8; n.div_ceil(2) * 2 * kp];
    let mut colsum = vec![0i32; n];
    for t in 0..k {
        let row = &b[t * n..(t + 1) * n];
        for j in 0..n { data[PackedB::index(kp, j, t)] = row[j]; colsum[j] += row[j] as i32; }
    }
    PackedB { n, k, kp, data, colsum }
}

/// The packed copies, by the address of their source bytes, k and n; and the constant weights (address, length) they
/// may be kept for: see `keep`.
#[derive(Default)]
struct Store { packed: HashMap<(usize, usize, usize), Arc<PackedB>>, consts: BTreeMap<usize, usize> }

fn store() -> MutexGuard<'static, Store> {
    static S: OnceLock<Mutex<Store>> = OnceLock::new();
    S.get_or_init(Mutex::default).lock().unwrap_or_else(|e| e.into_inner())
}

/// The bytes at `ranges` (address, length) are constant weights: `packed` keeps their packed copies until `forget`.
pub fn keep(ranges: &[(usize, usize)]) { store().consts.extend(ranges.iter().copied()); }

/// The weights at `ranges` are about to be freed: their packed copies go too. A copy that stayed behind was memory
/// lost for good (a model released and loaded again: 600 MB a time for Parakeet), and the next model's weight at the
/// same address would have been computed with it.
pub fn forget(ranges: &[(usize, usize)]) {
    let mut s = store();
    for (a, _) in ranges { s.consts.remove(a); }
    s.packed.retain(|k, _| !ranges.iter().any(|&(a, len)| (a..a + len).contains(&k.0)));
}

/// Packed weights, cached by the address and size of the source bytes when these are constant weights (`keep`); any
/// other B is packed per call, as with cache = false.
pub fn packed(src_addr: usize, b: impl FnOnce() -> Vec<i8>, k: usize, n: usize, cache: bool) -> Arc<PackedB> {
    if !cache { return Arc::new(pack(&b(), k, n)); }
    let key = (src_addr, k, n);
    if let Some(p) = store().packed.get(&key) { return p.clone(); }
    let p = Arc::new(pack(&b(), k, n));
    let mut s = store();
    if s.consts.range(..=src_addr).next_back().is_some_and(|(&a, &len)| src_addr < a + len) { s.packed.insert(key, p.clone()); }
    p
}

/// # Safety
/// The CPU has dotprod (`available`).
#[inline(always)]
unsafe fn sdot(acc: int32x4_t, a: int8x16_t, b: int8x16_t) -> int32x4_t {
    let mut r = acc;
    std::arch::asm!("sdot {r:v}.4s, {a:v}.16b, {b:v}.16b", r = inout(vreg) r, a = in(vreg) a, b = in(vreg) b, options(pure, nomem, nostack));
    r
}

/// What the kernels below read and write without a check of their own: `m` rows of A, columns j0..j1 of B, `out`.
fn check(a: usize, m: usize, pb: &PackedB, j0: usize, j1: usize, out: &[i32]) {
    assert!(j0 <= j1 && j1 <= pb.n && a >= m * pb.kp && out.len() >= m * (j1 - j0), "integer product: {a} for {m} x {}, {} for columns {j0}..{j1} of {}", pb.kp, out.len(), pb.n);
}

/// Raw dot products D[i][j] = sum_t a8[i][t] * b8[t][j] for rows of `a8` (m rows of kp bytes, zero padded)
/// and columns j0..j1 of `pb`, written to `out` (m x (j1 - j0)).
///
/// # Safety
/// The CPU has dotprod (`available`); `pb` was made by `pack` or `PackedB::from_rows`. The lengths are checked here.
pub unsafe fn dots(a8: &[i8], m: usize, pb: &PackedB, j0: usize, j1: usize, out: &mut [i32]) {
    check(a8.len(), m, pb, j0, j1, out);
    // decoder steps (1-7 rows; Whisper's batch-2 beam step has 2): SDOT. Device log 2026-12-02 (magi.27, Pixel 10 Pro XL):
    // DynamicQuantizeMatMul per Whisper decoder step was ~190 ms with 1 row (SDOT) but 620-900 ms with 2 rows (SMMLA).
    // SMMLA is kept for the encoders (hundreds of rows). Integer sums: identical either way.
    if i8mm() && m >= 8 { if no_mmla8() { dots_mmla(a8, m, pb, j0, j1, out) } else { dots_mmla8(a8, m, pb, j0, j1, out) } } else { dots_sdot(a8, m, pb, j0, j1, out) }
}

fn no_mmla8() -> bool {
    static A: OnceLock<bool> = OnceLock::new();
    *A.get_or_init(|| std::env::var_os("RTRANSLATOR_NO_MMLA8").is_some())
}

/// Whether `dots` of `m` rows reads A interleaved in row pairs (dots_mmla8): then a caller that splits the columns
/// over threads interleaves A once (`interleave`) and passes it to `dots_pre`, instead of every column chunk
/// interleaving the whole of A again (16 chunks of a 126 x 4096 product: 8 MB copied per call).
pub fn wants_interleaved(m: usize) -> bool { i8mm() && m >= 8 && !no_mmla8() }

/// `dots` with A already interleaved by `interleave` when `wants_interleaved(m)` (else `ai` is not read).
///
/// # Safety
/// As `dots`.
pub unsafe fn dots_pre(a8: &[i8], ai: &[i8], m: usize, pb: &PackedB, j0: usize, j1: usize, out: &mut [i32]) {
    if wants_interleaved(m) { check(ai.len(), m, pb, j0, j1, out); dots_mmla8_pre(ai, m, pb, j0, j1, out) } else { dots(a8, m, pb, j0, j1, out) }
}

/// Tensor G5 (Pixel 10 Pro XL) has i8mm: SMMLA does a 2x2 block over 8 k per instruction, twice SDOT's work.
pub fn i8mm() -> bool {
    static A: OnceLock<bool> = OnceLock::new();
    *A.get_or_init(|| std::arch::is_aarch64_feature_detected!("i8mm") && std::env::var_os("RTRANSLATOR_NO_I8MM").is_none())
}

/// # Safety
/// The CPU has i8mm.
#[inline]
#[target_feature(enable = "i8mm")]
unsafe fn smmla(acc: int32x4_t, a: int8x16_t, b: int8x16_t) -> int32x4_t {
    let mut r = acc;
    std::arch::asm!("smmla {r:v}.4s, {a:v}.16b, {b:v}.16b", r = inout(vreg) r, a = in(vreg) a, b = in(vreg) b, options(pure, nomem, nostack));
    r
}

/// The same dot products with SMMLA, 4 rows x 4 columns per tile; each lane pair holds
/// [r0c0, r0c1, r1c0, r1c1] of a 2x2 block. Missing rows / columns read a zero row (their sums are not stored).
///
/// # Safety
/// The CPU has i8mm; the lengths are those `check` asks for (A as rows of kp bytes).
#[target_feature(enable = "i8mm")]
pub unsafe fn dots_mmla(a8: &[i8], m: usize, pb: &PackedB, j0: usize, j1: usize, out: &mut [i32]) {
    let kp = pb.kp;
    let w = j1 - j0;
    let zero = vec![0i8; 2 * kp];
    let (pj0, pj1) = (j0 / 2, j1.div_ceil(2));   // column pairs read; a column outside j0..j1 is not stored
    let mut i = 0;
    while i < m {
        let lower = m - i > 2;   // rows i+2, i+3 exist
        let ap: [*const i8; 4] = std::array::from_fn(|r| if i + r < m { a8.as_ptr().add((i + r) * kp) } else { zero.as_ptr() });
        let mut pj = pj0;
        while pj < pj1 {
            let bp: [*const i8; 2] = std::array::from_fn(|c| if pj + c < pj1 { pb.data.as_ptr().add((pj + c) * 2 * kp) } else { zero.as_ptr() });
            let mut acc = [vdupq_n_s32(0); 4]; // (rows 01|23) x (cols 01|23)
            let mut t = 0;
            while t < kp {
                let a01 = vcombine_s8(vld1_s8(ap[0].add(t)), vld1_s8(ap[1].add(t)));
                let a23 = vcombine_s8(vld1_s8(ap[2].add(t)), vld1_s8(ap[3].add(t)));
                let b01 = vld1q_s8(bp[0].add(2 * t));
                let b23 = vld1q_s8(bp[1].add(2 * t));
                acc[0] = smmla(acc[0], a01, b01);
                acc[1] = smmla(acc[1], a01, b23);
                if lower { acc[2] = smmla(acc[2], a23, b01); acc[3] = smmla(acc[3], a23, b23); }
                t += 8;
            }
            for (q, v) in acc.iter().enumerate() {
                let mut l = [0i32; 4];
                vst1q_s32(l.as_mut_ptr(), *v);
                let (r0, c0) = ((q / 2) * 2, (q % 2) * 2);
                for (e, &x) in l.iter().enumerate() {
                    let (r, jj) = (r0 + e / 2, 2 * pj + c0 + e % 2);
                    if i + r < m && jj >= j0 && jj < j1 { out[(i + r) * w + (jj - j0)] = x; }
                }
            }
            pj += 2;
        }
        i += 4;
    }
}

/// SMMLA with an 8 x 8 tile (16 accumulators, 4 row pairs x 4 column pairs): A is interleaved once per call as
/// row pairs ([t/8][row 2p, row 2p+1] 16 bytes), so a row pair is one 128-bit load; B column pairs are two 64-bit
/// loads. 8 A/B register loads per 16 SMMLA instead of 8 per 4 (dots_mmla), the kernel was load-bound. Integer
/// sums: identical. Missing rows are zero rows, missing columns read a zero row (their sums are not stored).
///
/// # Safety
/// As `dots_mmla`.
#[target_feature(enable = "i8mm")]
pub unsafe fn dots_mmla8(a8: &[i8], m: usize, pb: &PackedB, j0: usize, j1: usize, out: &mut [i32]) {
    dots_mmla8_pre(&interleave(a8, m, pb.kp), m, pb, j0, j1, out)
}

/// A (m rows of kp bytes) as row pairs, [t/8][row 2p, row 2p+1] 16 bytes each, for dots_mmla8 (a missing last row
/// is zeros). Row pairs filled in parallel.
pub fn interleave(a8: &[i8], m: usize, kp: usize) -> Vec<i8> {
    let pairs = m.div_ceil(2);
    let mut ai = vec![0i8; pairs * 2 * kp];
    super::par::chunks(&mut ai, 2 * kp * 8, super::par::threads().min(pairs.div_ceil(8)).max(1), |ci, c| {
        for (pp, dst) in c.chunks_mut(2 * kp).enumerate() {
            let p = ci * 8 + pp;
            for r in 0..2 {
                let i = 2 * p + r;
                if i >= m { continue; }
                let src = &a8[i * kp..(i + 1) * kp];
                for tb in 0..kp / 8 {
                    let d = tb * 16 + r * 8;
                    dst[d..d + 8].copy_from_slice(&src[tb * 8..tb * 8 + 8]);
                }
            }
        }
    });
    ai
}

/// # Safety
/// As `dots_mmla`, with `ai` made by `interleave` for the same m and kp.
#[target_feature(enable = "i8mm")]
unsafe fn dots_mmla8_pre(ai: &[i8], m: usize, pb: &PackedB, j0: usize, j1: usize, out: &mut [i32]) {
    let kp = pb.kp;
    let w = j1 - j0;
    let pairs = m.div_ceil(2);
    let zpair = vec![0i8; 2 * kp];
    let (pj0, pj1) = (j0 / 2, j1.div_ceil(2));   // column pairs read; a column outside j0..j1 is not stored
    // 8 columns at a time over all rows: their 8 x kp bytes of B stay in L1 while A streams (measured on the ARM
    // runner, B in pairs and this order: 22% less time than rows outer with B read column by column)
    let mut pj = pj0;
    while pj < pj1 {
        let bp: [*const i8; 4] = std::array::from_fn(|c| if pj + c < pj1 { pb.data.as_ptr().add((pj + c) * 2 * kp) } else { zpair.as_ptr() });
        let mut p0 = 0;
        while p0 < pairs {
            let ap: [*const i8; 4] = std::array::from_fn(|q| if p0 + q < pairs { ai.as_ptr().add((p0 + q) * 2 * kp) } else { zpair.as_ptr() });
            let mut acc = [[vdupq_n_s32(0); 4]; 4];
            let mut t = 0;
            while t < kp {
                let a: [int8x16_t; 4] = std::array::from_fn(|q| vld1q_s8(ap[q].add(2 * t)));
                let b: [int8x16_t; 4] = std::array::from_fn(|c| vld1q_s8(bp[c].add(2 * t)));
                for q in 0..4 { for c in 0..4 { acc[q][c] = smmla(acc[q][c], a[q], b[c]); } }
                t += 8;
            }
            for q in 0..4 {
                for c in 0..4 {
                    let mut l = [0i32; 4];
                    vst1q_s32(l.as_mut_ptr(), acc[q][c]);
                    for (e, &x) in l.iter().enumerate() {
                        let (i, jj) = (2 * (p0 + q) + e / 2, 2 * (pj + c) + e % 2);
                        if i < m && jj >= j0 && jj < j1 { *out.get_unchecked_mut(i * w + (jj - j0)) = x; }
                    }
                }
            }
            p0 += 4;
        }
        pj += 4;
    }
}

/// # Safety
/// The CPU has dotprod; the lengths are those `check` asks for (A as rows of kp bytes).
#[target_feature(enable = "dotprod")]
pub unsafe fn dots_sdot(a8: &[i8], m: usize, pb: &PackedB, j0: usize, j1: usize, out: &mut [i32]) {
    let kp = pb.kp;
    let w = j1 - j0;
    let zero = vec![0i8; 2 * kp];
    let (pj0, pj1) = (j0 / 2, j1.div_ceil(2));   // column pairs read; a column outside j0..j1 is not stored
    let mut i = 0;
    while i < m {
        let rows = (m - i).min(4);
        let mut pj = pj0;
        while pj < pj1 {
            let bp: [*const i8; 2] = std::array::from_fn(|c| if pj + c < pj1 { pb.data.as_ptr().add((pj + c) * 2 * kp) } else { zero.as_ptr() });
            // a pair's 8 k against a row's 8 k repeated: lanes 0, 1 sum the even column, lanes 2, 3 the odd one
            let mut acc = [[vdupq_n_s32(0); 2]; 4];
            let mut t = 0;
            while t < kp {
                let bv = [vld1q_s8(bp[0].add(2 * t)), vld1q_s8(bp[1].add(2 * t))];
                for r in 0..rows {
                    let av = vreinterpretq_s8_s64(vld1q_dup_s64(a8.as_ptr().add((i + r) * kp + t) as *const i64));
                    acc[r][0] = sdot(acc[r][0], av, bv[0]);
                    acc[r][1] = sdot(acc[r][1], av, bv[1]);
                }
                t += 8;
            }
            let j = 2 * pj;
            for r in 0..rows {
                // columns j .. j+3 by pairwise adds (exact integers)
                let v = vpaddq_s32(acc[r][0], acc[r][1]);
                if j >= j0 && j + 4 <= j1 {
                    vst1q_s32(out.as_mut_ptr().add((i + r) * w + (j - j0)), v);
                } else {
                    let mut l = [0i32; 4];
                    vst1q_s32(l.as_mut_ptr(), v);
                    for (c, &x) in l.iter().enumerate() { if j + c >= j0 && j + c < j1 { out[(i + r) * w + (j + c - j0)] = x; } }
                }
            }
            pj += 2;
        }
        i += 4;
    }
}

/// sum_t a[t] * b[t] over two i8 slices of the same length (MatMulNBits block sums). Integer: exact in any order.
///
/// # Safety
/// The CPU has dotprod. Reads stay within the shorter slice.
#[target_feature(enable = "dotprod")]
pub unsafe fn dot_i8(a: &[i8], b: &[i8]) -> i32 {
    let n = a.len().min(b.len());
    let (mut acc0, mut acc1) = (vdupq_n_s32(0), vdupq_n_s32(0));
    let mut c = 0;
    while c + 32 <= n {
        acc0 = sdot(acc0, vld1q_s8(a.as_ptr().add(c)), vld1q_s8(b.as_ptr().add(c)));
        acc1 = sdot(acc1, vld1q_s8(a.as_ptr().add(c + 16)), vld1q_s8(b.as_ptr().add(c + 16)));
        c += 32;
    }
    while c + 16 <= n {
        acc0 = sdot(acc0, vld1q_s8(a.as_ptr().add(c)), vld1q_s8(b.as_ptr().add(c)));
        c += 16;
    }
    let mut s = vaddvq_s32(vaddq_s32(acc0, acc1));
    while c < n { s += a[c] as i32 * b[c] as i32; c += 1; }
    s
}

#[cfg(test)]
mod tests {
    #[test]
    fn mmla_equals_sdot() {
        if !super::i8mm() || !super::available() { return; }
        let mut seed = 12345u32;
        let mut rnd = || { seed = seed.wrapping_mul(1103515245).wrapping_add(12345); (seed >> 16) as i8 };
        for &(m, k, n) in &[(1, 7, 3), (5, 33, 9), (17, 64, 13), (4, 16, 4), (3, 200, 37), (9, 72, 8), (23, 40, 21), (16, 768, 33)] {
            let a: Vec<i8> = (0..m * k).map(|_| rnd()).collect();
            let b: Vec<i8> = (0..k * n).map(|_| rnd()).collect();
            let pb = super::pack(&b, k, n);
            let mut a8 = vec![0i8; m * pb.kp];
            for i in 0..m { a8[i * pb.kp..i * pb.kp + k].copy_from_slice(&a[i * k..(i + 1) * k]); }
            for &(j0, j1) in &[(0, n), (1, n), (1, n.saturating_sub(1).max(1)), (n / 3, n)] {
                let (mut x, mut y) = (vec![7; m * (j1 - j0)], vec![9; m * (j1 - j0)]);
                unsafe { super::dots_sdot(&a8, m, &pb, j0, j1, &mut x); super::dots_mmla(&a8, m, &pb, j0, j1, &mut y); }
                let want: Vec<i32> = (0..m).flat_map(|i| (j0..j1).map(move |j| (i, j)))
                    .map(|(i, j)| (0..k).map(|t| a[i * k + t] as i32 * b[t * n + j] as i32).sum()).collect();
                assert_eq!(x, want, "sdot against the definition {m} {k} {n} {j0}");
                assert_eq!(x, y, "{m} {k} {n} {j0}");
                let mut z = vec![5; m * (j1 - j0)];
                unsafe { super::dots_mmla8(&a8, m, &pb, j0, j1, &mut z); }
                assert_eq!(x, z, "mmla8 {m} {k} {n} {j0}");
            }
        }
    }
}

/// sum_t q[t] * (w[t] - 8) with w packed two 4-bit values per byte (low nibble first), unpacked in registers
/// (no buffer): MatMulNBits 4-bit block sums. `packed.len()` must be a multiple of 16 and q.len() = 2 * that.
/// Integer: the same sum as unpacking first.
#[target_feature(enable = "dotprod")]
pub unsafe fn dot_q4(q: &[i8], packed: &[u8]) -> i32 {
    let (mut acc0, mut acc1) = (vdupq_n_s32(0), vdupq_n_s32(0));
    let (m, eight) = (vdupq_n_u8(15), vdupq_n_s8(8));
    let mut c = 0;
    while c + 16 <= packed.len() {
        let p = vld1q_u8(packed.as_ptr().add(c));
        let (lo, hi) = (vandq_u8(p, m), vshrq_n_u8::<4>(p));
        let w0 = vsubq_s8(vreinterpretq_s8_u8(vzip1q_u8(lo, hi)), eight);   // values 2c .. 2c+15
        let w1 = vsubq_s8(vreinterpretq_s8_u8(vzip2q_u8(lo, hi)), eight);   // values 2c+16 .. 2c+31
        acc0 = sdot(acc0, vld1q_s8(q.as_ptr().add(2 * c)), w0);
        acc1 = sdot(acc1, vld1q_s8(q.as_ptr().add(2 * c + 16)), w1);
        c += 16;
    }
    vaddvq_s32(vaddq_s32(acc0, acc1))
}

#[cfg(test)]
mod q4_tests {
    #[test]
    fn dot_q4_matches_unpacked() {
        if !super::available() { return; }
        let mut seed = 12345u32;
        let mut r = || { seed = seed.wrapping_mul(1664525).wrapping_add(1013904223); seed >> 8 };
        for len in [16usize, 32, 64] {
            let packed: Vec<u8> = (0..len).map(|_| r() as u8).collect();
            let q: Vec<i8> = (0..2 * len).map(|_| ((r() % 255) as i32 - 127) as i8).collect();
            let mut want = 0i32;
            for (t, &b) in packed.iter().enumerate() {
                want += q[2 * t] as i32 * ((b & 15) as i32 - 8) + q[2 * t + 1] as i32 * ((b >> 4) as i32 - 8);
            }
            assert_eq!(unsafe { super::dot_q4(&q, &packed) }, want);
        }
    }
}

/// SMMLA 2x2 block sums: [r0.c0, r0.c1, r1.c0, r1.c1] over slices of the same length (a multiple of 8).
/// MatMulNBits: two rows of A against two columns of B per instruction. Integer: exact.
#[target_feature(enable = "i8mm")]
pub unsafe fn dots_2x2(r0: &[i8], r1: &[i8], c0: &[i8], c1: &[i8]) -> [i32; 4] {
    let mut acc = vdupq_n_s32(0);
    let mut c = 0;
    while c + 8 <= r0.len() {
        let a = vcombine_s8(vld1_s8(r0.as_ptr().add(c)), vld1_s8(r1.as_ptr().add(c)));
        let b = vcombine_s8(vld1_s8(c0.as_ptr().add(c)), vld1_s8(c1.as_ptr().add(c)));
        acc = smmla(acc, a, b);
        c += 8;
    }
    let mut out = [0i32; 4];
    vst1q_s32(out.as_mut_ptr(), acc);
    out
}

#[cfg(test)]
mod mmla_tests {
    #[test]
    fn dots_2x2_matches_scalar() {
        if !super::i8mm() { return; }
        let mut seed = 777u32;
        let mut r = || { seed = seed.wrapping_mul(1664525).wrapping_add(1013904223); ((seed >> 8) % 255) as i32 - 127 };
        for len in [8usize, 64, 128] {
            let v: Vec<Vec<i8>> = (0..4).map(|_| (0..len).map(|_| r() as i8).collect()).collect();
            let d = |a: &[i8], b: &[i8]| a.iter().zip(b).map(|(&x, &y)| x as i32 * y as i32).sum::<i32>();
            let got = unsafe { super::dots_2x2(&v[0], &v[1], &v[2], &v[3]) };
            assert_eq!(got, [d(&v[0], &v[2]), d(&v[0], &v[3]), d(&v[1], &v[2]), d(&v[1], &v[3])]);
        }
    }
}

/// USDOT (i8mm): 4 lanes of sum(u8 * i8) over 16 bytes per instruction.
#[inline]
#[target_feature(enable = "i8mm")]
unsafe fn usdot(acc: int32x4_t, u: uint8x16_t, s: int8x16_t) -> int32x4_t {
    let mut r = acc;
    std::arch::asm!("usdot {r:v}.4s, {u:v}.16b, {s:v}.16b", r = inout(vreg) r, u = in(vreg) u, s = in(vreg) s, options(pure, nomem, nostack));
    r
}

/// USMMLA (i8mm): 2x2 block [u0.s0, u0.s1, u1.s0, u1.s1] over 8 k per instruction (u rows unsigned, s rows signed).
#[inline]
#[target_feature(enable = "i8mm")]
unsafe fn usmmla(acc: int32x4_t, u: uint8x16_t, s: int8x16_t) -> int32x4_t {
    let mut r = acc;
    std::arch::asm!("usmmla {r:v}.4s, {u:v}.16b, {s:v}.16b", r = inout(vreg) r, u = in(vreg) u, s = in(vreg) s, options(pure, nomem, nostack));
    r
}

/// sum_t w[t] * a[t], w the raw bytes of an 8-bit MatMulNBits block (u8), a the quantised activations (i8).
/// Integer: exact in any order, the same sum as the scalar loop over the unpacked column.
#[target_feature(enable = "i8mm")]
pub unsafe fn dot_u8s8(w: &[u8], a: &[i8]) -> i32 {
    let n = w.len().min(a.len());
    let (mut acc0, mut acc1) = (vdupq_n_s32(0), vdupq_n_s32(0));
    let mut c = 0;
    while c + 32 <= n {
        acc0 = usdot(acc0, vld1q_u8(w.as_ptr().add(c)), vld1q_s8(a.as_ptr().add(c)));
        acc1 = usdot(acc1, vld1q_u8(w.as_ptr().add(c + 16)), vld1q_s8(a.as_ptr().add(c + 16)));
        c += 32;
    }
    while c + 16 <= n {
        acc0 = usdot(acc0, vld1q_u8(w.as_ptr().add(c)), vld1q_s8(a.as_ptr().add(c)));
        c += 16;
    }
    let mut s = vaddvq_s32(vaddq_s32(acc0, acc1));
    while c < n { s += w[c] as i32 * a[c] as i32; c += 1; }
    s
}

/// USMMLA 2x2 block sums for 8-bit MatMulNBits: [r0.c0, r0.c1, r1.c0, r1.c1] (rows r: i8 activations,
/// columns c: u8 weight bytes), slices of the same length, a multiple of 8. Integer: exact.
#[target_feature(enable = "i8mm")]
pub unsafe fn dots_2x2_u8(r0: &[i8], r1: &[i8], c0: &[u8], c1: &[u8]) -> [i32; 4] {
    let (mut acc0, mut acc1) = (vdupq_n_s32(0), vdupq_n_s32(0));
    let mut c = 0;
    while c + 16 <= r0.len() {
        let w = vcombine_u8(vld1_u8(c0.as_ptr().add(c)), vld1_u8(c1.as_ptr().add(c)));
        let a = vcombine_s8(vld1_s8(r0.as_ptr().add(c)), vld1_s8(r1.as_ptr().add(c)));
        acc0 = usmmla(acc0, w, a);
        let w = vcombine_u8(vld1_u8(c0.as_ptr().add(c + 8)), vld1_u8(c1.as_ptr().add(c + 8)));
        let a = vcombine_s8(vld1_s8(r0.as_ptr().add(c + 8)), vld1_s8(r1.as_ptr().add(c + 8)));
        acc1 = usmmla(acc1, w, a);
        c += 16;
    }
    while c + 8 <= r0.len() {
        let w = vcombine_u8(vld1_u8(c0.as_ptr().add(c)), vld1_u8(c1.as_ptr().add(c)));
        let a = vcombine_s8(vld1_s8(r0.as_ptr().add(c)), vld1_s8(r1.as_ptr().add(c)));
        acc0 = usmmla(acc0, w, a);
        c += 8;
    }
    let mut o = [0i32; 4];
    vst1q_s32(o.as_mut_ptr(), vaddq_s32(acc0, acc1));
    // usmmla lanes: [c0.r0, c0.r1, c1.r0, c1.r1]
    [o[0], o[2], o[1], o[3]]
}

#[cfg(test)]
mod u8_tests {
    #[test]
    fn u8s8_kernels_match_scalar() {
        if !super::i8mm() { return; }
        let mut seed = 4242u32;
        let mut r = || { seed = seed.wrapping_mul(1664525).wrapping_add(1013904223); (seed >> 8) as u8 };
        for len in [8usize, 16, 24, 40, 128, 2048] {
            let w: Vec<Vec<u8>> = (0..2).map(|_| (0..len).map(|_| r()).collect()).collect();
            let a: Vec<Vec<i8>> = (0..2).map(|_| (0..len).map(|_| r() as i8).collect()).collect();
            let d = |w: &[u8], a: &[i8]| w.iter().zip(a).map(|(&x, &y)| x as i32 * y as i32).sum::<i32>();
            assert_eq!(unsafe { super::dot_u8s8(&w[0], &a[0]) }, d(&w[0], &a[0]), "usdot {len}");
            let got = unsafe { super::dots_2x2_u8(&a[0], &a[1], &w[0], &w[1]) };
            assert_eq!(got, [d(&w[0], &a[0]), d(&w[1], &a[0]), d(&w[0], &a[1]), d(&w[1], &a[1])], "usmmla {len}");
        }
    }
}
