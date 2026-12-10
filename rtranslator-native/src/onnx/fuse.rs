//! The graph rewrites onnxruntime 1.31.1 applies at EXTENDED optimisation
//! level that change arithmetic in the models RTranslator/MagiTranslator run
//! (MADLAD, HY-MT): SimplifiedLayerNormFusion, FastGeluFusion,
//! MatmulTransposeFusion and MatMulScaleFusion. NLLB and Whisper contain none
//! of these patterns (verified: their EXTENDED graphs only differ by constant
//! folding), so the pass leaves them unchanged.

use super::model::{Attr, Graph, Node};
use super::tensor::{Data, Tensor};
use std::collections::{HashMap, HashSet};

fn scalar(g: &Graph, name: &str) -> Option<f32> {
    let t: &Tensor = g.initializers.get(name)?;
    match &t.data {
        Data::F32(v) if v.len() == 1 => Some(v[0]),
        _ => None,
    }
}

struct Index {
    prod: HashMap<String, usize>,
    uses: HashMap<String, usize>,
}

fn index(g: &Graph) -> Index {
    let mut prod = HashMap::new();
    let mut uses: HashMap<String, usize> = HashMap::new();
    for (i, n) in g.nodes.iter().enumerate() {
        for o in &n.outputs {
            prod.insert(o.clone(), i);
        }
        for x in &n.inputs {
            *uses.entry(x.clone()).or_insert(0) += 1;
        }
    }
    for o in &g.outputs {
        *uses.entry(o.clone()).or_insert(0) += 100; // graph outputs must stay
    }
    Index { prod, uses }
}

fn node(op: &str, domain: &str, name: String, inputs: Vec<String>, outputs: Vec<String>, attrs: Vec<(&str, Attr)>) -> Node {
    Node {
        name,
        op_type: op.into(),
        domain: domain.into(),
        inputs,
        outputs,
        attrs: attrs.into_iter().map(|(k, v)| (k.to_string(), v)).collect(),
        const_inputs: vec![],
    }
}

/// Returns the other input of a binary node whose input `x` is given.
fn other<'a>(n: &'a Node, x: &str) -> Option<&'a str> {
    if n.inputs.len() != 2 {
        return None;
    }
    if n.inputs[0] == x {
        Some(&n.inputs[1])
    } else if n.inputs[1] == x {
        Some(&n.inputs[0])
    } else {
        None
    }
}

/// Single consumer node of value `v` (and only one use).
fn sole_consumer(g: &Graph, ix: &Index, v: &str) -> Option<usize> {
    if ix.uses.get(v).copied().unwrap_or(0) != 1 {
        return None;
    }
    g.nodes.iter().position(|n| n.inputs.iter().any(|i| i == v))
}

fn approx(a: f32, b: f32) -> bool {
    (a - b).abs() <= 1e-5 * b.abs().max(1e-3)
}

/// Pow(x,2) -> ReduceMean(-1) -> Add(eps) -> Sqrt -> Div(x,.) -> Mul(w,.)
fn fuse_rms(g: &mut Graph) -> bool {
    let ix = index(g);
    for (pi, p) in g.nodes.iter().enumerate() {
        if p.op_type != "Pow" || p.inputs.len() != 2 || scalar(g, &p.inputs[1]) != Some(2.0) {
            continue;
        }
        let x = p.inputs[0].clone();
        let chain = (|| {
            let ri = sole_consumer(g, &ix, &p.outputs[0])?;
            let r = &g.nodes[ri];
            if r.op_type != "ReduceMean" || r.attr_i("keepdims", 1) != 1 {
                return None;
            }
            let axes: Vec<i64> = match r.inputs.get(1) {
                Some(a) => match &g.initializers.get(a)?.data {
                    Data::I64(v) => v.clone(),
                    _ => return None,
                },
                None => r.attr_ints("axes")?.to_vec(),
            };
            if axes != vec![-1] {
                return None;
            }
            let ai = sole_consumer(g, &ix, &r.outputs[0])?;
            let a = &g.nodes[ai];
            let eps = if a.op_type == "Add" { scalar(g, other(a, &r.outputs[0])?)? } else { return None };
            let si = sole_consumer(g, &ix, &a.outputs[0])?;
            if g.nodes[si].op_type != "Sqrt" {
                return None;
            }
            let di = sole_consumer(g, &ix, &g.nodes[si].outputs[0])?;
            let d = &g.nodes[di];
            if d.op_type != "Div" || d.inputs[0] != x || d.inputs[1] != g.nodes[si].outputs[0] {
                return None;
            }
            let mi = sole_consumer(g, &ix, &d.outputs[0])?;
            let m = &g.nodes[mi];
            let w = other(m, &d.outputs[0])?.to_string();
            if m.op_type != "Mul" || !g.initializers.contains_key(&w) {
                return None;
            }
            Some((vec![pi, ri, ai, si, di, mi], eps, w, m.outputs[0].clone(), m.name.clone()))
        })();
        if let Some((del, eps, w, out, name)) = chain {
            let n = node("SimplifiedLayerNormalization", "", format!("{name}/SimplifiedLayerNormFusion"), vec![x, w], vec![out], vec![("epsilon", Attr::Float(eps)), ("axis", Attr::Int(-1)), ("stash_type", Attr::Int(1))]);
            replace(g, &del, n);
            return true;
        }
    }
    false
}

/// 0.5*x*(1+tanh(0.79788456*(x+0.044715*x^3))) -> FastGelu(x)
fn fuse_fast_gelu(g: &mut Graph) -> bool {
    let ix = index(g);
    for (ti, t) in g.nodes.iter().enumerate() {
        if t.op_type != "Tanh" {
            continue;
        }
        let r = (|| {
            let m2i = *ix.prod.get(&t.inputs[0])?; // Mul(add, 0.7978)
            let m2 = &g.nodes[m2i];
            if m2.op_type != "Mul" {
                return None;
            }
            let (addv, c) = if let Some(c) = scalar(g, &m2.inputs[1]) { (m2.inputs[0].clone(), c) } else { (m2.inputs[1].clone(), scalar(g, &m2.inputs[0])?) };
            if !approx(c, 0.797_884_6) {
                return None;
            }
            let adi = *ix.prod.get(&addv)?;
            let ad = &g.nodes[adi]; // Add(x, Mul(Pow(x,3), 0.044715))
            if ad.op_type != "Add" {
                return None;
            }
            for (xi, mi) in [(0usize, 1usize), (1, 0)] {
                let x = ad.inputs[xi].clone();
                let m1i = match ix.prod.get(&ad.inputs[mi]) { Some(&v) => v, None => continue };
                let m1 = &g.nodes[m1i];
                if m1.op_type != "Mul" {
                    continue;
                }
                let (powv, c1) = if let Some(c) = scalar(g, &m1.inputs[1]) { (m1.inputs[0].clone(), c) } else if let Some(c) = scalar(g, &m1.inputs[0]) { (m1.inputs[1].clone(), c) } else { continue };
                if !approx(c1, 0.044715) {
                    continue;
                }
                let pwi = match ix.prod.get(&powv) { Some(&v) => v, None => continue };
                let pw = &g.nodes[pwi];
                if pw.op_type != "Pow" || pw.inputs[0] != x || scalar(g, &pw.inputs[1]) != Some(3.0) {
                    continue;
                }
                let a1i = sole_consumer(g, &ix, &t.outputs[0])?; // Add(tanh, 1)
                let a1 = &g.nodes[a1i];
                if a1.op_type != "Add" || scalar(g, other(a1, &t.outputs[0])?) != Some(1.0) {
                    return None;
                }
                let m3i = sole_consumer(g, &ix, &a1.outputs[0])?; // Mul(Mul(x,0.5), add1)
                let m3 = &g.nodes[m3i];
                let halfv = other(m3, &a1.outputs[0])?.to_string();
                let hi = *ix.prod.get(&halfv)?;
                let h = &g.nodes[hi];
                if m3.op_type != "Mul" || h.op_type != "Mul" || other(h, &x).and_then(|c| scalar(g, c)) != Some(0.5) {
                    return None;
                }
                for v in [&pw.outputs[0], &m1.outputs[0], &ad.outputs[0], &m2.outputs[0], &h.outputs[0]] {
                    if ix.uses.get(v).copied().unwrap_or(0) != 1 {
                        return None;
                    }
                }
                return Some((vec![pwi, m1i, adi, m2i, ti, a1i, hi, m3i], x, m3.outputs[0].clone(), m3.name.clone()));
            }
            None
        })();
        if let Some((del, x, out, name)) = r {
            replace(g, &del, node("FastGelu", "com.microsoft", format!("{name}/FastGeluFusion"), vec![x], vec![out], vec![]));
            return true;
        }
    }
    false
}

/// MatMul(A, Transpose(B, swap last two)) -> FusedMatMul(transB=1); then a
/// scalar Mul/Div of a (Fused)MatMul output -> alpha.
fn fuse_matmul(g: &mut Graph) -> bool {
    let ix = index(g);
    for (mi, m) in g.nodes.iter().enumerate() {
        let is_fm = m.op_type == "FusedMatMul" && m.domain == "com.microsoft";
        if !(m.op_type == "MatMul" && m.domain.is_empty() || is_fm) || m.inputs.len() != 2 {
            continue;
        }
        // transpose fusion
        if !is_fm {
            if let Some(&ti) = ix.prod.get(&m.inputs[1]) {
                let t = &g.nodes[ti];
                if t.op_type == "Transpose" && ix.uses.get(&t.outputs[0]).copied() == Some(1) {
                    if let Some(perm) = t.attr_ints("perm") {
                        let r = perm.len();
                        let swap = r >= 2 && perm[..r - 2].iter().enumerate().all(|(i, &p)| p == i as i64) && perm[r - 2] == (r - 1) as i64 && perm[r - 1] == (r - 2) as i64;
                        if swap {
                            let n = node("FusedMatMul", "com.microsoft", format!("{}/MatmulTransposeFusion/", m.name), vec![m.inputs[0].clone(), t.inputs[0].clone()], m.outputs.clone(),
                                vec![("alpha", Attr::Float(1.0)), ("transA", Attr::Int(0)), ("transB", Attr::Int(1)), ("transBatchA", Attr::Int(0)), ("transBatchB", Attr::Int(0))]);
                            replace(g, &[ti, mi], n);
                            return true;
                        }
                    }
                }
            }
        }
        // scale fusion
        if let Some(ci) = sole_consumer(g, &ix, &m.outputs[0]) {
            let c = &g.nodes[ci];
            let s = match (c.op_type.as_str(), other(c, &m.outputs[0])) {
                ("Mul", Some(o)) => scalar(g, o),
                ("Div", Some(o)) if c.inputs[0] == m.outputs[0] => scalar(g, o).map(|v| 1.0 / v),
                _ => None,
            };
            if let Some(s) = s {
                let alpha = m.attr_f("alpha", 1.0) * s;
                let mut attrs: Vec<(&str, Attr)> = vec![("alpha", Attr::Float(alpha))];
                for k in ["transA", "transB", "transBatchA", "transBatchB"] {
                    attrs.push((k, Attr::Int(m.attr_i(k, 0))));
                }
                let n = node("FusedMatMul", "com.microsoft", format!("{}/MatMulScaleFusion/", m.name), m.inputs.clone(), c.outputs.clone(), attrs);
                replace(g, &[mi, ci], n);
                return true;
            }
        }
    }
    false
}

/// Removes `del` nodes and inserts `n` at the position of the last removed one
/// (keeps topological order: all inputs of `n` are produced before it).
fn replace(g: &mut Graph, del: &[usize], mut n: Node) {
    let pos = *del.iter().max().unwrap();
    let inits: HashSet<&String> = g.initializers.keys().collect();
    n.const_inputs = n.inputs.iter().map(|i| inits.contains(i)).collect();
    g.nodes[pos] = n;
    let mut d: Vec<usize> = del.iter().copied().filter(|&i| i != pos).collect();
    d.sort_unstable_by(|a, b| b.cmp(a));
    for i in d {
        g.nodes.remove(i);
    }
}

/// magi.242 (NEON stage 3, B): DynamicQuantizeLinear(x) -> MatMulInteger(xq, W, xz, wz) -> Cast(float) ->
/// Mul(., Mul(x_scale, w_scale)) [-> Add(., bias)] -> com.microsoft.DynamicQuantizeMatMul(x, W, w_scale, wz, bias),
/// as onnxruntime's DynamicQuantizeMatMulFusion does (quantize_dynamic writes the unfused form: Parakeet ja has
/// 217). The same arithmetic: the same quantization of x, the same integer sums, then
/// sum * (x_scale * w_scale) + bias in f32 (qgemm), so the outputs are identical; one node instead of five, no
/// int32 / f32 intermediates, and the weights packed at load (prepack) instead of at the first run.
/// Left alone: a product marked to compute only its last rows (a decoder's logits, LOGITS_LAST_ROWS).
fn fuse_quantized_matmul(g: &mut Graph) -> bool {
    let ix = index(g);
    let used = |v: &str| ix.uses.get(v).copied().unwrap_or(0);
    for (mi, m) in g.nodes.iter().enumerate() {
        if m.op_type != "MatMulInteger" || !m.domain.is_empty() || m.inputs.len() < 3 { continue; }
        if m.attrs.contains_key(super::LOGITS_LAST_ROWS) { continue; }
        let (xq, w) = (&m.inputs[0], &m.inputs[1]);
        let Some(&qi) = ix.prod.get(xq) else { continue };
        let q = &g.nodes[qi];
        if q.op_type != "DynamicQuantizeLinear" || q.outputs.len() != 3 || q.outputs[0] != *xq || m.inputs[2] != q.outputs[2] { continue; }
        // one quantization shared by several products (attention's q, k, v): each becomes its own fused node
        // (x quantized again per product: the same values); the DynamicQuantizeLinear goes with the last one
        let own_quant = used(xq) == 1 && used(&q.outputs[1]) == 1 && used(&q.outputs[2]) == 1;
        let Some(wt) = g.initializers.get(w) else { continue };
        if wt.shape.len() != 2 || !matches!(wt.data, Data::U8(_) | Data::I8(_)) { continue; }
        let ncol = wt.shape[1];
        let wz = m.inputs.get(3).cloned().unwrap_or_default();
        if !wz.is_empty() && !g.initializers.contains_key(&wz) { continue; }
        // Cast to float, then the Mul by the scale product
        let Some(ci) = sole_consumer(g, &ix, &m.outputs[0]) else { continue };
        let c = &g.nodes[ci];
        if c.op_type != "Cast" || c.attr_i("to", 0) != 1 { continue; }
        let Some(li) = sole_consumer(g, &ix, &c.outputs[0]) else { continue };
        let l = &g.nodes[li];
        if l.op_type != "Mul" || !l.domain.is_empty() { continue; }
        let Some(sv) = other(l, &c.outputs[0]) else { continue };
        // the scale product Mul(x_scale, w_scale), used here only; w_scale a constant of one value or one per column
        let Some(&si) = ix.prod.get(sv) else { continue };
        let sm = &g.nodes[si];
        if sm.op_type != "Mul" || !sm.domain.is_empty() || used(sv) != 1 { continue; }
        let Some(ws) = other(sm, &q.outputs[1]) else { continue };
        let Some(wst) = g.initializers.get(ws) else { continue };
        if !matches!(wst.data, Data::F32(_)) || !(wst.len() == 1 || (wst.shape.len() == 1 && wst.shape[0] == ncol)) { continue; }
        // an Add of a bias [N] after it joins too
        let mut del = vec![mi, si, ci, li];
        if own_quant { del.push(qi); }
        let mut bias = String::new();
        let mut out = l.outputs[0].clone();
        if let Some(ai) = sole_consumer(g, &ix, &l.outputs[0]) {
            let a = &g.nodes[ai];
            if a.op_type == "Add" && a.domain.is_empty() {
                if let Some(b) = other(a, &l.outputs[0]) {
                    if g.initializers.get(b).is_some_and(|t| matches!(t.data, Data::F32(_)) && t.shape.len() == 1 && t.shape[0] == ncol) {
                        bias = b.to_string();
                        out = a.outputs[0].clone();
                        del.push(ai);
                    }
                }
            }
        }
        let mut inputs = vec![q.inputs[0].clone(), w.clone(), ws.to_string(), wz];
        if !bias.is_empty() { inputs.push(bias); }
        let mut n = node("DynamicQuantizeMatMul", "com.microsoft", format!("{}/DynamicQuantizeMatMulFusion/", m.name), inputs, vec![out], vec![]);
        // the quantization's own marks (one scale per row: PER_POSITION) go with it
        for (k, v) in &q.attrs { n.attrs.insert(k.clone(), v.clone()); }
        replace(g, &del, n);
        return true;
    }
    false
}

/// magi.242: the rewrites of BASIC level and above that keep the arithmetic exactly (one so far)
pub fn basic(g: &mut Graph) {
    while fuse_quantized_matmul(g) {}
    // a shared quantization whose products were all fused: nothing reads it any more
    let ix = index(g);
    g.nodes.retain(|n| !(n.op_type == "DynamicQuantizeLinear" && n.outputs.iter().all(|o| ix.uses.get(o).copied().unwrap_or(0) == 0)));
}

/// Applies the EXTENDED-level rewrites until none matches.
pub fn extended(g: &mut Graph) {
    while fuse_rms(g) {}
    while fuse_fast_gelu(g) {}
    while fuse_matmul(g) {}
}
