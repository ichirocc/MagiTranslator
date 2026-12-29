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

/// magi.246 (NEON stage 3, B for the convolutions): a 1x1 ConvInteger of quantize_dynamic's form,
/// Transpose(h, [0,2,1]) -> DynamicQuantizeLinear -> ConvInteger(W [Co,Ci,1]) -> Cast -> Mul(x_scale*w_scale)
/// [-> Add(Reshape(bias))], is the product h · Wᵀ: DynamicQuantizeMatMul(h, Wᵀ, w_scale, wz, bias) and a Transpose
/// back to [1, Co, T]. The quantization of h equals that of its transpose (the same values), the integer sums and
/// the f32 epilogue are the same: identical outputs (Parakeet's 48 pointwise convolutions; fingerprint checked).
fn fuse_quantized_conv1x1(g: &mut Graph) -> bool {
    let Some((del, n, back, front, inits)) = plan_quantized_conv1x1(g) else { return false };
    for (k, v) in inits { g.initializers.insert(k, v); }
    let pos = *del.iter().max().unwrap();
    replace(g, &del, n);
    let at = pos - del.iter().filter(|&&d| d < pos).count();   //the fused node's index
    let mut back = back;
    back.const_inputs = vec![false];
    g.nodes.insert(at + 1, back);
    if let Some(mut f) = front {   //the activation turned to [1, T, Ci] first (its producer comes before)
        f.const_inputs = vec![false];
        g.nodes.insert(at, f);
    }
    true
}

#[allow(clippy::type_complexity)]
fn plan_quantized_conv1x1(g: &Graph) -> Option<(Vec<usize>, Node, Node, Option<Node>, Vec<(String, Tensor)>)> {
    let ix = index(g);
    let used = |v: &str| ix.uses.get(v).copied().unwrap_or(0);
    for (mi, m) in g.nodes.iter().enumerate() {
        if m.op_type != "ConvInteger" || !m.domain.is_empty() || m.inputs.len() < 3 { continue; }
        if m.attr_i("group", 1) != 1 { continue; }
        if m.attr_ints("strides").is_some_and(|v| v.iter().any(|&s| s != 1))
            || m.attr_ints("dilations").is_some_and(|v| v.iter().any(|&s| s != 1))
            || m.attr_ints("pads").is_some_and(|v| v.iter().any(|&s| s != 0))
            || m.attr_s("auto_pad").is_some_and(|a| a != b"NOTSET") { continue; }
        let Some(wt) = g.initializers.get(&m.inputs[1]) else { continue };
        if wt.shape.len() != 3 || wt.shape[2] != 1 { continue; }
        let (co, ci) = (wt.shape[0], wt.shape[1]);
        let xq = &m.inputs[0];
        let Some(&qi) = ix.prod.get(xq) else { continue };
        let q = &g.nodes[qi];
        if q.op_type != "DynamicQuantizeLinear" || q.outputs.len() != 3 || q.outputs[0] != *xq || m.inputs[2] != q.outputs[2] { continue; }
        let own_quant = used(xq) == 1 && used(&q.outputs[1]) == 1 && used(&q.outputs[2]) == 1;
        // its input: the [1, T, Ci] activation transposed to [1, Ci, T] (pointwise_conv1), else [1, Ci, T] made by
        // another node (pointwise_conv2, after the depthwise convolution): transposed here first
        let tq = ix.prod.get(&q.inputs[0]).map(|&ti| (ti, &g.nodes[ti])).filter(|(_, t)| t.op_type == "Transpose" && t.attr_ints("perm") == Some(&[0, 2, 1][..]));
        let mut front: Option<Node> = None;
        let h = match tq {
            Some((_, t)) => t.inputs[0].clone(),
            None => {
                let hn = format!("{}/rt_rows_in", q.inputs[0]);
                front = Some(node("Transpose", "", format!("{}/ConvAsDynamicQuantizeMatMul/front", m.name), vec![q.inputs[0].clone()], vec![hn.clone()], vec![("perm", Attr::Ints(vec![0, 2, 1]))]));
                hn
            }
        };
        let wz = m.inputs.get(3).cloned().unwrap_or_default();
        if !wz.is_empty() && !g.initializers.get(&wz).is_some_and(|z| z.len() == 1 || z.len() == co) { continue; }
        let Some(ci_) = sole_consumer(g, &ix, &m.outputs[0]) else { continue };
        let c = &g.nodes[ci_];
        if c.op_type != "Cast" || c.attr_i("to", 0) != 1 { continue; }
        let Some(li) = sole_consumer(g, &ix, &c.outputs[0]) else { continue };
        let l = &g.nodes[li];
        if l.op_type != "Mul" || !l.domain.is_empty() { continue; }
        let Some(sv) = other(l, &c.outputs[0]) else { continue };
        let Some(&si) = ix.prod.get(sv) else { continue };
        let sm = &g.nodes[si];
        if sm.op_type != "Mul" || !sm.domain.is_empty() || used(sv) != 1 { continue; }
        let Some(ws) = other(sm, &q.outputs[1]) else { continue };
        let Some(wst) = g.initializers.get(ws) else { continue };
        let Data::F32(wsv) = &wst.data else { continue };
        if !(wsv.len() == 1 || wsv.len() == co) { continue; }
        // a bias: Add(., Reshape(bias [Co], shape)) or Add(., bias of Co values)
        let mut del = vec![mi, si, ci_, li];
        let mut bias: Option<Vec<f32>> = None;
        let mut out = l.outputs[0].clone();
        if let Some(ai) = sole_consumer(g, &ix, &l.outputs[0]) {
            let a = &g.nodes[ai];
            if a.op_type == "Add" && a.domain.is_empty() {
                if let Some(b) = other(a, &l.outputs[0]) {
                    let direct = g.initializers.get(b);
                    let via = ix.prod.get(b).map(|&ri| &g.nodes[ri]).filter(|r| r.op_type == "Reshape" && used(b) == 1)
                        .and_then(|r| g.initializers.get(&r.inputs[0]).map(|t| (t, ix.prod[b])));
                    let src = direct.map(|t| (t, None)).or(via.map(|(t, ri)| (t, Some(ri))));
                    if let Some((bt, ri)) = src {
                        if let Data::F32(bv) = &bt.data {
                            if bv.len() == co {
                                bias = Some(bv.clone());
                                out = a.outputs[0].clone();
                                del.push(ai);
                                if let Some(ri) = ri { del.push(ri); }
                            }
                        }
                    }
                }
            }
        }
        if own_quant { del.push(qi); if let Some((ti, t)) = tq { if used(&t.outputs[0]) == 1 { del.push(ti); } } }
        // new constants: Wᵀ [Ci, Co], the scale as one or Co values, the bias [Co]
        let base = m.inputs[1].clone();
        let wt_name = format!("{base}/rt_transposed");
        let wt_t = match &wt.data {
            Data::I8(v) => Tensor { shape: vec![ci, co], data: Data::I8((0..ci * co).map(|k| v[(k % co) * ci + k / co]).collect()) },
            Data::U8(v) => Tensor { shape: vec![ci, co], data: Data::U8((0..ci * co).map(|k| v[(k % co) * ci + k / co]).collect()) },
            _ => continue,
        };
        let ws_name = format!("{base}/rt_scale");
        let ws_t = Tensor::f32(if wsv.len() == 1 { vec![] } else { vec![co] }, wsv.clone());
        let mut inputs = vec![h, wt_name.clone(), ws_name.clone(), wz];
        let mut inits = vec![(wt_name, wt_t), (ws_name, ws_t)];
        let bias_name = format!("{base}/rt_bias");
        if let Some(b) = bias { inits.push((bias_name.clone(), Tensor::f32(vec![co], b))); inputs.push(bias_name); }
        let mid = format!("{out}/rt_rows");
        let mut n = node("DynamicQuantizeMatMul", "com.microsoft", format!("{}/ConvAsDynamicQuantizeMatMul/", m.name), inputs, vec![mid.clone()], vec![]);
        for (k, v) in &q.attrs { n.attrs.insert(k.clone(), v.clone()); }
        let back = node("Transpose", "", format!("{}/ConvAsDynamicQuantizeMatMul/back", m.name), vec![mid], vec![out], vec![("perm", Attr::Ints(vec![0, 2, 1]))]);
        // both where the last removed node was (all their inputs are produced before it)
        return Some((del, n, back, front, inits));
    }
    None
}

/// Sigmoid(x) -> Mul(x, .) as com.microsoft.QuickGelu(x, alpha 1): x * logistic(x * 1), the same product of the
/// same two values (Parakeet's encoder: the Swish of every feed-forward and convolution block). One pass over the
/// data instead of two, and no sigmoid tensor in between.
fn fuse_silu(g: &mut Graph) -> bool {
    let ix = index(g);
    for (si, s) in g.nodes.iter().enumerate() {
        if s.op_type != "Sigmoid" || !s.domain.is_empty() || s.inputs.len() != 1 || s.outputs.len() != 1 { continue; }
        let Some(mi) = sole_consumer(g, &ix, &s.outputs[0]) else { continue };
        let m = &g.nodes[mi];
        if m.op_type != "Mul" || !m.domain.is_empty() || other(m, &s.outputs[0]) != Some(s.inputs[0].as_str()) { continue; }
        let n = node("QuickGelu", "com.microsoft", format!("{}/rt_silu", m.name), vec![s.inputs[0].clone()], m.outputs.clone(), vec![("alpha", Attr::Float(1.0))]);
        replace(g, &[si, mi], n);
        return true;
    }
    false
}

/// A one-value float constant: an initializer, or the value of a Constant node.
fn scalar_any(g: &Graph, ix: &Index, name: &str) -> Option<f32> {
    if let Some(v) = scalar(g, name) { return Some(v); }
    let n = &g.nodes[*ix.prod.get(name)?];
    if n.op_type != "Constant" || !n.domain.is_empty() { return None; }
    match n.attrs.get("value") {
        Some(Attr::Tensor(Tensor { data: Data::F32(v), .. })) if v.len() == 1 => Some(v[0]),
        _ => None,
    }
}

/// Zipformer's Swoosh activations as the exporter spells them, eleven operators each walking the whole tensor
/// (Pixel 10 Pro XL: a third of VietASR's encoder time on tensors of 8.6 MB):
///   t = x - c0; out = ((Max(c1, t) + Log(c3 + Exp(Neg(Abs(c2 - t))))) - x * c4) - c5
/// become one rt.Swoosh node: the same steps per value in the same order, in one pass.
fn fuse_swoosh(g: &mut Graph) -> bool {
    let ix = index(g);
    let plain = |n: &Node, op: &str, ins: usize| n.op_type == op && n.domain.is_empty() && n.inputs.len() == ins && n.outputs.len() == 1;
    // the node making `v`, when it is an `op` whose value is read once
    let made_by = |v: &str, op: &str, ins: usize| -> Option<usize> {
        let i = *ix.prod.get(v)?;
        (plain(&g.nodes[i], op, ins) && ix.uses.get(v).copied() == Some(1)).then_some(i)
    };
    // (constant, the other input) of a two-input node, the constant on either side
    let with_const = |n: &Node| -> Option<(f32, String)> {
        if let Some(c) = scalar_any(g, &ix, &n.inputs[0]) { return Some((c, n.inputs[1].clone())); }
        scalar_any(g, &ix, &n.inputs[1]).map(|c| (c, n.inputs[0].clone()))
    };
    for (li, l) in g.nodes.iter().enumerate() {
        if !plain(l, "Log", 1) { continue; }
        let m = (|| {
            let ai = made_by(&l.inputs[0], "Add", 2)?;
            let (c3, e) = with_const(&g.nodes[ai])?;
            let ei = made_by(&e, "Exp", 1)?;
            let ni = made_by(&g.nodes[ei].inputs[0], "Neg", 1)?;
            let bi = made_by(&g.nodes[ni].inputs[0], "Abs", 1)?;
            let ui = made_by(&g.nodes[bi].inputs[0], "Sub", 2)?;
            let u = &g.nodes[ui];
            let c2 = scalar_any(g, &ix, &u.inputs[0])?;
            // t: read by that Sub and by the Max, nothing else
            let t = &u.inputs[1];
            let ti = *ix.prod.get(t)?;
            let tn = &g.nodes[ti];
            if !plain(tn, "Sub", 2) || ix.uses.get(t).copied() != Some(2) { return None; }
            let c0 = scalar_any(g, &ix, &tn.inputs[1])?;
            let x = tn.inputs[0].clone();
            let mi = g.nodes.iter().position(|n| plain(n, "Max", 2) && n.inputs.iter().any(|i| i == t))?;
            // the constant first, as swoosh() takes the larger (the order decides between 0.0 and -0.0)
            let c1 = scalar_any(g, &ix, &g.nodes[mi].inputs[0])?;
            if &g.nodes[mi].inputs[1] != t || ix.uses.get(&g.nodes[mi].outputs[0]).copied() != Some(1) { return None; }
            // y = max + log
            let yi = sole_consumer(g, &ix, &l.outputs[0])?;
            let y = &g.nodes[yi];
            if !plain(y, "Add", 2) || other(y, &l.outputs[0]) != Some(g.nodes[mi].outputs[0].as_str()) { return None; }
            // z = y - x * c4
            let zi = sole_consumer(g, &ix, &y.outputs[0])?;
            let z = &g.nodes[zi];
            if !plain(z, "Sub", 2) || z.inputs[0] != y.outputs[0] { return None; }
            let pi = made_by(&z.inputs[1], "Mul", 2)?;
            let (c4, px) = with_const(&g.nodes[pi])?;
            if px != x { return None; }
            // out = z - c5
            let oi = sole_consumer(g, &ix, &z.outputs[0])?;
            let o = &g.nodes[oi];
            if !plain(o, "Sub", 2) || o.inputs[0] != z.outputs[0] { return None; }
            let c5 = scalar_any(g, &ix, &o.inputs[1])?;
            let n = node("Swoosh", "rt", format!("{}/rt_swoosh", o.name), vec![x], o.outputs.clone(),
                [c0, c1, c2, c3, c4, c5].iter().zip(["c0", "c1", "c2", "c3", "c4", "c5"]).map(|(c, k)| (k, Attr::Float(*c))).collect());
            Some((vec![ti, mi, ui, bi, ni, ei, ai, li, yi, pi, zi, oi], n))
        })();
        if let Some((del, n)) = m {
            replace(g, &del, n);
            return true;
        }
    }
    false
}

/// The other spelling of a Swoosh in the same models (the encoder layers), nine operators:
///   t = x - c0; l = Cast(Log(Exp(t) + c3)); out = (Where(l == inf, t, l) - x * c4) - c5
/// as one rt.Swoosh node of form 1.
fn fuse_swoosh_where(g: &mut Graph) -> bool {
    let ix = index(g);
    let plain = |n: &Node, op: &str, ins: usize| n.op_type == op && n.domain.is_empty() && n.inputs.len() == ins && n.outputs.len() == 1;
    let made_by = |v: &str, op: &str, ins: usize| -> Option<usize> {
        let i = *ix.prod.get(v)?;
        (plain(&g.nodes[i], op, ins) && ix.uses.get(v).copied() == Some(1)).then_some(i)
    };
    let with_const = |n: &Node| -> Option<(f32, String)> {
        if let Some(c) = scalar_any(g, &ix, &n.inputs[0]) { return Some((c, n.inputs[1].clone())); }
        scalar_any(g, &ix, &n.inputs[1]).map(|c| (c, n.inputs[0].clone()))
    };
    for (li, l) in g.nodes.iter().enumerate() {
        if !plain(l, "Log", 1) { continue; }
        let m = (|| {
            let ai = made_by(&l.inputs[0], "Add", 2)?;
            let (c3, e) = with_const(&g.nodes[ai])?;
            let ei = made_by(&e, "Exp", 1)?;
            // t: read by the Exp and by the Where, nothing else
            let t = &g.nodes[ei].inputs[0];
            let ti = *ix.prod.get(t)?;
            let tn = &g.nodes[ti];
            if !plain(tn, "Sub", 2) || ix.uses.get(t).copied() != Some(2) { return None; }
            let c0 = scalar_any(g, &ix, &tn.inputs[1])?;
            let x = tn.inputs[0].clone();
            // the Cast to float of a float: read by the Equal and by the Where
            let ci = sole_consumer(g, &ix, &l.outputs[0])?;
            let c = &g.nodes[ci];
            if !plain(c, "Cast", 1) || c.attr_i("to", 0) != 1 || ix.uses.get(&c.outputs[0]).copied() != Some(2) { return None; }
            let lc = &c.outputs[0];
            let qi = g.nodes.iter().position(|n| plain(n, "Equal", 2) && &n.inputs[0] == lc)?;
            if scalar_any(g, &ix, &g.nodes[qi].inputs[1]) != Some(f32::INFINITY) { return None; }
            let wi = sole_consumer(g, &ix, &g.nodes[qi].outputs[0])?;
            let w = &g.nodes[wi];
            if !plain(w, "Where", 3) || &w.inputs[1] != t || &w.inputs[2] != lc { return None; }
            let zi = sole_consumer(g, &ix, &w.outputs[0])?;
            let z = &g.nodes[zi];
            if !plain(z, "Sub", 2) || z.inputs[0] != w.outputs[0] { return None; }
            let pi = made_by(&z.inputs[1], "Mul", 2)?;
            let (c4, px) = with_const(&g.nodes[pi])?;
            if px != x { return None; }
            let oi = sole_consumer(g, &ix, &z.outputs[0])?;
            let o = &g.nodes[oi];
            if !plain(o, "Sub", 2) || o.inputs[0] != z.outputs[0] { return None; }
            let c5 = scalar_any(g, &ix, &o.inputs[1])?;
            let mut attrs: Vec<(&str, Attr)> = [c0, c3, c4, c5].iter().zip(["c0", "c3", "c4", "c5"]).map(|(c, k)| (k, Attr::Float(*c))).collect();
            attrs.push(("form", Attr::Int(1)));
            let n = node("Swoosh", "rt", format!("{}/rt_swoosh", o.name), vec![x], o.outputs.clone(), attrs);
            Some((vec![ti, ei, ai, li, ci, qi, wi, pi, zi, oi], n))
        })();
        if let Some((del, n)) = m {
            replace(g, &del, n);
            return true;
        }
    }
    false
}

/// Operators whose output is a float tensor: a Mul / Add on it starts a float chain (ONNX gives both sides one type)
const FLOAT_OUT: &[&str] = &["DynamicQuantizeMatMul", "MatMulIntegerToFloat", "QuickGelu", "LayerNormalization", "SkipLayerNormalization",
    "MatMul", "FusedMatMul", "Softmax", "Conv", "Sigmoid", "Tanh", "ElementwiseChain"];

/// One step of a chain on value `cur`: (code, operand inputs, Expand node absorbed), or None when `n` does not continue it
fn chain_step(g: &Graph, ix: &Index, n: &Node, cur: &str) -> Option<(i64, Vec<String>, Option<usize>)> {
    use super::chain::*;
    if !n.domain.is_empty() || !n.attrs.is_empty() || n.outputs.len() != 1 { return None; }
    let code = match n.op_type.as_str() { "Mul" => MUL, "Add" => ADD, "Sub" => SUB, "Div" => DIV, "Relu" => RELU, _ => return None };
    if code == RELU { return (n.inputs.len() == 1).then(|| (RELU, vec![], None)); }
    if n.inputs.len() != 2 || n.inputs[0] == n.inputs[1] { return None; }
    // Sub and Div only with the chain on the left
    if (code == SUB || code == DIV) && n.inputs[0] != cur { return None; }
    let o = other(n, cur)?;
    // an operand made by Expand for this node alone: its data and target, broadcast in the pass
    if let Some(&ei) = ix.prod.get(o) {
        let e = &g.nodes[ei];
        if e.op_type == "Expand" && e.domain.is_empty() && e.inputs.len() == 2 && ix.uses.get(o).copied() == Some(1) {
            return Some((code + EXPANDED, e.inputs.clone(), Some(ei)));
        }
    }
    Some((code, vec![o.to_string()], None))
}

/// A Cast to float, or a Mul / Add / Sub / Div / Relu on a float tensor, and the element-wise operators each the sole
/// reader of the one before: one rt.ElementwiseChain node (two steps or more, or one that takes an Expand in). The same
/// arithmetic in the same order.
fn fuse_elementwise_chain(g: &mut Graph) -> bool {
    let ix = index(g);
    for (si, s) in g.nodes.iter().enumerate() {
        if !s.domain.is_empty() || s.outputs.len() != 1 { continue; }
        let (_start, mut steps, mut ins, mut del, cast) = if s.op_type == "Cast" && s.inputs.len() == 1 && s.attr_i("to", 0) == 1
            && ix.prod.get(&s.inputs[0]).is_some_and(|&p| matches!(g.nodes[p].op_type.as_str(), "ConvInteger" | "MatMulInteger")) {
            // integers of a quantized product (int32)
            (s.inputs[0].clone(), vec![], vec![s.inputs[0].clone()], vec![si], 1)
        } else {
            // the input made by a float operator, then this node as the first step
            let Some(x) = s.inputs.iter().find(|i| ix.prod.get(*i).is_some_and(|&p| FLOAT_OUT.contains(&g.nodes[p].op_type.as_str()))) else { continue };
            let Some((code, o, e)) = chain_step(g, &ix, s, x) else { continue };
            let mut ins = vec![x.clone()];
            ins.extend(o);
            let mut del = vec![si];
            del.extend(e);
            (x.clone(), vec![code], ins, del, 0)
        };
        let mut cur = s.outputs[0].clone();
        while let Some(ci) = sole_consumer(g, &ix, &cur) {
            let Some((code, o, e)) = chain_step(g, &ix, &g.nodes[ci], &cur) else { break };
            steps.push(code);
            ins.extend(o);
            del.push(ci);
            del.extend(e);
            cur = g.nodes[ci].outputs[0].clone();
        }
        // one step is worth it when it takes an Expand in (the mask Mul before a quantization: no tensor expanded)
        let absorbed = steps.iter().any(|&c| c >= super::chain::EXPANDED);
        if (steps.len() + cast < 2 && !absorbed) || (cast == 1 && steps.is_empty()) { continue; }
        let mut attrs = vec![("steps", Attr::Ints(steps))];
        if cast == 1 { attrs.push(("cast", Attr::Int(1))); }
        let last = *del.iter().filter(|&&d| g.nodes[d].outputs[0] == cur).next().unwrap();
        let n = node("ElementwiseChain", "rt", format!("{}/rt_chain", g.nodes[last].name), ins, vec![cur], attrs);
        replace(g, &del, n);
        return true;
    }
    false
}

/// magi.242: the rewrites of BASIC level and above that keep the arithmetic exactly
pub fn basic(g: &mut Graph) {
    while fuse_silu(g) {}
    while fuse_quantized_matmul(g) {}
    while fuse_quantized_conv1x1(g) {}   //magi.246
    // a shared quantization whose products were all fused: nothing reads it any more
    let ix = index(g);
    g.nodes.retain(|n| !(n.op_type == "DynamicQuantizeLinear" && n.outputs.iter().all(|o| ix.uses.get(o).copied().unwrap_or(0) == 0)));
    // before the chains: a chain would take the last two steps of a Swoosh
    if std::env::var_os("RTRANSLATOR_NO_SWOOSH").is_none() { while fuse_swoosh(g) {} while fuse_swoosh_where(g) {} }
    if std::env::var_os("RTRANSLATOR_NO_CHAIN").is_none() { while fuse_elementwise_chain(g) {} }
}

/// Applies the EXTENDED-level rewrites until none matches.
pub fn extended(g: &mut Graph) {
    while fuse_rms(g) {}
    while fuse_fast_gelu(g) {}
    while fuse_matmul(g) {}
}

#[cfg(test)]
mod silu_tests {
    use super::super::model::{Graph, Model, Node};
    use super::super::tensor::Tensor;
    use std::collections::HashMap;

    fn node(op: &str, ins: &[&str], outs: &[&str]) -> Node {
        let v = |x: &[&str]| x.iter().map(|s| s.to_string()).collect::<Vec<_>>();
        Node { name: outs[0].into(), op_type: op.into(), domain: String::new(), inputs: v(ins), outputs: v(outs), attrs: HashMap::new(), const_inputs: vec![] }
    }

    /// Sigmoid -> Mul(x, .) becomes one QuickGelu with the same bits; a Mul by another value stays
    #[test]
    fn silu_fused_with_the_same_values() {
        let graph = || Graph {
            nodes: vec![node("Sigmoid", &["x"], &["s"]), node("Mul", &["s", "x"], &["y"]), node("Sigmoid", &["y"], &["t"]), node("Mul", &["x", "t"], &["out"])],
            initializers: HashMap::new(),
            inputs: vec!["x".into()],
            outputs: vec!["out".into()],
        };
        let mut g = graph();
        super::basic(&mut g);
        assert_eq!(g.nodes.len(), 3, "{:?}", g.nodes.iter().map(|n| &n.op_type).collect::<Vec<_>>());
        assert_eq!(g.nodes[0].op_type, "QuickGelu");
        let x: Vec<f32> = (0..50000).map(|i| (i as f32 - 25000.0) / 1000.0).collect();
        let run = |g: Graph| super::super::Session::new(Model { graph: g, opsets: HashMap::new() }, "t".into())
            .run(HashMap::from([("x".to_string(), Tensor::f32(vec![1, 50000], x.clone()))])).unwrap().remove(0);
        let (a, b) = (run(g), run(graph()));
        assert!(a.as_f32().unwrap().iter().zip(b.as_f32().unwrap()).all(|(p, q)| p.to_bits() == q.to_bits()));
    }
}

#[cfg(test)]
mod chain_tests {
    use super::super::model::{Attr, Graph, Model, Node};
    use super::super::tensor::{Data, Tensor};
    use std::collections::HashMap;

    fn node(op: &str, ins: &[&str], outs: &[&str]) -> Node {
        let v = |x: &[&str]| x.iter().map(|s| s.to_string()).collect::<Vec<_>>();
        Node { name: outs[0].into(), op_type: op.into(), domain: String::new(), inputs: v(ins), outputs: v(outs), attrs: HashMap::new(), const_inputs: vec![] }
    }

    /// ConvInteger -> Cast -> Mul(scale) -> Add(bias per channel) -> Mul(Expand(mask)) -> Relu -> Sub -> Div: one
    /// ElementwiseChain with the same bits; a value read twice ends the chain
    #[test]
    fn chain_fused_with_the_same_values() {
        let (c, h, w) = (5usize, 7usize, 9usize);
        let mut cast = node("Cast", &["q"], &["f"]);
        cast.attrs.insert("to".into(), Attr::Int(1));
        let graph = || Graph {
            nodes: vec![
                node("ConvInteger", &["xq", "wq"], &["q"]),
                cast.clone(),
                node("Mul", &["f", "s"], &["m"]),
                node("Add", &["bias", "m"], &["a"]),
                node("Expand", &["mask", "shp"], &["me"]),
                node("Mul", &["a", "me"], &["am"]),
                node("Relu", &["am"], &["r"]),
                node("Sub", &["r", "s"], &["d"]),
                node("Div", &["d", "s"], &["y"]),
                node("Add", &["y", "y"], &["out"]),
            ],
            initializers: HashMap::new(),
            inputs: vec!["xq".into(), "wq".into(), "s".into(), "bias".into(), "mask".into(), "shp".into()],
            outputs: vec!["out".into()],
        };
        let mut g = graph();
        super::basic(&mut g);
        let ops: Vec<&str> = g.nodes.iter().map(|n| n.op_type.as_str()).collect();
        assert_eq!(ops, ["ConvInteger", "ElementwiseChain", "Add"], "{ops:?}");
        let mut seed = 3u32;
        let mut rnd = move || { seed = seed.wrapping_mul(1103515245).wrapping_add(12345); (seed >> 9) as f32 / 4194304.0 - 1.0 };
        let feeds = || {
            let mut f = HashMap::new();
            f.insert("xq".to_string(), Tensor { shape: vec![1, 1, h + 2, w + 2], data: Data::U8((0..(h + 2) * (w + 2)).map(|i| (i * 37 % 251) as u8).collect()) });
            f.insert("wq".to_string(), Tensor { shape: vec![c, 1, 3, 3], data: Data::U8((0..c * 9).map(|i| (i * 53 % 241) as u8).collect()) });
            f
        };
        let mut f1 = feeds();
        f1.insert("s".into(), Tensor::f32(vec![], vec![0.0371]));
        f1.insert("bias".into(), Tensor::f32(vec![1, c, 1, 1], (0..c).map(|_| rnd()).collect()));
        f1.insert("mask".into(), Tensor::f32(vec![1, 1, h, w], (0..h * w).map(|i| (i % 3 != 0) as u8 as f32).collect()));
        f1.insert("shp".into(), Tensor { shape: vec![4], data: Data::I64(vec![1, c as i64, h as i64, w as i64]) });
        let run = |g: Graph| super::super::Session::new(Model { graph: g, opsets: HashMap::new() }, "t".into()).run(f1.clone()).unwrap().remove(0);
        let (a, b) = (run(g), run(graph()));
        assert_eq!(a.shape, b.shape);
        assert!(a.as_f32().unwrap().iter().zip(b.as_f32().unwrap()).all(|(p, q)| p.to_bits() == q.to_bits()));
    }
}

#[cfg(test)]
mod swoosh_tests {
    use super::super::model::{Graph, Model, Node};
    use super::super::tensor::Tensor;
    use std::collections::HashMap;

    fn node(op: &str, ins: &[&str], outs: &[&str]) -> Node {
        let v = |x: &[&str]| x.iter().map(|s| s.to_string()).collect::<Vec<_>>();
        Node { name: outs[0].into(), op_type: op.into(), domain: String::new(), inputs: v(ins), outputs: v(outs), attrs: HashMap::new(), const_inputs: vec![] }
    }

    /// the eleven operators of a Swoosh become one node with the same bits, also for 0.0 / -0.0 at the Max, large
    /// values, infinities, NaN and the last values (which Log takes another way); a second reader of a value in
    /// between keeps the operators
    #[test]
    fn swoosh_fused_with_the_same_values() {
        let graph = |extra: bool| {
            let mut nodes = vec![
                node("Sub", &["x", "c0"], &["t"]),
                node("Max", &["c1", "t"], &["m"]),
                node("Sub", &["c2", "t"], &["u"]),
                node("Abs", &["u"], &["a"]),
                node("Neg", &["a"], &["n"]),
                node("Exp", &["n"], &["e"]),
                node("Add", &["c3", "e"], &["s"]),
                node("Log", &["s"], &["l"]),
                node("Add", &["m", "l"], &["y"]),
                node("Mul", &["x", "c4"], &["p"]),
                node("Sub", &["y", "p"], &["z"]),
                node("Sub", &["z", "c5"], &["out"]),
            ];
            let mut outputs = vec!["out".to_string()];
            if extra { nodes.push(node("Neg", &["y"], &["other"])); outputs.push("other".into()); }
            let c = |v: f32| Tensor::f32(vec![], vec![v]);
            Graph { nodes, outputs, inputs: vec!["x".into()],
                initializers: [("c0", 4.0), ("c1", 0.0), ("c2", 0.0), ("c3", 1.0), ("c4", 0.08), ("c5", 0.035)].into_iter().map(|(k, v)| (k.to_string(), c(v))).collect() }
        };
        let mut g = graph(false);
        super::basic(&mut g);
        assert_eq!(g.nodes.iter().map(|n| n.op_type.as_str()).collect::<Vec<_>>(), ["Swoosh"]);
        // the other spelling
        let graph1 = || {
            let mut cast = node("Cast", &["l"], &["lc"]);
            cast.attrs.insert("to".into(), super::Attr::Int(1));
            let nodes = vec![
                node("Sub", &["x", "c0"], &["t"]),
                node("Exp", &["t"], &["e"]),
                node("Add", &["e", "c3"], &["s"]),
                node("Log", &["s"], &["l"]),
                cast,
                node("Equal", &["lc", "inf"], &["q"]),
                node("Where", &["q", "t", "lc"], &["w"]),
                node("Mul", &["x", "c4"], &["p"]),
                node("Sub", &["w", "p"], &["z"]),
                node("Sub", &["z", "c5"], &["out"]),
            ];
            let c = |v: f32| Tensor::f32(vec![], vec![v]);
            Graph { nodes, outputs: vec!["out".to_string()], inputs: vec!["x".into()],
                initializers: [("c0", 1.0), ("c3", 1.0), ("c4", 0.08), ("c5", 0.313261687), ("inf", f32::INFINITY)].into_iter().map(|(k, v)| (k.to_string(), c(v))).collect() }
        };
        let mut g1 = graph1();
        super::basic(&mut g1);
        assert_eq!(g1.nodes.iter().map(|n| n.op_type.as_str()).collect::<Vec<_>>(), ["Swoosh"]);
        let mut kept = graph(true);
        super::basic(&mut kept);
        assert!(kept.nodes.iter().all(|n| n.op_type != "Swoosh"));
        let mut seed = 5u32;
        let mut rnd = move || { seed = seed.wrapping_mul(1103515245).wrapping_add(12345); (seed >> 9) as f32 / 4194304.0 - 1.0 };
        let mut x: Vec<f32> = (0..3 * 7 * 11 + 3).map(|i| rnd() * [1.0, 8.0, 40.0, 300.0][i % 4]).collect();
        x.extend([4.0, -4.0, 0.0, -0.0, f32::INFINITY, f32::NEG_INFINITY, f32::NAN, 1e-30, 3.9999998, 4.0000005, 90.0]);
        let feeds: HashMap<String, Tensor> = [("x".to_string(), Tensor::f32(vec![x.len()], x))].into_iter().collect();
        let run = |g: Graph| super::super::Session::new(Model { graph: g, opsets: HashMap::new() }, "t".into()).run(feeds.clone()).unwrap().remove(0);
        for (a, b) in [(run(g), run(graph(false))), (run(g1), run(graph1()))] {
            assert_eq!(a.shape, b.shape);
            for (i, (p, q)) in a.as_f32().unwrap().iter().zip(b.as_f32().unwrap()).enumerate() { assert_eq!(p.to_bits(), q.to_bits(), "value {i}: {p} {q}"); }
        }
    }
}
