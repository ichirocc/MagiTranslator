//! A pure-Rust ONNX interpreter covering exactly the operators used by
//! RTranslator's Whisper / NLLB models (replacing ONNX Runtime). Every
//! operator is validated node by node against onnxruntime.

pub mod model;
pub mod ops;
pub mod ops2;
pub mod par;
pub mod pool;
pub mod contrib;
pub mod fuse;
pub mod chain;
pub mod quant;
pub mod qgemm_neon;
pub mod lstm;
pub mod gru;
pub mod signal;
pub mod tensor;

use model::{Graph, Model, Node};
use std::collections::HashMap;
use tensor::Tensor;

pub struct Session {
    /// The packed copies of the model's weights live as long as the session (first field: dropped before `model`).
    _weights: quant::Weights,
    pub model: Model,
    /// The model file's name (for the per-run timing log).
    pub name: String,
    /// Built once from this session on first use by a caller that runs the model natively (the native Whisper
    /// decoder); empty otherwise.
    pub ext: std::sync::OnceLock<Option<std::sync::Arc<dyn std::any::Any + Send + Sync>>>,
    /// What a run drops after each node (dead_after), worked out at the first run.
    dead: std::sync::OnceLock<Vec<Vec<String>>>,
}

impl Session {
    pub fn new(mut model: Model, name: String) -> Session {
        gru::prepare(&mut model.graph);
        Session { _weights: quant::Weights::new(model.graph.tensors()), model, name, ext: std::sync::OnceLock::new(), dead: std::sync::OnceLock::new() }
    }

    pub fn load(path: &str) -> Result<Session, String> {
        let mut model = Model::load(path)?;
        mark_position_tables(&mut model.graph);
        mark_causal_self_attention(&mut model.graph);
        fold_reshapes_into_matmul(&mut model.graph);
        Ok(Session::new(model, file_name(path)))
    }

    /// Loads a model and applies the graph rewrites onnxruntime performs at
    /// the given optimisation level (0 = NO_OPT, 1 = BASIC, 2 = EXTENDED,
    /// 99 = ALL). Only the arithmetic-changing EXTENDED fusions are needed.
    pub fn load_with_level(path: &str, level: i32) -> Result<Session, String> { Self::load_as(path, level, false) }

    /// load_with_level for a model that nothing but this interpreter reads: its int8 weights are held in the packed
    /// form only (quant::pack_only). Parakeet's encoder: 600 MB less.
    pub fn load_packed(path: &str, level: i32) -> Result<Session, String> { Self::load_as(path, level, true) }

    fn load_as(path: &str, level: i32, packed_only: bool) -> Result<Session, String> {
        let mut model = Model::load(path)?;
        mark_position_tables(&mut model.graph);
        mark_causal_self_attention(&mut model.graph);
        if level >= 1 {
            fuse::basic(&mut model.graph);   //magi.242: exact (DynamicQuantizeMatMul fusion)
        }
        if level >= 2 {
            fuse::extended(&mut model.graph);
        }
        fold_reshapes_into_matmul(&mut model.graph);
        constants_to_initializers(&mut model.graph);
        drop_unread(&mut model.graph);
        if packed_only { pack_weights(&mut model.graph); }
        let s = Session::new(model, file_name(path));
        prepack(&s.model.graph);
        Ok(s)
    }

    pub fn input_names(&self) -> &[String] {
        &self.model.graph.inputs
    }

    pub fn output_names(&self) -> &[String] {
        &self.model.graph.outputs
    }

    /// Runs the graph. `inputs` maps input names to tensors; returns the
    /// graph outputs in order.
    pub fn run(&self, inputs: HashMap<String, Tensor>) -> Result<Vec<Tensor>, String> {
        // the base Whisper encoder / cache initializer run natively (src/whisper_native.rs: the same outputs)
        let inputs = match crate::whisper_native::try_run(self, inputs) { Ok(out) => return out, Err(inputs) => inputs };
        let mut env = inputs;
        run_nodes(&self.model.graph, &mut env, &[], Some(self.dead()))?;
        let g = &self.model.graph;
        g.outputs.iter().map(|o| env.get(o).or_else(|| g.initializers.get(o)).cloned().ok_or_else(|| format!("output {o} not produced"))).collect()
    }

    fn dead(&self) -> &[Vec<String>] { self.dead.get_or_init(|| dead_after(&self.model.graph)) }

    /// Runs the graph and returns every intermediate value (the node-by-node checks: memory grows with every node).
    pub fn run_all(&self, inputs: HashMap<String, Tensor>) -> Result<HashMap<String, Tensor>, String> { self.run_timed(inputs, None) }

    /// Runs the graph and returns its outputs by name, as the app runs its models: every other value is dropped
    /// after the last node that reads it.
    pub fn run_outputs(&self, inputs: HashMap<String, Tensor>) -> Result<HashMap<String, Tensor>, String> { self.run_timed(inputs, Some(self.dead())) }

    /// A run longer than 300 ms logs its slowest operator types (tag `rt_profile`: model, total, top 6) so a device
    /// log shows where the time goes.
    fn run_timed(&self, inputs: HashMap<String, Tensor>, dead: Option<&[Vec<String>]>) -> Result<HashMap<String, Tensor>, String> {
        let t0 = std::time::Instant::now();
        // the app runs every model through here (jni_ort): the base Whisper encoder / cache initializer run
        // natively as in run() (magi.47-48 checked only run(), so the app's encoder still went through the interpreter)
        let inputs = match crate::whisper_native::try_run(self, inputs) {
            Ok(out) => {
                let out = out?;
                let total = t0.elapsed().as_secs_f64();
                if total > 0.3 { crate::log::info("rt_profile", &format!("{} {:.0}ms threads={}: native{}", self.name, total * 1000.0, par::threads(),
                    if !self.model.graph.inputs.iter().any(|i| i == "input_features") { "" }
                    else if crate::whisper_native::LAST_INT8.load(std::sync::atomic::Ordering::Relaxed) { " (int8 attention)" } else { " (exact attention)" })); }
                return Ok(self.model.graph.outputs.iter().cloned().zip(out).collect());
            }
            Err(inputs) => inputs,
        };
        let mut env = inputs;
        let prev = RUN_PROFILE.with(|p| p.replace(Some(HashMap::new())));
        let r = run_nodes(&self.model.graph, &mut env, &[], dead);
        let prof = RUN_PROFILE.with(|p| p.replace(prev)).unwrap_or_default();
        let total = t0.elapsed().as_secs_f64();
        if total > 0.3 {
            let mut v: Vec<(String, f64)> = prof.into_iter().collect();
            v.sort_by(|a, b| b.1.partial_cmp(&a.1).unwrap_or(std::cmp::Ordering::Equal));
            let top: Vec<String> = v.iter().take(6).map(|(k, t)| format!("{k} {:.0}ms", t * 1000.0)).collect();
            crate::log::info("rt_profile", &format!("{} {:.0}ms threads={}: {}", self.name, total * 1000.0, par::threads(), top.join(", ")));
        }
        r?;
        Ok(env)
    }
}

/// Attribute set on an `Add` of a learned position table (Whisper's encoder `embed_positions.weight`,
/// [1500, d]) so that an input shorter than the table takes its first rows instead of failing to broadcast:
/// the encoder then runs over the spoken length only (whisper.cpp's audio_ctx) instead of 30 s of padding.
pub(crate) const SLICE_POSITIONS: &str = "rt_slice_positions";

/// Marks every `Add` whose second input is a constant `*embed_positions.weight` table (see SLICE_POSITIONS).
/// Inputs of the full length are unaffected.
pub fn mark_position_tables(g: &mut Graph) {
    for n in g.nodes.iter_mut() {
        if n.op_type == "Add" && n.domain.is_empty() && n.inputs.len() == 2 && n.inputs[1].ends_with("embed_positions.weight")
            && g.initializers.get(&n.inputs[1]).is_some_and(|t| t.shape.len() == 2) {
            n.attrs.insert(SLICE_POSITIONS.to_string(), model::Attr::Int(1));
        }
    }
}

/// Attribute set on the self-attention `Softmax` of a decoder with a key/value cache (inputs
/// `past_key_values.*.decoder.key`). The exported graphs have no causal mask: they were traced with one new token
/// per call. With S new tokens in one call (a forced prefix or prompt read at once) the scores are [.., S, L],
/// L = past + S, and new token i may only see the keys up to past + i; one new token is computed as before.
pub(crate) const CAUSAL_ROWS: &str = "rt_causal_rows";

/// Marks the self-attention Softmax nodes of a cached decoder (see CAUSAL_ROWS).
pub fn mark_causal_self_attention(g: &mut Graph) {
    if !g.inputs.iter().any(|i| i.starts_with("past_key_values") && i.ends_with("decoder.key")) { return; }
    let producer: HashMap<String, usize> = g.nodes.iter().enumerate().flat_map(|(i, n)| n.outputs.iter().map(move |o| (o.clone(), i))).collect();
    // whether a value is computed from a past decoder key within a few nodes (self-attention scores; the
    // cross-attention ones come from the encoder keys). By the graph, not by node names: the fine-tuned Nepali
    // export names its nodes /Softmax, /MatMul_14, ..
    let from_decoder_key = |start: &str| -> bool {
        let mut todo = vec![(start.to_string(), 0usize)];
        let mut seen = std::collections::HashSet::new();
        while let Some((v, d)) = todo.pop() {
            if v.starts_with("past_key_values") && v.ends_with("decoder.key") { return true; }
            if d >= 8 || !seen.insert(v.clone()) { continue; }
            if let Some(&p) = producer.get(&v) {
                if g.nodes[p].op_type == "Softmax" { continue; }
                for i in &g.nodes[p].inputs { if !i.is_empty() { todo.push((i.clone(), d + 1)); } }
            }
        }
        false
    };
    let causal: Vec<bool> = g.nodes.iter().map(|n| n.op_type == "Softmax" && n.domain.is_empty()
        && (n.name.contains("/self_attn/") || n.inputs.first().is_some_and(|i| from_decoder_key(i)))).collect();
    // the integer projection that makes `logits` (MatMulInteger -> Cast -> Mul -> logits in the Nepali export)
    let mut logits_mm = None;
    if let Some(&p) = producer.get("logits") {
        let mut todo = vec![(p, 0usize)];
        while let Some((i, d)) = todo.pop() {
            if g.nodes[i].op_type == "MatMulInteger" { logits_mm = Some(i); break; }
            if d >= 3 || !matches!(g.nodes[i].op_type.as_str(), "Mul" | "Cast" | "Add") { continue; }
            for v in &g.nodes[i].inputs { if let Some(&q) = producer.get(v) { todo.push((q, d + 1)); } }
        }
    }
    for (k, n) in g.nodes.iter_mut().enumerate() {
        if causal[k] {
            n.attrs.insert(CAUSAL_ROWS.to_string(), model::Attr::Int(1));
        }
        if matches!(n.op_type.as_str(), "DynamicQuantizeLinear" | "DynamicQuantizeMatMul" | "MatMul" | "FusedMatMul") {
            n.attrs.insert(PER_POSITION.to_string(), model::Attr::Int(1));
        }
        if (n.op_type == "DynamicQuantizeMatMul" && n.outputs.iter().any(|o| o == "logits")) || logits_mm == Some(k) {
            n.attrs.insert(LOGITS_LAST_ROWS.to_string(), model::Attr::Int(1));
        }
    }
}

/// Attribute set on the dynamic quantizations of a cached decoder (see CAUSAL_ROWS): each row (token) of the
/// activation gets its own scale and zero point (per-token quantization: ZeroQuant, LLM.int8()). One scale for
/// the whole [batch, S, d] activation let one token's range coarsen the others: S new tokens read at once were
/// off by up to 16 in the logits, and in the two-language batch (ja row + ne row of the same audio) each row's
/// result depended on the other ("Quantamination", 2026: dynamic quantization leaks across the batch; the ne row
/// chose another token at 7 of 13 steps, examples/whisper_batch_coupling.rs). Every row is now computed as it
/// would be alone. The MatMulIntegerToFloat that reads such a quantization takes the scales as one per row. On a
/// float MatMul it keeps each row's K-blocking that of a single row (several rows took SGEMM's K-blocks where one
/// row took one fma chain: 7e-8 apart, amplified by the next quantization).
pub(crate) const PER_POSITION: &str = "rt_per_position";

/// Attribute set on the projection that makes a cached decoder's `logits`: when the run's inputs include
/// LAST_ROWS_INPUT (an int64 N), only the last N rows of each batch row's logits are computed, the others are 0.
/// A forced prefix read at once needs the logits of its last few positions only; the vocabulary projection
/// (51,865 x 768 for Whisper) of every prompt token cost more than the rest of the call. Rows are quantized on
/// their own (PER_POSITION), so the rows computed are exactly those of the full product.
pub(crate) const LOGITS_LAST_ROWS: &str = "rt_logits_last_rows";
pub const LAST_ROWS_INPUT: &str = "rt_logits_last_rows";

/// Attributes of a MatMul / FusedMatMul that reads its A (B) through a folded Reshape: 1, or 2 for allowzero;
/// the requested shape is the node's input 2 (3).
pub(crate) const VIEW_A: &str = "rt_view_a";
pub(crate) const VIEW_B: &str = "rt_view_b";

/// Folds a Reshape whose result only feeds MatMul / FusedMatMul into them: they read the Reshape's input in place
/// with the reshaped shape. A Reshape copied its whole input: Whisper's decoder reshapes the encoder keys and values
/// (an input, [1, 12, T, 64]) for its cross-attention on every token, 24 copies of 1.5 MB (10 s of audio) to 4.4 MB
/// (30 s) a token. The values computed are the same (the MatMul reads the same floats in the same order; B keeps
/// its "computed, not constant" kind, which decides the sgemm blocking).
pub fn fold_reshapes_into_matmul(g: &mut Graph) {
    let outputs: std::collections::HashSet<String> = g.outputs.iter().cloned().collect();
    let mut users: HashMap<String, Vec<usize>> = HashMap::new();
    for (i, n) in g.nodes.iter().enumerate() {
        for x in &n.inputs { if !x.is_empty() { users.entry(x.clone()).or_default().push(i); } }
    }
    let is_mm = |n: &model::Node| (n.op_type == "MatMul" && n.domain.is_empty()) || (n.op_type == "FusedMatMul" && n.domain == "com.microsoft");
    let mut drop = vec![false; g.nodes.len()];
    for r in 0..g.nodes.len() {
        let rn = &g.nodes[r];
        if rn.op_type != "Reshape" || !rn.domain.is_empty() || rn.inputs.len() != 2 || rn.outputs.len() != 1 { continue; }
        let (src, shp, out) = (rn.inputs[0].clone(), rn.inputs[1].clone(), rn.outputs[0].clone());
        if src.is_empty() || shp.is_empty() || outputs.contains(&out) { continue; }
        let flag = if rn.attr_i("allowzero", 0) != 0 { 2 } else { 1 };
        let Some(us) = users.get(&out) else { continue };
        // every user a matmul taking it as A or B (at most once each), with no folded input there yet
        let ok = us.iter().all(|&c| {
            let n = &g.nodes[c];
            if !is_mm(n) || n.inputs.iter().filter(|x| **x == out).count() != 1 { return false; }
            let p = if n.inputs[0] == out { 0 } else if n.inputs.get(1) == Some(&out) { 1 } else { return false };
            n.inputs.len() == 2 || (n.inputs.len() == 4 && n.inputs[2 + p].is_empty())
        });
        if !ok { continue; }
        for &c in us {
            let n = &mut g.nodes[c];
            let p = if n.inputs[0] == out { 0 } else { 1 };
            n.inputs[p] = src.clone();
            n.inputs.resize(4, String::new());
            n.inputs[2 + p] = shp.clone();
            n.attrs.insert((if p == 0 { VIEW_A } else { VIEW_B }).to_string(), model::Attr::Int(flag));
            n.const_inputs.resize(4, false);
            n.const_inputs[p] = false;   // the Reshape's result was computed: keep its kind (sgemm blocking)
        }
        drop[r] = true;
    }
    let mut i = 0;
    g.nodes.retain(|_| { let keep = !drop[i]; i += 1; keep });
}

static PROFILE: std::sync::Mutex<std::collections::BTreeMap<String, f64>> = std::sync::Mutex::new(std::collections::BTreeMap::new());

fn profile_enabled() -> bool {
    static P: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
    *P.get_or_init(|| std::env::var("RT_PROFILE").is_ok())
}

/// The Constant nodes of the graph become initializers: a node copied its value at every run (Parakeet's encoder,
/// Pixel 10 Pro XL: about 40 of 350 ms). RTRANSLATOR_KEEP_CONSTANTS leaves them (to compare).
fn constants_to_initializers(g: &mut Graph) {
    if std::env::var_os("RTRANSLATOR_KEEP_CONSTANTS").is_some() { return; }
    let nodes = std::mem::take(&mut g.nodes);
    for n in nodes {
        let free = n.op_type == "Constant" && n.outputs.len() == 1 && !g.initializers.contains_key(&n.outputs[0])
            && !g.inputs.contains(&n.outputs[0]) && !g.outputs.contains(&n.outputs[0]);
        match free.then(|| ops::run_node(&n, &[], &[])) {
            Some(Ok(mut v)) if v.len() == 1 => { g.initializers.insert(n.outputs[0].clone(), v.pop().expect("one value")); }
            _ => g.nodes.push(n),
        }
    }
}

/// Drops the weights nothing reads after the rewrites (a fused convolution reads a transposed copy of its weight:
/// 72 MB of Parakeet's encoder were held twice).
fn drop_unread(g: &mut Graph) {
    let read: std::collections::HashSet<String> = g.reads().iter().map(|x| x.to_string()).collect();
    g.initializers.retain(|k, _| read.contains(k));
}

/// quant::pack_only for every weight that is read as the B of DynamicQuantizeMatMul nodes and nowhere else.
fn pack_weights(g: &mut Graph) {
    if std::env::var_os("RTRANSLATOR_NO_PREPACK").is_some() { return; }
    let bs: Vec<&str> = g.nodes.iter().filter(|n| n.op_type == "DynamicQuantizeMatMul").filter_map(|n| n.inputs.get(1)).map(|x| x.as_str()).collect();
    let mut other: HashMap<&str, isize> = HashMap::new();   // how often it is read as anything else
    for x in g.reads() { *other.entry(x).or_default() += 1; }
    for b in &bs { *other.entry(b).or_default() -= 1; }
    let names: std::collections::HashSet<String> = bs.iter().filter(|b| other[*b] == 0).map(|b| b.to_string()).collect();
    let ts: Vec<std::sync::Mutex<&mut Tensor>> = g.initializers.iter_mut().filter(|(k, _)| names.contains(*k)).map(|(_, t)| std::sync::Mutex::new(t)).collect();
    pool::run(ts.len(), par::threads(), &|i| par::serial(|| quant::pack_only(&mut ts[i].lock().unwrap_or_else(|e| e.into_inner()))));
}

/// Packs every constant integer weight of the graph at load, in parallel on the resident pool
/// (RTRANSLATOR_NO_PREPACK leaves it to the first run).
fn prepack(g: &model::Graph) {
    if std::env::var_os("RTRANSLATOR_NO_PREPACK").is_some() { return; }
    let bs: Vec<&tensor::Tensor> = g.nodes.iter()
        .filter(|n| n.op_type == "DynamicQuantizeMatMul" || n.op_type == "MatMulIntegerToFloat")
        .filter_map(|n| n.inputs.get(1).and_then(|b| g.initializers.get(b)))
        .collect();
    pool::run(bs.len(), par::threads(), &|i| par::serial(|| quant::prepack(bs[i])));
}

/// Per-operator accumulated seconds (when RT_PROFILE is set).
pub fn profile_report() -> Vec<(String, f64)> {
    let mut v: Vec<(String, f64)> = PROFILE.lock().unwrap_or_else(|e| e.into_inner()).iter().map(|(k, v)| (k.clone(), *v)).collect();
    v.sort_by(|a, b| b.1.total_cmp(&a.1));
    v
}

fn file_name(path: &str) -> String { std::path::Path::new(path).file_name().map_or_else(|| path.to_string(), |n| n.to_string_lossy().into_owned()) }

thread_local! {
    /// Per-run seconds by operator type (Session::run_all's timing log).
    static RUN_PROFILE: std::cell::RefCell<Option<HashMap<String, f64>>> = const { std::cell::RefCell::new(None) };
}

thread_local! {
    static CANCEL: std::cell::Cell<*const std::sync::atomic::AtomicBool> = const { std::cell::Cell::new(std::ptr::null()) };
}

/// Runs `f` with a terminate flag (ORT's RunOptions.setTerminate): checked before every node; once set,
/// the run fails with ORT's message "Exiting due to terminate flag being set to true.".
pub fn with_terminate_flag<T>(flag: Option<&std::sync::atomic::AtomicBool>, f: impl FnOnce() -> T) -> T {
    // restored by a guard, also when f panics: a JNI call that catches the panic keeps using this thread,
    // and a pointer to the caller's flag must not outlive it
    struct Restore(*const std::sync::atomic::AtomicBool);
    impl Drop for Restore { fn drop(&mut self) { let p = self.0; CANCEL.with(|c| c.set(p)); } }
    let _restore = Restore(CANCEL.with(|c| c.replace(flag.map_or(std::ptr::null(), |r| r as *const _))));
    f()
}

pub(crate) fn terminated() -> bool {
    CANCEL.with(|c| { let p = c.get(); !p.is_null() && unsafe { (*p).load(std::sync::atomic::Ordering::Relaxed) } })
}

thread_local! {
    /// Inputs shared without a copy during one run on this thread (with_shared_inputs).
    static SHARED: std::cell::Cell<*const HashMap<String, std::sync::Arc<Tensor>>> = const { std::cell::Cell::new(std::ptr::null()) };
}

/// Runs `f` with `inputs` visible to the graph by name, without copying them (a JNI run whose inputs are a
/// previous run's native outputs: Whisper's encoder keys/values, 110 MB, were cloned on every decoder step).
pub fn with_shared_inputs<T>(inputs: &HashMap<String, std::sync::Arc<Tensor>>, f: impl FnOnce() -> T) -> T {
    struct Restore(*const HashMap<String, std::sync::Arc<Tensor>>);
    impl Drop for Restore { fn drop(&mut self) { let p = self.0; SHARED.with(|c| c.set(p)); } }
    let _restore = Restore(SHARED.with(|c| c.replace(inputs as *const _)));
    f()
}

/// A shared input of the current run on this thread (valid while with_shared_inputs runs).
pub(crate) fn shared_input<'a>(name: &str) -> Option<&'a Tensor> {
    let p = SHARED.with(|c| c.get());
    if p.is_null() { return None; }
    // the map outlives the run: with_shared_inputs holds it and restores the pointer on return or panic
    unsafe { (*p).get(name).map(|a| &**a) }
}

/// Executes `graph` in node order (ONNX graphs are topologically sorted).
/// `outer` gives read access to the enclosing scope for subgraphs.
/// Values are looked up in `env`, then the graph's initializers (never
/// copied), then the enclosing scopes `outer` (innermost first).
pub fn run_graph(graph: &Graph, env: &mut HashMap<String, Tensor>, outer: &[&HashMap<String, Tensor>]) -> Result<(), String> {
    run_nodes(graph, env, outer, None)
}

/// For each node, the values that nothing reads after it (its own unread results too), never an output of the graph.
/// Without this every intermediate result stayed until the end of the run: Parakeet's encoder held 166 MB per second
/// of audio (29 s, the longest part the app recognises at once: 6 GB).
fn dead_after(g: &Graph) -> Vec<Vec<String>> {
    let mut last: HashMap<&str, usize> = HashMap::new();
    for (i, n) in g.nodes.iter().enumerate() {
        for x in n.outputs.iter().map(|x| x.as_str()).chain(n.reads()) { last.insert(x, i); }
    }
    let mut dead = vec![Vec::new(); g.nodes.len()];
    for (x, i) in last {
        if !x.is_empty() && !g.initializers.contains_key(x) && !g.outputs.iter().any(|o| o == x) { dead[i].push(x.to_string()); }
    }
    dead
}

/// A Reshape, Squeeze, Unsqueeze, Flatten or Identity whose data input is a value of this run that nothing reads
/// after it: the name of that value and the output's shape, so the buffer is handed over instead of copied
/// (Parakeet's encoder copied ~300 such tensors of up to 2 MB per recognition; on a Pixel 10 they took 27 ms).
fn handed_over(node: &Node, ins: &[Option<&Tensor>], env: &HashMap<String, Tensor>, dead: Option<&[String]>) -> Option<Result<(String, Vec<usize>), String>> {
    let x = node.inputs.first()?;
    if node.outputs.len() != 1 || node.outputs[0].is_empty() || !dead?.contains(x) || !env.contains_key(x) { return None; }
    if node.inputs.iter().filter(|i| *i == x).count() != 1 { return None; }
    // the value read must be the one in env (env is looked up first, so it is)
    Some(ops::view_shape(node, ins)?.map(|s| (x.clone(), s)))
}

/// run_graph, dropping the values `dead[i]` after node i.
fn run_nodes(graph: &Graph, env: &mut HashMap<String, Tensor>, outer: &[&HashMap<String, Tensor>], dead: Option<&[Vec<String>]>) -> Result<(), String> {
    for (idx, node) in graph.nodes.iter().enumerate() {
        if terminated() {
            return Err("Exiting due to terminate flag being set to true.".into());
        }
        let mut ins: Vec<Option<&Tensor>> = Vec::with_capacity(node.inputs.len());
        for name in &node.inputs {
            if name.is_empty() {
                ins.push(None);
            } else {
                let t = env.get(name).or_else(|| graph.initializers.get(name)).or_else(|| outer.iter().find_map(|o| o.get(name))).or_else(|| shared_input(name));
                ins.push(Some(t.ok_or_else(|| format!("{} ({}): missing input {name}", node.name, node.op_type))?));
            }
        }
        let t0 = profile_enabled().then(std::time::Instant::now);
        let tr = std::time::Instant::now();
        // RT_PROFILE=shape: per operator type and the shape of its second input (which weight matrix)
        // RT_PROFILE=inputs: per operator type and the shapes of all its inputs (which element-wise op)
        let key = t0.map(|_| match std::env::var("RT_PROFILE").as_deref() {
            Ok("shape") => format!("{} {:?}", node.op_type, ins.get(1).and_then(|t| t.map(|t| t.shape.clone())).unwrap_or_default()),
            Ok("inputs") => format!("{} {:?}", node.op_type, ins.iter().map(|t| t.map(|t| t.shape.clone()).unwrap_or_default()).collect::<Vec<_>>()),
            _ => node.op_type.clone(),
        });
        let outs = match handed_over(node, &ins, env, dead.map(|d| &d[idx][..])) {
            Some(Ok((x, shape))) => {
                drop(ins);
                let mut t = env.remove(&x).expect("a value of this run");
                t.shape = shape;
                vec![t]
            }
            Some(Err(e)) => return Err(format!("{} ({}): {e}", node.name, node.op_type)),
            None => {
                let mut scope: Vec<&HashMap<String, Tensor>> = vec![&*env, &graph.initializers];
                scope.extend_from_slice(outer);
                ops::run_node(node, &ins, &scope).map_err(|e| format!("{} ({}): {e}", node.name, node.op_type))?
            }
        };
        RUN_PROFILE.with(|p| if let Some(m) = p.borrow_mut().as_mut() { *m.entry(node.op_type.clone()).or_insert(0.0) += tr.elapsed().as_secs_f64(); });
        if let (Some(t0), Some(key)) = (t0, key) {
            *PROFILE.lock().unwrap_or_else(|e| e.into_inner()).entry(key).or_insert(0.0) += t0.elapsed().as_secs_f64();
        }
        for (name, t) in node.outputs.iter().zip(outs) {
            if !name.is_empty() {
                env.insert(name.clone(), t);
            }
        }
        if let Some(d) = dead { for x in &d[idx] { env.remove(x); } }
    }
    Ok(())
}

#[cfg(test)]
mod cancel_tests {
    #[test]
    fn terminate_flag_cleared_after_panic() {
        let r = std::panic::catch_unwind(|| {
            let flag = std::sync::atomic::AtomicBool::new(true);
            super::with_terminate_flag(Some(&flag), || panic!("x"))
        });
        assert!(r.is_err());
        // the flag above is gone: no pointer to it may remain
        assert!(!super::terminated(), "a panic left the terminate flag pointer set");
        assert!(super::CANCEL.with(|c| c.get().is_null()));
    }
}

#[cfg(test)]
mod dead_value_tests {
    use super::model::{Attr, Graph, Model, Node};
    use super::tensor::{Data, Tensor};
    use std::collections::HashMap;

    fn node(op: &str, ins: &[&str], outs: &[&str]) -> Node {
        let v = |x: &[&str]| x.iter().map(|s| s.to_string()).collect::<Vec<_>>();
        Node { name: outs[0].into(), op_type: op.into(), domain: String::new(), inputs: v(ins), outputs: v(outs), attrs: HashMap::new(), const_inputs: vec![] }
    }

    /// only the outputs are left, with the values of a run that keeps everything; `b` is read by a branch only,
    /// `s` and `z` by nothing, `c` is an output that a later node reads too
    #[test]
    fn run_keeps_the_outputs_only() {
        let mut cond = node("If", &["yes"], &["c"]);
        for b in ["then_branch", "else_branch"] {
            cond.attrs.insert(b.into(), Attr::Graph(Box::new(Graph { nodes: vec![node("Relu", &["b"], &["i"])], outputs: vec!["i".into()], ..Graph::default() })));
        }
        let graph = Graph {
            nodes: vec![node("Relu", &["x"], &["a"]), node("Identity", &["a"], &["b"]), cond, node("DynamicQuantizeLinear", &["c"], &["q", "s", "z"]), node("Identity", &["q"], &["out"])],
            initializers: HashMap::from([("yes".to_string(), Tensor { shape: vec![], data: Data::Bool(vec![true]) })]),
            inputs: vec!["x".into()],
            outputs: vec!["out".into(), "c".into()],
        };
        let s = super::Session::new(Model { graph, opsets: HashMap::new() }, "test".into());
        let x = || HashMap::from([("x".to_string(), Tensor::f32(vec![3], vec![-1.0, 0.5, 2.0]))]);
        let all = s.run_all(x()).unwrap();
        assert_eq!(all.len(), 8);
        let out = s.run_outputs(x()).unwrap();
        assert_eq!(out.len(), 2);
        assert!(out["out"] == all["out"] && out["c"] == all["c"]);
        assert_eq!(s.run(x()).unwrap(), vec![all["out"].clone(), all["c"].clone()]);
    }

    /// a Reshape / Unsqueeze / Flatten / Squeeze / Identity takes over the buffer of a value read last by it, and copies
    /// one read again later (`a` by the Add) or kept as an output (`f`): the same values as a run that keeps everything
    #[test]
    fn views_hand_over_only_dead_values() {
        let i64s = |v: Vec<i64>| Tensor { shape: vec![v.len()], data: Data::I64(v) };
        let mut flat = node("Flatten", &["c"], &["d"]);
        flat.attrs.insert("axis".into(), Attr::Int(1));
        let graph = Graph {
            nodes: vec![node("Relu", &["x"], &["a"]), node("Reshape", &["a", "shp"], &["b"]), node("Unsqueeze", &["b", "ax"], &["c"]), flat,
                node("Squeeze", &["d"], &["e"]), node("Identity", &["e"], &["f"]), node("Reshape", &["f", "back"], &["g"]), node("Add", &["g", "a"], &["out"])],
            initializers: HashMap::from([("shp".to_string(), i64s(vec![2, -1])), ("ax".to_string(), i64s(vec![0])), ("back".to_string(), i64s(vec![6]))]),
            inputs: vec!["x".into()],
            outputs: vec!["out".into(), "f".into()],
        };
        let s = super::Session::new(Model { graph, opsets: HashMap::new() }, "test".into());
        let x = || HashMap::from([("x".to_string(), Tensor::f32(vec![6], vec![-1.0, 0.5, 2.0, 3.0, -4.0, 5.0]))]);
        let all = s.run_all(x()).unwrap();
        assert_eq!(all["c"].shape, vec![1, 2, 3]);
        assert_eq!(all["d"].shape, vec![1, 6]);
        assert_eq!(all["e"].shape, vec![6]);
        let out = s.run_outputs(x()).unwrap();
        assert!(out["out"] == all["out"] && out["f"] == all["f"]);
        assert_eq!(out["out"].as_f32().unwrap(), &[0.0, 1.0, 4.0, 6.0, 0.0, 10.0]);
    }
}
