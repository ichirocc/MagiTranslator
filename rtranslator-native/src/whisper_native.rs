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
use crate::onnx::quant::Weights;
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
        if let Some(t) = self.0 { PROFILE.lock().unwrap_or_else(|e| e.into_inner())[i] += t.elapsed().as_secs_f64(); self.0 = Some(std::time::Instant::now()); }
    }
}
pub fn profile_take() -> [f64; 8] { std::mem::replace(&mut *PROFILE.lock().unwrap_or_else(|e| e.into_inner()), [0.0; 8]) }

/// An int8 projection [k, n] as DynamicQuantizeMatMul computes it (A quantized by row when `per_row`).
struct Lin {
    _packed: Weights,   // first: dropped before `w`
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
        // the weights are packed now (when the native form is built, at load: whisper_native::prepare), not in the
        // first run: these are new tensors (q|k|v joined, copies), not the initializers packed when the model was
        // loaded. Device log magi.53: the first recognition's encoder 938 ms (then 735), first decoder step 272 ms
        // (then 15). The buffer does not move with the Tensor, so qgemm finds this cache entry by its address.
        let packed = Weights::new([&w]);
        crate::onnx::quant::prepack(&w);
        Lin { _packed: packed, w, scale, zp, node }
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
            for r in 0..b {
                // two-language recognition: both rows have the same encoder keys / values: shared, transposed once
                let same = r > 0 && kf[r * per..(r + 1) * per].iter().zip(&kf[..per]).all(|(p, q)| p.to_bits() == q.to_bits())
                    && vf[r * per..(r + 1) * per].iter().zip(&vf[..per]).all(|(p, q)| p.to_bits() == q.to_bits());
                if same {
                    let first = rows[0].last().cloned().ok_or("encoder keys")?;
                    rows[r].push(first);
                    continue;
                }
                let row = &mut rows[r];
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
            // bias, then Gelu 4 lanes at a time (ops::gelu_in_place: NEON, bit-identical to the scalar Gelu; one
            // thread spent ~10% of the encoder in the scalar erf)
            crate::onnx::par::for_rows(&mut f, n1, |_, fr| {
                for (v, &b) in fr.iter_mut().zip(&l.b1) { *v = b + *v; }
                crate::onnx::ops::gelu_in_place(fr);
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

/// What a session runs natively (built on first use from its graph, kept in Session::ext).
enum Native { Decoder(Arc<NativeDecoder>), Encoder(NativeEncoder), CacheInit(NativeCacheInit) }

fn native_of(s: &Session) -> Option<&Native> {
    if std::env::var_os("RTRANSLATOR_NO_NATIVE_WHISPER").is_some() { return None; }
    let e = s.ext.get_or_init(|| {
        let g = &s.model.graph;
        let has_in = |n: &str| g.inputs.iter().any(|i| i == n);
        let built: Result<Native, String> = if has_in("past_key_values.0.decoder.key") {
            NativeDecoder::from_session(s).map(|d| Native::Decoder(Arc::new(d)))
        } else if has_in("input_features") && g.outputs.iter().any(|o| o == "last_hidden_state") {
            NativeEncoder::from_session(s).map(Native::Encoder)
        } else if has_in("encoder_hidden_states") && g.outputs.iter().all(|o| o.starts_with("present.")) {
            NativeCacheInit::from_session(s).map(Native::CacheInit)
        } else {
            return None;
        };
        match built {
            Ok(n) => { crate::log::info("whisper", &format!("{}: native", s.name)); Some(Arc::new(n) as Arc<dyn std::any::Any + Send + Sync>) }
            Err(e) => { crate::log::info("whisper", &format!("{}: interpreter ({e})", s.name)); None }
        }
    });
    e.as_ref().and_then(|a| a.downcast_ref::<Native>())
}

/// Whether the session is one of Whisper's graphs (decoder, encoder or cache initializer), by its inputs and outputs.
pub fn is_candidate(s: &Session) -> bool {
    let g = &s.model.graph;
    let has_in = |n: &str| g.inputs.iter().any(|i| i == n);
    has_in("past_key_values.0.decoder.key")
        || (has_in("input_features") && g.outputs.iter().any(|o| o == "last_hidden_state"))
        || (has_in("encoder_hidden_states") && g.outputs.iter().all(|o| o.starts_with("present.")))
}

/// Builds the native form of a Whisper session ahead of its first run (the same as the first run would).
pub fn prepare(s: &Session) {
    let t0 = std::time::Instant::now();
    if native_of(s).is_some() { crate::log::info("whisper", &format!("{}: native prepared in {} ms", s.name, t0.elapsed().as_millis())); }
}

/// The native decoder of a session; None for another graph (the fine-tuned Nepali export) or with
/// RTRANSLATOR_NO_NATIVE_WHISPER set: the interpreter then runs it.
pub fn for_session(s: &Session) -> Option<Arc<NativeDecoder>> {
    match native_of(s) { Some(Native::Decoder(d)) => Some(d.clone()), _ => None }
}

/// Session::run for a natively run encoder / cache initializer: Ok(outputs), or Err(inputs) back for the interpreter.
pub fn try_run(s: &Session, inputs: HashMap<String, Tensor>) -> Result<Result<Vec<Tensor>, String>, HashMap<String, Tensor>> {
    match native_of(s) {
        Some(Native::Encoder(e)) => Ok(e.run(inputs)),
        Some(Native::CacheInit(c)) => Ok(c.run(s, inputs)),
        _ => Err(inputs),
    }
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

// ---------------------------------------------------------------------------------------------------------------
// Encoder

#[path = "whisper_npu.rs"]
pub(crate) mod npu;
#[path = "whisper_npu_stage1.rs"]
pub(crate) mod npu_stage1;

struct ELayer {
    ln1: Norm,
    qkv: Lin,
    bq: Vec<f32>,
    bv: Vec<f32>,
    q_scale: f32,
    out: Lin,
    bo: Vec<f32>,
    ln2: Norm,
    fc1: Lin,
    b1: Vec<f32>,
    fc2: Lin,
    b2: Vec<f32>,
}

/// Whisper-small's encoder layers written out in Rust; the front (two int8 convolutions, GELU, positions) stays a
/// small interpreted graph. Values as the interpreter computes the export (one quantization scale per projection
/// input, SGEMM's K-blocking in the attention products), so the hidden states are bit-identical; what goes away:
/// the transposes and adds around every product (about a fifth of the encoder's time in device logs), three
/// projections over one input, and the [heads, T, T] score tensor (each row's scores, softmax and values in turn).
pub struct NativeEncoder {
    front: Session,
    front_out: String,
    layers: Vec<ELayer>,
    ln_f: Norm,
    /// magi.196: the layers on the NPU (setting npuEncoder), built at the first run that wants it
    npu: npu::Slot,
    npu_checks: std::sync::atomic::AtomicU32,
    /// magi.210: single-input runs seen by the NPU stage-1 probe (the first is the warm-up on silence, not counted)
    stage1_runs: std::sync::atomic::AtomicU32,
}

impl NativeEncoder {
    pub fn from_session(s: &Session) -> Result<NativeEncoder, String> {
        let g = &s.model.graph;
        let gg = G { nodes: g.nodes.iter().map(|n| (n.name.as_str(), n)).collect(), init: &g.initializers };
        // the front: nodes up to the positions' Add (/Add_2), with only the constants they read
        let end = g.nodes.iter().position(|n| n.name == "/Add_2").ok_or("native whisper: no /Add_2 in the encoder")?;
        let nodes: Vec<Node> = g.nodes[..=end].to_vec();
        let used: std::collections::HashSet<&String> = nodes.iter().flat_map(|n| n.inputs.iter()).collect();
        let initializers: HashMap<String, Tensor> = g.initializers.iter().filter(|(k, _)| used.contains(k)).map(|(k, v)| (k.clone(), v.clone())).collect();
        let front_out = g.nodes[end].outputs[0].clone();
        let graph = crate::onnx::model::Graph { nodes, initializers, inputs: g.inputs.clone(), outputs: vec![front_out.clone()] };
        let front = Session::new(crate::onnx::model::Model { graph, opsets: s.model.opsets.clone() }, format!("{} (front)", s.name));
        // magi.210: the Nepali fine-tune (Whisper_ne, exported by export-nepali-whisper.yml) is the plain dynamic int8
        // export: MatMulInteger with its weight scale in a separate Mul, LayerNormalization nodes, the q scale a Constant
        if gg.node("/layers.0/self_attn/q_proj/MatMul_quant").map(|n| n.op_type == "MatMulInteger").unwrap_or(false) {
            return Self::from_plain(s, &gg, front, front_out);
        }
        let mut layers = Vec::new();
        for i in 0.. {
            let l = format!("/layers.{i}");
            if gg.node(&format!("{l}/self_attn/q_proj/MatMul_quant")).is_err() { break; }
            let mif = |w: &str| -> Result<(&Tensor, &Tensor, &Tensor), String> {
                let n = format!("{l}/self_attn/{w}_proj/MatMul_quant");
                Ok((gg.input(&n, 1)?, gg.input(&n, 3)?, gg.input(&n, 5)?))
            };
            let (q, k, v) = (mif("q")?, mif("k")?, mif("v")?);
            layers.push(ELayer {
                ln1: gg.norm(&format!("{l}/self_attn_layer_norm/Mul/LayerNormFusion/"))?,
                qkv: Lin::new(concat_cols(&[q.0, k.0, v.0])?, concat_vec(&[q.1, k.1, v.1]), concat_vec(&[q.2, k.2, v.2]), false),
                bq: f32s(gg.input(&format!("{l}/self_attn/q_proj/Add"), 0)?)?,
                bv: f32s(gg.input(&format!("{l}/self_attn/v_proj/Add"), 0)?)?,
                q_scale: gg.scalar(&format!("{l}/self_attn/Mul"), 1)?,
                out: gg.dqmm(&format!("{l}/self_attn/out_proj/MatMul_quant"), false)?,
                bo: f32s(gg.input(&format!("{l}/self_attn/out_proj/Add"), 0)?)?,
                ln2: gg.norm(&format!("{l}/final_layer_norm/Mul/LayerNormFusion/"))?,
                fc1: gg.dqmm(&format!("{l}/fc1/MatMul_quant"), false)?,
                b1: f32s(gg.input(&format!("{l}/fc1/Add"), 0)?)?,
                fc2: gg.dqmm(&format!("{l}/fc2/MatMul_quant"), false)?,
                b2: f32s(gg.input(&format!("{l}/fc2/Add"), 0)?)?,
            });
        }
        if layers.is_empty() { return Err("native whisper: not the base encoder export".into()); }
        Ok(NativeEncoder { front, front_out, layers, ln_f: gg.norm("/layer_norm/Mul/LayerNormFusion/")?, npu: Default::default(), npu_checks: Default::default(), stage1_runs: Default::default() })
    }

    /// magi.210: layers of the plain dynamic int8 export (MatMulInteger + Mul by the weight scale; per-tensor int8
    /// weights, zero point 0; LayerNormalization; the q scale a Constant node; exact Gelu as Div/Erf/Add/Mul/Mul).
    /// The same arithmetic as the interpreter: activations quantized per tensor (DynamicQuantizeLinear), int8 products,
    /// times the two scales, plus the bias.
    fn from_plain(s: &Session, gg: &G, front: Session, front_out: String) -> Result<NativeEncoder, String> {
        let g = &s.model.graph;
        // a value by name: an initializer, or the tensor of the Constant node that makes it
        let value = |name: &str| -> Result<Tensor, String> {
            if let Some(t) = gg.init.get(name) { return Ok(t.clone()); }
            g.nodes.iter().find(|n| n.op_type == "Constant" && n.outputs.iter().any(|o| o == name))
                .and_then(|n| n.attrs.get("value")).and_then(|a| if let Attr::Tensor(t) = a { Some(t.clone()) } else { None })
                .ok_or_else(|| format!("native whisper: no value {name}"))
        };
        let scalar = |name: &str| -> Result<f32, String> { value(name)?.as_f32()?.first().copied().ok_or_else(|| "empty".into()) };
        // one projection: weight [k, n] int8, its scale and zero point made per column (q|k|v are joined)
        let proj = |p: &str| -> Result<(Tensor, Tensor, Tensor), String> {
            let mm = gg.node(&format!("{p}/MatMul_quant"))?;
            if mm.op_type != "MatMulInteger" { return Err(format!("native whisper: {p} is {}", mm.op_type)); }
            let w = gg.init.get(mm.inputs.get(1).ok_or("weight")?).ok_or_else(|| format!("native whisper: {p} weight"))?.clone();
            let zp = gg.init.get(mm.inputs.get(3).ok_or("zero point")?).ok_or_else(|| format!("native whisper: {p} zero point"))?;
            let sm = gg.node(&format!("{p}/MatMul_quant_scales_mul"))?;
            let sc = value(sm.inputs.get(1).ok_or("scale")?)?;
            if w.shape.len() != 2 { return Err("native whisper: weight rank".into()); }
            let n = w.shape[1];
            let sc = sc.as_f32()?;
            let scale = Tensor::f32(vec![n], if sc.len() == 1 { vec![sc[0]; n] } else if sc.len() == n { sc.to_vec() } else { return Err("native whisper: scale size".into()) });
            let zp = match &zp.data {
                Data::I8(v) if v.len() == 1 => Tensor { shape: vec![n], data: Data::I8(vec![v[0]; n]) },
                Data::U8(v) if v.len() == 1 => Tensor { shape: vec![n], data: Data::U8(vec![v[0]; n]) },
                Data::I8(v) if v.len() == n => Tensor { shape: vec![n], data: Data::I8(v.clone()) },
                Data::U8(v) if v.len() == n => Tensor { shape: vec![n], data: Data::U8(v.clone()) },
                _ => return Err("native whisper: zero point".into()),
            };
            Ok((w, scale, zp))
        };
        let mut layers = Vec::new();
        for i in 0.. {
            let l = format!("/layers.{i}");
            if gg.node(&format!("{l}/self_attn/q_proj/MatMul_quant")).is_err() { break; }
            // the export scales q by 1/8 (Mul) and then q and k by 1 each (Mul_1, Mul_2: SDPA's split scale)
            for m in ["Mul_1", "Mul_2"] {
                let v = scalar(&gg.node(&format!("{l}/self_attn/{m}"))?.inputs.get(1).cloned().unwrap_or_default())?;
                if v != 1.0 { return Err(format!("native whisper: {l}/self_attn/{m} is {v}, not 1")); }
            }
            let (q, k, v) = (proj(&format!("{l}/self_attn/q_proj"))?, proj(&format!("{l}/self_attn/k_proj"))?, proj(&format!("{l}/self_attn/v_proj"))?);
            let (ow, os, oz) = proj(&format!("{l}/self_attn/out_proj"))?;
            let (w1, s1, z1) = proj(&format!("{l}/fc1"))?;
            let (w2, s2, z2) = proj(&format!("{l}/fc2"))?;
            layers.push(ELayer {
                ln1: gg.norm(&format!("{l}/self_attn_layer_norm/LayerNormalization"))?,
                qkv: Lin::new(concat_cols(&[&q.0, &k.0, &v.0])?, concat_vec(&[&q.1, &k.1, &v.1]), concat_vec(&[&q.2, &k.2, &v.2]), false),
                bq: f32s(gg.input(&format!("{l}/self_attn/q_proj/Add"), 0)?)?,
                bv: f32s(gg.input(&format!("{l}/self_attn/v_proj/Add"), 0)?)?,
                q_scale: scalar(&gg.node(&format!("{l}/self_attn/Mul"))?.inputs.get(1).cloned().unwrap_or_default())?,
                out: Lin::new(ow, os, oz, false),
                bo: f32s(gg.input(&format!("{l}/self_attn/out_proj/Add"), 0)?)?,
                ln2: gg.norm(&format!("{l}/final_layer_norm/LayerNormalization"))?,
                fc1: Lin::new(w1, s1, z1, false),
                b1: f32s(gg.input(&format!("{l}/fc1/Add"), 0)?)?,
                fc2: Lin::new(w2, s2, z2, false),
                b2: f32s(gg.input(&format!("{l}/fc2/Add"), 0)?)?,
            });
        }
        if layers.is_empty() { return Err("native whisper: no layers".into()); }
        Ok(NativeEncoder { front, front_out, layers, ln_f: gg.norm("/layer_norm/LayerNormalization")?, npu: Default::default(), npu_checks: Default::default(), stage1_runs: Default::default() })
    }

    pub fn run(&self, inputs: HashMap<String, Tensor>) -> Result<Vec<Tensor>, String> {
        let x0 = self.front.run(inputs)?.into_iter().next().ok_or_else(|| format!("no {}", self.front_out))?;
        if x0.shape.len() != 3 || x0.shape[2] != D { return Err("native whisper: encoder front shape".into()); }
        let (b, t) = (x0.shape[0], x0.shape[1]);
        let mut x = match x0.data { Data::F32(v) => v, _ => return Err("native whisper: front not f32".into()) };
        // magi.208: the NPU stage-1 probe (setting npuStage1, off by default): two inputs of layer 0, then one report
        if b == 1 { npu_stage1::observe(self, &x, t); }
        // magi.196: the layers on the NPU when switched on; the first runs also on the CPU, compared (npu::check)
        let npu_out = if b == 1 { npu::run(self, &x, t) } else { None };
        let npu_checked = match npu_out {
            Some(y) if !npu::checking(&self.npu_checks) => return Ok(vec![Tensor::f32(vec![b, t, D], self.ln_f.apply(&y))]),
            other => other,
        };
        let prof = profile_on();
        let mut tm = [0f64; 4];   // qkv + heads, attention, out projection, mlp
        let mut clock = std::time::Instant::now();
        {
            let mut lap = |i: usize| { if prof { tm[i] += clock.elapsed().as_secs_f64(); clock = std::time::Instant::now(); } };
            for l in &self.layers {
                if crate::onnx::terminated() { return Err("Exiting due to terminate flag being set to true.".into()); }
                cpu_layer(l, &mut x, b, t, &mut lap)?;
            }
        }
        if prof { eprintln!("encoder ({t} positions): qkv {:.0} ms, attention {:.0} ms, out {:.0} ms, mlp {:.0} ms", tm[0] * 1e3, tm[1] * 1e3, tm[2] * 1e3, tm[3] * 1e3); }
        let out = self.ln_f.apply(&x);
        if let Some(y) = npu_checked { npu::check(&self.npu_checks, &self.ln_f.apply(&y), &out); }
        Ok(vec![Tensor::f32(vec![b, t, D], out)])
    }
}

/// magi.208: one encoder layer on the CPU, x [b * t, D] in place (the encoder's loop; also timed by the NPU stage-1
/// probe); `lap(i)` closes part i of the profile (qkv + heads, attention, out projection, mlp)
fn cpu_layer(l: &ELayer, x: &mut Vec<f32>, b: usize, t: usize, lap: &mut dyn FnMut(usize)) -> Result<(), String> {
    let rows = b * t;
    let h = l.ln1.apply(x);
    let qkv = l.qkv.apply(h, rows, 0)?;
    // heads: q (scaled) [b][H][T][HD], keys transposed [b][H][HD][T], values [b][H][T][HD]
    let per = HEADS * t * HD;
    let mut q = vec![0f32; b * per];
    let mut kt = vec![0f32; b * per];
    let mut v = vec![0f32; b * per];
    // rows spread over the threads (each row's entries are its own; one thread took ~8% of the encoder)
    {
        use crate::onnx::par::SendPtr;
        let (qp, kp, vp) = (&SendPtr(q.as_mut_ptr()), &SendPtr(kt.as_mut_ptr()), &SendPtr(v.as_mut_ptr()));
        let qkv = &qkv;
        crate::onnx::par::for_ranges(rows, 8, &|r0, r1| {
            for r in r0..r1 {
                let (bb, tt) = (r / t, r % t);
                let src = &qkv[r * 3 * D..(r + 1) * 3 * D];
                for h in 0..HEADS {
                    for i in 0..HD {
                        let c = h * HD + i;
                        // row r's slots in q, kt, v: written by this range only
                        unsafe {
                            *qp.0.add(bb * per + (h * t + tt) * HD + i) = (l.bq[c] + src[c]) * l.q_scale;
                            *kp.0.add(bb * per + (h * HD + i) * t + tt) = src[D + c];
                            *vp.0.add(bb * per + (h * t + tt) * HD + i) = l.bv[c] + src[2 * D + c];
                        }
                    }
                }
            }
        });
    }
    lap(0);
    let use_i8 = int8_attention() && t < INT8_ATTN_MAX_POSITIONS;
    LAST_INT8.store(use_i8, std::sync::atomic::Ordering::Relaxed);
    let att = if use_i8 { encoder_attention_i8(&q, &kt, &v, b, t) } else { encoder_attention(&q, &kt, &v, b, t) };
    lap(1);
    let o = l.out.apply(att, rows, 0)?;
    crate::onnx::par::for_rows(x, D, |r, xr| { for c in 0..D { xr[c] += l.bo[c] + o[r * D + c]; } });
    lap(2);
    let h = l.ln2.apply(x);
    let mut f = l.fc1.apply(h, rows, 0)?;
    let n1 = l.fc1.n();
    // magi.188: bias, then Gelu 4 lanes at a time, as the decoder's MLP (ops::gelu_in_place: NEON, bit-identical
    // to the scalar Gelu written here before). The encoder has the most Gelu values of the model (positions x
    // 4 x 768 per layer) and still ran them one at a time; RTRANSLATOR_NO_GELU_NEON (setting geluNeon off)
    // gives the scalar path for an A/B of the time
    crate::onnx::par::for_rows(&mut f, n1, |_, fr| {
        for (v, &b) in fr.iter_mut().zip(&l.b1) { *v = b + *v; }
        crate::onnx::ops::gelu_in_place(fr);
    });
    let o = l.fc2.apply(f, rows, 0)?;
    crate::onnx::par::for_rows(x, D, |r, xr| { for c in 0..D { xr[c] += l.b2[c] + o[r * D + c]; } });
    lap(3);
    Ok(())
}

/// Whether the encoder's attention runs in int8 (encoder_attention_i8): on unless RTRANSLATOR_WHISPER_INT8_ATTN=0.
/// FLEURS ja test, 100 sentences, the app's input length (docs/eval/2026-12-03_whisper-int8-attention.md): CER 12.02%
/// exact, 11.96% int8 (36 outputs differ, 4.6% of their characters).
pub fn int8_attention() -> bool {
    int8_attention_env()
}

/// int8 attention only below 1,500 positions (3,000 frames: Nepali and ja+ne always, Japanese only past about 29 s).
/// Its probabilities are rounded per row without renormalising: the weights left out grow with the length (a
/// simulation: mass off by about 3% at 500 positions, 6% at 1,500; output error 4% -> 7%), and only Japanese at
/// its app lengths was checked on real speech.
pub const INT8_ATTN_MAX_POSITIONS: usize = 1500;

/// whether the last encoder run used the int8 attention (for the rt_profile line: the path taken, not the setting)
pub static LAST_INT8: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);

fn int8_attention_env() -> bool {
    static ON: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
    *ON.get_or_init(|| !matches!(std::env::var("RTRANSLATOR_WHISPER_INT8_ATTN").as_deref(), Ok("0")))
}

/// Symmetric int8 of each `len`-long row (scale = max |x| / 127), rows padded to `kp` bytes with zeros.
fn quantize_rows_i8(x: &[f32], len: usize, kp: usize) -> (Vec<i8>, Vec<f32>) {
    let rows = x.len() / len;
    let mut q = vec![0i8; rows * kp];
    let mut sc = vec![0f32; rows];
    for r in 0..rows {
        let row = &x[r * len..(r + 1) * len];
        let m = row.iter().fold(0f32, |m, v| m.max(v.abs()));
        let s = if m > 0.0 { m / 127.0 } else { 1.0 };
        sc[r] = s;
        let inv = 1.0 / s;
        for (d, v) in q[r * kp..r * kp + len].iter_mut().zip(row) { *d = (v * inv).round().clamp(-127.0, 127.0) as i8; }
    }
    (q, sc)
}

/// n rows of kp int8 (the right-hand side of int dots), packed once (on arm64 the layout SMMLA / SDOT read).
struct IntB {
    n: usize,
    kp: usize,
    #[cfg(target_arch = "aarch64")]
    pb: crate::onnx::qgemm_neon::PackedB,
    #[cfg(not(target_arch = "aarch64"))]
    data: Vec<i8>,
}

impl IntB {
    fn new(data: Vec<i8>, n: usize, kp: usize) -> IntB {
        #[cfg(target_arch = "aarch64")]
        { IntB { n, kp, pb: crate::onnx::qgemm_neon::PackedB::from_rows(&data, n, kp) } }
        #[cfg(not(target_arch = "aarch64"))]
        { IntB { n, kp, data } }
    }
    /// out[i][j] = sum_t a[i][t] * b[j][t] for m rows of kp bytes. Exact.
    fn dots(&self, a: &[i8], m: usize, out: &mut [i32]) {
        #[cfg(target_arch = "aarch64")]
        let data = {
            if crate::onnx::qgemm_neon::available() {
                unsafe { crate::onnx::qgemm_neon::dots(a, m, &self.pb, 0, self.n, out) };
                return;
            }
            |j: usize, t: usize| self.pb.at(j, t)
        };
        #[cfg(not(target_arch = "aarch64"))]
        let data = |j: usize, t: usize| self.data[j * self.kp + t];
        let (n, kp) = (self.n, self.kp);
        for i in 0..m {
            let ar = &a[i * kp..(i + 1) * kp];
            for j in 0..n {
                out[i * n + j] = ar.iter().enumerate().map(|(t, x)| *x as i32 * data(j, t) as i32).sum();
            }
        }
    }
}

/// The encoder's attention in int8 (RTRANSLATOR_WHISPER_INT8_ATTN): per head, queries and keys quantized per
/// position, scores = sq * sk * int dot (the 64-long dots on SMMLA), Softmax in f32, then the probabilities per row
/// and the values per channel quantized again for the second product. Not bit-identical to the interpreter.
fn encoder_attention_i8(q: &[f32], kt: &[f32], v: &[f32], b: usize, t: usize) -> Vec<f32> {
    let per = HEADS * t * HD;
    const ROWS: usize = 32;
    let blocks = t.div_ceil(ROWS);
    let tp = t.div_ceil(16) * 16;
    // per (batch, head): keys as rows of HD (from the transposed layout), values transposed to rows of tp
    let heads = b * HEADS;
    #[allow(clippy::type_complexity)]
    let mut packs: Vec<Option<((IntB, Vec<f32>), (IntB, Vec<f32>))>> = (0..heads).map(|_| None).collect();
    crate::onnx::par::chunks(&mut packs, 1, crate::onnx::par::threads(), |bh, slot| {
        let (bb, h) = (bh / HEADS, bh % HEADS);
        let kh = &kt[bb * per + h * HD * t..bb * per + (h + 1) * HD * t];
        let vh = &v[bb * per + h * t * HD..bb * per + (h + 1) * t * HD];
        let mut k = vec![0f32; t * HD];
        for i in 0..HD { for j in 0..t { k[j * HD + i] = kh[i * t + j]; } }
        let (k8, sk) = quantize_rows_i8(&k, HD, HD);
        let mut vt = vec![0f32; HD * t];
        for j in 0..t { for c in 0..HD { vt[c * t + j] = vh[j * HD + c]; } }
        let (v8, sv) = quantize_rows_i8(&vt, t, tp);
        slot[0] = Some(((IntB::new(k8, t, HD), sk), (IntB::new(v8, HD, tp), sv)));
    });
    let packs: Vec<((IntB, Vec<f32>), (IntB, Vec<f32>))> = packs.into_iter().map(|p| p.expect("packed")).collect();
    let mut out = vec![0f32; b * t * D];
    let op = &crate::onnx::par::SendPtr(out.as_mut_ptr());
    crate::onnx::pool::run(heads * blocks, crate::onnx::par::threads(), &|task| {
        let (bh, blk) = (task / blocks, task % blocks);
        let (bb, h) = (bh / HEADS, bh % HEADS);
        let (i0, i1) = (blk * ROWS, ((blk + 1) * ROWS).min(t));
        let m = i1 - i0;
        let qh = &q[bb * per + (h * t + i0) * HD..bb * per + (h * t + i1) * HD];
        let (q8, sq) = quantize_rows_i8(qh, HD, HD);
        let ((kb, sk), (vb, sv)) = &packs[bh];
        let mut d = vec![0i32; m * t];
        kb.dots(&q8, m, &mut d);
        let mut p = vec![0f32; m * t];
        for i in 0..m {
            for j in 0..t { p[i * t + j] = sq[i] * sk[j] * d[i * t + j] as f32; }
            crate::onnx::ops::mlas_softmax_row(&mut p[i * t..(i + 1) * t]);
        }
        let (p8, sp) = quantize_rows_i8(&p, t, tp);
        let mut o = vec![0i32; m * HD];
        vb.dots(&p8, m, &mut o);
        for i in 0..m {
            // disjoint: row (bb, i0 + i), head h's 64 columns
            let dst = unsafe { std::slice::from_raw_parts_mut(op.0.add((bb * t + i0 + i) * D + h * HD), HD) };
            for c in 0..HD { dst[c] = sp[i] * sv[c] * o[i * HD + c] as f32; }
        }
    });
    out
}

/// Bidirectional attention of every position (the encoder): per (batch, head, block of rows) task, each row's
/// scores (a 64-long fma chain per key, four keys per vector), Softmax kernel, then the values in SGEMM's K-blocks
/// (blocks of sgemm_stride_k over the keys, each a chain, added in turn): the interpreter's FusedMatMul / Softmax /
/// MatMul values without the [H, T, T] tensor.
fn encoder_attention(q: &[f32], kt: &[f32], v: &[f32], b: usize, t: usize) -> Vec<f32> {
    let per = HEADS * t * HD;
    const ROWS: usize = 16;
    let blocks = t.div_ceil(ROWS);
    let skb_qk = crate::onnx::ops::sgemm_stride_k(t, HD, false);
    let skb_pv = crate::onnx::ops::sgemm_stride_k(HD, t, false);
    let mut out = vec![0f32; b * t * D];
    let tasks = b * HEADS * blocks;
    let op = &crate::onnx::par::SendPtr(out.as_mut_ptr());
    crate::onnx::pool::run(tasks, crate::onnx::par::threads(), &|task| {
        let (bb, rest) = (task / (HEADS * blocks), task % (HEADS * blocks));
        let (h, blk) = (rest / blocks, rest % blocks);
        let qh = &q[bb * per + h * t * HD..bb * per + (h + 1) * t * HD];
        let kh = &kt[bb * per + h * HD * t..bb * per + (h + 1) * HD * t];
        let vh = &v[bb * per + h * t * HD..bb * per + (h + 1) * t * HD];
        let (i0, i1) = (blk * ROWS, ((blk + 1) * ROWS).min(t));
        // the block's rows' scores; four rows share each loaded key vector (each score's chain unchanged)
        let mut p = vec![0f32; (i1 - i0) * t];
        let mut i = i0;
        while i < i1 {
            if skb_qk >= HD && i + 4 <= i1 {
                scores4(&qh[i * HD..(i + 4) * HD], kh, t, &mut p[(i - i0) * t..(i - i0 + 4) * t]);
                i += 4;
            } else {
                let pr = &mut p[(i - i0) * t..(i - i0 + 1) * t];
                if skb_qk >= HD { scores(&qh[i * HD..(i + 1) * HD], kh, t, pr); } else { scores_blocked(&qh[i * HD..(i + 1) * HD], kh, t, skb_qk, pr); }
                i += 1;
            }
        }
        for pr in p.chunks_mut(t) { crate::onnx::ops::mlas_softmax_row(pr); }
        let mut o = [0f32; HD];
        for i in i0..i1 {
            values_blocked(&p[(i - i0) * t..(i - i0 + 1) * t], vh, skb_pv, &mut o);
            // disjoint: row (bb, i), head h's 64 columns
            let dst = unsafe { std::slice::from_raw_parts_mut(op.0.add((bb * t + i) * D + h * HD), HD) };
            dst.copy_from_slice(&o);
        }
    });
    out
}

/// scores of four query rows (q: 4 x HD) into p (4 x t): each loaded key vector feeds the four rows' chains
fn scores4(q: &[f32], kt: &[f32], t: usize, p: &mut [f32]) {
    #[allow(unused_mut)]
    let mut j = 0;
    #[cfg(target_arch = "aarch64")]
    unsafe {
        use std::arch::aarch64::*;
        while j + 4 <= t {
            let (mut c0, mut c1, mut c2, mut c3) = (vdupq_n_f32(0.0), vdupq_n_f32(0.0), vdupq_n_f32(0.0), vdupq_n_f32(0.0));
            for i in 0..HD {
                let k = vld1q_f32(kt.as_ptr().add(i * t + j));
                c0 = vfmaq_f32(c0, k, vdupq_n_f32(q[i]));
                c1 = vfmaq_f32(c1, k, vdupq_n_f32(q[HD + i]));
                c2 = vfmaq_f32(c2, k, vdupq_n_f32(q[2 * HD + i]));
                c3 = vfmaq_f32(c3, k, vdupq_n_f32(q[3 * HD + i]));
            }
            vst1q_f32(p.as_mut_ptr().add(j), c0);
            vst1q_f32(p.as_mut_ptr().add(t + j), c1);
            vst1q_f32(p.as_mut_ptr().add(2 * t + j), c2);
            vst1q_f32(p.as_mut_ptr().add(3 * t + j), c3);
            j += 4;
        }
    }
    for r in 0..4 {
        let qr = &q[r * HD..(r + 1) * HD];
        for jj in j..t {
            let mut c = 0f32;
            for (i, &qi) in qr.iter().enumerate() { c = qi.mul_add(kt[i * t + jj], c); }
            p[r * t + jj] = c;
        }
    }
}

/// scores with the 64-long chain split in K-blocks of `skb` (not reached with Whisper's sizes: one block)
fn scores_blocked(q: &[f32], kt: &[f32], t: usize, skb: usize, p: &mut [f32]) {
    for (tt, pt) in p.iter_mut().enumerate() {
        let mut c = 0f32;
        let mut k0 = 0;
        while k0 < HD {
            let mut blk = 0f32;
            for i in k0..(k0 + skb).min(HD) { blk = q[i].mul_add(kt[i * t + tt], blk); }
            c = if k0 == 0 { blk } else { c + blk };
            k0 += skb;
        }
        *pt = c;
    }
}

/// o[j] = sum over K-blocks of `skb` keys of (chain over the block of p[t] * v[t][j]), blocks added in turn
fn values_blocked(p: &[f32], v: &[f32], skb: usize, o: &mut [f32; HD]) {
    let t = p.len();
    let mut k0 = 0;
    while k0 < t {
        let k1 = (k0 + skb).min(t);
        let mut blk = [0f32; HD];
        weighted_values(&p[k0..k1], &v[k0 * HD..k1 * HD], &mut blk);
        if k0 == 0 { *o = blk; } else { for j in 0..HD { o[j] += blk[j]; } }
        k0 = k1;
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Cache initializer

/// The cache initializer (every decoder layer's cross-attention keys and values from the encoder output) as one
/// int8 product over the 24 projections (one quantization of the input, as the export's single
/// DynamicQuantizeLinear), written straight into [B, HEADS, T, HD]: no reshape / transpose per output.
pub struct NativeCacheInit {
    lin: Lin,
    /// per output (in the graph's output order): column offset in the product, bias (values only)
    outs: Vec<(usize, Option<Vec<f32>>)>,
}

impl NativeCacheInit {
    pub fn from_session(s: &Session) -> Result<NativeCacheInit, String> {
        let g = &s.model.graph;
        let gg = G { nodes: g.nodes.iter().map(|n| (n.name.as_str(), n)).collect(), init: &g.initializers };
        let producer: HashMap<&str, &Node> = g.nodes.iter().flat_map(|n| n.outputs.iter().map(move |o| (o.as_str(), n))).collect();
        let (mut ws, mut scales, mut zps, mut outs) = (Vec::new(), Vec::new(), Vec::new(), Vec::new());
        for o in &g.outputs {
            // present.N.encoder.{key,value} <- Transpose <- Reshape <- (Add bias <-)? MatMulIntegerToFloat
            let mut n = *producer.get(o.as_str()).ok_or("native whisper: cache output")?;
            let mut bias = None;
            loop {
                match n.op_type.as_str() {
                    "Transpose" | "Reshape" => { n = producer.get(n.inputs[0].as_str()).ok_or("native whisper: cache chain")?; }
                    "Add" => {
                        bias = Some(f32s(gg.init.get(&n.inputs[0]).ok_or("native whisper: cache bias")?)?);
                        n = producer.get(n.inputs[1].as_str()).ok_or("native whisper: cache chain")?;
                    }
                    "MatMulIntegerToFloat" => break,
                    other => return Err(format!("native whisper: cache initializer op {other}")),
                }
            }
            let (w, sc, zp) = (gg.init.get(&n.inputs[1]), gg.init.get(&n.inputs[3]), gg.init.get(&n.inputs[5]));
            let (Some(w), Some(sc), Some(zp)) = (w, sc, zp) else { return Err("native whisper: cache weights".into()) };
            outs.push((ws.len() * D, bias));
            ws.push(w);
            scales.push(sc);
            zps.push(zp);
        }
        if outs.is_empty() { return Err("native whisper: no cache outputs".into()); }
        Ok(NativeCacheInit { lin: Lin::new(concat_cols(&ws)?, concat_vec(&scales), concat_vec(&zps), false), outs })
    }

    pub fn run(&self, s: &Session, inputs: HashMap<String, Tensor>) -> Result<Vec<Tensor>, String> {
        let name = s.model.graph.inputs.first().ok_or("no input")?;
        // the app passes the encoder output as a shared input (onnx::with_shared_inputs), not a copy
        let x = inputs.get(name).or_else(|| crate::onnx::shared_input(name)).ok_or("native whisper: no encoder_hidden_states")?;
        if x.shape.len() != 3 || x.shape[2] != D { return Err("native whisper: cache input shape".into()); }
        let (b, t) = (x.shape[0], x.shape[1]);
        let xf = x.as_f32()?;
        // two-language recognition gives the same encoder output twice: one quantization scale over identical rows is
        // the scale of one copy, so both rows' keys and values are the first row's (computed once, copied)
        let rows_alike = b > 1 && (1..b).all(|r| xf[r * t * D..(r + 1) * t * D].iter().zip(&xf[..t * D]).all(|(p, q)| p.to_bits() == q.to_bits()));
        if rows_alike {
            let mut one = HashMap::new();
            one.insert(name.clone(), Tensor::f32(vec![1, t, D], xf[..t * D].to_vec()));
            let first = self.run(s, one)?;
            return Ok(first.into_iter().map(|o| {
                let v = o.as_f32().unwrap_or(&[]);
                Tensor::f32(vec![b, HEADS, t, HD], (0..b).flat_map(|_| v.iter().copied()).collect())
            }).collect());
        }
        let y = self.lin.apply(xf.to_vec(), b * t, 0)?;
        let n = self.lin.n();
        let mut res: Vec<Tensor> = Vec::with_capacity(self.outs.len());
        for (off, bias) in &self.outs {
            let mut v = vec![0f32; b * HEADS * t * HD];
            crate::onnx::par::for_rows(&mut v, t * HD, |bh, dst| {
                let (bb, h) = (bh / HEADS, bh % HEADS);
                for tt in 0..t {
                    let src = &y[(bb * t + tt) * n + off + h * HD..(bb * t + tt) * n + off + (h + 1) * HD];
                    let d = &mut dst[tt * HD..(tt + 1) * HD];
                    match bias {
                        Some(bv) => for i in 0..HD { d[i] = bv[h * HD + i] + src[i]; },
                        None => d.copy_from_slice(src),
                    }
                }
            });
            res.push(Tensor::f32(vec![b, HEADS, t, HD], v));
        }
        Ok(res)
    }
}
