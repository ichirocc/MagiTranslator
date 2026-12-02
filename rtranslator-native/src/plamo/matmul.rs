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

pub struct Q8K { pub d: f32, pub qs: [i8; QK_K], /// sums of the quants per 32 (the Q4_K min terms)
    pub bs32: [i32; 8] }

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
            let mut q = Q8K { d: 0.0, qs: [0; QK_K], bs32: [0; 8] };
            if amax != 0.0 {
                let iscale = -127.0f32 / max;
                for j in 0..QK_K { q.qs[j] = nearest_int(iscale * b[j]).min(127) as i8; }
                q.d = 1.0 / iscale;
            }
            for j in 0..8 { q.bs32[j] = q.qs[32 * j..32 * j + 32].iter().map(|&v| v as i32).sum(); }
            q
        })
        .collect()
}

pub enum Weights<'a> { Q4K(&'a [u8]), Q6K(&'a [u8]) }

impl Weights<'_> {
    fn block_bytes(&self) -> usize { match self { Weights::Q4K(_) => Q4_K_BYTES, Weights::Q6K(_) => Q6_K_BYTES } }
}

#[cfg(not(target_arch = "aarch64"))]
#[inline(always)]
fn dot_nib(q: &[u8], x: &[i8], hi: bool) -> i32 {
    let mut s = 0i32;
    for l in 0..32 { s += (if hi { q[l] >> 4 } else { q[l] & 0xF }) as i32 * x[l] as i32; }
    s
}

/// SDOT (dotprod, the Tensor G5 has it): 16 products summed into 4 i32 lanes per instruction; exact
/// integers, so the same sums as the widening path below.
#[cfg(target_arch = "aarch64")]
#[inline(always)]
unsafe fn sdot(acc: std::arch::aarch64::int32x4_t, a: std::arch::aarch64::int8x16_t, b: std::arch::aarch64::int8x16_t) -> std::arch::aarch64::int32x4_t {
    let mut r = acc;
    std::arch::asm!(".arch_extension dotprod", "sdot {r:v}.4s, {a:v}.16b, {b:v}.16b", r = inout(vreg) r, a = in(vreg) a, b = in(vreg) b, options(pure, nomem, nostack));
    r
}

#[cfg(target_arch = "aarch64")]
fn use_sdot() -> bool { crate::onnx::qgemm_neon::available() }

/// NEON: nibbles widened by smull / smull2 and pairwise-accumulated into i32 lanes (exact integers).
#[cfg(target_arch = "aarch64")]
#[inline(always)]
fn dot_nib(q: &[u8], x: &[i8], hi: bool) -> i32 {
    use std::arch::aarch64::*;
    unsafe {
        if use_sdot() {
            let mut acc = vdupq_n_s32(0);
            for h in 0..2 {
                let qv = vld1q_u8(q.as_ptr().add(16 * h));
                let w = vreinterpretq_s8_u8(if hi { vshrq_n_u8::<4>(qv) } else { vandq_u8(qv, vdupq_n_u8(0xF)) });
                acc = sdot(acc, w, vld1q_s8(x.as_ptr().add(16 * h)));
            }
            return vaddvq_s32(acc);
        }
        let mut acc = vdupq_n_s32(0);
        for h in 0..2 {
            let qv = vld1q_u8(q.as_ptr().add(16 * h));
            let w = vreinterpretq_s8_u8(if hi { vshrq_n_u8::<4>(qv) } else { vandq_u8(qv, vdupq_n_u8(0xF)) });
            let xv = vld1q_s8(x.as_ptr().add(16 * h));
            acc = vpadalq_s16(acc, vmull_s8(vget_low_s8(w), vget_low_s8(xv)));
            acc = vpadalq_s16(acc, vmull_high_s8(w, xv));
        }
        vaddvq_s32(acc)
    }
}

/// sum over 16 lanes of w * x (w in -32..31, x i8), NEON.
#[cfg(target_arch = "aarch64")]
#[inline(always)]
unsafe fn dot16(w: std::arch::aarch64::int8x16_t, x: *const i8) -> i32 {
    use std::arch::aarch64::*;
    let xv = vld1q_s8(x);
    if use_sdot() { return vaddvq_s32(sdot(vdupq_n_s32(0), w, xv)); }
    let acc = vpaddlq_s16(vmull_s8(vget_low_s8(w), vget_low_s8(xv)));
    vaddvq_s32(vpadalq_s16(acc, vmull_high_s8(w, xv)))
}

/// Q4_K block (144 bytes) against one Q8_K activation block: the integer dots are exact, the float steps
/// follow the kernel (GEMM: bias then one isum fma; GEMV: two fmas per 64 values, then the bias).
fn q4k_acc(blk: &[u8], a: &Q8K, gemm: bool, acc: f32) -> f32 {
    let (d, dmin) = (f16_to_f32(le16(blk, 0)), f16_to_f32(le16(blk, 2)));
    let (scales, qs) = (&blk[4..16], &blk[16..144]);
    let mut dots = [0i32; 8];
    let mut bias = 0i32;
    for j in 0..8 {
        let (sc, m) = scale_min_k4(j, scales);
        dots[j] = dot_nib(&qs[32 * (j / 2)..32 * (j / 2) + 32], &a.qs[32 * j..32 * j + 32], j % 2 == 1) * sc as i32;
        bias += a.bs32[j] * m as i32;
    }
    let (dmins, scale) = (dmin * a.d, d * a.d);
    let mut acc = acc;
    if gemm {
        acc = (-(bias as f32)).mul_add(dmins, acc);
        acc = (dots.iter().sum::<i32>() as f32).mul_add(scale, acc);
    } else {
        for g in 0..4 {
            acc = scale.mul_add(dots[2 * g] as f32, acc);
            acc = scale.mul_add(dots[2 * g + 1] as f32, acc);
        }
        acc = (-(bias as f32)).mul_add(dmins, acc);
    }
    acc
}

/// Q6_K block (210 bytes) against one Q8_K block: per 16 values sc * sum((q - 32) * x), exact in integers.
fn q6k_acc(blk: &[u8], a: &Q8K, gemm: bool, acc: f32) -> f32 {
    let d = f16_to_f32(le16(blk, 208));
    let mut isum = 0i32;
    #[cfg(target_arch = "aarch64")]
    unsafe {
        use std::arch::aarch64::*;
        let (m4, m3, c32) = (vdupq_n_u8(0xF), vdupq_n_u8(3), vdupq_n_s8(32));
        for n in 0..2 {
            let (ql, qh, sc) = (blk.as_ptr().add(n * 64), blk.as_ptr().add(128 + n * 32), &blk[192 + n * 8..192 + n * 8 + 8]);
            let x = a.qs.as_ptr().add(n * 128);
            for half in 0..2 {
                let o = 16 * half;
                let (l0, l1, h) = (vld1q_u8(ql.add(o)), vld1q_u8(ql.add(o + 32)), vld1q_u8(qh.add(o)));
                let w = [
                    vorrq_u8(vandq_u8(l0, m4), vshlq_n_u8::<4>(vandq_u8(h, m3))),
                    vorrq_u8(vandq_u8(l1, m4), vshlq_n_u8::<4>(vandq_u8(vshrq_n_u8::<2>(h), m3))),
                    vorrq_u8(vshrq_n_u8::<4>(l0), vshlq_n_u8::<4>(vandq_u8(vshrq_n_u8::<4>(h), m3))),
                    vorrq_u8(vshrq_n_u8::<4>(l1), vshlq_n_u8::<4>(vshrq_n_u8::<6>(h))),
                ];
                for k in 0..4 {
                    let wk = vsubq_s8(vreinterpretq_s8_u8(w[k]), c32);
                    isum += dot16(wk, x.add(o + 32 * k)) * sc[half + 2 * k] as i8 as i32;
                }
            }
        }
    }
    #[cfg(not(target_arch = "aarch64"))]
    for n in 0..2 {
        let (ql, qh, sc) = (&blk[n * 64..n * 64 + 64], &blk[128 + n * 32..128 + n * 32 + 32], &blk[192 + n * 8..192 + n * 8 + 8]);
        let x = &a.qs[n * 128..n * 128 + 128];
        for half in 0..2 {
            let mut p = [0i32; 4];
            for l in 16 * half..16 * half + 16 {
                let h = qh[l];
                p[0] += (((ql[l] & 0xF) | ((h & 3) << 4)) as i32 - 32) * x[l] as i32;
                p[1] += (((ql[l + 32] & 0xF) | (((h >> 2) & 3) << 4)) as i32 - 32) * x[l + 32] as i32;
                p[2] += (((ql[l] >> 4) | (((h >> 4) & 3) << 4)) as i32 - 32) * x[l + 64] as i32;
                p[3] += (((ql[l + 32] >> 4) | (((h >> 6) & 3) << 4)) as i32 - 32) * x[l + 96] as i32;
            }
            for k in 0..4 { isum += p[k] * sc[half + 2 * k] as i8 as i32; }
        }
    }
    let s = d * a.d;
    if gemm { (isum as f32).mul_add(s, acc) } else { acc + isum as f32 * s }
}

/// y[r][n] = sum_k x[r][k] * W[n][k]; x is rows x k (row-major), W has `n` rows of k values.
pub fn matmul(w: &Weights, n: usize, k: usize, x: &[f32], rows: usize) -> Vec<f32> { matmul_mt(w, n, k, x, rows, 1) }

/// matmul on `nth` threads (output columns split in contiguous ranges; every output keeps its own fixed
/// accumulation order, so the result does not depend on nth).
pub fn matmul_mt(w: &Weights, n: usize, k: usize, x: &[f32], rows: usize, nth: usize) -> Vec<f32> {
    let nb = k / QK_K;
    let (wb, q4) = match w { Weights::Q4K(b) => (*b, true), Weights::Q6K(b) => (*b, false) };
    let bb = w.block_bytes();
    let gemm_rows = rows - rows % 4;
    let acts: Vec<Vec<Q8K>> = (0..rows).map(|r| quantize_q8_k(&x[r * k..(r + 1) * k])).collect();
    let mut yt = vec![0f32; n * rows]; // column-major while computing
    let nth = nth.max(1).min(n);
    let per = (n + nth - 1) / nth;
    let acts = &acts;
    // resident pool (no thread start per matmul; a token runs hundreds of them), same column ranges
    crate::onnx::par::chunks(&mut yt, per * rows, nth, |ci, chunk| {
                let c0 = ci * per;
                let mut acc = vec![0f32; rows];
                for cc in 0..chunk.len() / rows {
                    let c = c0 + cc;
                    acc.iter_mut().for_each(|v| *v = 0.0);
                    for b in 0..nb {
                        let blk = &wb[(c * nb + b) * bb..(c * nb + b + 1) * bb];
                        for r in 0..rows {
                            acc[r] = if q4 { q4k_acc(blk, &acts[r][b], r < gemm_rows, acc[r]) } else { q6k_acc(blk, &acts[r][b], r < gemm_rows, acc[r]) };
                        }
                    }
                    chunk[cc * rows..(cc + 1) * rows].copy_from_slice(&acc);
                }
    });
    let mut y = vec![0f32; rows * n];
    for c in 0..n { for r in 0..rows { y[r * n + c] = yt[c * rows + r]; } }
    y
}
