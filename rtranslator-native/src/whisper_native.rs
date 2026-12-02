//! Whisper-small's decoder written out in Rust (no graph interpreter), on the weights of the app's ONNX export
//! (`Whisper_decoder.onnx`: int8 projections, DynamicQuantizeMatMul / MatMulIntegerToFloat, LayerNormalization,
//! Gelu). Every value is computed as the interpreter computes that graph for a cached decoder (onnx::PER_POSITION:
//! a token's activations quantized on their own, causal rows, one row's K-blocking), so logits and cache are
//! bit-identical (examples/whisper_native_check.rs); what goes away is the interpreter's work around the
//! arithmetic: ~900 nodes a step (shapes, gathers, concats, reshapes, transposes, adds), the whole key/value
//! cache copied into a new tensor every step, and three projections over one input (q, k, v: one product here).
//!
//! Built from the loaded Session (weights by node name; the session keeps them); None when the graph is not the
//! base export (the fine-tuned Nepali one names its nodes differently and stays on the interpreter).

use crate::onnx::model::{Attr, Node};
use crate::onnx::tensor::{Data, Tensor};
use crate::onnx::Session;
use std::collections::HashMap;
use std::sync::Arc;

const D: usize = 768;
const HEADS: usize = 12;
const HD: usize = 64;

/// Time per part of NativeDecoder::run when WHISPER_NATIVE_PROFILE is set (seconds; profile_take reads and clears).
pub const PROFILE_PARTS: [&str; 8] = ["embed", "layer norms", "qkv", "self-attention", "out projections", "cross-attention", "mlp", "logits"];
static PROFILE: std::sync::Mutex<[f64; 8]> = std::sync::Mutex::new([0.0; 8]);
fn profile_on() -> bool { static ON: std::sync::OnceLock<bool> = std::sync::OnceLock::new(); *ON.get_or_init(|| std::env::var_os("WHISPER_NATIVE_PROFILE").is_some()) }
struct Lap(Option<std::time::Instant>);
impl Lap {
    fn lap(&mut self, i: usize) {
        if let Some(t) = self.0 { PROFILE.lock().unwrap()[i] += t.elapsed().as_secs_f64(); self.0 = Some(std::time::Instant::now()); }
    }
}
pub fn profile_take() -> [f64; 8] { std::mem::replace(&mut *PROFILE.lock().unwrap(), [0.0; 8]) }

/// An int8 projection [k, n] as DynamicQuantizeMatMul computes it (A quantized by row when `per_row`).
struct Lin {
    w: Tensor,
    scale: Tensor,
    zp: Tensor,
    node: Node,
}

impl Lin {
    fn new(w: Tensor, scale: Tensor, zp: Tensor, per_row: bool) -> Lin {
        let mut attrs = HashMap::new();
        if per_row { attrs.insert(crate::onnx::PER_POSITION.to_string(), Attr::Int(1)); }
        let node = Node { name: "native".into(), op_type: "DynamicQuantizeMatMul".into(), domain: "com.microsoft".into(),
            inputs: vec![], outputs: vec![], attrs, const_inputs: vec![] };
        Lin { w, scale, zp, node }
    }
    fn n(&self) -> usize { *self.w.shape.last().unwrap() }
    /// x [rows, k] -> [rows, n]
    fn apply(&self, x: Vec<f32>, rows: usize, last: usize) -> Result<Vec<f32>, String> {
        self.apply_batched(x, 1, rows, last)
    }
    /// x [b, s, k] -> [b, s, n] (only the last `last` rows of each batch row when > 0, the others 0)
    fn apply_batched(&self, x: Vec<f32>, b: usize, s: usize, last: usize) -> Result<Vec<f32>, String> {
        let k = x.len() / (b * s).max(1);
        let a = Tensor::f32(vec![b, s, k], x);
        let out = crate::onnx::quant::dynamic_quantize_matmul(&self.node, &[Some(&a), Some(&self.w), Some(&self.scale), Some(&self.zp), None], last)?;
        match out.into_iter().next() { Some(Tensor { data: Data::F32(v), .. }) => Ok(v), _ => Err("native whisper: projection output".into()) }
    }
}

struct Norm { gamma: Vec<f32>, beta: Vec<f32>, eps: f32 }
impl Norm {
    fn apply(&self, x: &[f32]) -> Vec<f32> { crate::onnx::ops::layer_norm_rows(x, D, &self.gamma, Some(&self.beta), self.eps) }
}

struct Layer {
    ln1: Norm,
    qkv: Lin,          // q | k | v columns
    bq: Vec<f32>,
    bv: Vec<f32>,
    q_scale: f32,
    out: Lin,
    bo: Vec<f32>,
    ln2: Norm,
    cq: Lin,
    bcq: Vec<f32>,
    cq_scale: f32,
    cout: Lin,
    bco: Vec<f32>,
    ln3: Norm,
    fc1: Lin,
    b1: Vec<f32>,
    fc2: Lin,
    b2: Vec<f32>,
}

pub struct NativeDecoder {
    embed: Tensor,            // [vocab, D] int8
    embed_scale: f32,
    embed_zp: i32,
    positions: Vec<f32>,      // [448, D]
    layers: Vec<Layer>,
    ln_f: Norm,
    proj: Lin,
}

/// The decoding state of a batch: each row's self-attention keys / values per layer ([len][D], appended) and its
/// encoder keys / values ([HEADS][T][HD]).
pub struct State {
    pub len: usize,
    kv: Vec<Vec<(Vec<f32>, Vec<f32>)>>,      // [row][layer] -> (keys, values), token-major
    enc: Vec<Vec<(Arc<Vec<f32>>, Arc<Vec<f32>>)>>, // [row][layer]: keys transposed [HEADS][HD][T], values [HEADS][T][HD]
    t_enc: usize,
}

impl State {
    pub fn batch(&self) -> usize { self.kv.len() }
    /// keeps the rows `keep` (in that order)
    pub fn select_rows(&mut self, keep: &[usize]) {
        self.kv = keep.iter().map(|&r| std::mem::take(&mut self.kv[r])).collect();
        self.enc = keep.iter().map(|&r| self.enc[r].clone()).collect();
    }
}

fn f32s(t: &Tensor) -> Result<Vec<f32>, String> { Ok(t.as_f32()?.to_vec()) }

fn concat_cols(ws: &[&Tensor]) -> Result<Tensor, String> {
    let k = ws[0].shape[0];
    let ns: Vec<usize> = ws.iter().map(|w| w.shape[1]).collect();
    let n: usize = ns.iter().sum();
    match &ws[0].data {
        Data::I8(_) => {
            let mut v = Vec::with_capacity(k * n);
            for r in 0..k { for (w, &wn) in ws.iter().zip(&ns) { let Data::I8(x) = &w.data else { return Err("mixed weights".into()) }; v.extend_from_slice(&x[r * wn..(r + 1) * wn]); } }
            Ok(Tensor { shape: vec![k, n], data: Data::I8(v) })
        }
        Data::U8(_) => {
            let mut v = Vec::with_capacity(k * n);
            for r in 0..k { for (w, &wn) in ws.iter().zip(&ns) { let Data::U8(x) = &w.data else { return Err("mixed weights".into()) }; v.extend_from_slice(&x[r * wn..(r + 1) * wn]); } }
            Ok(Tensor { shape: vec![k, n], data: Data::U8(v) })
        }
        _ => Err("weights not 8-bit".into()),
    }
}

fn concat_vec(ts: &[&Tensor]) -> Tensor {
    let shape = vec![ts.iter().map(|t| t.len()).sum()];
    match &ts[0].data {
        Data::F32(_) => Tensor { shape, data: Data::F32(ts.iter().flat_map(|t| t.as_f32().unwrap().iter().copied()).collect()) },
        Data::I8(_) => Tensor { shape, data: Data::I8(ts.iter().flat_map(|t| if let Data::I8(v) = &t.data { v.clone() } else { vec![] }).collect()) },
        Data::U8(_) => Tensor { shape, data: Data::U8(ts.iter().flat_map(|t| if let Data::U8(v) = &t.data { v.clone() } else { vec![] }).collect()) },
        _ => Tensor { shape, data: Data::F32(vec![]) },
    }
}

/// Graph lookups by node name.
struct G<'a> { nodes: HashMap<&'a str, &'a Node>, init: &'a HashMap<String, Tensor> }
impl<'a> G<'a> {
    fn node(&self, name: &str) -> Result<&'a Node, String> { self.nodes.get(name).copied().ok_or_else(|| format!("native whisper: no node {name}")) }
    fn input(&self, name: &str, i: usize) -> Result<&'a Tensor, String> {
        let n = self.node(name)?;
        let v = n.inputs.get(i).ok_or_else(|| format!("native whisper: {name} input {i}"))?;
        self.init.get(v).ok_or_else(|| format!("native whisper: {name} input {i} ({v}) is not a constant"))
    }
    fn scalar(&self, name: &str, i: usize) -> Result<f32, String> { self.input(name, i)?.as_f32()?.first().copied().ok_or_else(|| "empty".into()) }
    fn norm(&self, name: &str) -> Result<Norm, String> {
        let n = self.node(name)?;
        Ok(Norm { gamma: f32s(self.input(name, 1)?)?, beta: f32s(self.input(name, 2)?)?, eps: n.attr_f("epsilon", 1e-5) })
    }
    /// a DynamicQuantizeMatMul node's weight, scale, zero point
    fn dqmm(&self, name: &str, per_row: bool) -> Result<Lin, String> {
        Ok(Lin::new(self.input(name, 1)?.clone(), self.input(name, 2)?.clone(), self.input(name, 3)?.clone(), per_row))
    }
}

impl NativeDecoder {
    /// From the base Whisper decoder export; Err when the graph is another one.
    pub fn from_session(s: &Session) -> Result<NativeDecoder, String> {
        let g = &s.model.graph;
        let gg = G { nodes: g.nodes.iter().map(|n| (n.name.as_str(), n)).collect(), init: &g.initializers };
        let p = "/model/decoder";
        let mut layers = Vec::new();
        for i in 0.. {
            let l = format!("{p}/layers.{i}");
            if gg.node(&format!("{l}/self_attn/q_proj/MatMul_quant")).is_err() { break; }
            // q, k, v: MatMulIntegerToFloat [A, B, a_scale, b_scale, a_zp, b_zp] over one quantized input
            let mif = |w: &str| -> Result<(&Tensor, &Tensor, &Tensor), String> {
                let n = format!("{l}/self_attn/{w}_proj/MatMul_quant");
                Ok((gg.input(&n, 1)?, gg.input(&n, 3)?, gg.input(&n, 5)?))
            };
            let (q, k, v) = (mif("q")?, mif("k")?, mif("v")?);
            let qkv = Lin::new(concat_cols(&[q.0, k.0, v.0])?, concat_vec(&[q.1, k.1, v.1]), concat_vec(&[q.2, k.2, v.2]), true);
            layers.push(Layer {
                ln1: gg.norm(&format!("{l}/self_attn_layer_norm/Mul/LayerNormFusion/"))?,
                qkv,
                bq: f32s(gg.input(&format!("{l}/self_attn/q_proj/Add"), 0)?)?,
                bv: f32s(gg.input(&format!("{l}/self_attn/v_proj/Add"), 0)?)?,
                q_scale: gg.scalar(&format!("{l}/self_attn/Mul"), 1)?,
                out: gg.dqmm(&format!("{l}/self_attn/out_proj/MatMul_quant"), true)?,
                bo: f32s(gg.input(&format!("{l}/self_attn/out_proj/Add"), 0)?)?,
                ln2: gg.norm(&format!("{l}/encoder_attn_layer_norm/Mul/LayerNormFusion/"))?,
                cq: gg.dqmm(&format!("{l}/encoder_attn/q_proj/MatMul_quant"), true)?,
                bcq: f32s(gg.input(&format!("{l}/encoder_attn/q_proj/Add"), 0)?)?,
                cq_scale: gg.scalar(&format!("{l}/encoder_attn/Mul"), 1)?,
                cout: gg.dqmm(&format!("{l}/encoder_attn/out_proj/MatMul_quant"), true)?,
                bco: f32s(gg.input(&format!("{l}/encoder_attn/out_proj/Add"), 0)?)?,
                ln3: gg.norm(&format!("{l}/final_layer_norm/Mul/LayerNormFusion/"))?,
                fc1: gg.dqmm(&format!("{l}/fc1/MatMul_quant"), true)?,
                b1: f32s(gg.input(&format!("{l}/fc1/Add"), 0)?)?,
                fc2: gg.dqmm(&format!("{l}/fc2/MatMul_quant"), true)?,
                b2: f32s(gg.input(&format!("{l}/fc2/Add"), 0)?)?,
            });
        }
        if layers.is_empty() { return Err("native whisper: not the base decoder export".into()); }
        let emb = gg.input(&format!("{p}/embed_tokens/Gather_quant"), 0)?;
        let dq = format!("{p}/embed_tokens/Gather_quant_DequantizeLinear");
        let embed_zp = match &gg.input(&dq, 2)?.data { Data::I8(v) => v[0] as i32, Data::U8(v) => v[0] as i32, _ => 0 };
        Ok(NativeDecoder {
            embed: emb.clone(),
            embed_scale: gg.scalar(&dq, 1)?,
            embed_zp,
            positions: f32s(gg.input(&format!("{p}/embed_positions/Slice"), 0)?)?,
            layers,
            ln_f: gg.norm(&format!("{p}/layer_norm/Mul/LayerNormFusion/"))?,
            proj: gg.dqmm("/proj_out/MatMul_quant", true)?,
        })
    }

    pub fn vocab(&self) -> usize { self.proj.n() }

    /// A new state over the encoder keys / values (per layer, [B, HEADS, T, HD]).
    pub fn new_state(&self, enc: &[(Arc<Tensor>, Arc<Tensor>)]) -> Result<State, String> {
        let b = enc.first().ok_or("no encoder keys")?.0.shape[0];
        let t_enc = enc[0].0.shape[2];
        let per = HEADS * t_enc * HD;
        let mut rows = vec![Vec::new(); b];
        for (k, v) in enc {
            let (kf, vf) = (k.as_f32()?, v.as_f32()?);
            for (r, row) in rows.iter_mut().enumerate() {
                // keys transposed per head ([HD][T]): a score lane per key, the 64-long chain of each key unchanged
                let ks = &kf[r * per..(r + 1) * per];
                let mut kt = vec![0f32; per];
                for h in 0..HEADS { for t in 0..t_enc { for i in 0..HD { kt[(h * HD + i) * t_enc + t] = ks[(h * t_enc + t) * HD + i]; } } }
                row.push((Arc::new(kt), Arc::new(vf[r * per..(r + 1) * per].to_vec())));
            }
        }
        Ok(State { len: 0, kv: vec![vec![(Vec::new(), Vec::new()); self.layers.len()]; b], enc: rows, t_enc })
    }

    /// One call: `ids` [B][S] new tokens (S the same for every row) after `st.len` cached ones. Logits
    /// [B, S, vocab] (only the last `last` positions of each row computed when > 0, the others 0).
    pub fn run(&self, st: &mut State, ids: &[Vec<i64>], last: usize) -> Result<Tensor, String> {
        let b = ids.len();
        let s = ids.first().map_or(0, |r| r.len());
        if b == 0 || s == 0 || b != st.batch() || ids.iter().any(|r| r.len() != s) { return Err("native whisper: ids".into()); }
        let rows = b * s;
        let past = st.len;
        let mut lap = Lap(profile_on().then(std::time::Instant::now));
        if past + s > self.positions.len() / D { return Err("native whisper: past the 448 positions".into()); }
        // embeddings: dequantized int8 row + learned position
        let Data::I8(ew) = &self.embed.data else { return Err("native whisper: embedding not int8".into()) };
        let vocab_rows = ew.len() / D;
        let mut x = vec![0f32; rows * D];
        for (r, row) in ids.iter().enumerate() {
            for (i, &id) in row.iter().enumerate() {
                let id = id as usize;
                if id >= vocab_rows { return Err(format!("native whisper: token {id}")); }
                let o = &mut x[(r * s + i) * D..(r * s + i + 1) * D];
                let pos = &self.positions[(past + i) * D..(past + i + 1) * D];
                for c in 0..D { o[c] = (ew[id * D + c] as i32 - self.embed_zp) as f32 * self.embed_scale + pos[c]; }
            }
        }
        let l_tot = past + s;
        lap.lap(0);
        for (li, l) in self.layers.iter().enumerate() {
            // self-attention
            let h = l.ln1.apply(&x);
            lap.lap(1);
            let qkv = l.qkv.apply(h, rows, 0)?;
            lap.lap(2);
            let mut q = vec![0f32; rows * D];
            for r in 0..rows {
                let src = &qkv[r * 3 * D..(r + 1) * 3 * D];
                for c in 0..D { q[r * D + c] = (l.bq[c] + src[c]) * l.q_scale; }
                let (row, i) = (r / s, r % s);
                let (kc, vc) = &mut st.kv[row][li];
                if i == 0 { kc.truncate(past * D); vc.truncate(past * D); }
                kc.extend_from_slice(&src[D..2 * D]);
                vc.extend((0..D).map(|c| l.bv[c] + src[2 * D + c]));
            }
            let att = self_attention(&q, &st.kv, li, s, past, l_tot);
            lap.lap(3);
            let o = l.out.apply(att, rows, 0)?;
            for i in 0..rows * D { x[i] += l.bo[i % D] + o[i]; }
            lap.lap(4);
            // cross-attention
            let h = l.ln2.apply(&x);
            lap.lap(1);
            let cq = l.cq.apply(h, rows, 0)?;
            let q: Vec<f32> = (0..rows * D).map(|i| (l.bcq[i % D] + cq[i]) * l.cq_scale).collect();
            lap.lap(4);
            let att = cross_attention(&q, &st.enc, li, s, st.t_enc);
            lap.lap(5);
            let o = l.cout.apply(att, rows, 0)?;
            for i in 0..rows * D { x[i] += l.bco[i % D] + o[i]; }
            lap.lap(4);
            // MLP
            let h = l.ln3.apply(&x);
            lap.lap(1);
            let mut f = l.fc1.apply(h, rows, 0)?;
            let n1 = l.fc1.n();
            crate::onnx::par::for_rows(&mut f, n1, |_, fr| {
                for (j, v) in fr.iter_mut().enumerate() {
                    let y = l.b1[j] + *v;
                    *v = (0.5 * y) * (crate::onnx::ops::mlas_erf(y * std::f32::consts::FRAC_1_SQRT_2) + 1.0);
                }
            });
            let o = l.fc2.apply(f, rows, 0)?;
            for i in 0..rows * D { x[i] += l.b2[i % D] + o[i]; }
            lap.lap(6);
        }
        st.len = past + s;
        let h = self.ln_f.apply(&x);
        let logits = self.proj.apply_batched(h, b, s, if last > 0 && last < s { last } else { 0 })?;
        lap.lap(7);
        Ok(Tensor::f32(vec![b, s, self.vocab()], logits))
    }
}

/// The native decoder of a session (built on first use and kept in the session); None for another graph (the
/// fine-tuned Nepali export) or with RTRANSLATOR_NO_NATIVE_WHISPER set: the interpreter then runs it.
pub fn for_session(s: &Session) -> Option<Arc<NativeDecoder>> {
    if std::env::var_os("RTRANSLATOR_NO_NATIVE_WHISPER").is_some() { return None; }
    let e = s.ext.get_or_init(|| match NativeDecoder::from_session(s) {
        Ok(n) => {
            crate::log::info("whisper", &format!("native decoder for {}", s.name));
            Some(Arc::new(n) as Arc<dyn std::any::Any + Send + Sync>)
        }
        Err(e) => {
            crate::log::info("whisper", &format!("{}: interpreter ({e})", s.name));
            None
        }
    });
    e.as_ref().and_then(|a| a.clone().downcast::<NativeDecoder>().ok())
}

/// Self-attention of `s` new tokens per row over `l_tot` = past + s cached keys: per (row, position, head) the
/// scores as a 64-long fma chain, the Softmax kernel over the visible keys (the rest 0), the values as an fma
/// chain over all l_tot keys (the cached decoder graph with onnx::CAUSAL_ROWS and PER_POSITION).
fn self_attention(q: &[f32], kv: &[Vec<(Vec<f32>, Vec<f32>)>], li: usize, s: usize, past: usize, l_tot: usize) -> Vec<f32> {
    let rows = q.len() / D;
    let mut out = vec![0f32; rows * D];
    crate::onnx::par::chunks(&mut out, HD, crate::onnx::par::threads(), |ci, o| {
        let (r, h) = (ci / HEADS, ci % HEADS);
        let (row, i) = (r / s, r % s);
        let (kc, vc) = &kv[row][li];
        let qh = &q[r * D + h * HD..r * D + (h + 1) * HD];
        let seen = if s > 1 { past + i + 1 } else { l_tot };
        let mut p = vec![0f32; l_tot];
        for (t, pt) in p.iter_mut().enumerate() {
            let kr = &kc[t * D + h * HD..t * D + (h + 1) * HD];
            let mut c = 0f32;
            for (a, bb) in qh.iter().zip(kr) { c = a.mul_add(*bb, c); }
            *pt = c;
        }
        crate::onnx::ops::mlas_softmax_row(&mut p[..seen]);
        for v in p[seen..].iter_mut() { *v = 0.0; }
        for (j, oj) in o.iter_mut().enumerate() {
            let mut c = 0f32;
            for (t, &pt) in p.iter().enumerate() { c = pt.mul_add(vc[t * D + h * HD + j], c); }
            *oj = c;
        }
    });
    out
}

/// Cross-attention of each new token over its row's encoder keys (transposed, [HEADS][HD][T]) / values
/// ([HEADS][T][HD]). Scores: four keys at once, each key's 64-long fma chain in its own lane; values: the 64
/// outputs in lanes, each one's chain over the keys in order: the same values as one key / output at a time.
fn cross_attention(q: &[f32], enc: &[Vec<(Arc<Vec<f32>>, Arc<Vec<f32>>)>], li: usize, s: usize, t: usize) -> Vec<f32> {
    let rows = q.len() / D;
    let mut out = vec![0f32; rows * D];
    crate::onnx::par::chunks(&mut out, HD, crate::onnx::par::threads(), |ci, o| {
        let (r, h) = (ci / HEADS, ci % HEADS);
        let row = r / s;
        let (kt, v) = &enc[row][li];
        let qh = &q[r * D + h * HD..r * D + (h + 1) * HD];
        let mut p = vec![0f32; t];
        scores(qh, &kt[h * HD * t..(h + 1) * HD * t], t, &mut p);
        crate::onnx::ops::mlas_softmax_row(&mut p);
        weighted_values(&p, &v[h * t * HD..(h + 1) * t * HD], o);
    });
    out
}

/// p[t] = chain over i of q[i] * kt[i * T + t] (fma), lanes across t
fn scores(q: &[f32], kt: &[f32], t: usize, p: &mut [f32]) {
    #[allow(unused_mut)]
    let mut j = 0;
    #[cfg(target_arch = "aarch64")]
    unsafe {
        use std::arch::aarch64::*;
        while j + 4 <= t {
            let mut c = vdupq_n_f32(0.0);
            for (i, &qi) in q.iter().enumerate() { c = vfmaq_f32(c, vld1q_f32(kt.as_ptr().add(i * t + j)), vdupq_n_f32(qi)); }
            vst1q_f32(p.as_mut_ptr().add(j), c);
            j += 4;
        }
    }
    for jj in j..t {
        let mut c = 0f32;
        for (i, &qi) in q.iter().enumerate() { c = qi.mul_add(kt[i * t + jj], c); }
        p[jj] = c;
    }
}

/// o[j] = chain over t of p[t] * v[t * HD + j] (fma), lanes across j
fn weighted_values(p: &[f32], v: &[f32], o: &mut [f32]) {
    #[cfg(target_arch = "aarch64")]
    unsafe {
        use std::arch::aarch64::*;
        let mut acc = [vdupq_n_f32(0.0); HD / 4];
        for (tt, &pt) in p.iter().enumerate() {
            let pv = vdupq_n_f32(pt);
            let vr = v.as_ptr().add(tt * HD);
            for (g, a) in acc.iter_mut().enumerate() { *a = vfmaq_f32(*a, vld1q_f32(vr.add(4 * g)), pv); }
        }
        for (g, a) in acc.iter().enumerate() { vst1q_f32(o.as_mut_ptr().add(4 * g), *a); }
        return;
    }
    #[allow(unreachable_code)]
    for (j, oj) in o.iter_mut().enumerate() {
        let mut c = 0f32;
        for (tt, &pt) in p.iter().enumerate() { c = pt.mul_add(v[tt * HD + j], c); }
        *oj = c;
    }
}
