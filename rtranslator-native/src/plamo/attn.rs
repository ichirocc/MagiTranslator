//! ggml_flash_attn_ext on the CPU with an F16 KV cache, as the arm64 build (+fp16) computes it.
//!
//! one_chunk path (fewer than 64 query rows, or decode with a KV length under 512):
//! - K.Q is ggml_vec_dot_f16_f32 (K's vec_dot_type is F32, Q stays f32): K widened in 64-value chunks, each chunk a
//!   ggml_vec_dot_f32 (4 accumulators of 4 lanes, vfmaq_f32 over 16-value steps, reduced 0+2, 1+3, 0+1, then the
//!   lanes (l0+l1)+(l2+l3)), the chunk sums added in double and the total rounded to f32;
//! - online softmax over the visible keys in cache order with expf, V accumulated as fma(f32(v), vs, acc).

use super::quant::{f16_to_f32, f32_to_f16};

/// ggml_vec_dot_f32, NEON (GGML_F32_STEP 16, 4 x float32x4), for n a multiple of 16.
pub fn vec_dot_f32(x: &[f32], y: &[f32]) -> f32 {
    let n = x.len();
    assert!(n % 16 == 0);
    let mut sum = [[0f32; 4]; 4];
    for i in (0..n).step_by(16) {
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
    (sum[0][0] + sum[0][1]) + (sum[0][2] + sum[0][3])
}

/// ggml_vec_dot_f16_f32 (NEON): 64-value chunks of x widened to f32, each a vec_dot_f32, summed in double.
pub fn vec_dot_f16_f32(x: &[u16], y: &[f32]) -> f32 {
    assert!(x.len() % 64 == 0);
    let mut sumf = 0f64;
    let mut t = [0f32; 64];
    for (c, xc) in x.chunks_exact(64).enumerate() {
        for j in 0..64 { t[j] = f16_to_f32(xc[j]); }
        sumf += vec_dot_f32(&t, &y[c * 64..c * 64 + 64]) as f64;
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
        for i in 0..d { acc[i] = f16_to_f32(v[ic * d + i]).mul_add(vs, acc[i]); }
        s_sum = s_sum.mul_add(ms, vs);   // one expression: clang contracts it
    }
    (acc, s_sum, m)
}

/// The split-KV decode path (one query row, n_kv >= 512): the cells cut into `nth` chunks, one partial each,
/// merged in chunk order (ggml_flash_attn_ext_reduce_partials).
pub fn attend_split(q: &[f32], k: &[u16], v: &[u16], visible: &[bool], d: usize, scale: f32, nth: usize) -> Vec<f32> {
    let n_kv = visible.len();
    let cs = (n_kv + nth - 1) / nth;
    let mut fin = vec![0f32; d];
    let (mut s_fin, mut m_fin) = (0f32, f32::NEG_INFINITY);
    for c in 0..nth {
        let ic0 = c * cs;
        if ic0 >= n_kv { continue; }
        let (vk, s_c, m_c) = one_chunk_partial(q, k, v, visible, ic0, (ic0 + cs).min(n_kv), d, scale);
        if s_c == 0.0 { continue; }
        let m_new = m_fin.max(m_c);
        let so = (m_fin - m_new).exp();
        let sn = (m_c - m_new).exp();
        for i in 0..d { fin[i] = fin[i].mul_add(so, vk[i] * sn); }
        s_fin = s_fin.mul_add(so, s_c * sn);
        m_fin = m_new;
    }
    if s_fin != 0.0 {
        let inv = 1.0 / s_fin;
        for a in fin.iter_mut() { *a *= inv; }
    }
    fin
}

/// The tiled path (64 or more query rows), for one query row: KV in tiles of 64 cells, K.Q as a sequential f32
/// fma chain over the head dimension, a tile softmax with ggml_v_expf summed in double per 4 lanes, and V
/// accumulated as a sequential fma chain over the tile (simd_gemm).
pub fn attend_tiled(q: &[f32], k: &[u16], v: &[u16], visible: &[bool], d: usize, scale: f32) -> Vec<f32> {
    const T: usize = 64;
    let n_kv = visible.len();
    let mut acc = vec![0f32; d];
    let (mut s_sum, mut m) = (0f32, f32::NEG_INFINITY);
    let mut kq = [0f32; T];
    let mut ic = 0;
    while ic < n_kv {
        let kv_tile = T.min(n_kv - ic);
        if (0..kv_tile).all(|t| !visible[ic + t]) { ic += T; continue; }
        for tk in 0..T {
            if tk >= kv_tile { kq[tk] = f32::NEG_INFINITY; continue; }
            let kr = &k[(ic + tk) * d..(ic + tk + 1) * d];
            let mut a = 0f32;
            for i in 0..d { a = q[i].mul_add(f16_to_f32(kr[i]), a); }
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
            for i in 0..d { acc[i] = kq[tk].mul_add(f16_to_f32(vr[i]), acc[i]); }
        }
        ic += T;
    }
    let inv = if s_sum == 0.0 { 0.0 } else { 1.0 / s_sum };
    for a in acc.iter_mut() { *a *= inv; }
    acc
}
