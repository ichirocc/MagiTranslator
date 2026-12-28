//! ggml_flash_attn_ext on the CPU with an F16 KV cache, as the arm64 build (+fp16) computes it.
//!
//! With llama.cpp's fused kv_rows (unified cache) the split-KV path is never taken, so there are two paths.
//! one_chunk path (fewer than 64 query rows):
//! - K.Q is ggml_vec_dot_f16_f32 (K's vec_dot_type is F32, Q stays f32): K widened in 64-value chunks, each chunk a
//!   ggml_vec_dot_f32 (4 accumulators of 4 lanes, vfmaq_f32 over 16-value steps, reduced 0+2, 1+3, 0+1, then the
//!   lanes (l0+l1)+(l2+l3)), the chunk sums added in double and the total rounded to f32;
//! - online softmax over the visible keys in cache order with expf, V accumulated as fma(f32(v), vs, acc).

use super::quant::{f16_slice_to_f32, f32_to_f16};

/// ggml_vec_dot_f32, NEON (GGML_F32_STEP 16, 4 x float32x4); leftovers added one by one after the reduction.
pub fn vec_dot_f32(x: &[f32], y: &[f32]) -> f32 {
    let n = x.len();
    let np = n & !15;
    let mut sum = [[0f32; 4]; 4];
    for i in (0..np).step_by(16) {
        for j in 0..4 {
            for l in 0..4 {
                let o = i + 4 * j + l;
                sum[j][l] = x[o].mul_add(y[o], sum[j][l]);
            }
        }
    }
    for l in 0..4 {
        sum[0][l] += sum[2][l];
        sum[1][l] += sum[3][l];
    }
    for l in 0..4 { sum[0][l] += sum[1][l]; }
    let mut s = (sum[0][0] + sum[0][1]) + (sum[0][2] + sum[0][3]);
    for i in np..n { s = x[i].mul_add(y[i], s); }   // `sumf += x*y`: contracted
    s
}

/// ggml_vec_dot_f16_f32 (NEON): 64-value chunks of x widened to f32 (the last chunk shorter), each a
/// vec_dot_f32, summed in double.
pub fn vec_dot_f16_f32(x: &[u16], y: &[f32]) -> f32 {
    let mut sumf = 0f64;
    let mut t = [0f32; 64];
    for (c, xc) in x.chunks(64).enumerate() {
        f16_slice_to_f32(xc, &mut t[..xc.len()]);
        sumf += vec_dot_f32(&t[..xc.len()], &y[c * 64..c * 64 + xc.len()]) as f64;
    }
    sumf as f32
}

pub fn to_f16(x: &[f32]) -> Vec<u16> { x.iter().map(|&v| f32_to_f16(v)).collect() }

/// Attention for one query row of one head over keys 0..n_kv (all visible), F16 K/V rows of `d` values.
pub fn attend_one_chunk(q: &[f32], k: &[u16], v: &[u16], n_kv: usize, d: usize, scale: f32) -> Vec<f32> {
    let vis = vec![true; n_kv];
    let (mut acc, s_sum, _) = one_chunk_partial(q, k, v, &vis, 0, n_kv, d, scale);
    let inv = if s_sum == 0.0 { 0.0 } else { 1.0 / s_sum };
    for a in acc.iter_mut() { *a *= inv; }
    acc
}

/// ggml_compute_forward_flash_attn_ext_f16_one_chunk over cells ic0..ic1 (masked cells skipped): the
/// unnormalised accumulator, the sum S and the maximum M.
pub fn one_chunk_partial(q: &[f32], k: &[u16], v: &[u16], visible: &[bool], ic0: usize, ic1: usize, d: usize, scale: f32) -> (Vec<f32>, f32, f32) {
    let mut acc = vec![0f32; d];
    let mut vf = vec![0f32; d];   // a V row widened at once; the fma order below is unchanged
    let (mut s_sum, mut m) = (0f32, f32::NEG_INFINITY);
    for ic in ic0..ic1 {
        if !visible[ic] { continue; }
        let mut s = vec_dot_f16_f32(&k[ic * d..(ic + 1) * d], q);
        s *= scale;
        s += 0.0;
        let (mut ms, mut vs) = (1f32, 1f32);
        if s > m {
            let mold = m;
            m = s;
            ms = (mold - m).exp();
            for a in acc.iter_mut() { *a *= ms; }
        } else {
            vs = (s - m).exp();
        }
        f16_slice_to_f32(&v[ic * d..(ic + 1) * d], &mut vf);
        for i in 0..d { acc[i] = vf[i].mul_add(vs, acc[i]); }
        s_sum = s_sum.mul_add(ms, vs);   // one expression: clang contracts it
    }
    (acc, s_sum, m)
}

/// The tiled path (64 or more query rows), for one query row: KV in tiles of 64 cells, K.Q as a sequential f32
/// fma chain over the head dimension, a tile softmax with ggml_v_expf summed in double per 4 lanes, and V
/// accumulated as a sequential fma chain over the tile (simd_gemm).
/// The keys and values of one key/value head as attend_tiled_f32 reads them: K widened and stored per tile of 64
/// cells as [dim][cell] (the 64 dot products of a tile run side by side, each still its own sequential chain),
/// V widened [cell][dim]. Made once per layer and shared by every query row and head of the group.
pub fn tiles_for(k: &[u16], v: &[u16], n_kv: usize, d: usize) -> (Vec<f32>, Vec<f32>) {
    const T: usize = 64;
    let nt = n_kv.div_ceil(T);
    let mut kt = vec![0f32; nt * d * T];
    let mut row = vec![0f32; d];
    for c in 0..n_kv {
        f16_slice_to_f32(&k[c * d..(c + 1) * d], &mut row);
        let (t, tk) = (c / T, c % T);
        for i in 0..d { kt[(t * d + i) * T + tk] = row[i]; }
    }
    let mut vf = vec![0f32; n_kv * d];
    f16_slice_to_f32(&v[..n_kv * d], &mut vf);
    (kt, vf)
}

/// attend_tiled on tiles_for's keys and values: the same values, bit for bit (test tiled_f32_matches)
pub fn attend_tiled_f32(q: &[f32], kt: &[f32], vf: &[f32], visible: &[bool], d: usize, scale: f32) -> Vec<f32> {
    const T: usize = 64;
    let n_kv = visible.len();
    let mut acc = vec![0f32; d];
    let (mut s_sum, mut m) = (0f32, f32::NEG_INFINITY);
    let mut kq = [0f32; T];
    let mut ic = 0;
    while ic < n_kv {
        let kv_tile = T.min(n_kv - ic);
        if (0..kv_tile).all(|t| !visible[ic + t]) { ic += T; continue; }
        let tile = &kt[(ic / T) * d * T..(ic / T + 1) * d * T];
        let mut a = [0f32; T];
        for i in 0..d {
            let (qi, kr) = (q[i], &tile[i * T..(i + 1) * T]);
            for tk in 0..T { a[tk] = qi.mul_add(kr[tk], a[tk]); }
        }
        for tk in 0..T {
            kq[tk] = if tk >= kv_tile { f32::NEG_INFINITY } else { a[tk] * scale + if visible[ic + tk] { 0.0 } else { f32::NEG_INFINITY } };
        }
        let tile_max = kq.iter().fold(f32::NEG_INFINITY, |x, &y| x.max(y));
        if tile_max == f32::NEG_INFINITY { ic += T; continue; }
        let m_new = m.max(tile_max);
        if m_new > m {
            let ms = (m - m_new).exp();
            for a in acc.iter_mut() { *a *= ms; }
            s_sum *= ms;
        }
        m = m_new;
        let mut sum = 0f64;
        for c in kq.chunks_exact_mut(4) {
            for x in c.iter_mut() { *x = super::act::v_expf(*x - m_new); }
            sum += ((c[0] + c[1]) + (c[2] + c[3])) as f64;
        }
        s_sum = (s_sum as f64 + sum) as f32;
        for tk in 0..kv_tile {
            let (w, vr) = (kq[tk], &vf[(ic + tk) * d..(ic + tk + 1) * d]);
            for i in 0..d { acc[i] = w.mul_add(vr[i], acc[i]); }
        }
        ic += T;
    }
    let inv = if s_sum == 0.0 { 0.0 } else { 1.0 / s_sum };
    for a in acc.iter_mut() { *a *= inv; }
    acc
}

pub fn attend_tiled(q: &[f32], k: &[u16], v: &[u16], visible: &[bool], d: usize, scale: f32) -> Vec<f32> {
    const T: usize = 64;
    let n_kv = visible.len();
    let mut acc = vec![0f32; d];
    let (mut s_sum, mut m) = (0f32, f32::NEG_INFINITY);
    let mut kq = [0f32; T];
    let mut row = vec![0f32; d];   // a K or V row widened at once; the fma chains below are unchanged
    let mut ic = 0;
    while ic < n_kv {
        let kv_tile = T.min(n_kv - ic);
        if (0..kv_tile).all(|t| !visible[ic + t]) { ic += T; continue; }
        for tk in 0..T {
            if tk >= kv_tile { kq[tk] = f32::NEG_INFINITY; continue; }
            let kr = &k[(ic + tk) * d..(ic + tk + 1) * d];
            f16_slice_to_f32(kr, &mut row);
            let mut a = 0f32;
            for i in 0..d { a = q[i].mul_add(row[i], a); }
            a *= scale;
            kq[tk] = a + if visible[ic + tk] { 0.0 } else { f32::NEG_INFINITY };
        }
        let tile_max = kq.iter().fold(f32::NEG_INFINITY, |x, &y| x.max(y));
        if tile_max == f32::NEG_INFINITY { ic += T; continue; }
        let m_new = m.max(tile_max);
        if m_new > m {
            let ms = (m - m_new).exp();
            for a in acc.iter_mut() { *a *= ms; }
            s_sum *= ms;
        }
        m = m_new;
        let mut sum = 0f64;
        for c in kq.chunks_exact_mut(4) {
            for x in c.iter_mut() { *x = super::act::v_expf(*x - m_new); }
            sum += ((c[0] + c[1]) + (c[2] + c[3])) as f64;
        }
        s_sum = (s_sum as f64 + sum) as f32;
        for tk in 0..kv_tile {
            let vr = &v[(ic + tk) * d..(ic + tk + 1) * d];
            f16_slice_to_f32(vr, &mut row);
            for i in 0..d { acc[i] = kq[tk].mul_add(row[i], acc[i]); }
        }
        ic += T;
    }
    let inv = if s_sum == 0.0 { 0.0 } else { 1.0 / s_sum };
    for a in acc.iter_mut() { *a *= inv; }
    acc
}

#[cfg(test)]
mod tiled_f32_tests {
    use super::*;

    #[test]
    fn tiled_f32_matches() {
        let mut seed = 0x1234_5678_9abc_def1u64;
        let mut rnd = || { seed ^= seed << 13; seed ^= seed >> 7; seed ^= seed << 17; ((seed % 20001) as f32 - 10000.0) / 3000.0 };
        let d = 128;
        for n_kv in [64usize, 100, 256, 300] {
            let k: Vec<u16> = (0..n_kv * d).map(|_| f32_to_f16(rnd())).collect();
            let v: Vec<u16> = (0..n_kv * d).map(|_| f32_to_f16(rnd())).collect();
            let (kt, vf) = tiles_for(&k, &v, n_kv, d);
            for p in [0usize, 63, 64, 150, n_kv - 1] {
                let q: Vec<f32> = (0..d).map(|_| rnd()).collect();
                let vis: Vec<bool> = (0..n_kv).map(|c| c <= p && !(p - c >= 70 && n_kv == 300)).collect();
                let want = attend_tiled(&q, &k, &v, &vis, d, 0.088);
                let got = attend_tiled_f32(&q, &kt, &vf, &vis, d, 0.088);
                assert!(want.iter().zip(&got).all(|(a, b)| a.to_bits() == b.to_bits()), "n_kv {n_kv} p {p}");
            }
        }
    }
}
