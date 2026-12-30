//! PLaMo 3 forward pass with llama.cpp's KV cache semantics (F16 cells, causal + sliding-window mask,
//! flash attention), reproducing the arm64 CPU arithmetic.

use super::act::swiglu_mt;
use super::attn::{attend_tiled_f32, one_chunk_partial, tiles_for};
use super::gguf::Gguf;
use super::matmul::{matmul_rows, Weights};
use super::quant::*;
use super::rope::Rope;

/// PLaMo 3 Translate 0.8B's sizes (the 2B model: 2560, 24 heads, 4 KV heads, 10240); the model reads its own
/// from the GGUF (Model::d / nh / nkv / nff).
pub const D: usize = 1536;
pub const HD: usize = 128;
pub const NH: usize = 16;
const N_SWA: i32 = 2048;
/// llama_kv_cache::get_n_kv pads the attended cell range to this.
pub const KV_PAD: usize = 256;

struct Layer { attn_norm: Vec<f32>, qkv: (u32, usize), q_norm: Vec<f32>, k_norm: Vec<f32>, wo: (u32, usize), post_attn: Vec<f32>, ffn_norm: Vec<f32>, up: (u32, usize), down: (u32, usize), post_ffn: Vec<f32>, swa: bool }

/// A LoRA adapter: per weight name (A [r][n_in], B [n_out][r] as f16 bits) and the scale
/// adapter_scale * alpha / r (llama_adapter_lora_weight::get_scale).
pub struct Lora { w: std::collections::HashMap<String, (Vec<u16>, Vec<u16>, usize, f32)> }

impl Lora {
    pub fn load(path: &str, adapter_scale: f32) -> Result<Lora, String> {
        let g = Gguf::load(path)?;
        if g.get("general.type").and_then(|v| v.as_str()) != Some("adapter") || g.get("adapter.type").and_then(|v| v.as_str()) != Some("lora") {
            return Err("not a LoRA adapter".into());
        }
        if g.get("general.architecture").and_then(|v| v.as_str()) != Some("plamo3") { return Err("adapter for another architecture".into()); }
        let alpha = g.get("adapter.lora.alpha").and_then(|v| v.as_f64()).unwrap_or(0.0) as f32;
        let f16s = |n: &str| -> Result<(Vec<u16>, Vec<u64>), String> {
            let t = g.tensor(n).ok_or(format!("missing {n}"))?;
            if t.ggml_type != GGML_F16 { return Err(format!("{n}: only F16 adapters are supported")); }
            // checked: sizes and offsets come from the file (a wrap-around stayed inside the file and read garbage)
            let len = t.dims.iter().try_fold(1u64, |p, &d| p.checked_mul(d)).ok_or(format!("{n}: size overflow"))?;
            let o = g.data_start.checked_add(t.offset as usize).ok_or(format!("{n}: offset overflow"))?;
            let end = (len as usize).checked_mul(2).and_then(|n2| o.checked_add(n2)).filter(|&e| e <= g.bytes.len()).ok_or(format!("{n}: data outside the file"))?;
            Ok((g.bytes[o..end].chunks_exact(2).map(|c| u16::from_le_bytes([c[0], c[1]])).collect(), t.dims.clone()))
        };
        let mut w = std::collections::HashMap::new();
        for t in &g.tensors {
            if let Some(base) = t.name.strip_suffix(".lora_a") {
                let (a, da) = f16s(&t.name)?;
                let (b, db) = f16s(&format!("{base}.lora_b"))?;
                if da.len() < 2 || db.len() < 2 { return Err(format!("{base}: not a matrix")); }
                let r = db[0] as usize;
                if da[1] as usize != r { return Err(format!("{base}: rank mismatch")); }
                let rank = r as f32;
                let scale = if alpha != 0.0 { adapter_scale * alpha / rank } else { adapter_scale };
                w.insert(base.to_string(), (a, b, r, scale));
            }
        }
        Ok(Lora { w })
    }

    /// res += scale * B (A x) for each row: two ggml mul_mats with F16 weights (vec_dot_f16_f32, the
    /// activations staying f32), ggml_scale, ggml_add. Every value is the same vec_dot_f16_f32 as one by
    /// one; the ranks of A x and the output columns of B are shared out over `nth` threads (on one thread
    /// this took as long as the base matmuls: about +55% per generated token with the adapter).
    fn apply(&self, name: &str, x: &[f32], n_in: usize, res: &mut [f32], n_out: usize, nth: usize) {
        let Some((a, b, r, scale)) = self.w.get(name) else { return };
        let (r, scale) = (*r, *scale);
        let rows = x.len() / n_in;
        let mut ax = vec![0f32; rows * r];
        let per_a = (rows * r).div_ceil(nth.max(1) * 2).max(1);
        crate::onnx::par::chunks(&mut ax, per_a, nth, |ci, part| {
            for (j, v) in part.iter_mut().enumerate() {
                let (t, i) = ((ci * per_a + j) / r, (ci * per_a + j) % r);
                *v = super::attn::vec_dot_f16_f32(&a[i * n_in..(i + 1) * n_in], &x[t * n_in..(t + 1) * n_in]);
            }
        });
        // column-major while computing (one task writes whole columns), then added row by row
        let mut d = vec![0f32; n_out * rows];
        let per_c = n_out.div_ceil(nth.max(1) * 4).max(16);
        let ax = &ax;
        crate::onnx::par::chunks(&mut d, per_c * rows, nth, |ci, part| {
            for (j, v) in part.iter_mut().enumerate() {
                let (o, t) = (ci * per_c + j / rows, j % rows);
                *v = super::attn::vec_dot_f16_f32(&b[o * r..(o + 1) * r], &ax[t * r..(t + 1) * r]) * scale;
            }
        });
        for t in 0..rows {
            for o in 0..n_out {
                res[t * n_out + o] += d[o * rows + t];
            }
        }
    }
}

pub struct Model {
    pub lora: Option<Lora>,
    /// prompt rows of calls shorter than 64 tokens attend the tiled way too (Engine::set_exact_reads)
    pub tiled_short: bool,
    g: Gguf,
    layers: Vec<Layer>,
    out_norm: Vec<f32>,
    output: (u32, usize),
    embd: (u32, usize),
    pub n_vocab: usize,
    eps: f32,
    /// embedding width, query heads, key/value heads (grouped-query attention when < nh), FFN width
    d: usize,
    nh: usize,
    nkv: usize,
    nff: usize,
}

/// One cell of the unified KV cache: the sequence and position it holds.
#[derive(Clone, Copy, PartialEq, Debug)]
pub struct Cell { pub seq: i32, pub pos: i32 }

pub struct KvCache {
    pub cells: Vec<Option<Cell>>,
    k: Vec<Vec<u16>>,
    v: Vec<Vec<u16>>,
    /// values per cell and layer: key/value heads x head size
    width: usize,
}

impl KvCache {
    /// A cache for one key/value head per cell (the 0.8B model); Model::new_kv for any model.
    pub fn new(n_cells: usize, n_layer: usize) -> KvCache { Self::with_width(n_cells, n_layer, HD) }

    pub fn with_width(n_cells: usize, n_layer: usize, width: usize) -> KvCache {
        KvCache { cells: vec![None; n_cells], k: vec![vec![0; n_cells * width]; n_layer], v: vec![vec![0; n_cells * width]; n_layer], width }
    }
    /// Writes one layer's key and value of `cell` (width values each, f32 -> f16 as forward_head stores them). The key
    /// is the one after its norm and RoPE, as forward_head writes it.
    pub fn put(&mut self, layer: usize, cell: usize, k: &[f32], v: &[f32]) {
        let w = self.width;
        for i in 0..w {
            self.k[layer][cell * w + i] = f32_to_f16(k[i]);
            self.v[layer][cell * w + i] = f32_to_f16(v[i]);
        }
    }

    /// one layer's key and value of `cell`, as f32
    pub fn get(&self, layer: usize, cell: usize) -> (Vec<f32>, Vec<f32>) {
        let w = self.width;
        ((0..w).map(|i| f16_to_f32(self.k[layer][cell * w + i])).collect(), (0..w).map(|i| f16_to_f32(self.v[layer][cell * w + i])).collect())
    }

    pub fn n_layer(&self) -> usize { self.k.len() }
    pub fn width(&self) -> usize { self.width }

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
        // every size and offset comes from the file and is checked here: a cut-off download or a hand-made file of
        // other widths used to load without error and panic (or read the wrong rows) in the middle of a translation
        let span = |g: &Gguf, n: &str, bytes: u64| -> Result<usize, String> {
            let ti = g.tensor(n).ok_or(format!("missing {n}"))?;
            let o = usize::try_from(ti.offset).ok().and_then(|o| g.data_start.checked_add(o)).ok_or(format!("{n}: offset overflow"))?;
            usize::try_from(bytes).ok().and_then(|b| o.checked_add(b)).filter(|&e| e <= g.bytes.len()).ok_or(format!("{n}: data outside the file (cut off?)"))?;
            Ok(o)
        };
        let dims = |g: &Gguf, n: &str| -> Result<(u64, u64), String> {
            let ti = g.tensor(n).ok_or(format!("missing {n}"))?;
            match ti.dims[..] { [a] => Ok((a, 1)), [a, b] => Ok((a, b)), _ => Err(format!("{n}: {} dimensions", ti.dims.len())) }
        };
        // a quantised matrix of n_in x n_out (n_out None: any, the vocabulary)
        let t = |g: &Gguf, n: &str, n_in: usize, n_out: Option<usize>| -> Result<(u32, usize), String> {
            let ty = g.tensor(n).ok_or(format!("missing {n}"))?.ggml_type;
            let bb = match ty { GGML_Q4_K => Q4_K_BYTES, GGML_Q6_K => Q6_K_BYTES, _ => return Err(format!("{n}: type {ty} (Q4_K or Q6_K only)")) } as u64;
            let (a, b) = dims(g, n)?;
            if a != n_in as u64 || n_out.is_some_and(|o| b != o as u64) || b == 0 {
                return Err(format!("{n}: {a} x {b}, expected {n_in} x {}", n_out.map_or("n".into(), |o| o.to_string())));
            }
            let bytes = (a / QK_K as u64).checked_mul(b).and_then(|r| r.checked_mul(bb)).ok_or(format!("{n}: size overflow"))?;
            Ok((ty, span(g, n, bytes)?))
        };
        let f = |g: &Gguf, n: &str, len: usize| -> Result<Vec<f32>, String> {
            let ty = g.tensor(n).ok_or(format!("missing {n}"))?.ggml_type;
            if ty != GGML_F32 { return Err(format!("{n}: type {ty}")); }
            let (a, b) = dims(g, n)?;
            if a.checked_mul(b) != Some(len as u64) { return Err(format!("{n}: {a} x {b}, expected {len} values")); }
            let o = span(g, n, len as u64 * 4)?;
            Ok(g.bytes[o..o + len * 4].chunks_exact(4).map(|c| f32::from_le_bytes(c.try_into().unwrap())).collect())
        };
        let n_layer = g.get("plamo3.block_count").and_then(|v| v.as_u64()).ok_or("block_count")? as usize;
        let u = |k: &str, dflt: usize| g.get(k).and_then(|v| v.as_u64()).map_or(dflt, |v| v as usize);
        let (d, nh, nkv, nff) = (u("plamo3.embedding_length", D), u("plamo3.attention.head_count", NH), u("plamo3.attention.head_count_kv", 1), u("plamo3.feed_forward_length", 6144));
        if u("plamo3.attention.key_length", HD) != HD || u("plamo3.attention.value_length", HD) != HD {
            return Err("only head size 128 is supported".into());
        }
        if d == 0 || nh == 0 || nkv == 0 || nh % nkv != 0 || d % QK_K != 0 || nff % QK_K != 0 || nh * HD % QK_K != 0 {
            return Err(format!("unsupported sizes: d {d}, heads {nh}/{nkv}, ffn {nff}"));
        }
        let pattern = g.get("plamo3.attention.sliding_window_pattern").and_then(|v| v.as_u64()).unwrap_or(8) as usize;
        if pattern == 0 { return Err("sliding_window_pattern 0".into()); }   // `il % 0` divided by zero
        let eps = g.get("plamo3.attention.layer_norm_rms_epsilon").and_then(|v| v.as_f64()).ok_or("eps")? as f32;
        let mut layers = vec![];
        for il in 0..n_layer {
            let b = |s: &str| format!("blk.{il}.{s}");
            layers.push(Layer {
                attn_norm: f(&g, &b("attn_norm.weight"), d)?,
                qkv: t(&g, &b("attn_qkv.weight"), d, Some((nh + 2 * nkv) * HD))?,
                q_norm: f(&g, &b("attn_q_norm.weight"), HD)?,
                k_norm: f(&g, &b("attn_k_norm.weight"), HD)?,
                wo: t(&g, &b("attn_output.weight"), nh * HD, Some(d))?,
                post_attn: f(&g, &b("post_attention_norm"), d)?,
                ffn_norm: f(&g, &b("ffn_norm.weight"), d)?,
                up: t(&g, &b("ffn_up.weight"), d, Some(2 * nff))?,
                down: t(&g, &b("ffn_down.weight"), nff, Some(d))?,
                post_ffn: f(&g, &b("post_ffw_norm"), d)?,
                swa: il % pattern < pattern - 1,
            });
        }
        let out_norm = f(&g, "output_norm.weight", d)?;
        let embd = t(&g, "token_embd.weight", d, None)?;
        if embd.0 != GGML_Q4_K { return Err(format!("token_embd.weight: type {} (Q4_K only)", embd.0)); }
        let n_vocab = dims(&g, "token_embd.weight")?.1 as usize;
        let output = if g.tensor("output.weight").is_some() { t(&g, "output.weight", d, Some(n_vocab))? } else { embd };
        Ok(Model { lora: None, tiled_short: false, g, layers, out_norm, output, embd, n_vocab, eps, d, nh, nkv, nff })
    }

    pub fn n_layer(&self) -> usize { self.layers.len() }

    /// A KV cache of `n_cells` cells for this model's key/value heads.
    /// Whether every weight of `lora` fits this model: A is rank x inputs and B outputs x rank of the model's own
    /// tensor of that name. Both PLaMo 3 sizes are "plamo3", so a 2B adapter loaded into the 0.8B model without
    /// error and garbled every translation (its rows read with the 0.8B widths).
    pub fn check_lora(&self, lora: &Lora) -> Result<(), String> {
        for (name, (a, b, r, _)) in &lora.w {
            let t = self.g.tensor(name).ok_or_else(|| format!("adapter weight {name} is not in the model"))?;
            if t.dims.len() < 2 { return Err(format!("{name}: not a matrix")); }
            let (n_in, n_out) = (t.dims[0] as usize, t.dims[1] as usize);
            if *r == 0 || a.len() != r * n_in || b.len() != n_out * r {
                return Err(format!("{name}: adapter shape does not fit the model ({n_in} x {n_out}, rank {r}): another model size?"));
            }
        }
        Ok(())
    }

    pub fn new_kv(&self, n_cells: usize) -> KvCache { KvCache::with_width(n_cells, self.layers.len(), self.nkv * HD) }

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

    /// magi.224: llama.cpp's context shift: the cells of `seq` at positions [p0, p1) move `d` positions back and their
    /// keys are rotated by -d in every layer (with each layer's own RoPE), so a prompt that drops turns from its front
    /// reuses the turns after them instead of reading them again
    pub fn kv_shift(&self, kv: &mut KvCache, seq: i32, p0: i32, p1: i32, d: i32) {
        if d == 0 { return; }
        let kw = kv.width;
        let cells: Vec<usize> = kv.cells.iter().enumerate()
            .filter_map(|(i, c)| c.as_ref().filter(|c| c.seq == seq && c.pos >= p0 && c.pos < p1).map(|_| i)).collect();
        let mut buf = vec![0f32; kw];
        for il in 0..self.layers.len() {
            let rp = self.rope(il);
            let c = rp.shift_cache(-d);
            for &cell in &cells {
                for i in 0..kw { buf[i] = f16_to_f32(kv.k[il][cell * kw + i]); }
                rp.apply(&c, &mut buf);
                for i in 0..kw { kv.k[il][cell * kw + i] = f32_to_f16(buf[i]); }
            }
        }
        for &cell in &cells { if let Some(c) = kv.cells[cell].as_mut() { c.pos -= d; } }
    }

    fn rope(&self, il: usize) -> Rope {
        let dense = !self.layers[il].swa;
        Rope { n_dims: HD, n_ctx_orig: 4096, freq_base: if dense { 1e6 } else { 1e4 }, freq_scale: if dense { 1.0 / 256.0 } else { 1.0 }, ext_factor: 1.0, attn_factor: 1.0, beta_fast: 32.0, beta_slow: 1.0 }
    }

    /// One micro-batch (llama_decode's ubatch) of one sequence. The tokens' cells are written into `kv`
    /// before the attention, as llama.cpp stores K/V and then attends. Returns the logits of the last token
    /// when `logits` is set. `nth`: worker threads (the result does not depend on it).
    pub fn forward(&self, toks: &[Tok], kv: &mut KvCache, nth: usize, logits: bool) -> Option<Vec<f32>> {
        self.forward_rows(toks, kv, nth, usize::from(logits), false)
    }

    /// The forward pass with the logits of the last `out` tokens ([out][n_vocab], none when 0): a draft is checked
    /// in one call (prompt lookup decoding). Every row is computed as it would be alone (the multi-row matmul gives
    /// the per-row kernels' values with `as_one`; attention is per token), so each row's logits are those of
    /// one-token calls.
    /// The output rows `ids` as a HeadSubset (ids sorted, unique, < n_vocab).
    pub fn head_subset(&self, ids: Vec<i32>) -> HeadSubset {
        let (ty, off) = self.output;
        let bb = if ty == GGML_Q4_K { Q4_K_BYTES } else { Q6_K_BYTES };
        let row = self.d / QK_K * bb;
        let mut w = Vec::with_capacity(ids.len() * row);
        for &i in &ids { w.extend_from_slice(&self.g.bytes[off + i as usize * row..off + (i as usize + 1) * row]); }
        HeadSubset { ids, q4: ty == GGML_Q4_K, w }
    }

    pub fn forward_rows(&self, toks: &[Tok], kv: &mut KvCache, nth: usize, out: usize, as_one: bool) -> Option<Vec<f32>> {
        self.forward_head(toks, kv, nth, out, as_one, None)
    }

    /// forward_rows with the logits of `head`'s rows only (the others -inf): the vocabulary projection reads a
    /// fraction of its weights (Vocabulary Trimming, Ushio et al. 2023; FR-Spec, Zhao et al. 2025).
    pub fn forward_head(&self, toks: &[Tok], kv: &mut KvCache, nth: usize, out: usize, as_one: bool, head: Option<&HeadSubset>) -> Option<Vec<f32>> {
        self.forward_until(toks, kv, nth, out, as_one, head, None).unwrap_or(None)
    }

    /// forward_head that gives way: `stop` is asked before every layer but the first, and when it says so the pass
    /// ends there with Err and the tokens' cells are free again (nothing of them stays in the cache). A read ahead
    /// made the translation that arrived wait for the rest of its chunk (device magi.649: 93 ms).
    pub fn forward_until(&self, toks: &[Tok], kv: &mut KvCache, nth: usize, out: usize, as_one: bool, head: Option<&HeadSubset>, stop: Option<&dyn Fn() -> bool>) -> Result<Option<Vec<f32>>, ()> {
        let logits = out > 0;
        let out = out.min(toks.len());
        let nt = toks.len();
        let (d, nh, nkv, nff) = (self.d, self.nh, self.nkv, self.nff);
        let qkv_w = (nh + 2 * nkv) * HD;
        let kw = nkv * HD;
        let group = nh / nkv;   // query heads per key/value head (llama.cpp's broadcast)
        assert_eq!(kv.width, kw, "KV cache made for another model (use Model::new_kv)");
        for t in toks { kv.cells[t.cell] = Some(Cell { seq: t.seq, pos: t.pos }); }
        // embeddings (get_rows dequantises the Q4_K rows)
        let (ety, eo) = self.embd;
        assert_eq!(ety, GGML_Q4_K);
        let rb = d / QK_K * Q4_K_BYTES;
        let mut x = vec![0f32; nt * d];
        for (k, t) in toks.iter().enumerate() {
            dequant_q4_k(&self.g.bytes[eo + t.id as usize * rb..eo + (t.id as usize + 1) * rb], &mut x[k * d..(k + 1) * d]);
        }
        let scale = 1.0f32 / (HD as f32).sqrt();
        let mut lap = Lap::new();
        lap.lap(0);
        for (il, l) in self.layers.iter().enumerate() {
            if il > 0 && stop.is_some_and(|s| s()) {
                for t in toks { kv.cells[t.cell] = None; }
                return Err(());
            }
            let h = self.norm_mul(&x, &l.attn_norm, d);
            lap.lap(1);
            let mut qkv = matmul_rows(&self.w(l.qkv), qkv_w, d, &h, nt, nth, as_one);
            if let Some(lo) = &self.lora { lo.apply(&format!("blk.{il}.attn_qkv.weight"), &h, d, &mut qkv, qkv_w, nth); }
            lap.lap(2);
            let rp = self.rope(il);
            let mut q = vec![0f32; nt * nh * HD];
            let mut kk = vec![0f32; nt * kw];
            for t in 0..nt {
                q[t * nh * HD..(t + 1) * nh * HD].copy_from_slice(&qkv[t * qkv_w..t * qkv_w + nh * HD]);
                kk[t * kw..(t + 1) * kw].copy_from_slice(&qkv[t * qkv_w + nh * HD..t * qkv_w + nh * HD + kw]);
            }
            let mut q = self.norm_mul(&q, &l.q_norm, HD);
            let mut kk = self.norm_mul(&kk, &l.k_norm, HD);
            for (t, tk) in toks.iter().enumerate() {
                let c = rp.cache(tk.pos);
                rp.apply(&c, &mut q[t * nh * HD..(t + 1) * nh * HD]);
                rp.apply(&c, &mut kk[t * kw..(t + 1) * kw]);
            }
            lap.lap(3);
            for (t, tk) in toks.iter().enumerate() {
                for i in 0..kw {
                    kv.k[il][tk.cell * kw + i] = f32_to_f16(kk[t * kw + i]);
                    kv.v[il][tk.cell * kw + i] = f32_to_f16(qkv[t * qkv_w + nh * HD + kw + i]);
                }
            }
            lap.lap(4);
            // fused kv_rows (unified cache, flash attention): attention runs over the cells of the token's
            // sequence in cell order, padded with -1 to a multiple of 256 (llama_kv_cache::get_n_kv_rows /
            // get_seq_cells); the split-KV path is never taken with kv_rows. The SWA cache lists only the cells
            // at or after min(ubatch pos) - n_swa + 1.
            let seq = toks[0].seq;
            let p_min = if l.swa { toks.iter().map(|t| t.pos).min().unwrap() - N_SWA + 1 } else { i32::MIN };
            let mut rows: Vec<usize> = kv.cells.iter().enumerate().filter_map(|(i, c)| match c { Some(c) if c.seq == seq && c.pos >= p_min => Some(i), _ => None }).collect();
            // in position order, not cell order: a slot whose cells lie between another slot's (two directions,
            // a reused prefix, holes refilled) gets the tiles and softmax order of the same prompt in a fresh cache.
            // In a fresh cache the two orders are the same
            rows.sort_by_key(|&c| kv.cells[c].unwrap().pos);
            let used_max_p1 = kv.cells.iter().rposition(|c| c.is_some()).map_or(0, |i| i + 1);
            let n = rows.len().min(used_max_p1);
            let n_rows = kv.cells.len().min(KV_PAD.max((n + KV_PAD - 1) / KV_PAD * KV_PAD));
            // per key/value head: its rows contiguous, as one_chunk_partial / attend_tiled read them
            let mut kc = vec![vec![0u16; n_rows * HD]; nkv];
            let mut vc = vec![vec![0u16; n_rows * HD]; nkv];
            for (r, &c) in rows.iter().enumerate() {
                for g in 0..nkv {
                    let src = c * kw + g * HD;
                    kc[g][r * HD..(r + 1) * HD].copy_from_slice(&kv.k[il][src..src + HD]);
                    vc[g][r * HD..(r + 1) * HD].copy_from_slice(&kv.v[il][src..src + HD]);
                }
            }
            lap.lap(5);
            let mut att = vec![0f32; nt * nh * HD];
            let visible: Vec<Vec<bool>> = toks.iter().map(|tk| (0..n_rows).map(|r| rows.get(r).map_or(false, |&c| {
                let cc = kv.cells[c].unwrap();
                cc.pos <= tk.pos && !(l.swa && tk.pos - cc.pos >= N_SWA)
            })).collect()).collect();
            // one task per (token, head) row, spread over nth threads (rows are independent)
            // up to 4 (token, head) ranges per thread, taken in turn (uneven cores; rows are independent)
            let per = (nt * nh).div_ceil(4 * nth.max(1)).max(1);
            // a prompt: each key/value head's keys and values widened (and K tiled) once for all its query rows
            // tiled_short: every row of a prompt read the tiled way, however the prompt is cut into calls (a
            // conversation read ahead in chunks, then the rest), so a row's attention is that of one call. Single
            // tokens and draft checks (each row as alone) the per-row way
            let tiled = nt >= 64 || (self.tiled_short && !as_one && nt >= 2);
            let wide: Vec<(Vec<f32>, Vec<f32>)> = if tiled { (0..nkv).map(|g| tiles_for(&kc[g], &vc[g], n_rows, HD)).collect() } else { Vec::new() };
            {
                let (q, kc, vc, visible, wide, tiled) = (&q, &kc, &vc, &visible, &wide, tiled);
                crate::onnx::par::chunks(&mut att, per * HD, nth.max(1), |ci, chunk| {
                        for (j, o_row) in chunk.chunks_mut(HD).enumerate() {
                            let row = ci * per + j;
                            let (t, hh) = (row / nh, row % nh);
                            let (kc, vc) = (&kc[hh / group], &vc[hh / group]);
                            let visible = &visible[t];
                            let qr = &q[row * HD..(row + 1) * HD];
                            let o = if tiled {
                                let (kt, vf) = &wide[hh / group];
                                attend_tiled_f32(qr, kt, vf, visible, HD, scale)
                            } else {
                                let (mut a, s, _) = one_chunk_partial(qr, kc, vc, visible, 0, n_rows, HD, scale);
                        let inv = if s == 0.0 { 0.0 } else { 1.0 / s };
                        for v in a.iter_mut() { *v *= inv; }
                        a
                    };
                            o_row.copy_from_slice(&o);
                        }
                });
            }
            lap.lap(6);
            let mut ao = matmul_rows(&self.w(l.wo), d, nh * HD, &att, nt, nth, as_one);
            if let Some(lo) = &self.lora { lo.apply(&format!("blk.{il}.attn_output.weight"), &att, nh * HD, &mut ao, d, nth); }
            lap.lap(7);
            let mut res = x;
            // the last layer keeps only the output row (get_rows) from here on
            let last = il + 1 == self.layers.len();
            if last && logits {
                ao = ao[(nt - out) * d..].to_vec();
                res = res[(nt - out) * d..].to_vec();
            }
            let rows = ao.len() / d;
            let a = self.norm_mul(&ao, &l.post_attn, d);
            let r1: Vec<f32> = a.iter().zip(&res).map(|(p, q)| p + q).collect();
            let fnm = self.norm_mul(&r1, &l.ffn_norm, d);
            lap.lap(8);
            let mut up = matmul_rows(&self.w(l.up), 2 * nff, d, &fnm, rows, nth, as_one);
            if let Some(lo) = &self.lora { lo.apply(&format!("blk.{il}.ffn_up.weight"), &fnm, d, &mut up, 2 * nff, nth); }
            lap.lap(9);
            let sw = swiglu_mt(&up, nff, nth);
            lap.lap(10);
            let mut dn = matmul_rows(&self.w(l.down), d, nff, &sw, rows, nth, as_one);
            if let Some(lo) = &self.lora { lo.apply(&format!("blk.{il}.ffn_down.weight"), &sw, nff, &mut dn, d, nth); }
            lap.lap(11);
            let p = self.norm_mul(&dn, &l.post_ffn, d);
            x = p.iter().zip(&r1).map(|(p, q)| p + q).collect();
            lap.lap(12);
        }
        if !logits { return Ok(None); }
        let rows = x.len() / d;
        let xl = &x[(rows - out) * d..];
        let hn = self.norm_mul(xl, &self.out_norm, d);
        let _end = LapEnd(lap);
        if let Some(h) = head {
            let w = if h.q4 { Weights::Q4K(&h.w) } else { Weights::Q6K(&h.w) };
            let part = matmul_rows(&w, h.ids.len(), d, &hn, out, nth, as_one);
            let mut full = vec![f32::NEG_INFINITY; out * self.n_vocab];
            for r in 0..out {
                for (j, &id) in h.ids.iter().enumerate() { full[r * self.n_vocab + id as usize] = part[r * h.ids.len() + j]; }
            }
            return Ok(Some(full));
        }
        Ok(Some(matmul_rows(&self.w(self.output), self.n_vocab, d, &hn, out, nth, as_one)))
    }
}

/// The output projection restricted to some vocabulary rows (a target language's tokens): the rows of
/// `output.weight` copied together. Each row's logit is computed exactly as in the full projection (columns are
/// independent), so the argmax is the full one whenever the full one is among these rows.
pub struct HeadSubset {
    pub ids: Vec<i32>,
    q4: bool,
    w: Vec<u8>,
}

/// Phases of forward_head timed when PLAMO_PROFILE is set (seconds, summed per thread; profile_take reads and
/// clears them).
pub const PROFILE_PHASES: [&str; 14] = ["embed", "attn_norm", "qkv matmul", "q/k norm+rope", "kv write", "kv gather",
    "attention", "wo matmul", "post+ffn norm", "up matmul", "swiglu", "down matmul", "post norm+res", "lm head"];
thread_local! { static PROFILE: std::cell::RefCell<[f64; 14]> = const { std::cell::RefCell::new([0.0; 14]) }; }
fn profile_on() -> bool { static ON: std::sync::OnceLock<bool> = std::sync::OnceLock::new(); *ON.get_or_init(|| std::env::var_os("PLAMO_PROFILE").is_some()) }
struct Lap(Option<std::time::Instant>);
impl Lap {
    fn new() -> Lap { Lap(profile_on().then(std::time::Instant::now)) }
    fn lap(&mut self, i: usize) {
        if let Some(t) = self.0 { let e = t.elapsed().as_secs_f64(); PROFILE.with(|p| p.borrow_mut()[i] += e); self.0 = Some(std::time::Instant::now()); }
    }
}
/// times the lm head when it goes out of scope (after the projection, on either return)
struct LapEnd(Lap);
impl Drop for LapEnd { fn drop(&mut self) { self.0.lap(13); } }
pub fn profile_take() -> [f64; 14] { PROFILE.with(|p| std::mem::replace(&mut *p.borrow_mut(), [0.0; 14])) }

/// The first index of the largest logit (Engine's argmax).
pub fn argmax(l: &[f32]) -> usize {
    let mut b = 0;
    for i in 1..l.len() { if l[i] > l[b] { b = i; } }
    b
}

#[cfg(test)]
mod lora_fit_tests {
    use super::*;

    /// The adapter shared out over threads gives bit for bit what one product after the other gives.
    #[test]
    fn adapter_is_the_same_on_any_number_of_threads() {
        let (n_in, n_out, r, scale) = (96usize, 210usize, 5usize, 0.37f32);
        // finite f16 bits of both signs, |v| < 2
        let half = |k: usize| ((k.wrapping_mul(2654435761) >> 7) % 0x4000) as u16 | ((k as u16 & 1) << 15);
        let a: Vec<u16> = (0..r * n_in).map(half).collect();
        let b: Vec<u16> = (0..n_out * r).map(|k| half(k + 7919)).collect();
        for rows in [1usize, 3, 17] {
            let x: Vec<f32> = (0..rows * n_in).map(|k| ((k * 37 % 101) as f32 - 50.0) / 13.0).collect();
            let base: Vec<f32> = (0..rows * n_out).map(|k| ((k * 53 % 97) as f32 - 48.0) / 7.0).collect();
            let mut want = base.clone();
            for t in 0..rows {
                let xr = &x[t * n_in..(t + 1) * n_in];
                let ax: Vec<f32> = (0..r).map(|i| super::super::attn::vec_dot_f16_f32(&a[i * n_in..(i + 1) * n_in], xr)).collect();
                for o in 0..n_out {
                    want[t * n_out + o] += super::super::attn::vec_dot_f16_f32(&b[o * r..(o + 1) * r], &ax) * scale;
                }
            }
            let lora = Lora { w: [("w".to_string(), (a.clone(), b.clone(), r, scale))].into() };
            for nth in [1usize, 2, 5, 8] {
                let mut res = base.clone();
                lora.apply("w", &x, n_in, &mut res, n_out, nth);
                assert!(res.iter().zip(&want).all(|(p, q)| p.to_bits() == q.to_bits()), "{rows} rows, {nth} threads");
            }
        }
    }

    /// With real files: PLAMO_MODEL (0.8B GGUF), ADAPTER_OK (an adapter for it), ADAPTER_OTHER (one for another size).
    /// cargo test --lib lora_fit -- --ignored
    #[test]
    #[ignore]
    fn adapter_for_another_model_size_is_refused() {
        let (Ok(m), Ok(ok), Ok(other)) = (std::env::var("PLAMO_MODEL"), std::env::var("ADAPTER_OK"), std::env::var("ADAPTER_OTHER")) else { return };
        let model = Model::load(&m).unwrap();
        assert!(model.check_lora(&Lora::load(&ok, 1.0).unwrap()).is_ok());
        let e = model.check_lora(&Lora::load(&other, 1.0).unwrap()).unwrap_err();
        println!("refused: {e}");
    }

    /// A one-layer PLaMo 3 of the smallest widths (d 256, 2 heads, 1 KV head, ffn 256, 4 tokens), zero weights; each
    /// entry of `edit` replaces a tensor's dims (name, dims).
    fn tiny_gguf(edit: &[(&str, Vec<u64>)]) -> Vec<u8> {
        let (q4, f32t) = (GGML_Q4_K, GGML_F32);
        let mut ts: Vec<(String, Vec<u64>, u32)> = vec![];
        for (n, dims, ty) in [
            ("attn_norm.weight", vec![256], f32t), ("attn_qkv.weight", vec![256, 512], q4), ("attn_q_norm.weight", vec![128], f32t),
            ("attn_k_norm.weight", vec![128], f32t), ("attn_output.weight", vec![256, 256], q4), ("post_attention_norm", vec![256], f32t),
            ("ffn_norm.weight", vec![256], f32t), ("ffn_up.weight", vec![256, 512], q4), ("ffn_down.weight", vec![256, 256], q4),
            ("post_ffw_norm", vec![256], f32t),
        ] { ts.push((format!("blk.0.{n}"), dims, ty)); }
        ts.push(("output_norm.weight".into(), vec![256], f32t));
        ts.push(("token_embd.weight".into(), vec![256, 4], q4));
        for (n, d) in edit { ts.iter_mut().find(|t| t.0 == *n).unwrap().1 = d.clone(); }
        let mut b = b"GGUF".to_vec();
        b.extend_from_slice(&3u32.to_le_bytes());
        b.extend_from_slice(&(ts.len() as u64).to_le_bytes());
        b.extend_from_slice(&6u64.to_le_bytes());
        let key = |b: &mut Vec<u8>, k: &str, ty: u32| { b.extend_from_slice(&(k.len() as u64).to_le_bytes()); b.extend_from_slice(k.as_bytes()); b.extend_from_slice(&ty.to_le_bytes()); };
        for (k, v) in [("plamo3.block_count", 1u32), ("plamo3.embedding_length", 256), ("plamo3.attention.head_count", 2),
                       ("plamo3.attention.head_count_kv", 1), ("plamo3.feed_forward_length", 256)] {
            key(&mut b, k, 4);
            b.extend_from_slice(&v.to_le_bytes());
        }
        key(&mut b, "plamo3.attention.layer_norm_rms_epsilon", 6);
        b.extend_from_slice(&1e-6f32.to_le_bytes());
        let mut off = 0u64;
        for (n, dims, ty) in &ts {
            b.extend_from_slice(&(n.len() as u64).to_le_bytes());
            b.extend_from_slice(n.as_bytes());
            b.extend_from_slice(&(dims.len() as u32).to_le_bytes());
            for d in dims { b.extend_from_slice(&d.to_le_bytes()); }
            b.extend_from_slice(&ty.to_le_bytes());
            b.extend_from_slice(&off.to_le_bytes());
            let n: u64 = dims.iter().product();
            off += if *ty == q4 { n / QK_K as u64 * Q4_K_BYTES as u64 } else { n * 4 };
            off = off.div_ceil(32) * 32;
        }
        b.resize(b.len().div_ceil(32) * 32 + off as usize, 0);
        b
    }

    fn load_bytes(b: &[u8]) -> Result<Model, String> {
        static N: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(0);
        let p = std::env::temp_dir().join(format!("tiny_plamo_{}_{}.gguf", std::process::id(), N.fetch_add(1, std::sync::atomic::Ordering::Relaxed)));
        std::fs::write(&p, b).unwrap();
        let m = Model::load(p.to_str().unwrap());
        std::fs::remove_file(&p).unwrap();
        m
    }

    /// A cut-off file or a matrix of other widths is refused when loading; it used to load and then panic (or read
    /// other rows) in the middle of a translation.
    #[test]
    fn cut_off_or_misshaped_files_are_load_errors() {
        let full = tiny_gguf(&[]);
        let m = load_bytes(&full).unwrap();
        let mut kv = m.new_kv(KV_PAD);
        let logits = m.forward_rows(&[Tok { id: 3, pos: 0, seq: 0, cell: 0 }], &mut kv, 1, 1, false).unwrap();
        assert_eq!(logits.len(), 4);
        for cut in [1, 144, full.len() / 2] {
            let e = load_bytes(&full[..full.len() - cut]).err().expect("a cut-off file");
            assert!(e.contains("outside the file") || e.contains("truncated"), "{cut}: {e}");
        }
        for (n, dims) in [("blk.0.attn_qkv.weight", vec![256u64, 256]), ("blk.0.ffn_down.weight", vec![512, 256]),
                          ("blk.0.attn_q_norm.weight", vec![64]), ("token_embd.weight", vec![512, 4])] {
            let e = load_bytes(&tiny_gguf(&[(n, dims)])).err().expect("a misshaped tensor");
            assert!(e.starts_with(n), "{n}: {e}");
        }
    }

    /// The real 0.8B file loads with the checks (PLAMO_MODEL), and a copy cut short does not.
    #[test]
    #[ignore]
    fn real_model_loads_and_its_cut_off_copy_does_not() {
        let Ok(m) = std::env::var("PLAMO_MODEL") else { return };
        let b = std::fs::read(&m).unwrap();
        assert!(Model::load(&m).is_ok());
        assert!(load_bytes(&b[..b.len() - 4096]).is_err());
    }
}
