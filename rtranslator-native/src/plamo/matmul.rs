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
///
/// # Safety
/// The CPU has dotprod (`use_sdot`).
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
    assert!(q.len() >= 32 && x.len() >= 32);
    // SAFETY: 32 values of each are read (asserted above); sdot only where use_sdot says so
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
///
/// # Safety
/// 16 values can be read at `x`.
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
    let (sc, m) = scales_mins_k4(&blk[4..16]);
    let (dots, bias) = q4k_dots(&blk[16..144], a, &sc, &m);
    q4k_finish(dots, bias, d, dmin, a.d, gemm, acc)
}

/// The float steps of a Q4_K block (unchanged order: GEMM bias then one isum fma; GEMV two fmas per 64 values
/// then the bias).
#[inline(always)]
fn q4k_finish(dots: [i32; 8], bias: i32, d: f32, dmin: f32, ad: f32, gemm: bool, acc: f32) -> f32 {
    let (dmins, scale) = (dmin * ad, d * ad);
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

/// Per 32 values the nibble dot times its scale, and the min term sum(bs32[j] * m[j]); exact integers.
/// SDOT: the 8 dots stay in vector lanes (pairwise adds instead of a horizontal add per 32 values), the scales and
/// the min term are vector multiplies.
#[inline(always)]
fn q4k_dots(qs: &[u8], a: &Q8K, sc: &[u8; 8], m: &[u8; 8]) -> ([i32; 8], i32) {
    #[cfg(target_arch = "aarch64")]
    if use_sdot() {
        use std::arch::aarch64::*;
        assert!(qs.len() >= 128);
        // SAFETY: use_sdot; 128 bytes of qs (asserted) and the 256 values of the block a are read, 8 of sc, m and bs32
        unsafe {
            let mask = vdupq_n_u8(0xF);
            let z = vdupq_n_s32(0);
            let mut acc = [z; 8];
            for g in 0..4 {
                let (q0, q1) = (vld1q_u8(qs.as_ptr().add(32 * g)), vld1q_u8(qs.as_ptr().add(32 * g + 16)));
                let x = a.qs.as_ptr().add(64 * g);
                let lo = sdot(z, vreinterpretq_s8_u8(vandq_u8(q0, mask)), vld1q_s8(x));
                acc[2 * g] = sdot(lo, vreinterpretq_s8_u8(vandq_u8(q1, mask)), vld1q_s8(x.add(16)));
                let hi = sdot(z, vreinterpretq_s8_u8(vshrq_n_u8::<4>(q0)), vld1q_s8(x.add(32)));
                acc[2 * g + 1] = sdot(hi, vreinterpretq_s8_u8(vshrq_n_u8::<4>(q1)), vld1q_s8(x.add(48)));
            }
            let s0 = vpaddq_s32(vpaddq_s32(acc[0], acc[1]), vpaddq_s32(acc[2], acc[3]));
            let s1 = vpaddq_s32(vpaddq_s32(acc[4], acc[5]), vpaddq_s32(acc[6], acc[7]));
            let scv = vmovl_u16(vget_low_u16(vmovl_u8(vld1_u8(sc.as_ptr()))));
            let scv1 = vmovl_u16(vget_high_u16(vmovl_u8(vld1_u8(sc.as_ptr()))));
            let mut dots = [0i32; 8];
            vst1q_s32(dots.as_mut_ptr(), vmulq_s32(s0, vreinterpretq_s32_u32(scv)));
            vst1q_s32(dots.as_mut_ptr().add(4), vmulq_s32(s1, vreinterpretq_s32_u32(scv1)));
            let m16 = vmovl_u8(vld1_u8(m.as_ptr()));
            let (m0, m1) = (vreinterpretq_s32_u32(vmovl_u16(vget_low_u16(m16))), vreinterpretq_s32_u32(vmovl_u16(vget_high_u16(m16))));
            let bias = vaddvq_s32(vmlaq_s32(vmulq_s32(m0, vld1q_s32(a.bs32.as_ptr())), m1, vld1q_s32(a.bs32.as_ptr().add(4))));
            return (dots, bias);
        }
    }
    let mut dots = [0i32; 8];
    let mut bias = 0i32;
    for j in 0..8 {
        dots[j] = dot_nib(&qs[32 * (j / 2)..32 * (j / 2) + 32], &a.qs[32 * j..32 * j + 32], j % 2 == 1) * sc[j] as i32;
        bias += a.bs32[j] * m[j] as i32;
    }
    (dots, bias)
}

/// Q6_K block (210 bytes) against one Q8_K block: per 16 values sc * sum((q - 32) * x), exact in integers.
fn q6k_acc(blk: &[u8], a: &Q8K, gemm: bool, acc: f32) -> f32 {
    let d = f16_to_f32(le16(blk, 208));
    let mut isum = 0i32;
    // SAFETY: le16 above read the last two of the 210 bytes of blk; the loops read bytes 0..208 and the 256 values of a
    #[cfg(target_arch = "aarch64")]
    unsafe {
        use std::arch::aarch64::*;
        let (m4, m3, c32) = (vdupq_n_u8(0xF), vdupq_n_u8(3), vdupq_n_s8(32));
        let mut lanes = vdupq_n_s32(0);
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
                if use_sdot() {
                    // the 4 dots pairwise-added into one vector, times the scales sc[half], sc[half + 2], .. (the even
                    // or odd i16 lanes of the 8 scales); one horizontal add per block below (the same integer sum)
                    let z = vdupq_n_s32(0);
                    let mut dk = [z; 4];
                    for (k, d) in dk.iter_mut().enumerate() {
                        *d = sdot(z, vsubq_s8(vreinterpretq_s8_u8(w[k]), c32), vld1q_s8(x.add(o + 32 * k)));
                    }
                    let dots = vpaddq_s32(vpaddq_s32(dk[0], dk[1]), vpaddq_s32(dk[2], dk[3]));
                    let s16 = vmovl_s8(vld1_s8(sc.as_ptr() as *const i8));
                    let pick = if half == 0 { vuzp1q_s16(s16, s16) } else { vuzp2q_s16(s16, s16) };
                    lanes = vmlaq_s32(lanes, dots, vmovl_s16(vget_low_s16(pick)));
                } else {
                    for k in 0..4 {
                        let wk = vsubq_s8(vreinterpretq_s8_u8(w[k]), c32);
                        isum += dot16(wk, x.add(o + 32 * k)) * sc[half + 2 * k] as i8 as i32;
                    }
                }
            }
        }
        isum += vaddvq_s32(lanes);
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

/// A weight superblock unpacked once for every activation row of a multi-row matmul (a prompt): the 4/6-bit values
/// as i8, the sub-block scales (and Q4_K mins), the f16 factors. q4k_acc / q6k_acc unpacked the nibbles again for each
/// row; the integer dots and the float steps here are theirs, so the results are identical (tests below).
/// Device log (magi.30): prompts of 270 tokens took 5-7 s (about 26 ms a token).
struct Unpacked { w: [i8; QK_K], sc: [i32; 16], m: [i32; 8], d: f32, dmin: f32 }

impl Unpacked {
    fn new() -> Unpacked { Unpacked { w: [0; QK_K], sc: [0; 16], m: [0; 8], d: 0.0, dmin: 0.0 } }

    fn q4k(&mut self, blk: &[u8]) {
        self.d = f16_to_f32(le16(blk, 0));
        self.dmin = f16_to_f32(le16(blk, 2));
        let (sc, m) = scales_mins_k4(&blk[4..16]);
        for j in 0..8 { self.sc[j] = sc[j] as i32; self.m[j] = m[j] as i32; }
        let qs = &blk[16..144];
        // 32 bytes give the low nibbles of sub-block 2g and the high nibbles of 2g + 1
        for g in 0..4 {
            let q = &qs[32 * g..32 * g + 32];
            let (lo, hi) = self.w[64 * g..64 * g + 64].split_at_mut(32);
            for l in 0..32 { lo[l] = (q[l] & 0xF) as i8; hi[l] = (q[l] >> 4) as i8; }
        }
    }

    fn q6k(&mut self, blk: &[u8]) {
        self.d = f16_to_f32(le16(blk, 208));
        for n in 0..2 {
            let (ql, qh) = (&blk[n * 64..n * 64 + 64], &blk[128 + n * 32..128 + n * 32 + 32]);
            for l in 0..32 {
                let h = qh[l];
                let base = n * 128 + l;
                self.w[base] = (((ql[l] & 0xF) | ((h & 3) << 4)) as i32 - 32) as i8;
                self.w[base + 32] = (((ql[l + 32] & 0xF) | (((h >> 2) & 3) << 4)) as i32 - 32) as i8;
                self.w[base + 64] = (((ql[l] >> 4) | (((h >> 4) & 3) << 4)) as i32 - 32) as i8;
                self.w[base + 96] = (((ql[l + 32] >> 4) | ((h >> 6) << 4)) as i32 - 32) as i8;
            }
        }
        for g in 0..16 { self.sc[g] = blk[192 + g] as i8 as i32; }
    }
}

/// sum of w[i] * x[i] over 16 values (exact)
#[inline(always)]
fn dot16i(w: &[i8], x: &[i8]) -> i32 {
    let (w, x) = (&w[..16], &x[..16]);
    // SAFETY: 16 values of each (sliced above)
    #[cfg(target_arch = "aarch64")]
    unsafe { return dot16(std::arch::aarch64::vld1q_s8(w.as_ptr()), x.as_ptr()); }
    #[allow(unreachable_code)]
    { let mut s = 0i32; for i in 0..16 { s += w[i] as i32 * x[i] as i32; } s }
}

/// sum of w[i] * x[i] over 32 values (exact): two SDOTs into one accumulator, one horizontal add
#[inline(always)]
fn dot32i(w: &[i8], x: &[i8]) -> i32 {
    #[cfg(target_arch = "aarch64")]
    if use_sdot() {
        use std::arch::aarch64::*;
        let (w, x) = (&w[..32], &x[..32]);
        // SAFETY: use_sdot; 32 values of each (sliced above)
        unsafe {
            let acc = sdot(vdupq_n_s32(0), vld1q_s8(w.as_ptr()), vld1q_s8(x.as_ptr()));
            return vaddvq_s32(sdot(acc, vld1q_s8(w.as_ptr().add(16)), vld1q_s8(x.as_ptr().add(16))));
        }
    }
    dot16i(&w[..16], &x[..16]) + dot16i(&w[16..32], &x[16..32])
}

fn q4k_acc_u(u: &Unpacked, a: &Q8K, gemm: bool, acc: f32) -> f32 {
    let mut dots = [0i32; 8];
    let mut bias = 0i32;
    #[cfg(target_arch = "aarch64")]
    let done = if use_sdot() {
        // 8 dots of 32 values in vector lanes, pairwise-added (no horizontal add per sub-block); exact integers
        use std::arch::aarch64::*;
        // SAFETY: use_sdot; the arrays of u (256, 16, 8 values) and a (256, 8) have fixed lengths, read within them
        unsafe {
            let z = vdupq_n_s32(0);
            let mut v = [z; 8];
            for (j, vj) in v.iter_mut().enumerate() {
                let (w, x) = (u.w.as_ptr().add(32 * j), a.qs.as_ptr().add(32 * j));
                *vj = sdot(sdot(z, vld1q_s8(w), vld1q_s8(x)), vld1q_s8(w.add(16)), vld1q_s8(x.add(16)));
            }
            let s0 = vpaddq_s32(vpaddq_s32(v[0], v[1]), vpaddq_s32(v[2], v[3]));
            let s1 = vpaddq_s32(vpaddq_s32(v[4], v[5]), vpaddq_s32(v[6], v[7]));
            vst1q_s32(dots.as_mut_ptr(), vmulq_s32(s0, vld1q_s32(u.sc.as_ptr())));
            vst1q_s32(dots.as_mut_ptr().add(4), vmulq_s32(s1, vld1q_s32(u.sc.as_ptr().add(4))));
            bias = vaddvq_s32(vmlaq_s32(vmulq_s32(vld1q_s32(u.m.as_ptr()), vld1q_s32(a.bs32.as_ptr())), vld1q_s32(u.m.as_ptr().add(4)), vld1q_s32(a.bs32.as_ptr().add(4))));
        }
        true
    } else { false };
    #[cfg(not(target_arch = "aarch64"))]
    let done = false;
    if !done {
        for j in 0..8 {
            let o = 32 * j;
            dots[j] = dot32i(&u.w[o..o + 32], &a.qs[o..o + 32]) * u.sc[j];
            bias += a.bs32[j] * u.m[j];
        }
    }
    q4k_finish(dots, bias, u.d, u.dmin, a.d, gemm, acc)
}

fn q6k_acc_u(u: &Unpacked, a: &Q8K, gemm: bool, acc: f32) -> f32 {
    let mut isum = 0i32;
    #[cfg(target_arch = "aarch64")]
    let done = if use_sdot() {
        // the scale multiplies the lanes before the one horizontal add (the same integer sum)
        use std::arch::aarch64::*;
        // SAFETY: use_sdot; 16 x 16 values of the 256 of u.w and a.qs
        unsafe {
            let mut t = vdupq_n_s32(0);
            for g in 0..16 {
                let d = sdot(vdupq_n_s32(0), vld1q_s8(u.w.as_ptr().add(16 * g)), vld1q_s8(a.qs.as_ptr().add(16 * g)));
                t = vmlaq_n_s32(t, d, u.sc[g]);
            }
            isum = vaddvq_s32(t);
        }
        true
    } else { false };
    #[cfg(not(target_arch = "aarch64"))]
    let done = false;
    if !done { for g in 0..16 { isum += dot16i(&u.w[16 * g..16 * g + 16], &a.qs[16 * g..16 * g + 16]) * u.sc[g]; } }
    let s = u.d * a.d;
    if gemm { (isum as f32).mul_add(s, acc) } else { acc + isum as f32 * s }
}

/// magi.190: whether two weight columns and two prompt rows take the i8mm path (q4k_dots_2x2; aarch64 only)
#[cfg(target_arch = "aarch64")]
fn use_mmla() -> bool { crate::onnx::qgemm_neon::i8mm() }
/// # Safety
/// The CPU has i8mm (`use_mmla`).
#[cfg(target_arch = "aarch64")]
#[inline]
#[target_feature(enable = "i8mm")]
unsafe fn smmla(acc: std::arch::aarch64::int32x4_t, a: std::arch::aarch64::int8x16_t, b: std::arch::aarch64::int8x16_t) -> std::arch::aarch64::int32x4_t {
    let mut r = acc;
    std::arch::asm!("smmla {r:v}.4s, {a:v}.16b, {b:v}.16b", r = inout(vreg) r, a = in(vreg) a, b = in(vreg) b, options(pure, nomem, nostack));
    r
}

/// magi.190: the Q4_K block of two weight columns (u0, u1) against two prompt rows (a0, a1) with SMMLA: one
/// instruction does 2 rows x 2 columns x 8 values (SDOT does 1 x 1 x 16). Per 32-value sub-block the four raw dots
/// [r0c0, r0c1, r1c0, r1c1] are exact integers, so after the same scale, min term and q4k_finish the result of each
/// (row, column) is bit for bit q4k_acc_u's (test mmla_matches_sdot, run on aarch64 under qemu in CI).
/// Returns the (dots, bias) of r0c0, r0c1, r1c0, r1c1.
///
/// # Safety
/// The CPU has i8mm (`use_mmla`).
#[cfg(target_arch = "aarch64")]
#[target_feature(enable = "i8mm")]
unsafe fn q4k_dots_2x2(u0: &Unpacked, u1: &Unpacked, a0: &Q8K, a1: &Q8K) -> [([i32; 8], i32); 4] {
    use std::arch::aarch64::*;
    let mut out = [([0i32; 8], 0i32); 4];
    for j in 0..8 {
        let mut acc = vdupq_n_s32(0);
        for t in 0..4 {
            let o = 32 * j + 8 * t;
            let a = vcombine_s8(vld1_s8(a0.qs.as_ptr().add(o)), vld1_s8(a1.qs.as_ptr().add(o)));
            let b = vcombine_s8(vld1_s8(u0.w.as_ptr().add(o)), vld1_s8(u1.w.as_ptr().add(o)));
            acc = smmla(acc, a, b);
        }
        let mut raw = [0i32; 4];
        vst1q_s32(raw.as_mut_ptr(), acc);
        out[0].0[j] = raw[0] * u0.sc[j];
        out[1].0[j] = raw[1] * u1.sc[j];
        out[2].0[j] = raw[2] * u0.sc[j];
        out[3].0[j] = raw[3] * u1.sc[j];
    }
    for (i, (a, u)) in [(a0, u0), (a0, u1), (a1, u0), (a1, u1)].into_iter().enumerate() {
        let mut bias = 0i32;
        for j in 0..8 { bias += a.bs32[j] * u.m[j]; }
        out[i].1 = bias;
    }
    out
}

/// GEMM rows of a prompt against one Q4_K block of two weight columns: `ai` is the row pair's 256 activations
/// interleaved for SMMLA (32 x [8 of row 0, 8 of row 1]), `bi` the two columns' the same way. The GEMM finish uses
/// only the sum over the 8 sub-blocks of dot x scale, an exact integer, so it is summed in vector lanes here
/// instead of 8 dots per (row, column) through memory. Returns [r0c0, r0c1, r1c0, r1c1].
///
/// # Safety
/// The CPU has i8mm; 2 * QK_K values can be read at `ai` and at `bi`.
#[cfg(target_arch = "aarch64")]
#[target_feature(enable = "i8mm")]
unsafe fn q4k_isum_2x2(ai: *const i8, bi: *const i8, scv: &[std::arch::aarch64::int32x4_t; 8]) -> std::arch::aarch64::int32x4_t {
    use std::arch::aarch64::*;
    let mut isum = vdupq_n_s32(0);
    for (j, sc) in scv.iter().enumerate() {
        let mut raw = vdupq_n_s32(0);
        for t in 0..4 {
            let o = 16 * (4 * j + t);
            raw = smmla(raw, vld1q_s8(ai.add(o)), vld1q_s8(bi.add(o)));
        }
        isum = vmlaq_s32(isum, raw, *sc);
    }
    isum
}

/// q4k_isum_2x2 for Q6_K: 16 groups of 16 values, each with its own scale
///
/// # Safety
/// As `q4k_isum_2x2`.
#[cfg(target_arch = "aarch64")]
#[target_feature(enable = "i8mm")]
unsafe fn q6k_isum_2x2(ai: *const i8, bi: *const i8, scv: &[std::arch::aarch64::int32x4_t; 16]) -> std::arch::aarch64::int32x4_t {
    use std::arch::aarch64::*;
    let mut isum = vdupq_n_s32(0);
    for (g, sc) in scv.iter().enumerate() {
        let o = 32 * g;
        let raw = smmla(smmla(vdupq_n_s32(0), vld1q_s8(ai.add(o)), vld1q_s8(bi.add(o))), vld1q_s8(ai.add(o + 16)), vld1q_s8(bi.add(o + 16)));
        isum = vmlaq_s32(isum, raw, *sc);
    }
    isum
}

/// two 256-value rows interleaved for SMMLA: 32 x [8 of `x0`, 8 of `x1`]
#[cfg(target_arch = "aarch64")]
fn interleave_pair(x0: &[i8], x1: &[i8], out: &mut [i8]) {
    for t in 0..QK_K / 8 {
        out[16 * t..16 * t + 8].copy_from_slice(&x0[8 * t..8 * t + 8]);
        out[16 * t + 8..16 * t + 16].copy_from_slice(&x1[8 * t..8 * t + 8]);
    }
}

/// The GEMM branch of q4k_finish with the dot sum given
#[inline(always)]
fn q4k_finish_gemm(isum: i32, bias: i32, d: f32, dmin: f32, ad: f32, acc: f32) -> f32 {
    let (dmins, scale) = (dmin * ad, d * ad);
    let acc = (-(bias as f32)).mul_add(dmins, acc);
    (isum as f32).mul_add(scale, acc)
}

#[cfg(target_arch = "aarch64")]
static NO_PAIR_GEMM: std::sync::OnceLock<bool> = std::sync::OnceLock::new();

/// y[r][n] = sum_k x[r][k] * W[n][k]; x is rows x k (row-major), W has `n` rows of k values.
pub fn matmul(w: &Weights, n: usize, k: usize, x: &[f32], rows: usize) -> Vec<f32> { matmul_mt(w, n, k, x, rows, 1) }

/// matmul on `nth` threads (output columns split in contiguous ranges; every output keeps its own fixed
/// accumulation order, so the result does not depend on nth).
pub fn matmul_mt(w: &Weights, n: usize, k: usize, x: &[f32], rows: usize, nth: usize) -> Vec<f32> {
    matmul_rows(w, n, k, x, rows, nth, false)
}

/// `matmul_mt` with `as_one`: every row with the one-row (GEMV) arithmetic, so each row's result is the one a
/// one-token call gives (a draft checked in one call must decide as one token per call would). Without it rows
/// in groups of 4 take the GEMM order, as llama.cpp does for a prompt.
/// column pairs whose unpacked weights (512 bytes per pair and block) are kept while the row pairs pass over them
#[cfg(target_arch = "aarch64")]
const TILE_PAIRS: usize = 8;

pub fn matmul_rows(w: &Weights, n: usize, k: usize, x: &[f32], rows: usize, nth: usize, as_one: bool) -> Vec<f32> {
    let nb = k / QK_K;
    let (wb, q4) = match w { Weights::Q4K(b) => (*b, true), Weights::Q6K(b) => (*b, false) };
    let bb = w.block_bytes();
    let gemm_rows = if as_one { 0 } else { rows - rows % 4 };
    // activations quantized per row (rows in parallel for a prompt: each row as alone)
    let acts: Vec<Vec<Q8K>> = if rows >= 8 && nth > 1 {
        let mut v: Vec<Vec<Q8K>> = (0..rows).map(|_| Vec::new()).collect();
        let per_r = rows.div_ceil(nth);
        crate::onnx::par::chunks(&mut v, per_r, nth, |ci, part| {
            for (j, a) in part.iter_mut().enumerate() { let r = ci * per_r + j; *a = quantize_q8_k(&x[r * k..(r + 1) * k]); }
        });
        v
    } else {
        (0..rows).map(|r| quantize_q8_k(&x[r * k..(r + 1) * k])).collect()
    };
    let mut yt = vec![0f32; n * rows]; // column-major while computing
    let nth = nth.max(1).min(n);
    // 4 column ranges per thread, taken in turn from the pool's counter: a thread on a faster core takes more of
    // them (the performance cores are not alike: 1 X4 + 5 A725), so the slowest one no longer sets the time;
    // columns are independent, so the values do not depend on the split
    let tasks = (4 * nth).min(n.div_ceil(16)).max(nth.min(n));
    let per = n.div_ceil(tasks);
    let acts = &acts;
    // resident pool (no thread start per matmul; a token runs hundreds of them), same column ranges
    // magi.190: Q4_K prompts (2 rows or more) take two columns at a time with i8mm when the CPU has it
    #[cfg(target_arch = "aarch64")]
    let mm = rows >= 2 && use_mmla();
    #[cfg(target_arch = "aarch64")]
    let pair = q4 && mm;
    // the GEMM rows' activations interleaved in row pairs once, [pair][block][32 x 16]
    #[cfg(target_arch = "aarch64")]
    let a_pairs: Vec<i8> = if mm && gemm_rows >= 2 && !*NO_PAIR_GEMM.get_or_init(|| std::env::var_os("RTRANSLATOR_PLAMO_OLD_MMLA").is_some()) {
        let mut v = vec![0i8; gemm_rows / 2 * nb * QK_K * 2];
        for p in 0..gemm_rows / 2 {
            for b in 0..nb {
                let o = (p * nb + b) * QK_K * 2;
                interleave_pair(&acts[2 * p][b].qs, &acts[2 * p + 1][b].qs, &mut v[o..o + 2 * QK_K]);
            }
        }
        v
    } else { Vec::new() };
    #[cfg(target_arch = "aarch64")]
    let a_pairs = &a_pairs;
    crate::onnx::par::chunks(&mut yt, per * rows, nth, |ci, chunk| {
                let c0 = ci * per;
                let mut acc = vec![0f32; rows];
                #[cfg(target_arch = "aarch64")]
                let mut acc1 = vec![0f32; rows];
                let mut u = Unpacked::new();
                #[cfg(target_arch = "aarch64")]
                let mut u1 = Unpacked::new();
                #[cfg(target_arch = "aarch64")]
                let mut bpair = [0i8; 2 * QK_K];
                let ncols = chunk.len() / rows;
                let mut cc = 0;
                // the GEMM rows by column tiles: up to TILE_PAIRS column pairs unpacked once, then each interleaved
                // row pair is read once for all of them (one pass over the activations per tile instead of per pair;
                // the activations do not stay in L1, the tile's weights do). Each (row, column) still adds its blocks
                // in order, so the values are those of the pair loop below.
                #[cfg(target_arch = "aarch64")]
                let mut tiled = 0;
                #[cfg(target_arch = "aarch64")]
                if mm && !a_pairs.is_empty() {
                    use std::arch::aarch64::*;
                    let mut bp = vec![0i8; TILE_PAIRS * nb * 2 * QK_K];
                    let mut scv: Vec<[int32x4_t; 8]> = Vec::with_capacity(TILE_PAIRS * nb);
                    let mut scv6: Vec<[int32x4_t; 16]> = Vec::with_capacity(TILE_PAIRS * nb);
                    let mut mins: Vec<[[int32x4_t; 2]; 2]> = Vec::with_capacity(TILE_PAIRS * nb);
                    let mut dd: Vec<[f32; 4]> = Vec::with_capacity(TILE_PAIRS * nb);
                    while tiled + 1 < ncols {
                        let np = ((ncols - tiled) / 2).min(TILE_PAIRS);
                        scv.clear(); scv6.clear(); mins.clear(); dd.clear();
                        for j in 0..np {
                            let c = c0 + tiled + 2 * j;
                            for b in 0..nb {
                                let (b0, b1) = (&wb[(c * nb + b) * bb..(c * nb + b + 1) * bb], &wb[((c + 1) * nb + b) * bb..((c + 1) * nb + b + 1) * bb]);
                                let o = (j * nb + b) * 2 * QK_K;
                                if !q4 {
                                    u.q6k(b0);
                                    u1.q6k(b1);
                                    interleave_pair(&u.w, &u1.w, &mut bp[o..o + 2 * QK_K]);
                                    // SAFETY: 4 values loaded from an array of 4
                                    scv6.push(std::array::from_fn(|i| unsafe { vld1q_s32([u.sc[i], u1.sc[i], u.sc[i], u1.sc[i]].as_ptr()) }));
                                    dd.push([u.d, 0.0, u1.d, 0.0]);
                                    continue;
                                }
                                u.q4k(b0);
                                u1.q4k(b1);
                                interleave_pair(&u.w, &u1.w, &mut bp[o..o + 2 * QK_K]);
                                // SAFETY: 4 values loaded from an array of 4; below 8 from the arrays of 8
                                scv.push(std::array::from_fn(|i| unsafe { vld1q_s32([u.sc[i], u1.sc[i], u.sc[i], u1.sc[i]].as_ptr()) }));
                                mins.push(unsafe { [[vld1q_s32(u.m.as_ptr()), vld1q_s32(u.m.as_ptr().add(4))], [vld1q_s32(u1.m.as_ptr()), vld1q_s32(u1.m.as_ptr().add(4))]] });
                                dd.push([u.d, u.dmin, u1.d, u1.dmin]);
                            }
                        }
                        // SAFETY: 8 values of bs32 (its length) and m
                        let bias = |a: &Q8K, m: &[int32x4_t; 2]| unsafe { vaddvq_s32(vmlaq_s32(vmulq_s32(m[0], vld1q_s32(a.bs32.as_ptr())), m[1], vld1q_s32(a.bs32.as_ptr().add(4)))) };
                        let mut r = 0;
                        while r + 1 < gemm_rows {
                            for b in 0..nb {
                                let (x0, x1) = (&acts[r][b], &acts[r + 1][b]);
                                let ap = a_pairs.as_ptr().wrapping_add((r / 2 * nb + b) * QK_K * 2);
                                for j in 0..np {
                                    let i = j * nb + b;
                                    let mut t = [0i32; 4];
                                    let [d0, n0, d1, n1] = dd[i];
                                    let (o0, o1) = ((tiled + 2 * j) * rows, (tiled + 2 * j + 1) * rows);
                                    if !q4 {
                                        // q6k_acc_u's GEMM branch with the same integer sum
                                        // SAFETY: mm: i8mm is there; ap is block b of row pair r / 2 in a_pairs, bp has a whole pair at i (< np * nb); t holds 4
                                        unsafe { vst1q_s32(t.as_mut_ptr(), q6k_isum_2x2(ap, bp.as_ptr().add(i * 2 * QK_K), &scv6[i])) };
                                        chunk[o0 + r] = (t[0] as f32).mul_add(d0 * x0.d, chunk[o0 + r]);
                                        chunk[o1 + r] = (t[1] as f32).mul_add(d1 * x0.d, chunk[o1 + r]);
                                        chunk[o0 + r + 1] = (t[2] as f32).mul_add(d0 * x1.d, chunk[o0 + r + 1]);
                                        chunk[o1 + r + 1] = (t[3] as f32).mul_add(d1 * x1.d, chunk[o1 + r + 1]);
                                        continue;
                                    }
                                    // SAFETY: as for Q6_K above
                                    unsafe { vst1q_s32(t.as_mut_ptr(), q4k_isum_2x2(ap, bp.as_ptr().add(i * 2 * QK_K), &scv[i])) };
                                    chunk[o0 + r] = q4k_finish_gemm(t[0], bias(x0, &mins[i][0]), d0, n0, x0.d, chunk[o0 + r]);
                                    chunk[o1 + r] = q4k_finish_gemm(t[1], bias(x0, &mins[i][1]), d1, n1, x0.d, chunk[o1 + r]);
                                    chunk[o0 + r + 1] = q4k_finish_gemm(t[2], bias(x1, &mins[i][0]), d0, n0, x1.d, chunk[o0 + r + 1]);
                                    chunk[o1 + r + 1] = q4k_finish_gemm(t[3], bias(x1, &mins[i][1]), d1, n1, x1.d, chunk[o1 + r + 1]);
                                }
                            }
                            r += 2;
                        }
                        tiled += 2 * np;
                    }
                }
                while cc < ncols {
                    let c = c0 + cc;
                    #[cfg(target_arch = "aarch64")]
                    if cc < tiled {
                        // its GEMM rows are done; the rest (fewer than 4) as in the loops below
                        let r0 = gemm_rows;
                        let mut acc0: Vec<f32> = chunk[cc * rows..(cc + 1) * rows].to_vec();
                        let mut acc1: Vec<f32> = chunk[(cc + 1) * rows..(cc + 2) * rows].to_vec();
                        if !q4 {
                            for b in 0..nb {
                                u.q6k(&wb[(c * nb + b) * bb..(c * nb + b + 1) * bb]);
                                u1.q6k(&wb[((c + 1) * nb + b) * bb..((c + 1) * nb + b + 1) * bb]);
                                for r in r0..rows {
                                    acc0[r] = q6k_acc_u(&u, &acts[r][b], false, acc0[r]);
                                    acc1[r] = q6k_acc_u(&u1, &acts[r][b], false, acc1[r]);
                                }
                            }
                        } else if r0 < rows {
                            for b in 0..nb {
                                u.q4k(&wb[(c * nb + b) * bb..(c * nb + b + 1) * bb]);
                                u1.q4k(&wb[((c + 1) * nb + b) * bb..((c + 1) * nb + b + 1) * bb]);
                                let mut r = r0;
                                while r + 1 < rows {
                                    let (x0, x1) = (&acts[r][b], &acts[r + 1][b]);
                                    // SAFETY: mm: i8mm is there
                                    let t = unsafe { q4k_dots_2x2(&u, &u1, x0, x1) };
                                    acc0[r] = q4k_finish(t[0].0, t[0].1, u.d, u.dmin, x0.d, false, acc0[r]);
                                    acc1[r] = q4k_finish(t[1].0, t[1].1, u1.d, u1.dmin, x0.d, false, acc1[r]);
                                    acc0[r + 1] = q4k_finish(t[2].0, t[2].1, u.d, u.dmin, x1.d, false, acc0[r + 1]);
                                    acc1[r + 1] = q4k_finish(t[3].0, t[3].1, u1.d, u1.dmin, x1.d, false, acc1[r + 1]);
                                    r += 2;
                                }
                                if r < rows {
                                    acc0[r] = q4k_acc_u(&u, &acts[r][b], false, acc0[r]);
                                    acc1[r] = q4k_acc_u(&u1, &acts[r][b], false, acc1[r]);
                                }
                            }
                        }
                        chunk[cc * rows..(cc + 1) * rows].copy_from_slice(&acc0);
                        chunk[(cc + 1) * rows..(cc + 2) * rows].copy_from_slice(&acc1);
                        cc += 2;
                        continue;
                    }
                    #[cfg(target_arch = "aarch64")]
                    if pair && cc + 1 < ncols {
                        acc.iter_mut().for_each(|v| *v = 0.0);
                        acc1.iter_mut().for_each(|v| *v = 0.0);
                        for b in 0..nb {
                            u.q4k(&wb[(c * nb + b) * bb..(c * nb + b + 1) * bb]);
                            u1.q4k(&wb[((c + 1) * nb + b) * bb..((c + 1) * nb + b + 1) * bb]);
                            let mut r = 0;
                            if !a_pairs.is_empty() {
                                use std::arch::aarch64::*;
                                interleave_pair(&u.w, &u1.w, &mut bpair);
                                // SAFETY: 4 values loaded from an array of 4; below 8 from the arrays of 8
                                let scv: [int32x4_t; 8] = std::array::from_fn(|j| unsafe { vld1q_s32([u.sc[j], u1.sc[j], u.sc[j], u1.sc[j]].as_ptr()) });
                                let (m0, m1) = unsafe { ([vld1q_s32(u.m.as_ptr()), vld1q_s32(u.m.as_ptr().add(4))], [vld1q_s32(u1.m.as_ptr()), vld1q_s32(u1.m.as_ptr().add(4))]) };
                                // SAFETY: 8 values of bs32 (its length) and m
                                let bias = |a: &Q8K, m: &[int32x4_t; 2]| unsafe { vaddvq_s32(vmlaq_s32(vmulq_s32(m[0], vld1q_s32(a.bs32.as_ptr())), m[1], vld1q_s32(a.bs32.as_ptr().add(4)))) };
                                while r + 1 < gemm_rows {
                                    let (x0, x1) = (&acts[r][b], &acts[r + 1][b]);
                                    let ap = a_pairs.as_ptr().wrapping_add((r / 2 * nb + b) * QK_K * 2);
                                    let mut t = [0i32; 4];
                                    // SAFETY: pair: i8mm is there; ap is block b of row pair r / 2 in a_pairs, bpair one whole pair; t holds 4
                                    unsafe { vst1q_s32(t.as_mut_ptr(), q4k_isum_2x2(ap, bpair.as_ptr(), &scv)) };
                                    acc[r] = q4k_finish_gemm(t[0], bias(x0, &m0), u.d, u.dmin, x0.d, acc[r]);
                                    acc1[r] = q4k_finish_gemm(t[1], bias(x0, &m1), u1.d, u1.dmin, x0.d, acc1[r]);
                                    acc[r + 1] = q4k_finish_gemm(t[2], bias(x1, &m0), u.d, u.dmin, x1.d, acc[r + 1]);
                                    acc1[r + 1] = q4k_finish_gemm(t[3], bias(x1, &m1), u1.d, u1.dmin, x1.d, acc1[r + 1]);
                                    r += 2;
                                }
                            }
                            while r + 1 < rows {
                                let (x0, x1) = (&acts[r][b], &acts[r + 1][b]);
                                // SAFETY: mm: i8mm is there
                                let t = unsafe { q4k_dots_2x2(&u, &u1, x0, x1) };
                                acc[r] = q4k_finish(t[0].0, t[0].1, u.d, u.dmin, x0.d, r < gemm_rows, acc[r]);
                                acc1[r] = q4k_finish(t[1].0, t[1].1, u1.d, u1.dmin, x0.d, r < gemm_rows, acc1[r]);
                                acc[r + 1] = q4k_finish(t[2].0, t[2].1, u.d, u.dmin, x1.d, r + 1 < gemm_rows, acc[r + 1]);
                                acc1[r + 1] = q4k_finish(t[3].0, t[3].1, u1.d, u1.dmin, x1.d, r + 1 < gemm_rows, acc1[r + 1]);
                                r += 2;
                            }
                            if r < rows {
                                acc[r] = q4k_acc_u(&u, &acts[r][b], r < gemm_rows, acc[r]);
                                acc1[r] = q4k_acc_u(&u1, &acts[r][b], r < gemm_rows, acc1[r]);
                            }
                        }
                        chunk[cc * rows..(cc + 1) * rows].copy_from_slice(&acc);
                        chunk[(cc + 1) * rows..(cc + 2) * rows].copy_from_slice(&acc1);
                        cc += 2;
                        continue;
                    }
                    acc.iter_mut().for_each(|v| *v = 0.0);
                    for b in 0..nb {
                        let blk = &wb[(c * nb + b) * bb..(c * nb + b + 1) * bb];
                        if rows == 1 {
                            acc[0] = if q4 { q4k_acc(blk, &acts[0][b], 0 < gemm_rows, acc[0]) } else { q6k_acc(blk, &acts[0][b], 0 < gemm_rows, acc[0]) };
                            continue;
                        }
                        // several rows (a prompt): the block is unpacked once for all of them
                        if q4 { u.q4k(blk) } else { u.q6k(blk) }
                        for r in 0..rows {
                            acc[r] = if q4 { q4k_acc_u(&u, &acts[r][b], r < gemm_rows, acc[r]) } else { q6k_acc_u(&u, &acts[r][b], r < gemm_rows, acc[r]) };
                        }
                    }
                    chunk[cc * rows..(cc + 1) * rows].copy_from_slice(&acc);
                    cc += 1;
                }
    });
    let mut y = vec![0f32; rows * n];
    for c in 0..n { for r in 0..rows { y[r * n + c] = yt[c * rows + r]; } }
    y
}

#[cfg(test)]
mod unpacked_tests {
    use super::*;

    fn rnd(seed: &mut u64) -> u64 { *seed ^= *seed << 13; *seed ^= *seed >> 7; *seed ^= *seed << 17; *seed }

    /// magi.190: the i8mm 2x2 path gives, for every (row, column), the bits q4k_acc_u gives (GEMM and GEMV order)
    #[cfg(target_arch = "aarch64")]
    #[test]
    fn mmla_matches_sdot() {
        if !use_mmla() { eprintln!("no i8mm on this CPU: skipped"); return; }
        let mut seed = 0x9e37_79b9_7f4a_7c15u64;
        for case in 0..2000 {
            let mut blk = [[0u8; Q4_K_BYTES]; 2];
            for b in blk.iter_mut() {
                for v in b.iter_mut() { *v = rnd(&mut seed) as u8; }
                let h = f16_bits(f32::from_bits(rnd(&mut seed) as u32));
                b[0] = h[0]; b[1] = h[1];
                let h = f16_bits(f32::from_bits(rnd(&mut seed) as u32));
                b[2] = h[0]; b[3] = h[1];
            }
            let rows: Vec<Vec<f32>> = (0..2).map(|_| (0..QK_K).map(|_| ((rnd(&mut seed) % 2001) as f32 - 1000.0) / 97.0).collect()).collect();
            let a: Vec<Q8K> = rows.iter().map(|r| quantize_q8_k(r).remove(0)).collect();
            let (mut u0, mut u1) = (Unpacked::new(), Unpacked::new());
            u0.q4k(&blk[0]);
            u1.q4k(&blk[1]);
            let t = unsafe { q4k_dots_2x2(&u0, &u1, &a[0], &a[1]) };
            let acc0 = (case as f32) * 0.37 - 3.0;
            for gemm in [true, false] {
                for (i, (ai, ui)) in [(0, &u0), (0, &u1), (1, &u0), (1, &u1)].into_iter().enumerate() {
                    let want = q4k_acc_u(ui, &a[ai], gemm, acc0).to_bits();
                    let got = q4k_finish(t[i].0, t[i].1, ui.d, ui.dmin, a[ai].d, gemm, acc0).to_bits();
                    assert_eq!(got, want, "case {case} pair {i} gemm {gemm}");
                }
            }
        }
    }


    /// the prompt GEMM with interleaved row pairs gives, for every (row, column), the bits of the block-by-block
    /// q4k_acc_u (GEMM order for the rows in groups of 4, GEMV for the rest), on 1 and 3 threads
    #[cfg(target_arch = "aarch64")]
    #[test]
    fn pair_gemm_matches_blockwise() {
        if !use_mmla() { eprintln!("no i8mm on this CPU: skipped"); return; }
        let mut seed = 0x51ed_270b_a3c9_1f47u64;
        let (n, nb) = (23usize, 3usize);
        let k = nb * QK_K;
        let mut wb = vec![0u8; n * nb * Q4_K_BYTES];
        for (i, v) in wb.iter_mut().enumerate() { *v = rnd(&mut seed) as u8; if i % Q4_K_BYTES < 4 { *v = 0; } }
        for blk in wb.chunks_mut(Q4_K_BYTES) {
            let h = f16_bits(f32::from_bits(rnd(&mut seed) as u32)); blk[0] = h[0]; blk[1] = h[1];
            let h = f16_bits(f32::from_bits(rnd(&mut seed) as u32)); blk[2] = h[0]; blk[3] = h[1];
        }
        for rows in [2usize, 4, 9, 13] {
            let x: Vec<f32> = (0..rows * k).map(|_| ((rnd(&mut seed) % 2001) as f32 - 1000.0) / 97.0).collect();
            let acts: Vec<Vec<Q8K>> = (0..rows).map(|r| quantize_q8_k(&x[r * k..(r + 1) * k])).collect();
            let gemm_rows = rows - rows % 4;
            let mut u = Unpacked::new();
            for nth in [1usize, 3] {
                let y = matmul_rows(&Weights::Q4K(&wb), n, k, &x, rows, nth, false);
                for c in 0..n {
                    for r in 0..rows {
                        let mut acc = 0f32;
                        for b in 0..nb {
                            u.q4k(&wb[(c * nb + b) * Q4_K_BYTES..(c * nb + b + 1) * Q4_K_BYTES]);
                            acc = q4k_acc_u(&u, &acts[r][b], r < gemm_rows, acc);
                        }
                        assert_eq!(y[r * n + c].to_bits(), acc.to_bits(), "rows {rows} threads {nth} r {r} c {c}");
                    }
                }
            }
        }
    }

    /// the same for Q6_K weights (column tiles with i8mm, the rest with q6k_acc_u)
    #[cfg(target_arch = "aarch64")]
    #[test]
    fn q6k_tile_gemm_matches_blockwise() {
        if !use_mmla() { eprintln!("no i8mm on this CPU: skipped"); return; }
        let mut seed = 0x2545_f491_4f6c_dd1du64;
        let (n, nb) = (21usize, 2usize);
        let k = nb * QK_K;
        let mut wb = vec![0u8; n * nb * Q6_K_BYTES];
        for v in wb.iter_mut() { *v = rnd(&mut seed) as u8; }
        for blk in wb.chunks_mut(Q6_K_BYTES) { let h = f16_bits(f32::from_bits(rnd(&mut seed) as u32)); blk[208] = h[0]; blk[209] = h[1]; }
        for rows in [2usize, 4, 9, 13] {
            let x: Vec<f32> = (0..rows * k).map(|_| ((rnd(&mut seed) % 2001) as f32 - 1000.0) / 97.0).collect();
            let acts: Vec<Vec<Q8K>> = (0..rows).map(|r| quantize_q8_k(&x[r * k..(r + 1) * k])).collect();
            let gemm_rows = rows - rows % 4;
            let mut u = Unpacked::new();
            for nth in [1usize, 3] {
                let y = matmul_rows(&Weights::Q6K(&wb), n, k, &x, rows, nth, false);
                for c in 0..n {
                    for r in 0..rows {
                        let mut acc = 0f32;
                        for b in 0..nb {
                            u.q6k(&wb[(c * nb + b) * Q6_K_BYTES..(c * nb + b + 1) * Q6_K_BYTES]);
                            acc = q6k_acc_u(&u, &acts[r][b], r < gemm_rows, acc);
                        }
                        assert_eq!(y[r * n + c].to_bits(), acc.to_bits(), "rows {rows} threads {nth} r {r} c {c}");
                    }
                }
            }
        }
    }

    fn f16_bits(v: f32) -> [u8; 2] {
        // a normal half: sign 0, exponent around 2^-6..2^-3, random mantissa (enough for a scale)
        let e = 9 + ((v.to_bits() >> 3) % 4) as u16;
        let m = (v.to_bits() % 1024) as u16;
        ((e << 10) | m).to_le_bytes()
    }

    /// the unpacked path gives bit-identical sums to q4k_acc / q6k_acc, GEMM and GEMV, on random blocks and rows
    fn reference_q4k(blk: &[u8], a: &Q8K, gemm: bool, acc: f32) -> f32 {
        // the kernel as it was: scale_min_k4 per sub-block, scalar nibble dots
        let (d, dmin) = (f16_to_f32(le16(blk, 0)), f16_to_f32(le16(blk, 2)));
        let (scales, qs) = (&blk[4..16], &blk[16..144]);
        let mut dots = [0i32; 8];
        let mut bias = 0i32;
        for j in 0..8 {
            let (sc, m) = scale_min_k4(j, scales);
            let q = &qs[32 * (j / 2)..32 * (j / 2) + 32];
            let dot: i32 = (0..32).map(|l| (if j % 2 == 1 { q[l] >> 4 } else { q[l] & 0xF }) as i32 * a.qs[32 * j + l] as i32).sum();
            dots[j] = dot * sc as i32;
            bias += a.bs32[j] * m as i32;
        }
        q4k_finish(dots, bias, d, dmin, a.d, gemm, acc)
    }

    fn reference_q6k(blk: &[u8], a: &Q8K, gemm: bool, acc: f32) -> f32 {
        let d = f16_to_f32(le16(blk, 208));
        let mut isum = 0i32;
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

    /// the bit-mask scale decode, the vector reductions and the unpacking give the old kernels' values bit for bit
    #[test]
    fn kernels_match_the_scalar_reference() {
        let mut seed = 0x1234_5678_9abc_def1u64;
        for _ in 0..2000 {
            let q: Vec<u8> = (0..12).map(|_| rnd(&mut seed) as u8).collect();
            let (sc, m) = scales_mins_k4(&q);
            for j in 0..8 { assert_eq!((sc[j], m[j]), scale_min_k4(j, &q), "scales/mins {j} of {q:?}"); }
        }
        let mut u = Unpacked::new();
        for trial in 0..500 {
            // extreme activations too (all +-127), and bytes over the whole range
            let x: Vec<f32> = (0..QK_K).map(|i| if trial % 5 == 0 { if (i + trial) % 3 == 0 { -1.0 } else { 1.0 } } else { (rnd(&mut seed) % 2001) as f32 / 1000.0 - 1.0 }).collect();
            let a = &quantize_q8_k(&x)[0];
            let mut b4: Vec<u8> = (0..Q4_K_BYTES).map(|_| rnd(&mut seed) as u8).collect();
            b4[0..2].copy_from_slice(&f16_bits(rnd(&mut seed) as f32));
            b4[2..4].copy_from_slice(&f16_bits(rnd(&mut seed) as f32));
            let mut b6: Vec<u8> = (0..Q6_K_BYTES).map(|_| rnd(&mut seed) as u8).collect();
            b6[208..210].copy_from_slice(&f16_bits(rnd(&mut seed) as f32));
            let acc0 = (trial as f32 - 250.0) / 7.0;
            for gemm in [true, false] {
                let r4 = reference_q4k(&b4, a, gemm, acc0).to_bits();
                assert_eq!(q4k_acc(&b4, a, gemm, acc0).to_bits(), r4, "q4k trial {trial} gemm {gemm}");
                u.q4k(&b4);
                assert_eq!(q4k_acc_u(&u, a, gemm, acc0).to_bits(), r4, "q4k unpacked trial {trial} gemm {gemm}");
                let r6 = reference_q6k(&b6, a, gemm, acc0).to_bits();
                assert_eq!(q6k_acc(&b6, a, gemm, acc0).to_bits(), r6, "q6k trial {trial} gemm {gemm}");
                u.q6k(&b6);
                assert_eq!(q6k_acc_u(&u, a, gemm, acc0).to_bits(), r6, "q6k unpacked trial {trial} gemm {gemm}");
            }
        }
    }

    #[test]
    fn unpacked_blocks_match_the_per_row_kernels() {
        let mut seed = 0x9e3779b97f4a7c15u64;
        let mut u = Unpacked::new();
        for trial in 0..200 {
            let x: Vec<f32> = (0..QK_K).map(|_| (rnd(&mut seed) % 2001) as f32 / 1000.0 - 1.0).collect();
            let a = &quantize_q8_k(&x)[0];
            let mut b4: Vec<u8> = (0..Q4_K_BYTES).map(|_| rnd(&mut seed) as u8).collect();
            b4[0..2].copy_from_slice(&f16_bits(rnd(&mut seed) as f32));
            b4[2..4].copy_from_slice(&f16_bits(rnd(&mut seed) as f32));
            let mut b6: Vec<u8> = (0..Q6_K_BYTES).map(|_| rnd(&mut seed) as u8).collect();
            b6[208..210].copy_from_slice(&f16_bits(rnd(&mut seed) as f32));
            let acc0 = (trial as f32 - 100.0) / 7.0;
            for gemm in [true, false] {
                u.q4k(&b4);
                assert_eq!(q4k_acc(&b4, a, gemm, acc0).to_bits(), q4k_acc_u(&u, a, gemm, acc0).to_bits(), "q4k trial {trial} gemm {gemm}");
                u.q6k(&b6);
                assert_eq!(q6k_acc(&b6, a, gemm, acc0).to_bits(), q6k_acc_u(&u, a, gemm, acc0).to_bits(), "q6k trial {trial} gemm {gemm}");
            }
        }
    }
}

#[cfg(test)]
mod unpacked_bench {
    use super::*;
    /// prompt-sized matmul, per-row kernels vs unpacked blocks (cargo test --release unpacked_speed -- --ignored --nocapture)
    #[test]
    #[ignore]
    fn unpacked_speed() {
        let (n, k, rows) = (512usize, 2048usize, 64usize);
        let nb = k / QK_K;
        let mut seed = 12345u64;
        let mut rnd = || { seed ^= seed << 13; seed ^= seed >> 7; seed ^= seed << 17; seed };
        let mut w: Vec<u8> = (0..n * nb * Q4_K_BYTES).map(|_| rnd() as u8).collect();
        for blk in w.chunks_exact_mut(Q4_K_BYTES) { blk[0] = 0; blk[1] = 0x24; blk[2] = 0; blk[3] = 0x20; }
        let x: Vec<f32> = (0..rows * k).map(|_| (rnd() % 2001) as f32 / 1000.0 - 1.0).collect();
        let acts: Vec<Vec<Q8K>> = (0..rows).map(|r| quantize_q8_k(&x[r * k..(r + 1) * k])).collect();
        let t = std::time::Instant::now();
        let mut s1 = 0f32;
        for c in 0..n { for b in 0..nb { let blk = &w[(c * nb + b) * Q4_K_BYTES..(c * nb + b + 1) * Q4_K_BYTES]; for r in 0..rows { s1 = q4k_acc(blk, &acts[r][b], true, s1); } } }
        let old = t.elapsed();
        let t = std::time::Instant::now();
        let mut s2 = 0f32;
        let mut u = Unpacked::new();
        for c in 0..n { for b in 0..nb { let blk = &w[(c * nb + b) * Q4_K_BYTES..(c * nb + b + 1) * Q4_K_BYTES]; u.q4k(blk); for r in 0..rows { s2 = q4k_acc_u(&u, &acts[r][b], true, s2); } } }
        let new = t.elapsed();
        println!("per-row {:?}  unpacked {:?}  ratio {:.2}", old, new, old.as_secs_f64() / new.as_secs_f64());
        assert_eq!(s1.to_bits(), s2.to_bits());
    }
}
