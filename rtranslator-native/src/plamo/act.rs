//! ggml-cpu NEON activations: ggml_v_expf (ARM optimized-routines expf, max error 1.45 ulp), ggml_v_silu, swiglu.

fn fma(a: f32, b: f32, c: f32) -> f32 { a.mul_add(b, c) }

/// ggml_v_expf, one lane.
pub fn v_expf(x: f32) -> f32 {
    let r = f32::from_bits(0x4b40_0000); // 0x1.8p23
    let z = fma(x, f32::from_bits(0x3fb8_aa3b), r); // 0x1.715476p+0
    let n = z - r;
    let b = fma(-n, f32::from_bits(0x35bf_be8e), fma(-n, f32::from_bits(0x3f31_7200), x)); // 0x1.7f7d1cp-20, 0x1.62e4p-1
    let e = z.to_bits() << 23;
    let k = f32::from_bits(e.wrapping_add(1f32.to_bits()));
    let c = n.abs() > 126.0;
    let u = b * b;
    let p1 = fma(f32::from_bits(0x3e2a_af33), b, f32::from_bits(0x3eff_fedb)); // 0x1.fffdb6p-2 + 0x1.555e66p-3*b
    let p2 = fma(f32::from_bits(0x3c07_2010), b, f32::from_bits(0x3d2b_9f17)); // 0x1.573e2ep-5 + 0x1.0e4020p-7*b
    let j = fma(fma(p2, u, p1), u, f32::from_bits(0x3f7f_fff6) * b); // + 0x1.ffffecp-1*b
    if !c {
        return fma(j, k, k);
    }
    let d: u32 = if n <= 0.0 { 0x8200_0000 } else { 0 };
    let s1 = f32::from_bits(d.wrapping_add(0x7f00_0000));
    let s2 = f32::from_bits(e.wrapping_sub(d));
    if n.abs() > 192.0 { s1 * s1 } else { fma(s2, j, s2) * s1 }
}

/// ggml_v_silu: x / (1 + expf(-x)).
pub fn v_silu(x: f32) -> f32 { x / (1.0 + v_expf(0.0 - x)) }

/// ggml swiglu (not swapped) over rows of 2*nc values: silu(first half) * second half.
/// swiglu on `nth` threads (element ranges; each element computed as in swiglu, so the same values).
pub fn swiglu_mt(x: &[f32], nc: usize, nth: usize) -> Vec<f32> {
    let total = x.len() / 2;
    if nth <= 1 || total < 4096 { return swiglu(x, nc); }
    let mut y = vec![0f32; total];
    let per = total.div_ceil(nth);
    crate::onnx::par::chunks(&mut y, per, nth, |ci, out| {
        for (o, e) in out.iter_mut().zip(ci * per..) {
            let (r, i) = (e / nc, e % nc);
            let row = &x[r * 2 * nc..(r + 1) * 2 * nc];
            *o = v_silu(row[i]) * row[nc + i];
        }
    });
    y
}

pub fn swiglu(x: &[f32], nc: usize) -> Vec<f32> {
    let mut y = Vec::with_capacity(x.len() / 2);
    for row in x.chunks_exact(2 * nc) {
        for i in 0..nc { y.push(v_silu(row[i]) * row[nc + i]); }
    }
    y
}
