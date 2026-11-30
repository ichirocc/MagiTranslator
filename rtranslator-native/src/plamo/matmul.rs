//! Matrix products as llama.cpp's arm64 CPU_REPACK kernels compute them (q4_K_8x8_q8_K and
//! q6_K_8x8_q8_K, i8mm GEMM for groups of four activation rows, dotprod GEMV for the rest).
//!
//! The integer dot products are exact, so only the float steps need care:
//! - Q8_K activations: iscale = -127/max (signed value of largest magnitude), d = 1/iscale,
//!   q = nearest_int(x*iscale) (round half to even through the 1.5*2^23 trick).
//! - Q4_K GEMM, per superblock: acc = fma(-bias, dmin*d8, acc); acc = fma(isum, d*d8, acc).
//! - Q4_K GEMV, per 64-value group: two fma(d*d8, scale*dot, acc), then the bias as in the GEMM.
//! - Q6_K GEMM, per superblock: acc = fma(isum, d*d8, acc).
//! - Q6_K GEMV, per superblock: acc = acc + isum*(d*d8), not fused.

use super::quant::*;

pub struct Q8K { pub d: f32, pub qs: [i8; QK_K] }

fn nearest_int(f: f32) -> i32 {
    let v = f + 12582912.0;
    ((v.to_bits() & 0x007f_ffff) as i32) - 0x0040_0000
}

pub fn quantize_q8_k(x: &[f32]) -> Vec<Q8K> {
    x.chunks_exact(QK_K)
        .map(|b| {
            let (mut amax, mut max) = (0f32, 0f32);
            for &v in b {
                if v.abs() > amax { amax = v.abs(); max = v; }
            }
            let mut q = Q8K { d: 0.0, qs: [0; QK_K] };
            if amax != 0.0 {
                let iscale = -127.0f32 / max;
                for j in 0..QK_K { q.qs[j] = nearest_int(iscale * b[j]).min(127) as i8; }
                q.d = 1.0 / iscale;
            }
            q
        })
        .collect()
}

pub enum Weights<'a> { Q4K(&'a [u8]), Q6K(&'a [u8]) }

impl Weights<'_> {
    fn block_bytes(&self) -> usize { match self { Weights::Q4K(_) => Q4_K_BYTES, Weights::Q6K(_) => Q6_K_BYTES } }
}

fn q4k_dot(blk: &[u8], a: &Q8K, gemm: bool, acc: f32) -> f32 {
    let d = f16_to_f32(le16(blk, 0));
    let dmin = f16_to_f32(le16(blk, 2));
    let scales = &blk[4..16];
    let qs = &blk[16..144];
    let mut dots = [0i32; 8];
    let mut bias = 0i32;
    for j in 0..8 {
        let (sc, m) = scale_min_k4(j, scales);
        let q = &qs[32 * (j / 2)..32 * (j / 2) + 32];
        let x = &a.qs[32 * j..32 * j + 32];
        let mut s = 0i32;
        let mut bs = 0i32;
        for l in 0..32 {
            let w = if j % 2 == 0 { q[l] & 0xF } else { q[l] >> 4 };
            s += w as i32 * x[l] as i32;
            bs += x[l] as i32;
        }
        dots[j] = s * sc as i32;
        bias += bs * m as i32;
    }
    let dmins = dmin * a.d;
    let scale = d * a.d;
    let mut acc = acc;
    if gemm {
        acc = (-(bias as f32)).mul_add(dmins, acc);
        let isum: i32 = dots.iter().sum();
        acc = (isum as f32).mul_add(scale, acc);
    } else {
        for g in 0..4 {
            acc = scale.mul_add(dots[2 * g] as f32, acc);
            acc = scale.mul_add(dots[2 * g + 1] as f32, acc);
        }
        acc = (-(bias as f32)).mul_add(dmins, acc);
    }
    acc
}

fn q6k_dot(blk: &[u8], a: &Q8K, gemm: bool, acc: f32) -> f32 {
    let d = f16_to_f32(le16(blk, 208));
    let mut isum = 0i32;
    for n in 0..2 {
        let ql = &blk[n * 64..];
        let qh = &blk[128 + n * 32..];
        let sc = &blk[192 + n * 8..];
        let mut part = [0i32; 8];
        for l in 0..32 {
            let is = l / 16;
            let q = [
                ((ql[l] & 0xF) | ((qh[l] & 3) << 4)) as i32 - 32,
                ((ql[l + 32] & 0xF) | (((qh[l] >> 2) & 3) << 4)) as i32 - 32,
                ((ql[l] >> 4) | (((qh[l] >> 4) & 3) << 4)) as i32 - 32,
                ((ql[l + 32] >> 4) | (((qh[l] >> 6) & 3) << 4)) as i32 - 32,
            ];
            for k in 0..4 { part[is + 2 * k] += q[k] * a.qs[n * 128 + l + 32 * k] as i32; }
        }
        for g in 0..8 { isum += part[g] * sc[g] as i8 as i32; }
    }
    let s = d * a.d;
    if gemm { (isum as f32).mul_add(s, acc) } else { acc + isum as f32 * s }
}

/// y[r][n] = sum_k x[r][k] * W[n][k]; x is rows x k (row-major), W has `n` rows of k values.
pub fn matmul(w: &Weights, n: usize, k: usize, x: &[f32], rows: usize) -> Vec<f32> {
    let nb = k / QK_K;
    let (wb, _) = match w { Weights::Q4K(b) => (*b, 0), Weights::Q6K(b) => (*b, 1) };
    let bb = w.block_bytes();
    let gemm_rows = rows - rows % 4;
    let mut y = vec![0f32; rows * n];
    for r in 0..rows {
        let a = quantize_q8_k(&x[r * k..(r + 1) * k]);
        let gemm = r < gemm_rows;
        for c in 0..n {
            let row = &wb[c * nb * bb..(c + 1) * nb * bb];
            let mut acc = 0f32;
            for b in 0..nb {
                let blk = &row[b * bb..(b + 1) * bb];
                acc = match w { Weights::Q4K(_) => q4k_dot(blk, &a[b], gemm, acc), Weights::Q6K(_) => q6k_dot(blk, &a[b], gemm, acc) };
            }
            y[r * n + c] = acc;
        }
    }
    y
}
