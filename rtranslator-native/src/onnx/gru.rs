//! ONNX GRU (forward, reverse or both; sigmoid and tanh; no clip) and Gemm.

use super::model::{Attr, Graph, Node};
use super::ops2::{mlas_logistic, mlas_tanh};
use super::tensor::{Data, Tensor};
use std::borrow::Cow;
use std::collections::HashMap;

type R = Result<Vec<Tensor>, String>;

/// Outputs worked out together: the weights of WIDE rows lie side by side ("panels"), input by input.
const WIDE: usize = 32;
/// Attribute of a Gemm or GRU whose weights `prepare` has turned into panels.
const PANELS: &str = "rt_panels";

/// `rows` rows of `k` weights as panels; the last panel is filled up with zeros.
fn panels(w: &[f32], rows: usize, k: usize) -> Vec<f32> {
    let mut out = vec![0f32; rows.div_ceil(WIDE) * WIDE * k];
    for (j, row) in w.chunks_exact(k.max(1)).take(rows).enumerate() {
        let panel = &mut out[j / WIDE * WIDE * k..];
        for (i, &v) in row.iter().enumerate() { panel[i * WIDE + j % WIDE] = v; }
    }
    out
}

/// One panel times one input row: a chain of fused multiply-adds per output.
#[cfg(target_arch = "aarch64")]
fn times(panel: &[f32], x: &[f32]) -> [f32; WIDE] {
    use std::arch::aarch64::*;
    assert!(panel.len() >= x.len() * WIDE);
    let mut out = [0f32; WIDE];
    // SAFETY: the reads stay within x.len() * WIDE weights (asserted above), the writes within WIDE values
    unsafe {
        let mut sum = [vdupq_n_f32(0.0); WIDE / 4];
        for (i, &v) in x.iter().enumerate() {
            let w = panel.as_ptr().add(i * WIDE);
            for (n, s) in sum.iter_mut().enumerate() { *s = vfmaq_n_f32(*s, vld1q_f32(w.add(4 * n)), v); }
        }
        for (n, s) in sum.iter().enumerate() { vst1q_f32(out.as_mut_ptr().add(4 * n), *s); }
    }
    out
}

#[cfg(not(target_arch = "aarch64"))]
fn times(panel: &[f32], x: &[f32]) -> [f32; WIDE] {
    // one instruction where the build has it (a call of the library would be far slower)
    let add = |s: &mut [f32; 8], w: &[f32], v: f32| {
        for (s, w) in s.iter_mut().zip(w) { *s = if cfg!(target_feature = "fma") { v.mul_add(*w, *s) } else { v * w + *s }; }
    };
    let (mut a, mut b, mut c, mut d) = ([0f32; 8], [0f32; 8], [0f32; 8], [0f32; 8]);
    for (w, &v) in panel.chunks_exact(WIDE).zip(x) {
        add(&mut a, &w[..8], v);
        add(&mut b, &w[8..16], v);
        add(&mut c, &w[16..24], v);
        add(&mut d, &w[24..], v);
    }
    let mut out = [0f32; WIDE];
    for (o, s) in out.chunks_exact_mut(8).zip([a, b, c, d]) { o.copy_from_slice(&s); }
    out
}

/// out = weights (as panels) times x.
fn multiply(w: &[f32], x: &[f32], out: &mut [f32]) {
    for (o, panel) in out.chunks_mut(WIDE).zip(w.chunks_exact((WIDE * x.len()).max(1))) { o.copy_from_slice(&times(panel, x)[..o.len()]); }
}

/// Turns the fixed weights of the graph's Gemm and GRU nodes into panels, once for all runs. Weights which another
/// node reads as well stay as they are.
pub fn prepare(g: &mut Graph) {
    let mut reads: HashMap<String, usize> = HashMap::new();
    for x in g.reads() { *reads.entry(x.to_string()).or_default() += 1; }
    for n in &mut g.nodes {
        let own = |name: &String| reads.get(name) == Some(&1);
        let names: Vec<String> = match n.op_type.as_str() {
            "Gemm" if n.attr_i("transB", 0) != 0 => n.inputs.iter().skip(1).take(1).cloned().collect(),
            "GRU" => n.inputs.iter().skip(1).take(2).cloned().collect(),
            _ => continue,
        };
        let fits = |t: &Tensor| t.as_f32().is_ok() && t.shape.len() == if n.op_type == "GRU" { 3 } else { 2 };
        if names.is_empty() || !names.iter().all(|x| own(x) && g.initializers.get(x).is_some_and(fits)) { continue; }
        for x in &names {
            let t = g.initializers.get_mut(x).expect("looked up above");
            let turned = match (t.as_f32(), &t.shape[..]) {
                (Ok(v), &[rows, k]) => panels(v, rows, k),
                (Ok(v), &[dirs, rows, k]) => gate_panels(v, dirs, rows / 3, k),
                _ => continue,
            };
            t.data = Data::F32(turned.into());
        }
        n.attrs.insert(PANELS.to_string(), Attr::Int(1));
    }
}

/// The panels of the three gates of each direction, one gate after another.
fn gate_panels(w: &[f32], dirs: usize, hs: usize, k: usize) -> Vec<f32> {
    (0..dirs * 3).flat_map(|g| panels(&w[g * hs * k..(g + 1) * hs * k], hs, k)).collect()
}

pub fn gru(node: &Node, ins: &[Option<&Tensor>]) -> R {
    let get = |i: usize| ins.get(i).copied().flatten();
    let x = get(0).ok_or("GRU: missing X")?;
    let w = get(1).ok_or("GRU: missing W")?;
    let r = get(2).ok_or("GRU: missing R")?;
    if node.attr_i("layout", 0) != 0 { return Err("GRU: layout 1 not supported".into()); }
    if get(4).is_some() { return Err("GRU: sequence_lens not supported".into()); }
    if x.shape.len() != 3 { return Err(format!("GRU: X has {} dimensions", x.shape.len())); }
    let hs = node.attr_i("hidden_size", 0) as usize;
    let after = node.attr_i("linear_before_reset", 0) != 0;
    let reversed: &[bool] = match node.attr_s("direction") {
        None | Some(b"forward") => &[false],
        Some(b"reverse") => &[true],
        Some(b"bidirectional") => &[false, true],
        Some(d) => return Err(format!("GRU: direction {}", String::from_utf8_lossy(d))),
    };
    let dirs = reversed.len();
    let (seq, batch, isz) = (x.shape[0], x.shape[1], x.shape[2]);
    let (xv, wv, rv) = (x.as_f32()?, w.as_f32()?, r.as_f32()?);
    let bias = get(3).map(|b| b.as_f32()).transpose()?;
    let ready = node.attr_i(PANELS, 0) != 0;
    if w.shape != [dirs, 3 * hs, isz] || r.shape != [dirs, 3 * hs, hs] || bias.is_some_and(|b| b.len() != dirs * 6 * hs) {
        return Err("GRU: weights of an unexpected size".into());
    }
    let turned = |v, k| if ready { Cow::Borrowed(v) } else { Cow::Owned(gate_panels(v, dirs, hs, k)) };
    let (wp, rp) = (turned(wv, isz), turned(rv, hs));
    let wide = hs.div_ceil(WIDE) * WIDE;
    let mut h = match get(5) { Some(t) => t.as_f32()?.to_vec(), None => vec![0.0; dirs * batch * hs] };
    if h.len() != dirs * batch * hs { return Err("GRU: initial_h of an unexpected size".into()); }
    let mut y = vec![0f32; seq * dirs * batch * hs];
    // per gate: what the input gives, what the state gives
    let (mut fx, mut fh) = ([vec![0f32; hs], vec![0f32; hs], vec![0f32; hs]], vec![0f32; hs]);
    for (d, &back) in reversed.iter().enumerate() {
        // the gates in the order of the file: update (z), reset (r), new state
        let gate = |g: usize| (&wp[(d * 3 + g) * wide * isz..][..wide * isz], &rp[(d * 3 + g) * wide * hs..][..wide * hs]);
        let b = |g: usize| bias.map(|b| &b[(d * 6 + g) * hs..][..hs]);
        let add = |to: &mut [f32], v: Option<&[f32]>| if let Some(v) = v { for (t, v) in to.iter_mut().zip(v) { *t += v; } };
        for step in 0..seq {
            let t = if back { seq - 1 - step } else { step };
            for n in 0..batch {
                let xr = &xv[(t * batch + n) * isz..(t * batch + n + 1) * isz];
                let state = &mut h[(d * batch + n) * hs..(d * batch + n + 1) * hs];
                for (g, f) in fx.iter_mut().enumerate() {
                    multiply(gate(g).0, xr, f);
                    add(f, b(g));
                }
                let [z, reset, new] = &mut fx;
                for (g, f) in [&mut *z, &mut *reset].into_iter().enumerate() {
                    multiply(gate(g).1, state, &mut fh);
                    add(&mut fh, b(3 + g));
                    for (v, h) in f.iter_mut().zip(&fh) { *v = mlas_logistic(*v + h); }
                }
                if after {
                    multiply(gate(2).1, state, &mut fh);
                    add(&mut fh, b(5));
                    for (h, r) in fh.iter_mut().zip(reset.iter()) { *h *= r; }
                } else {
                    for (r, s) in reset.iter_mut().zip(state.iter()) { *r *= s; }
                    multiply(gate(2).1, reset, &mut fh);
                    add(&mut fh, b(5));
                }
                for (v, h) in new.iter_mut().zip(&fh) { *v = mlas_tanh(*v + h); }
                for (s, (z, v)) in state.iter_mut().zip(z.iter().zip(new.iter())) { *s = (1.0 - z) * v + z * *s; }
                y[((t * dirs + d) * batch + n) * hs..][..hs].copy_from_slice(state);
            }
        }
    }
    Ok(vec![Tensor::f32(vec![seq, dirs, batch, hs], y), Tensor::f32(vec![dirs, batch, hs], h)])
}

/// alpha * A * B + beta * C for matrices.
pub fn gemm(node: &Node, ins: &[Option<&Tensor>]) -> R {
    let get = |i: usize| ins.get(i).copied().flatten();
    let a = get(0).ok_or("Gemm: missing A")?;
    let b = get(1).ok_or("Gemm: missing B")?;
    if a.shape.len() != 2 || b.shape.len() != 2 { return Err("Gemm: A and B must be matrices".into()); }
    let turned = |t: &Tensor| -> Result<Vec<f32>, String> {
        let (m, n, v) = (t.shape[0], t.shape[1], t.as_f32()?);
        Ok((0..n * m).map(|i| v[(i % m) * n + i / m]).collect())
    };
    let (ta, tb) = (node.attr_i("transA", 0) != 0, node.attr_i("transB", 0) != 0);
    let (rows, inner) = if ta { (a.shape[1], a.shape[0]) } else { (a.shape[0], a.shape[1]) };
    let (cols, inner_b) = if tb { (b.shape[0], b.shape[1]) } else { (b.shape[1], b.shape[0]) };
    if inner != inner_b { return Err(format!("Gemm: {inner} columns against {inner_b} rows")); }
    let at;
    let av = if ta { at = turned(a)?; &at[..] } else { a.as_f32()? };
    let bv = if node.attr_i(PANELS, 0) != 0 { Cow::Borrowed(b.as_f32()?) }
        else if tb { Cow::Owned(panels(b.as_f32()?, cols, inner)) }
        else { Cow::Owned(panels(&turned(b)?, cols, inner)) };
    let (alpha, beta) = (node.attr_f("alpha", 1.0), node.attr_f("beta", 1.0));
    let mut y = vec![0f32; rows * cols];
    for (i, o) in y.chunks_exact_mut(cols.max(1)).enumerate() { multiply(&bv, &av[i * inner..(i + 1) * inner], o); }
    if alpha != 1.0 { for v in &mut y { *v *= alpha; } }
    if let Some(c) = get(2) {
        let cv = c.as_f32()?;
        let (cr, cc) = match c.shape[..] { [] => (1, 1), [n] => (1, n), [m, n] => (m, n), _ => return Err("Gemm: C has too many dimensions".into()) };
        if !(cr == 1 || cr == rows) || !(cc == 1 || cc == cols) { return Err("Gemm: C does not fit".into()); }
        for i in 0..rows {
            for j in 0..cols { y[i * cols + j] += beta * cv[(if cr == 1 { 0 } else { i }) * cc + if cc == 1 { 0 } else { j }]; }
        }
    }
    Ok(vec![Tensor::f32(vec![rows, cols], y)])
}

#[cfg(test)]
mod tests {
    use super::*;

    fn noise(n: usize, seed: u32) -> Vec<f32> {
        let mut s = seed;
        (0..n).map(|_| { s = s.wrapping_mul(1664525).wrapping_add(1013904223); (s >> 8) as f32 / 8388608.0 - 1.0 }).collect()
    }

    fn node(op: &str, inputs: &[&str], attrs: &[(&str, Attr)]) -> Node {
        Node { name: "n".into(), op_type: op.into(), domain: String::new(), inputs: inputs.iter().map(|x| x.to_string()).collect(), outputs: vec!["y".into()],
               attrs: attrs.iter().map(|(k, v)| (k.to_string(), v.clone())).collect(), const_inputs: vec![] }
    }

    fn close(a: &[f32], b: &[f32]) { assert!(a.len() == b.len() && a.iter().zip(b).all(|(x, y)| (x - y).abs() < 1e-5), "{a:?}\n{b:?}"); }

    /// Runs the node as it is and with its weights prepared; both must give the same bits.
    fn both(n: Node, fixed: &[(&str, &Tensor)], run: impl Fn(&Node, &HashMap<String, Tensor>) -> Vec<Tensor>) -> Vec<Tensor> {
        let mut g = Graph { nodes: vec![n], initializers: fixed.iter().map(|(k, t)| (k.to_string(), (*t).clone())).collect(), ..Default::default() };
        let plain = run(&g.nodes[0], &g.initializers);
        prepare(&mut g);
        assert_eq!(g.nodes[0].attr_i(PANELS, 0), 1);
        assert_eq!(plain, run(&g.nodes[0], &g.initializers));
        plain
    }

    #[test]
    fn gemm_by_hand() {
        let (rows, k, cols) = (3, 5, 37);
        let (a, b, c) = (noise(rows * k, 1), noise(cols * k, 2), noise(cols, 3));
        let mut want = Vec::new();
        for i in 0..rows { for j in 0..cols { want.push(2.0 * (0..k).map(|x| a[i * k + x] * b[j * k + x]).sum::<f32>() + 0.5 * c[j]); } }
        let a = Tensor::f32(vec![rows, k], a);
        let (b, c) = (Tensor::f32(vec![cols, k], b), Tensor::f32(vec![cols], c));
        let n = node("Gemm", &["a", "b", "c"], &[("transB", Attr::Int(1)), ("alpha", Attr::Float(2.0)), ("beta", Attr::Float(0.5))]);
        let got = both(n, &[("b", &b), ("c", &c)], |n, w| gemm(n, &[Some(&a), Some(&w["b"]), Some(&w["c"])]).unwrap());
        close(got[0].as_f32().unwrap(), &want);
    }

    #[test]
    fn gru_by_hand() {
        let (seq, batch, isz, hs, dirs) = (4, 2, 3, 35, 2);
        let (x, w, r, b) = (noise(seq * batch * isz, 1), noise(dirs * 3 * hs * isz, 2), noise(dirs * 3 * hs * hs, 3), noise(dirs * 6 * hs, 4));
        let sigmoid = |v: f32| 1.0 / (1.0 + (-v).exp());
        for after in [false, true] {
            let mut want = vec![0f32; seq * dirs * batch * hs];
            for d in 0..dirs { for n in 0..batch {
                let mut h = vec![0f32; hs];
                for step in 0..seq {
                    let t = if d == 1 { seq - 1 - step } else { step };
                    let wx = |g: usize, j: usize| (0..isz).map(|i| x[(t * batch + n) * isz + i] * w[((d * 3 + g) * hs + j) * isz + i]).sum::<f32>() + b[(d * 6 + g) * hs + j];
                    let rh = |g: usize, j: usize, h: &[f32]| (0..hs).map(|i| h[i] * r[((d * 3 + g) * hs + j) * hs + i]).sum::<f32>();
                    let rb = |g: usize, j: usize| b[(d * 6 + 3 + g) * hs + j];
                    let gate = |g: usize| (0..hs).map(|j| sigmoid(wx(g, j) + rh(g, j, &h) + rb(g, j))).collect::<Vec<f32>>();
                    let (z, reset) = (gate(0), gate(1));
                    let cut: Vec<f32> = h.iter().zip(&reset).map(|(h, r)| h * r).collect();
                    let new: Vec<f32> = (0..hs).map(|j| (wx(2, j) + if after { reset[j] * (rh(2, j, &h) + rb(2, j)) } else { rh(2, j, &cut) + rb(2, j) }).tanh()).collect();
                    for j in 0..hs { h[j] = (1.0 - z[j]) * new[j] + z[j] * h[j]; }
                    want[((t * dirs + d) * batch + n) * hs..][..hs].copy_from_slice(&h);
                }
            } }
            let x = Tensor::f32(vec![seq, batch, isz], x.clone());
            let (w, r, b) = (Tensor::f32(vec![dirs, 3 * hs, isz], w.clone()), Tensor::f32(vec![dirs, 3 * hs, hs], r.clone()), Tensor::f32(vec![dirs, 6 * hs], b.clone()));
            let n = node("GRU", &["x", "w", "r", "b"], &[("hidden_size", Attr::Int(hs as i64)), ("direction", Attr::Str(b"bidirectional".to_vec())), ("linear_before_reset", Attr::Int(after as i64))]);
            let got = both(n, &[("w", &w), ("r", &r), ("b", &b)], |n, v| gru(n, &[Some(&x), Some(&v["w"]), Some(&v["r"]), Some(&v["b"])]).unwrap());
            close(got[0].as_f32().unwrap(), &want);
        }
    }
}
