//! PLaMo 3 forward pass with llama.cpp's KV cache semantics (F16 cells, causal + sliding-window mask,
//! flash attention), reproducing the arm64 CPU arithmetic.

use super::act::swiglu;
use super::attn::{attend_tiled, one_chunk_partial};
use super::gguf::Gguf;
use super::matmul::{matmul_mt, Weights};
use super::quant::*;
use super::rope::Rope;

pub const D: usize = 1536;
pub const HD: usize = 128;
pub const NH: usize = 16;
const QKV: usize = 2304;
const NFF: usize = 6144;
const N_SWA: i32 = 2048;
/// llama_kv_cache::get_n_kv pads the attended cell range to this.
pub const KV_PAD: usize = 256;

struct Layer { attn_norm: Vec<f32>, qkv: (u32, usize), q_norm: Vec<f32>, k_norm: Vec<f32>, wo: (u32, usize), post_attn: Vec<f32>, ffn_norm: Vec<f32>, up: (u32, usize), down: (u32, usize), post_ffn: Vec<f32>, swa: bool }

pub struct Model {
    g: Gguf,
    layers: Vec<Layer>,
    out_norm: Vec<f32>,
    output: (u32, usize),
    embd: (u32, usize),
    pub n_vocab: usize,
    eps: f32,
}

/// One cell of the unified KV cache: the sequence and position it holds.
#[derive(Clone, Copy, PartialEq, Debug)]
pub struct Cell { pub seq: i32, pub pos: i32 }

pub struct KvCache {
    pub cells: Vec<Option<Cell>>,
    k: Vec<Vec<u16>>,
    v: Vec<Vec<u16>>,
}

impl KvCache {
    pub fn new(n_cells: usize, n_layer: usize) -> KvCache {
        KvCache { cells: vec![None; n_cells], k: vec![vec![0; n_cells * HD]; n_layer], v: vec![vec![0; n_cells * HD]; n_layer] }
    }
    /// get_n_kv: min(size, max(256, pad256(used_max_p1))).
    pub fn n_kv(&self) -> usize {
        let used = self.cells.iter().rposition(|c| c.is_some()).map_or(0, |i| i + 1);
        let padded = (used + KV_PAD - 1) / KV_PAD * KV_PAD;
        self.cells.len().min(KV_PAD.max(padded))
    }
}

/// One token of a micro-batch: what it is, where it goes.
#[derive(Clone, Copy)]
pub struct Tok { pub id: i32, pub pos: i32, pub seq: i32, pub cell: usize }

impl Model {
    pub fn load(path: &str) -> Result<Model, String> {
        let g = Gguf::load(path)?;
        let t = |g: &Gguf, n: &str| -> Result<(u32, usize), String> {
            let ti = g.tensor(n).ok_or(format!("missing {n}"))?;
            Ok((ti.ggml_type, g.data_start + ti.offset as usize))
        };
        let f = |g: &Gguf, n: &str| -> Result<Vec<f32>, String> {
            let (ty, o) = t(g, n)?;
            if ty != GGML_F32 { return Err(format!("{n}: type {ty}")); }
            let len: u64 = g.tensor(n).unwrap().dims.iter().product();
            Ok(g.bytes[o..o + len as usize * 4].chunks_exact(4).map(|c| f32::from_le_bytes(c.try_into().unwrap())).collect())
        };
        let n_layer = g.get("plamo3.block_count").and_then(|v| v.as_u64()).ok_or("block_count")? as usize;
        let pattern = g.get("plamo3.attention.sliding_window_pattern").and_then(|v| v.as_u64()).unwrap_or(8) as usize;
        let eps = g.get("plamo3.attention.layer_norm_rms_epsilon").and_then(|v| v.as_f64()).ok_or("eps")? as f32;
        let mut layers = vec![];
        for il in 0..n_layer {
            let b = |s: &str| format!("blk.{il}.{s}");
            layers.push(Layer {
                attn_norm: f(&g, &b("attn_norm.weight"))?,
                qkv: t(&g, &b("attn_qkv.weight"))?,
                q_norm: f(&g, &b("attn_q_norm.weight"))?,
                k_norm: f(&g, &b("attn_k_norm.weight"))?,
                wo: t(&g, &b("attn_output.weight"))?,
                post_attn: f(&g, &b("post_attention_norm"))?,
                ffn_norm: f(&g, &b("ffn_norm.weight"))?,
                up: t(&g, &b("ffn_up.weight"))?,
                down: t(&g, &b("ffn_down.weight"))?,
                post_ffn: f(&g, &b("post_ffw_norm"))?,
                swa: il % pattern < pattern - 1,
            });
        }
        let out_norm = f(&g, "output_norm.weight")?;
        let output = t(&g, "output.weight").or_else(|_| t(&g, "token_embd.weight"))?;
        let embd = t(&g, "token_embd.weight")?;
        let n_vocab = g.tensor("token_embd.weight").unwrap().dims[1] as usize;
        Ok(Model { g, layers, out_norm, output, embd, n_vocab, eps })
    }

    pub fn n_layer(&self) -> usize { self.layers.len() }

    pub fn gguf(&self) -> &Gguf { &self.g }

    fn w(&self, t: (u32, usize)) -> Weights<'_> {
        let b = &self.g.bytes[t.1..];
        match t.0 { GGML_Q4_K => Weights::Q4K(b), GGML_Q6_K => Weights::Q6K(b), ty => panic!("weight type {ty}") }
    }

    fn norm_mul(&self, x: &[f32], w: &[f32], n: usize) -> Vec<f32> {
        let mut y = vec![0f32; x.len()];
        for (xr, yr) in x.chunks_exact(n).zip(y.chunks_exact_mut(n)) {
            rms_norm(xr, self.eps, yr);
            for i in 0..n { yr[i] *= w[i]; }
        }
        y
    }

    fn rope(&self, il: usize) -> Rope {
        let dense = !self.layers[il].swa;
        Rope { n_dims: HD, n_ctx_orig: 4096, freq_base: if dense { 1e6 } else { 1e4 }, freq_scale: if dense { 1.0 / 256.0 } else { 1.0 }, ext_factor: 1.0, attn_factor: 1.0, beta_fast: 32.0, beta_slow: 1.0 }
    }

    /// One micro-batch (llama_decode's ubatch) of one sequence. The tokens' cells are written into `kv`
    /// before the attention, as llama.cpp stores K/V and then attends. Returns the logits of the last token
    /// when `logits` is set. `nth`: worker threads (the result does not depend on it).
    pub fn forward(&self, toks: &[Tok], kv: &mut KvCache, nth: usize, logits: bool) -> Option<Vec<f32>> {
        let nt = toks.len();
        for t in toks { kv.cells[t.cell] = Some(Cell { seq: t.seq, pos: t.pos }); }
        // embeddings (get_rows dequantises the Q4_K rows)
        let (ety, eo) = self.embd;
        assert_eq!(ety, GGML_Q4_K);
        let rb = D / QK_K * Q4_K_BYTES;
        let mut x = vec![0f32; nt * D];
        for (k, t) in toks.iter().enumerate() {
            dequant_q4_k(&self.g.bytes[eo + t.id as usize * rb..eo + (t.id as usize + 1) * rb], &mut x[k * D..(k + 1) * D]);
        }
        let scale = 1.0f32 / (HD as f32).sqrt();
        for (il, l) in self.layers.iter().enumerate() {
            let h = self.norm_mul(&x, &l.attn_norm, D);
            let qkv = matmul_mt(&self.w(l.qkv), QKV, D, &h, nt, nth);
            let rp = self.rope(il);
            let mut q = vec![0f32; nt * NH * HD];
            let mut kk = vec![0f32; nt * HD];
            for t in 0..nt {
                q[t * NH * HD..(t + 1) * NH * HD].copy_from_slice(&qkv[t * QKV..t * QKV + NH * HD]);
                kk[t * HD..(t + 1) * HD].copy_from_slice(&qkv[t * QKV + NH * HD..t * QKV + NH * HD + HD]);
            }
            let mut q = self.norm_mul(&q, &l.q_norm, HD);
            let mut kk = self.norm_mul(&kk, &l.k_norm, HD);
            for (t, tk) in toks.iter().enumerate() {
                let c = rp.cache(tk.pos);
                rp.apply(&c, &mut q[t * NH * HD..(t + 1) * NH * HD]);
                rp.apply(&c, &mut kk[t * HD..(t + 1) * HD]);
            }
            for (t, tk) in toks.iter().enumerate() {
                for i in 0..HD {
                    kv.k[il][tk.cell * HD + i] = f32_to_f16(kk[t * HD + i]);
                    kv.v[il][tk.cell * HD + i] = f32_to_f16(qkv[t * QKV + NH * HD + HD + i]);
                }
            }
            // fused kv_rows (unified cache, flash attention): attention runs over the cells of the token's
            // sequence in cell order, padded with -1 to a multiple of 256 (llama_kv_cache::get_n_kv_rows /
            // get_seq_cells); the split-KV path is never taken with kv_rows. The SWA cache lists only the cells
            // at or after min(ubatch pos) - n_swa + 1.
            let seq = toks[0].seq;
            let p_min = if l.swa { toks.iter().map(|t| t.pos).min().unwrap() - N_SWA + 1 } else { i32::MIN };
            let rows: Vec<usize> = kv.cells.iter().enumerate().filter_map(|(i, c)| match c { Some(c) if c.seq == seq && c.pos >= p_min => Some(i), _ => None }).collect();
            let used_max_p1 = kv.cells.iter().rposition(|c| c.is_some()).map_or(0, |i| i + 1);
            let n = rows.len().min(used_max_p1);
            let n_rows = kv.cells.len().min(KV_PAD.max((n + KV_PAD - 1) / KV_PAD * KV_PAD));
            let mut kc = vec![0u16; n_rows * HD];
            let mut vc = vec![0u16; n_rows * HD];
            for (r, &c) in rows.iter().enumerate() {
                kc[r * HD..(r + 1) * HD].copy_from_slice(&kv.k[il][c * HD..(c + 1) * HD]);
                vc[r * HD..(r + 1) * HD].copy_from_slice(&kv.v[il][c * HD..(c + 1) * HD]);
            }
            let mut att = vec![0f32; nt * NH * HD];
            let visible: Vec<Vec<bool>> = toks.iter().map(|tk| (0..n_rows).map(|r| rows.get(r).map_or(false, |&c| {
                let cc = kv.cells[c].unwrap();
                cc.pos <= tk.pos && !(l.swa && tk.pos - cc.pos >= N_SWA)
            })).collect()).collect();
            // one task per (token, head) row, spread over nth threads (rows are independent)
            let per = (nt * NH + nth - 1) / nth.max(1);
            std::thread::scope(|sc| {
                for (ci, chunk) in att.chunks_mut(per * HD).enumerate() {
                    let (q, kc, vc, visible) = (&q, &kc, &vc, &visible);
                    sc.spawn(move || {
                        for (j, o_row) in chunk.chunks_mut(HD).enumerate() {
                            let row = ci * per + j;
                            let (t, hh) = (row / NH, row % NH);
                            let visible = &visible[t];
                            let qr = &q[row * HD..(row + 1) * HD];
                            let o = if nt >= 64 {
                                attend_tiled(qr, kc, vc, visible, HD, scale)
                            } else {
                                let (mut a, s, _) = one_chunk_partial(qr, kc, vc, visible, 0, n_rows, HD, scale);
                        let inv = if s == 0.0 { 0.0 } else { 1.0 / s };
                        for v in a.iter_mut() { *v *= inv; }
                        a
                    };
                            let _ = hh;
                            o_row.copy_from_slice(&o);
                        }
                    });
                }
            });
            let mut ao = matmul_mt(&self.w(l.wo), D, NH * HD, &att, nt, nth);
            let mut res = x;
            // the last layer keeps only the output row (get_rows) from here on
            let last = il + 1 == self.layers.len();
            if last && logits {
                ao = ao[(nt - 1) * D..].to_vec();
                res = res[(nt - 1) * D..].to_vec();
            }
            let rows = ao.len() / D;
            let a = self.norm_mul(&ao, &l.post_attn, D);
            let r1: Vec<f32> = a.iter().zip(&res).map(|(p, q)| p + q).collect();
            let fnm = self.norm_mul(&r1, &l.ffn_norm, D);
            let up = matmul_mt(&self.w(l.up), 2 * NFF, D, &fnm, rows, nth);
            let sw = swiglu(&up, NFF);
            let dn = matmul_mt(&self.w(l.down), D, NFF, &sw, rows, nth);
            let p = self.norm_mul(&dn, &l.post_ffn, D);
            x = p.iter().zip(&r1).map(|(p, q)| p + q).collect();
        }
        if !logits { return None; }
        let rows = x.len() / D;
        let xl = &x[(rows - 1) * D..];
        let hn = self.norm_mul(xl, &self.out_norm, D);
        Some(matmul_mt(&self.w(self.output), self.n_vocab, D, &hn, 1, nth))
    }
}

/// The first index of the largest logit (Engine's argmax).
pub fn argmax(l: &[f32]) -> usize {
    let mut b = 0;
    for i in 1..l.len() { if l[i] > l[b] { b = i; } }
    b
}
