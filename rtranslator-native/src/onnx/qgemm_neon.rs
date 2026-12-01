//! Integer GEMM on arm64 with the dotprod extension (SDOT), for DynamicQuantizeMatMul /
//! MatMulIntegerToFloat / ConvInteger. Integer sums are exact in any order, so this gives the same
//! integers as the portable loop:
//!   sum((a - za)(b - zb)) = sum(a8 * b) - zb * sum(a8) - za8 * sum(b) + k * za8 * zb
//! with a8 = a - 128, za8 = za - 128 (u8 activations shifted to i8 for SDOT; b is i8 already, or u8 shifted
//! the same way with zb - 128). The weights are packed once per initializer ([n][k], k padded to 16).

#![cfg(target_arch = "aarch64")]

use std::arch::aarch64::*;
use std::collections::HashMap;
use std::sync::{Arc, Mutex, OnceLock};

pub fn available() -> bool {
    static A: OnceLock<bool> = OnceLock::new();
    *A.get_or_init(|| std::arch::is_aarch64_feature_detected!("dotprod") && std::env::var_os("RTRANSLATOR_NO_SDOT").is_none())
}

/// B (k x n, row-major, as i8 after the shift) transposed to n rows of kp bytes, with column sums.
pub struct PackedB { pub n: usize, pub k: usize, pub kp: usize, pub data: Vec<i8>, pub colsum: Vec<i32> }

fn pack(b: &[i8], k: usize, n: usize) -> PackedB {
    let kp = (k + 15) / 16 * 16;
    let mut data = vec![0i8; n * kp];
    let mut colsum = vec![0i32; n];
    for t in 0..k {
        let row = &b[t * n..(t + 1) * n];
        for j in 0..n { data[j * kp + t] = row[j]; colsum[j] += row[j] as i32; }
    }
    PackedB { n, k, kp, data, colsum }
}

/// Packed weights, cached by the address and size of the source bytes (initializers live as long as their
/// session; a dynamic B is packed per call by passing cache = false).
pub fn packed(src_addr: usize, b: impl FnOnce() -> Vec<i8>, k: usize, n: usize, cache: bool) -> Arc<PackedB> {
    static C: OnceLock<Mutex<HashMap<(usize, usize, usize), Arc<PackedB>>>> = OnceLock::new();
    if !cache { return Arc::new(pack(&b(), k, n)); }
    let key = (src_addr, k, n);
    let c = C.get_or_init(|| Mutex::new(HashMap::new()));
    if let Some(p) = c.lock().unwrap_or_else(|e| e.into_inner()).get(&key) { return p.clone(); }
    let p = Arc::new(pack(&b(), k, n));
    c.lock().unwrap_or_else(|e| e.into_inner()).insert(key, p.clone());
    p
}

#[inline(always)]
unsafe fn sdot(acc: int32x4_t, a: int8x16_t, b: int8x16_t) -> int32x4_t {
    let mut r = acc;
    std::arch::asm!("sdot {r:v}.4s, {a:v}.16b, {b:v}.16b", r = inout(vreg) r, a = in(vreg) a, b = in(vreg) b, options(pure, nomem, nostack));
    r
}

/// Raw dot products D[i][j] = sum_t a8[i][t] * b8[t][j] for rows of `a8` (m rows of kp bytes, zero padded)
/// and columns j0..j1 of `pb`, written to `out` (m x (j1 - j0)).
#[target_feature(enable = "dotprod")]
pub unsafe fn dots(a8: &[i8], m: usize, pb: &PackedB, j0: usize, j1: usize, out: &mut [i32]) {
    let kp = pb.kp;
    let w = j1 - j0;
    let mut i = 0;
    while i < m {
        let rows = (m - i).min(4);
        let mut j = j0;
        while j < j1 {
            let cols = (j1 - j).min(4);
            let mut acc = [[vdupq_n_s32(0); 4]; 4];
            let mut t = 0;
            while t < kp {
                let mut bv = [vdupq_n_s8(0); 4];
                for c in 0..cols { bv[c] = vld1q_s8(pb.data.as_ptr().add((j + c) * kp + t)); }
                for r in 0..rows {
                    let av = vld1q_s8(a8.as_ptr().add((i + r) * kp + t));
                    for c in 0..cols { acc[r][c] = sdot(acc[r][c], av, bv[c]); }
                }
                t += 16;
            }
            for r in 0..rows { for c in 0..cols { out[(i + r) * w + (j - j0) + c] = vaddvq_s32(acc[r][c]); } }
            j += 4;
        }
        i += 4;
    }
}

/// sum_t a[t] * b[t] over two i8 slices of the same length (MatMulNBits block sums). Integer: exact in any order.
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
