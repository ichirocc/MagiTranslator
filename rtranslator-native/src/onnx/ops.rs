//! Operator implementations (ONNX opset 13-17 semantics).

use super::model::{Attr, Node};
use super::tensor::{broadcast_blocks, broadcast_index, broadcast_shape, strides, Data, Tensor};
use std::collections::HashMap;

type R = Result<Vec<Tensor>, String>;

fn get<'a>(ins: &[Option<&'a Tensor>], i: usize) -> Result<&'a Tensor, String> {
    ins.get(i).copied().flatten().ok_or_else(|| format!("missing input #{i}"))
}

fn opt<'a>(ins: &[Option<&'a Tensor>], i: usize) -> Option<&'a Tensor> {
    ins.get(i).copied().flatten()
}

fn norm_axis(a: i64, rank: usize) -> Result<usize, String> {
    let r = rank as i64;
    let v = if a < 0 { a + r } else { a };
    if v < 0 || v >= r.max(1) {
        return Err(format!("axis {a} out of range for rank {rank}"));
    }
    Ok(v as usize)
}

pub fn run_node(node: &Node, ins: &[Option<&Tensor>], scope: &[&HashMap<String, Tensor>]) -> R {
    if let Some(r) = super::ops2::run(node, ins) {
        return r;
    }
    let dom = node.domain.as_str();
    match (dom, node.op_type.as_str()) {
        ("" | "ai.onnx", op) => match op {
            "Add" | "Sub" | "Mul" | "Div" | "Max" => binary_arith(node, ins),
            "Equal" => equal(ins),
            "Where" => where_(ins),
            "Not" => not(ins),
            // magi.240: the Parakeet ja encoder (NeMo FastConformer export)
            "And" => and(ins),
            "Sigmoid" => unary_f32(ins, super::ops2::mlas_logistic),
            "Split" => split(node, ins),
            "Range" => range(ins),
            "Tile" => tile(ins),
            "Cast" => cast(node, ins),
            "Relu" => unary_f32(ins, |x| if x > 0.0 { x } else { 0.0 }),
            "Floor" => unary_f32(ins, f32::floor),
            "Log" => eigen_log(ins),
            "Erf" => unary_f32(ins, mlas_erf),
            "STFT" => super::signal::stft(node.attr_i("onesided", 1) != 0, ins),
            "ConvInteger" => super::quant::conv_integer(node, ins),
            "Clip" => clip(ins),
            "Shape" => shape(ins),
            "Reshape" => reshape(node, ins),
            "Unsqueeze" => unsqueeze(node, ins),
            "Squeeze" => squeeze(node, ins),
            "Identity" => Ok(vec![get(ins, 0)?.clone()]),
            "Constant" => constant(node),
            "Conv" => conv(node, ins),
            "LSTM" => super::lstm::lstm(node, ins),
            "GRU" => super::gru::gru(node, ins),
            "Gemm" => super::gru::gemm(node, ins),
            "Transpose" => transpose(node, ins),
            "Concat" => concat(node, ins),
            "Gather" => gather(node, ins),
            "Slice" => slice(ins),
            "Expand" => expand(ins),
            "CumSum" => cumsum(node, ins),
            "ConstantOfShape" => constant_of_shape(node, ins),
            "Pad" => pad(node, ins),
            "ReduceMax" => reduce_max(node, ins),
            "Softmax" => softmax(node, ins),
            "LayerNormalization" => layer_norm(node, ins, None),
            "MatMul" => matmul_viewed(node, ins, false, false, 1.0),
            "If" => if_(node, ins, scope),
            "DynamicQuantizeLinear" => super::quant::dynamic_quantize_linear(node, ins),
            "MatMulInteger" => {
                let last = if node.attr_i(super::LOGITS_LAST_ROWS, 0) != 0 {
                    scope.iter().find_map(|m| m.get(super::LAST_ROWS_INPUT)).and_then(|t| t.to_i64_vec().ok()).and_then(|v| v.first().copied()).unwrap_or(0)
                } else { 0 };
                super::quant::matmul_integer(ins, last.max(0) as usize)
            }
            "DequantizeLinear" => super::quant::dequantize_linear(node.attr_i("axis", 1), ins),
            other => Err(format!("operator {other} is not implemented yet")),
        },
        ("rt", "ElementwiseChain") => super::chain::elementwise_chain(node, ins),
        ("rt", "Swoosh") => swoosh(node, ins),
        ("com.microsoft", "FusedMatMul") => matmul_viewed(node, ins, node.attr_i("transA", 0) != 0, node.attr_i("transB", 0) != 0, node.attr_f("alpha", 1.0)),
        ("com.microsoft", "DynamicQuantizeMatMul") => {
            // the logits of a cached decoder: only the last rows the caller asked for (see onnx::LOGITS_LAST_ROWS)
            let last = if node.attr_i(super::LOGITS_LAST_ROWS, 0) != 0 {
                scope.iter().find_map(|m| m.get(super::LAST_ROWS_INPUT)).and_then(|t| t.to_i64_vec().ok()).and_then(|v| v.first().copied()).unwrap_or(0)
            } else { 0 };
            super::quant::dynamic_quantize_matmul(node, ins, last.max(0) as usize)
        }
        ("com.microsoft", "MatMulIntegerToFloat") => super::quant::matmul_integer_to_float(ins),
        ("com.microsoft", "Gelu") => {
            let a = get(ins, 0)?;
            let mut out = a.as_f32()?.to_vec();
            super::par::for_rows(&mut out, 4096, |_, row| gelu_in_place(row));
            Ok(vec![Tensor::f32(a.shape.clone(), out)])
        }
        ("ai.onnx.contrib", "BpeDecoder") => super::contrib::bpe_decoder(node, ins),
        ("com.microsoft", "SkipLayerNormalization") => skip_layer_norm(node, ins),
        (d, op) => Err(format!("operator {d}::{op} is not implemented yet")),
    }
}

// ---------------------------------------------------------------- element-wise

/// Error function, single precision (Abramowitz–Stegun-free rational form
/// replaced later by the exact ORT kernel once characterised).
pub fn erf_f32(x: f32) -> f32 {
    // Computed in double and rounded: within 0.5 ulp of the true value.
    erf_f64(x as f64) as f32
}

fn erf_f64(x: f64) -> f64 {
    // W. J. Cody's rational approximations (max rel. error ~1e-16).
    let ax = x.abs();
    let r = if ax < 0.5 {
        let t = x * x;
        let p = [3.209377589138469472562e3, 3.774852376853020208137e2, 1.138641541510501556495e2, 3.161123743870565596947, 1.857777061846031526730e-1];
        let q = [2.844236833439170622273e3, 1.282616526077372275645e3, 2.440246379344441733056e2, 2.360129095234412093499e1, 1.0];
        let num = (((p[4] * t + p[3]) * t + p[2]) * t + p[1]) * t + p[0];
        let den = (((q[4] * t + q[3]) * t + q[2]) * t + q[1]) * t + q[0];
        return x * num / den;
    } else if ax < 4.0 {
        let p = [1.23033935479799725272e3, 2.05107837782607146532e3, 1.71204761263407058314e3, 8.81952221241769090411e2, 2.98635138197400131132e2, 6.61191906371416294775e1, 8.88314979438837594118, 5.64188496988670089180e-1, 2.15311535474403846343e-8];
        let q = [1.23033935480374942043e3, 3.43936767414372163696e3, 4.36261909014324715820e3, 3.29079923573345962678e3, 1.62138957456669018874e3, 5.37181101862009857509e2, 1.17693950891312499305e2, 1.57449261107098347253e1, 1.0];
        let mut num = p[8];
        let mut den = q[8];
        for i in (0..8).rev() {
            num = num * ax + p[i];
            den = den * ax + q[i];
        }
        1.0 - (-ax * ax).exp() * num / den
    } else {
        let t = 1.0 / (ax * ax);
        let p = [-6.58749161529837803157e-4, -1.60837851487422766278e-2, -1.25781726111229246204e-1, -3.60344899949804439429e-1, -3.05326634961232344035e-1, -1.63153871373020978498e-2];
        let q = [2.33520497626869185443e-3, 6.05183413124413191178e-2, 5.27905102951428412248e-1, 1.87295284992346725209, 2.56852019228982242072, 1.0];
        let mut num = p[5];
        let mut den = q[5];
        for i in (0..5).rev() {
            num = num * t + p[i];
            den = den * t + q[i];
        }
        let v = (0.5641895835477562869480795 + t * num / den) / ax;
        1.0 - (-ax * ax).exp() * v
    };
    if x < 0.0 {
        -r
    } else {
        r
    }
}

fn unary_f32(ins: &[Option<&Tensor>], f: impl Fn(f32) -> f32 + Sync) -> R {
    let a = get(ins, 0)?;
    Ok(vec![Tensor::f32(a.shape.clone(), super::par::map(a.as_f32()?, f))])
}

/// f32 element-wise binary op, in parallel, without index tables when one side repeats as a suffix
/// (same shape, scalar, [.., n] against [n], [m, n] against [.., m, n]); None for other broadcasts.
fn binary_f32_fast(op: &str, a: &Tensor, b: &Tensor, shape: &[usize]) -> Option<Vec<f32>> {
    let (x, y) = match (&a.data, &b.data) { (Data::F32(x), Data::F32(y)) => (x, y), _ => return None };
    let n: usize = shape.iter().product();
    // leading 1s do not change the repetition: [1, 1, n] against [b, t, n] repeats every n
    let suffix = |t: &Tensor| -> bool {
        let lead = t.shape.iter().take_while(|&&d| d == 1).count();
        let ts = &t.shape[lead..];
        ts.len() <= shape.len() && ts == &shape[shape.len() - ts.len()..]
    };
    let (xa, ya) = (x.len(), y.len());
    let f: fn(f32, f32) -> f32 = match op {
        "Add" => |p, q| p + q,
        "Sub" => |p, q| p - q,
        "Mul" => |p, q| p * q,
        "Div" => |p, q| p / q,
        _ => return None,
    };
    if !((xa == n || (suffix(a) && xa > 0)) && (ya == n || (suffix(b) && ya > 0))) {
        return binary_f32_blocks(f, x, y, &a.shape, &b.shape, shape);
    }
    let mut out = vec![0f32; n];
    // magi.313: the repeating side's position wraps instead of a division per element (same values)
    super::par::for_rows(&mut out, 4096, |r, row| {
        let o = r * 4096;
        let (mut i, mut j) = (o % xa, o % ya);
        for v in row.iter_mut() {
            *v = f(x[i], y[j]);
            i += 1;
            if i == xa { i = 0; }
            j += 1;
            if j == ya { j = 0; }
        }
    });
    Some(out)
}

/// How a side of a broadcast is read when its own dimensions are one block of the output's, 1 elsewhere
/// ([c, 1, 1] against [n, c, h, w]): element i of the output reads (i / inner) % period. None for other forms.
fn block_reading(side: &[usize], shape: &[usize]) -> Option<(usize, usize)> {
    let off = shape.len().checked_sub(side.len())?;
    let dim = |i: usize| if i >= off { side[i - off] } else { 1 };
    let full: Vec<usize> = (0..shape.len()).filter(|&i| dim(i) != 1).collect();
    let (Some(&lo), Some(&hi)) = (full.first(), full.last()) else { return Some((1, 1)) };
    if (lo..=hi).any(|i| dim(i) != shape[i]) { return None; }
    Some((shape[hi + 1..].iter().product(), shape[lo..=hi].iter().product()))
}

/// f32 binary op where each side is the output's shape with some leading and trailing dimensions set to 1 (a
/// convolution's bias [1, c, 1, 1] added to [1, c, h, w]): in parallel, without index tables, the same values.
fn binary_f32_blocks(f: fn(f32, f32) -> f32, x: &[f32], y: &[f32], sa: &[usize], sb: &[usize], shape: &[usize]) -> Option<Vec<f32>> {
    let ((ia, pa), (ib, pb)) = (block_reading(sa, shape)?, block_reading(sb, shape)?);
    if ia * pa == 0 || ib * pb == 0 || x.len() != pa || y.len() != pb { return None; }
    let n: usize = shape.iter().product();
    let mut out = vec![0f32; n];
    super::par::for_rows(&mut out, 4096, |r, row| {
        let o = r * 4096;
        // position within the block (step) and the block read, advanced instead of divided per element
        let (mut sa, mut ja, mut sb, mut jb) = (o % ia, (o / ia) % pa, o % ib, (o / ib) % pb);
        for v in row.iter_mut() {
            *v = f(x[ja], y[jb]);
            sa += 1;
            if sa == ia { sa = 0; ja += 1; if ja == pa { ja = 0; } }
            sb += 1;
            if sb == ib { sb = 0; jb += 1; if jb == pb { jb = 0; } }
        }
    });
    Some(out)
}

fn binary_arith(node: &Node, ins: &[Option<&Tensor>]) -> R {
    let (a, b) = (get(ins, 0)?, get(ins, 1)?);
    // a position table added to a shorter sequence: its first rows (see super::SLICE_POSITIONS)
    let sliced;
    let b = match (node.attr_i(super::SLICE_POSITIONS, 0), &b.data) {
        (1, Data::F32(table)) if a.shape.len() == 3 && b.shape.len() == 2 && a.shape[2] == b.shape[1] && a.shape[1] < b.shape[0] => {
            let (rows, d) = (a.shape[1], b.shape[1]);
            sliced = Tensor::f32(vec![rows, d], table[..rows * d].to_vec());
            &sliced
        }
        _ => b,
    };
    let shape = broadcast_shape(&a.shape, &b.shape)?;
    if let Some(v) = binary_f32_fast(node.op_type.as_str(), a, b, &shape) {
        return Ok(vec![Tensor::f32(shape, v)]);
    }
    let (ia, ib) = (broadcast_index(&a.shape, &shape), broadcast_index(&b.shape, &shape));
    let op = node.op_type.as_str();
    macro_rules! go {
        ($x:expr, $y:expr, $C:ident, $max:expr) => {{
            let v = ia
                .iter()
                .zip(&ib)
                .map(|(&i, &j)| {
                    let (p, q) = ($x[i], $y[j]);
                    match op {
                        "Add" => p + q,
                        "Sub" => p - q,
                        "Mul" => p * q,
                        "Div" => p / q,
                        _ => $max(p, q),
                    }
                })
                .collect();
            Data::$C(v)
        }};
    }
    let data = match (&a.data, &b.data) {
        (Data::F32(x), Data::F32(y)) => go!(x, y, F32, |p: f32, q: f32| if p.is_nan() || q.is_nan() { f32::NAN } else { p.max(q) }),
        (Data::I64(x), Data::I64(y)) => {
            if op == "Div" && y.iter().any(|&v| v == 0) {
                return Err("integer division by zero".into());
            }
            go!(x, y, I64, |p: i64, q: i64| p.max(q))
        }
        (Data::I32(x), Data::I32(y)) => {
            if op == "Div" && y.iter().any(|&v| v == 0) {
                return Err("integer division by zero".into());
            }
            go!(x, y, I32, |p: i32, q: i32| p.max(q))
        }
        _ => return Err(format!("{op}: unsupported types {} / {}", a.type_name(), b.type_name())),
    };
    Ok(vec![Tensor { shape, data }])
}

fn equal(ins: &[Option<&Tensor>]) -> R {
    let (a, b) = (get(ins, 0)?, get(ins, 1)?);
    let shape = broadcast_shape(&a.shape, &b.shape)?;
    let (ia, ib) = (broadcast_index(&a.shape, &shape), broadcast_index(&b.shape, &shape));
    let v: Vec<bool> = match (&a.data, &b.data) {
        (Data::F32(x), Data::F32(y)) => ia.iter().zip(&ib).map(|(&i, &j)| x[i] == y[j]).collect(),
        (Data::Bool(x), Data::Bool(y)) => ia.iter().zip(&ib).map(|(&i, &j)| x[i] == y[j]).collect(),
        _ => {
            let (x, y) = (a.to_i64_vec()?, b.to_i64_vec()?);
            ia.iter().zip(&ib).map(|(&i, &j)| x[i] == y[j]).collect()
        }
    };
    Ok(vec![Tensor { shape, data: Data::Bool(v) }])
}

fn not(ins: &[Option<&Tensor>]) -> R {
    let a = get(ins, 0)?;
    match &a.data {
        Data::Bool(v) => Ok(vec![Tensor { shape: a.shape.clone(), data: Data::Bool(v.iter().map(|x| !x).collect()) }]),
        _ => Err("Not expects bool".into()),
    }
}

fn and(ins: &[Option<&Tensor>]) -> R {
    let (a, b) = (get(ins, 0)?, get(ins, 1)?);
    let (x, y) = match (&a.data, &b.data) {
        (Data::Bool(x), Data::Bool(y)) => (x, y),
        _ => return Err("And expects bool".into()),
    };
    let shape = broadcast_shape(&a.shape, &b.shape)?;
    let (ia, ib) = (broadcast_index(&a.shape, &shape), broadcast_index(&b.shape, &shape));
    let v: Vec<bool> = ia.iter().zip(&ib).map(|(&i, &j)| x[i] && y[j]).collect();
    Ok(vec![Tensor { shape, data: Data::Bool(v) }])
}

/// Split (opset 13: sizes as the optional second input; else equal parts, one per output; opset 18 num_outputs
/// gives the same count as the outputs).
fn split(node: &Node, ins: &[Option<&Tensor>]) -> R {
    let a = get(ins, 0)?;
    let rank = a.shape.len();
    let axis = norm_axis(node.attr_i("axis", 0), rank)?;
    let dim = a.shape[axis];
    let n_out = node.outputs.len().max(1);
    let sizes: Vec<usize> = if let Some(s) = opt(ins, 1) {
        s.to_i64_vec()?.iter().map(|&v| v.max(0) as usize).collect()
    } else if let Some(s) = node.attr_ints("split") {
        s.iter().map(|&v| v.max(0) as usize).collect()
    } else {
        let part = dim.div_ceil(n_out);
        (0..n_out).map(|i| part.min(dim.saturating_sub(i * part))).collect()
    };
    if sizes.iter().sum::<usize>() != dim {
        return Err(format!("Split sizes {sizes:?} do not add up to {dim}"));
    }
    let outer: usize = a.shape[..axis].iter().product();
    let inner: usize = a.shape[axis + 1..].iter().product();
    let mut outs = Vec::with_capacity(sizes.len());
    let mut start = 0usize;
    for &sz in &sizes {
        let mut idx = Vec::with_capacity(outer * sz * inner);
        for o in 0..outer {
            let base = o * dim * inner + start * inner;
            idx.extend(base..base + sz * inner);
        }
        let mut shape = a.shape.clone();
        shape[axis] = sz;
        outs.push(a.take(&idx, shape));
        start += sz;
    }
    Ok(outs)
}

fn range(ins: &[Option<&Tensor>]) -> R {
    let (s, l, d) = (get(ins, 0)?, get(ins, 1)?, get(ins, 2)?);
    match (&s.data, &l.data, &d.data) {
        (Data::F32(a), Data::F32(b), Data::F32(c)) => {
            let (start, limit, delta) = (a[0], b[0], c[0]);
            let n = (((limit - start) / delta).ceil()).max(0.0) as usize;
            Ok(vec![Tensor::f32(vec![n], (0..n).map(|i| start + i as f32 * delta).collect())])
        }
        _ => {
            let (start, limit, delta) = (s.to_i64_vec()?[0], l.to_i64_vec()?[0], d.to_i64_vec()?[0]);
            if delta == 0 {
                return Err("Range delta 0".into());
            }
            let n = (((limit - start) as f64 / delta as f64).ceil()).max(0.0) as usize;
            let v: Vec<i64> = (0..n).map(|i| start + i as i64 * delta).collect();
            match &s.data {
                Data::I32(_) => Ok(vec![Tensor { shape: vec![n], data: Data::I32(v.iter().map(|&x| x as i32).collect()) }]),
                _ => Ok(vec![Tensor::i64(vec![n], v)]),
            }
        }
    }
}

fn tile(ins: &[Option<&Tensor>]) -> R {
    let (a, r) = (get(ins, 0)?, get(ins, 1)?);
    let reps = r.to_i64_vec()?;
    if reps.len() != a.shape.len() {
        return Err("Tile repeats must match the rank".into());
    }
    let out_shape: Vec<usize> = a.shape.iter().zip(&reps).map(|(&d, &k)| d * k.max(0) as usize).collect();
    let n: usize = out_shape.iter().product();
    let st = strides(&a.shape);
    let ost = strides(&out_shape);
    let mut idx = Vec::with_capacity(n);
    for flat in 0..n {
        let mut src = 0usize;
        let mut rem = flat;
        for d in 0..out_shape.len() {
            let c = rem / ost[d];
            rem %= ost[d];
            src += (c % a.shape[d].max(1)) * st[d];
        }
        idx.push(src);
    }
    Ok(vec![a.take(&idx, out_shape)])
}

fn where_(ins: &[Option<&Tensor>]) -> R {
    let (c, x, y) = (get(ins, 0)?, get(ins, 1)?, get(ins, 2)?);
    let cond = match &c.data {
        Data::Bool(v) => v,
        _ => return Err("Where condition must be bool".into()),
    };
    let shape = broadcast_shape(&broadcast_shape(&c.shape, &x.shape)?, &y.shape)?;
    // magi.313: f32 with each input the whole shape or a repeating suffix of it: on the pool, no index tables
    if let (Data::F32(a), Data::F32(b)) = (&x.data, &y.data) {
        let n: usize = shape.iter().product();
        let suffix = |t: &Tensor| -> bool {
            let lead = t.shape.iter().take_while(|&&d| d == 1).count();
            let ts = &t.shape[lead..];
            t.len() > 0 && (t.len() == n || (ts.len() <= shape.len() && ts == &shape[shape.len() - ts.len()..]))
        };
        if n > 0 && suffix(c) && suffix(x) && suffix(y) {
            let (lc, la, lb) = (cond.len(), a.len(), b.len());
            let mut out = vec![0f32; n];
            super::par::for_rows(&mut out, 4096, |r, row| {
                let o = r * 4096;
                let (mut k, mut i, mut j) = (o % lc, o % la, o % lb);
                for v in row.iter_mut() {
                    *v = if cond[k] { a[i] } else { b[j] };
                    k += 1; if k == lc { k = 0; }
                    i += 1; if i == la { i = 0; }
                    j += 1; if j == lb { j = 0; }
                }
            });
            return Ok(vec![Tensor::f32(shape, out)]);
        }
    }
    let (ic, ix, iy) = (broadcast_index(&c.shape, &shape), broadcast_index(&x.shape, &shape), broadcast_index(&y.shape, &shape));
    macro_rules! go {
        ($a:expr, $b:expr, $C:ident) => {
            Data::$C(ic.iter().zip(ix.iter().zip(&iy)).map(|(&k, (&i, &j))| if cond[k] { $a[i].clone() } else { $b[j].clone() }).collect())
        };
    }
    let data = match (&x.data, &y.data) {
        (Data::F32(a), Data::F32(b)) => go!(a, b, F32),
        (Data::I64(a), Data::I64(b)) => go!(a, b, I64),
        (Data::I32(a), Data::I32(b)) => go!(a, b, I32),
        (Data::Bool(a), Data::Bool(b)) => go!(a, b, Bool),
        _ => return Err("Where: mismatched types".into()),
    };
    Ok(vec![Tensor { shape, data }])
}

fn cast(node: &Node, ins: &[Option<&Tensor>]) -> R {
    use super::model::dtype::*;
    let a = get(ins, 0)?;
    let to = node.attr_i("to", 0) as i32;
    // the common casts of a model's arithmetic, element by element in parallel (an integer convolution's sums
    // to float: i32 -> f32 rounds as i32 -> f64 -> f32 does, the f64 holding every i32 exactly)
    match (to, &a.data) {
        (FLOAT, Data::I32(v)) => return Ok(vec![Tensor::f32(a.shape.clone(), super::par::map_from(v, |x| x as f32))]),
        (FLOAT, Data::I64(v)) => return Ok(vec![Tensor::f32(a.shape.clone(), super::par::map_from(v, |x| x as f32))]),
        (FLOAT, Data::F32(v)) => return Ok(vec![Tensor::f32(a.shape.clone(), v.clone())]),
        _ => {}
    }
    let f: Vec<f64> = match &a.data {
        Data::F32(v) => v.iter().map(|&x| x as f64).collect(),
        Data::Bool(v) => v.iter().map(|&x| x as u8 as f64).collect(),
        _ => a.to_i64_vec()?.iter().map(|&x| x as f64).collect(),
    };
    let data = match (to, &a.data) {
        (FLOAT, _) => match &a.data {
            Data::I64(v) => Data::F32(v.iter().map(|&x| x as f32).collect()),
            _ => Data::F32(f.iter().map(|&x| x as f32).collect()),
        },
        (INT64, Data::I64(v)) => Data::I64(v.clone()),
        (INT64, Data::I32(v)) => Data::I64(v.iter().map(|&x| x as i64).collect()),
        (INT64, _) => Data::I64(f.iter().map(|&x| x as i64).collect()),
        (INT32, Data::I64(v)) => Data::I32(v.iter().map(|&x| x as i32).collect()),
        (INT32, _) => Data::I32(f.iter().map(|&x| x as i32).collect()),
        (BOOL, _) => Data::Bool(f.iter().map(|&x| x != 0.0).collect()),
        (UINT8, _) => Data::U8(f.iter().map(|&x| x as u8).collect()),
        (INT8, _) => Data::I8(f.iter().map(|&x| x as i8).collect()),
        _ => return Err(format!("Cast to {to} not supported")),
    };
    Ok(vec![Tensor { shape: a.shape.clone(), data }])
}

fn clip(ins: &[Option<&Tensor>]) -> R {
    let a = get(ins, 0)?;
    if let Data::I64(x) = &a.data {
        let edge = |i: usize, none: i64| opt(ins, i).map(|t| t.to_i64_vec().map(|v| v[0])).transpose().map(|v| v.unwrap_or(none));
        let (lo, hi) = (edge(1, i64::MIN)?, edge(2, i64::MAX)?);
        return Ok(vec![Tensor::i64(a.shape.clone(), x.iter().map(|&v| v.max(lo).min(hi)).collect())]);
    }
    let lo = opt(ins, 1).map(|t| t.as_f32().map(|v| v[0])).transpose()?.unwrap_or(f32::MIN);
    let hi = opt(ins, 2).map(|t| t.as_f32().map(|v| v[0])).transpose()?.unwrap_or(f32::MAX);
    unary_f32(&[Some(a)], |x| if x < lo { lo } else if x > hi { hi } else { x })
}

// ---------------------------------------------------------------- shape ops

fn shape(ins: &[Option<&Tensor>]) -> R {
    let a = get(ins, 0)?;
    Ok(vec![Tensor::i64(vec![a.shape.len()], a.shape.iter().map(|&d| d as i64).collect())])
}

fn with_shape(a: &Tensor, shape: Vec<usize>) -> Tensor {
    Tensor { shape, data: a.data.clone() }
}

fn reshape(node: &Node, ins: &[Option<&Tensor>]) -> R {
    let a = get(ins, 0)?;
    Ok(vec![with_shape(a, view_shape(node, ins).unwrap_or_else(|| Err("not a view".into()))?)])
}

/// The output shape of an operator that only renames the shape of its first input (Reshape, Squeeze, Unsqueeze,
/// Flatten, Identity); None for any other. The data stays as it is, so a run can hand the input's buffer over.
pub(crate) fn view_shape(node: &Node, ins: &[Option<&Tensor>]) -> Option<Result<Vec<usize>, String>> {
    if !matches!(node.domain.as_str(), "" | "ai.onnx") { return None; }
    let a = match get(ins, 0) { Ok(a) => a, Err(e) => return Some(Err(e)) };
    Some(match node.op_type.as_str() {
        "Reshape" => get(ins, 1).and_then(|s| s.to_i64_vec()).and_then(|s| reshaped(a, &s, node.attr_i("allowzero", 0) != 0)),
        "Unsqueeze" => get(ins, 1).and_then(|t| t.to_i64_vec()).and_then(|axes| {
            let rank = a.shape.len() + axes.len();
            let mut ax: Vec<usize> = axes.iter().map(|&x| norm_axis(x, rank)).collect::<Result<_, _>>()?;
            ax.sort_unstable();
            let mut shape = a.shape.clone();
            for &x in &ax { shape.insert(x, 1); }
            Ok(shape)
        }),
        "Squeeze" => {
            let rank = a.shape.len();
            match ins.get(1).copied().flatten() {
                Some(ax) => ax.to_i64_vec().and_then(|v| v.iter().map(|&x| norm_axis(x, rank)).collect::<Result<Vec<usize>, _>>())
                    .map(|ax| a.shape.iter().enumerate().filter(|(i, _)| !ax.contains(i)).map(|(_, &d)| d).collect()),
                None => Ok(a.shape.iter().copied().filter(|&d| d != 1).collect()),
            }
        }
        "Flatten" => {
            let r = a.shape.len() as i64;
            let mut ax = node.attr_i("axis", 1);
            if ax < 0 { ax += r; }
            let ax = ax.clamp(0, r) as usize;
            Ok(vec![a.shape[..ax].iter().product(), a.shape[ax..].iter().product()])
        }
        "Identity" => Ok(a.shape.clone()),
        _ => return None,
    })
}

/// The shape Reshape gives `a` for the requested shape `s` (0 copies a dimension unless allowzero, -1 is inferred).
fn reshaped(a: &Tensor, s: &[i64], allowzero: bool) -> Result<Vec<usize>, String> {
    let total = a.len();
    let mut out: Vec<i64> = s.iter().enumerate().map(|(i, &d)| if d == 0 && !allowzero { a.shape.get(i).copied().unwrap_or(0) as i64 } else { d }).collect();
    if let Some(p) = out.iter().position(|&d| d == -1) {
        let known: i64 = out.iter().filter(|&&d| d != -1).product();
        out[p] = if known == 0 { 0 } else { total as i64 / known };
    }
    let shape: Vec<usize> = out.iter().map(|&d| d as usize).collect();
    if shape.iter().product::<usize>() != total {
        return Err(format!("cannot reshape {:?} to {shape:?}", a.shape));
    }
    Ok(shape)
}

/// MatMul / FusedMatMul whose A or B may be the input of a Reshape that was folded into it at load
/// (super::fold_reshapes_into_matmul): the data is read in place with the reshaped shape, no copy.
fn matmul_viewed(node: &Node, ins: &[Option<&Tensor>], ta: bool, tb: bool, alpha: f32) -> R {
    let view = |p: usize| -> Result<Option<Vec<usize>>, String> {
        let flag = node.attr_i(if p == 0 { super::VIEW_A } else { super::VIEW_B }, 0);
        if flag == 0 { return Ok(None); }
        let s = get(ins, 2 + p)?.to_i64_vec()?;
        reshaped(get(ins, p)?, &s, flag == 2).map(Some)
    };
    matmul_shaped(ins, view(0)?, view(1)?, ta, tb, alpha, b_const(node), node.attr_i(super::PER_POSITION, 0) != 0)
}

fn unsqueeze(node: &Node, ins: &[Option<&Tensor>]) -> R {
    Ok(vec![with_shape(get(ins, 0)?, view_shape(node, ins).unwrap_or_else(|| Err("not a view".into()))?)])
}

fn squeeze(node: &Node, ins: &[Option<&Tensor>]) -> R {
    Ok(vec![with_shape(get(ins, 0)?, view_shape(node, ins).unwrap_or_else(|| Err("not a view".into()))?)])
}

/// 1-D Conv as ORT's CPU kernel on MLAS: per group the input is expanded (im2col, zero padding) to
/// [C/g * k, L_out] and multiplied by the filters [M/g, C/g * k] with MLAS SGEMM (B not prepacked: the
/// K-block rules of `matmul`, one fma chain when M/g == 1), then the bias is added (MlasActivation).
fn conv(node: &Node, ins: &[Option<&Tensor>]) -> R {
    let (x, w) = (get(ins, 0)?, get(ins, 1)?);
    if x.shape.len() == 4 && w.shape.len() == 4 { return conv2d(node, x, w, opt(ins, 2)); }
    if x.shape.len() != 3 || w.shape.len() != 3 { return Err("Conv: only 1-D and 2-D convolutions are supported".into()); }
    let (nb, c, l) = (x.shape[0], x.shape[1], x.shape[2]);
    let (m, cg, kk) = (w.shape[0], w.shape[1], w.shape[2]);
    let g = node.attr_i("group", 1) as usize;
    let s = node.attr_ints("strides").map_or(1, |v| v[0] as usize);
    let d = node.attr_ints("dilations").map_or(1, |v| v[0] as usize);
    let p = node.attr_ints("pads").map_or((0, 0), |v| (v[0] as usize, v[1] as usize));
    if !matches!(node.attr_s("auto_pad"), None | Some(b"NOTSET")) { return Err("Conv: auto_pad not supported".into()); }
    if cg * g != c || m % g != 0 { return Err("Conv: channel / group mismatch".into()); }
    let lo = (l + p.0 + p.1 - d * (kk - 1) - 1) / s + 1;
    let (xv, wv) = (x.as_f32()?, w.as_f32()?);
    let bias = match ins.get(2).copied().flatten() { Some(b) => Some(b.as_f32()?.to_vec()), None => None };
    let mg = m / g;
    let kdim = cg * kk;
    let mut out = vec![0f32; nb * m * lo];
    for n in 0..nb {
        for gi in 0..g {
            let mut col = vec![0f32; kdim * lo];
            for ci in 0..cg {
                let xr = &xv[(n * c + gi * cg + ci) * l..(n * c + gi * cg + ci + 1) * l];
                for ki in 0..kk {
                    let row = &mut col[(ci * kk + ki) * lo..(ci * kk + ki + 1) * lo];
                    for (j, r) in row.iter_mut().enumerate() {
                        let pos = (j * s + ki * d) as isize - p.0 as isize;
                        if pos >= 0 && (pos as usize) < l { *r = xr[pos as usize]; }
                    }
                }
            }
            let wt = Tensor::f32(vec![mg, kdim], wv[gi * mg * kdim..(gi + 1) * mg * kdim].to_vec());
            let ct = Tensor::f32(vec![kdim, lo], col);
            let y = matmul(&[Some(&wt), Some(&ct)], false, false, 1.0, false)?;
            let yv = y[0].as_f32()?;
            for mi in 0..mg {
                let oc = gi * mg + mi;
                let o = &mut out[(n * m + oc) * lo..(n * m + oc + 1) * lo];
                o.copy_from_slice(&yv[mi * lo..(mi + 1) * lo]);
                if let Some(b) = &bias { for v in o.iter_mut() { *v += b[oc]; } }
            }
        }
    }
    Ok(vec![Tensor::f32(vec![nb, m, lo], out)])
}

/// 2-D float convolution (the first layers of the Zipformer encoder). A block of output rows at a time is laid out as
/// columns and multiplied (small enough for the cache, and a long clip needs no big copy of its input); a depthwise
/// kernel is added up directly.
fn conv2d(node: &Node, x: &Tensor, w: &Tensor, bias: Option<&Tensor>) -> R {
    const ROWS: usize = 64;
    let (nb, c, h, l) = (x.shape[0], x.shape[1], x.shape[2], x.shape[3]);
    let (m, cg, kh, kw) = (w.shape[0], w.shape[1], w.shape[2], w.shape[3]);
    let g = node.attr_i("group", 1) as usize;
    let pair = |k: &str| node.attr_ints(k).map_or((1, 1), |v| (v[0] as usize, v[1] as usize));
    let ((sh, sw), (dh, dw)) = (pair("strides"), pair("dilations"));
    let p: [usize; 4] = node.attr_ints("pads").map_or([0; 4], |v| [v[0] as usize, v[1] as usize, v[2] as usize, v[3] as usize]);
    if !matches!(node.attr_s("auto_pad"), None | Some(b"NOTSET")) { return Err("Conv: auto_pad not supported".into()); }
    if cg * g != c || m % g != 0 { return Err("Conv: channel / group mismatch".into()); }
    if h + p[0] + p[2] < dh * (kh - 1) + 1 || l + p[1] + p[3] < dw * (kw - 1) + 1 { return Err("Conv: the input is shorter than the kernel".into()); }
    let ho = (h + p[0] + p[2] - dh * (kh - 1) - 1) / sh + 1;
    let lo = (l + p[1] + p[3] - dw * (kw - 1) - 1) / sw + 1;
    let (xv, wv) = (x.as_f32()?, w.as_f32()?);
    let bias = match bias { Some(b) => Some(b.as_f32()?), None => None };
    // dst[y][j] = f(dst[y][j], the input at row y * sh + ki * dh - pad, column j * sw + kj * dw - pad) where that place exists
    let walk = |plane: &[f32], y: usize, ki: usize, kj: usize, dst: &mut [f32], f: &dyn Fn(&mut f32, f32)| {
        let Some(r) = (y * sh + ki * dh).checked_sub(p[0]).filter(|&r| r < h) else { return };
        let row = &plane[r * l..(r + 1) * l];
        let from = p[1].saturating_sub(kj * dw).div_ceil(sw);
        let to = (l + p[1]).saturating_sub(kj * dw).div_ceil(sw).min(lo);
        if sw == 1 {
            if from < to { for (d, &v) in dst[from..to].iter_mut().zip(&row[from + kj * dw - p[1]..]) { f(d, v); } }
        } else {
            for j in from..to { f(&mut dst[j], row[j * sw + kj * dw - p[1]]); }
        }
    };
    let mut out = vec![0f32; nb * m * ho * lo];
    if cg == 1 && m == g {
        super::par::for_rows(&mut out, ho * lo, |i, o| {
            let (ci, plane) = (i % m, &xv[i * h * l..(i + 1) * h * l]);
            o.fill(bias.map_or(0.0, |b| b[ci]));
            for ki in 0..kh {
                for kj in 0..kw {
                    let q = wv[(ci * kh + ki) * kw + kj];
                    for (y, dst) in o.chunks_exact_mut(lo).enumerate() { walk(plane, y, ki, kj, dst, &|d, v| *d += q * v); }
                }
            }
        });
        return Ok(vec![Tensor::f32(vec![nb, m, ho, lo], out)]);
    }
    let (mg, kdim) = (m / g, cg * kh * kw);
    for gi in 0..g {
        let wt = Tensor::f32(vec![mg, kdim], wv[gi * mg * kdim..(gi + 1) * mg * kdim].to_vec());
        for n in 0..nb {
            for y0 in (0..ho).step_by(ROWS) {
                let rows = ROWS.min(ho - y0);
                let mut col = vec![0f32; kdim * rows * lo];
                super::par::for_rows(&mut col, rows * lo, |k, o| {
                    let (ci, ki, kj) = (k / (kh * kw), k / kw % kh, k % kw);
                    let plane = &xv[(n * c + gi * cg + ci) * h * l..(n * c + gi * cg + ci + 1) * h * l];
                    for (y, dst) in o.chunks_exact_mut(lo).enumerate() { walk(plane, y0 + y, ki, kj, dst, &|d, v| *d = v); }
                });
                let y = matmul(&[Some(&wt), Some(&Tensor::f32(vec![kdim, rows * lo], col))], false, false, 1.0, false)?;
                for (mi, r) in y[0].as_f32()?.chunks_exact(rows * lo).enumerate() {
                    let oc = gi * mg + mi;
                    let at = ((n * m + oc) * ho + y0) * lo;
                    let b = bias.map_or(0.0, |b| b[oc]);
                    for (o, &v) in out[at..at + rows * lo].iter_mut().zip(r) { *o = v + b; }
                }
            }
        }
    }
    Ok(vec![Tensor::f32(vec![nb, m, ho, lo], out)])
}

/// magi.313: out[o] = x[src(o)] for the output in row-major order, src stepping by `pst` per output dim; chunks of the
/// output on the resident pool, each starting its walk from its own first position
pub(crate) fn permute<T: Copy + Send + Sync>(x: &[T], shape: &[usize], pst: &[usize]) -> Vec<T> {
    let n: usize = shape.iter().product();
    if n == 0 { return Vec::new(); }
    let rank = shape.len();
    let mut out = vec![x[0]; n];
    let len = 16384usize;
    let nth = if n < 2 * len { 1 } else { super::par::threads() };
    super::par::chunks(&mut out, len, nth, |ci, chunk| {
        let mut counter = vec![0usize; rank];
        let mut rest = ci * len;
        let mut cur = 0usize;
        for d in (0..rank).rev() {
            counter[d] = rest % shape[d];
            rest /= shape[d];
            cur += counter[d] * pst[d];
        }
        // axes of one value change nothing; the last other axis is walked in one go
        let Some(last) = (0..rank).rev().find(|&d| shape[d] != 1) else { chunk.fill(x[0]); return };
        let mut done = 0;
        while done < chunk.len() {
            let run = (shape[last] - counter[last]).min(chunk.len() - done);
            let slots = &mut chunk[done..done + run];
            if pst[last] == 1 { slots.copy_from_slice(&x[cur..cur + run]); }
            else { for (slot, v) in slots.iter_mut().zip(x[cur..].iter().step_by(pst[last])) { *slot = *v; } }
            done += run;
            cur -= counter[last] * pst[last];
            counter[last] = 0;
            for d in (0..last).rev() {
                counter[d] += 1;
                cur += pst[d];
                if counter[d] < shape[d] { break; }
                cur -= pst[d] * counter[d];
                counter[d] = 0;
            }
        }
    });
    out
}

fn transpose(node: &Node, ins: &[Option<&Tensor>]) -> R {
    let a = get(ins, 0)?;
    let rank = a.shape.len();
    let perm: Vec<usize> = match node.attr_ints("perm") {
        Some(p) => p.iter().map(|&x| x as usize).collect(),
        None => (0..rank).rev().collect(),
    };
    let shape: Vec<usize> = perm.iter().map(|&p| a.shape[p]).collect();
    let ist = strides(&a.shape);
    let n = a.len();
    let pst: Vec<usize> = perm.iter().map(|&p| ist[p]).collect();
    // magi.313: the strided walk per chunk of the output on the pool, no index table (same elements)
    macro_rules! fast { ($v:expr, $C:ident) => { return Ok(vec![Tensor { shape: shape.clone(), data: Data::$C(permute(&$v, &shape, &pst)) }]) }; }
    match &a.data {
        Data::F32(v) => fast!(v, F32),
        Data::I64(v) => fast!(v, I64),
        Data::I32(v) => fast!(v, I32),
        Data::U8(v) => fast!(v, U8),
        Data::I8(v) => fast!(v, I8),
        Data::Bool(v) => fast!(v, Bool),
        Data::Str(_) => {}
        Data::Packed(..) => return Err("Transpose of packed weights".into()),
    }
    let mut idx = Vec::with_capacity(n);
    let mut counter = vec![0usize; rank];
    let mut cur = 0usize;
    for _ in 0..n {
        idx.push(cur);
        for d in (0..rank).rev() {
            counter[d] += 1;
            cur += pst[d];
            if counter[d] < shape[d] {
                break;
            }
            cur -= pst[d] * counter[d];
            counter[d] = 0;
        }
    }
    Ok(vec![a.take(&idx, shape)])
}

fn concat(node: &Node, ins: &[Option<&Tensor>]) -> R {
    let ts: Vec<&Tensor> = ins.iter().flatten().copied().collect();
    let first = ts.first().ok_or("Concat needs inputs")?;
    let rank = first.shape.len();
    let axis = norm_axis(node.attr_i("axis", 0), rank)?;
    let outer: usize = first.shape[..axis].iter().product();
    let mut shape = first.shape.clone();
    shape[axis] = ts.iter().map(|t| t.shape[axis]).sum();
    // each input in turn gives the block of values that lie side by side in it
    let blocks: Vec<usize> = ts.iter().map(|t| t.shape[axis..].iter().product()).collect();
    macro_rules! go {
        ($C:ident) => {{
            let srcs: Vec<&Vec<_>> = ts.iter().map(|t| match &t.data { Data::$C(v) => Ok(v), _ => Err("Concat: mixed types".to_string()) }).collect::<Result<_, _>>()?;
            let mut out = Vec::with_capacity(shape.iter().product());
            for o in 0..outer {
                for (v, &n) in srcs.iter().zip(&blocks) { out.extend_from_slice(&v[o * n..(o + 1) * n]); }
            }
            Data::$C(out)
        }};
    }
    let data = match &first.data {
        Data::F32(_) => go!(F32),
        Data::I64(_) => go!(I64),
        Data::I32(_) => go!(I32),
        Data::Bool(_) => go!(Bool),
        Data::U8(_) => go!(U8),
        Data::I8(_) => go!(I8),
        Data::Str(_) => go!(Str),
        Data::Packed(..) => return Err("Concat of packed weights".into()),
    };
    Ok(vec![Tensor { shape, data }])
}

fn gather(node: &Node, ins: &[Option<&Tensor>]) -> R {
    let (a, ind) = (get(ins, 0)?, get(ins, 1)?);
    let axis = norm_axis(node.attr_i("axis", 0), a.shape.len())?;
    let indices = ind.to_i64_vec()?;
    let dim = a.shape[axis] as i64;
    let outer: usize = a.shape[..axis].iter().product();
    let inner: usize = a.shape[axis + 1..].iter().product();
    let mut idx = Vec::with_capacity(outer * indices.len() * inner);
    for o in 0..outer {
        for &i in &indices {
            let i = if i < 0 { i + dim } else { i };
            if i < 0 || i >= dim {
                return Err(format!("Gather index {i} out of range {dim}"));
            }
            for k in 0..inner {
                idx.push((o * dim as usize + i as usize) * inner + k);
            }
        }
    }
    let mut shape = a.shape[..axis].to_vec();
    shape.extend_from_slice(&ind.shape);
    shape.extend_from_slice(&a.shape[axis + 1..]);
    Ok(vec![a.take(&idx, shape)])
}

/// Slice without gaps: copied in blocks as long as the values lie side by side.
fn slice_whole(a: &Tensor, starts: &[i64], ends: &[i64], axes: &[usize]) -> Tensor {
    let mut ranges: Vec<(usize, usize)> = a.shape.iter().map(|&d| (0, d)).collect();
    for (k, &ax) in axes.iter().enumerate() {
        let d = a.shape[ax] as i64;
        let place = |v: i64| (if v < 0 { v + d } else { v }).clamp(0, d) as usize;
        ranges[ax] = (place(starts[k]), place(ends[k]).max(place(starts[k])));
    }
    let shape: Vec<usize> = ranges.iter().map(|r| r.1 - r.0).collect();
    // the last axis that is cut: from there on every index follows the one before
    let cut = (0..shape.len()).rev().find(|&i| shape[i] != a.shape[i]).unwrap_or(0);
    let block: usize = shape[cut..].iter().product();
    let st = strides(&a.shape);
    let mut at = vec![0usize];
    for (d, r) in ranges.iter().enumerate().take(cut) { at = at.iter().flat_map(|&b| (r.0..r.1).map(move |x| (b, x))).map(|(b, x)| b + x * st[d]).collect(); }
    if let Some(r) = ranges.get(cut) { for b in &mut at { *b += r.0 * st[cut]; } }
    if block == 0 { at.clear(); }
    a.take_blocks(block, &at, shape)
}

fn slice(ins: &[Option<&Tensor>]) -> R {
    let a = get(ins, 0)?;
    let starts = get(ins, 1)?.to_i64_vec()?;
    let ends = get(ins, 2)?.to_i64_vec()?;
    let rank = a.shape.len();
    let axes: Vec<usize> = match opt(ins, 3) {
        Some(t) => t.to_i64_vec()?.iter().map(|&x| norm_axis(x, rank)).collect::<Result<_, _>>()?,
        None => (0..starts.len()).collect(),
    };
    let steps = match opt(ins, 4) {
        Some(t) => t.to_i64_vec()?,
        None => vec![1; starts.len()],
    };
    if steps.iter().all(|&s| s == 1) { return Ok(vec![slice_whole(a, &starts, &ends, &axes)]); }
    let mut ranges: Vec<Vec<usize>> = a.shape.iter().map(|&d| (0..d).collect()).collect();
    for (k, &ax) in axes.iter().enumerate() {
        let d = a.shape[ax] as i64;
        let step = steps[k];
        if step == 0 {
            return Err("Slice step 0".into());
        }
        let clampv = |v: i64, lo: i64, hi: i64| v.max(lo).min(hi);
        let mut s = starts[k];
        let mut e = ends[k];
        if s < 0 {
            s += d;
        }
        if e < 0 {
            e += d;
        }
        let v: Vec<usize> = if step > 0 {
            let (s, e) = (clampv(s, 0, d), clampv(e, 0, d));
            (s..e).step_by(step as usize).map(|x| x as usize).collect()
        } else {
            let (s, e) = (clampv(s, -1, d - 1), clampv(e, -1, d - 1));
            let mut out = Vec::new();
            let mut x = s;
            while x > e {
                out.push(x as usize);
                x += step;
            }
            out
        };
        ranges[ax] = v;
    }
    let st = strides(&a.shape);
    let shape: Vec<usize> = ranges.iter().map(|r| r.len()).collect();
    let mut idx = vec![0usize];
    for (d, r) in ranges.iter().enumerate() {
        let mut next = Vec::with_capacity(idx.len() * r.len());
        for &base in &idx {
            for &x in r {
                next.push(base + x * st[d]);
            }
        }
        idx = next;
    }
    if shape.iter().product::<usize>() == 0 {
        idx.clear();
    }
    Ok(vec![a.take(&idx, shape)])
}

fn expand(ins: &[Option<&Tensor>]) -> R {
    let (a, s) = (get(ins, 0)?, get(ins, 1)?.to_i64_vec()?);
    let target: Vec<usize> = s.iter().map(|&d| d as usize).collect();
    let shape = broadcast_shape(&a.shape, &target)?;
    //copied as contiguous blocks (the trailing dims not broadcast), not element by element through an index
    //vector: HY-MT expands its KV cache every step (GQA), where the per-element path took ~30% of a step
    let (block, starts) = broadcast_blocks(&a.shape, &shape);
    Ok(vec![a.take_blocks(block, &starts, shape)])
}

fn cumsum(node: &Node, ins: &[Option<&Tensor>]) -> R {
    let a = get(ins, 0)?;
    let axis = norm_axis(get(ins, 1)?.to_i64_vec()?[0], a.shape.len())?;
    let (excl, rev) = (node.attr_i("exclusive", 0) != 0, node.attr_i("reverse", 0) != 0);
    let outer: usize = a.shape[..axis].iter().product();
    let d = a.shape[axis];
    let inner: usize = a.shape[axis + 1..].iter().product();
    macro_rules! go {
        ($v:expr, $C:ident, $zero:expr) => {{
            let mut out = $v.clone();
            for o in 0..outer {
                for k in 0..inner {
                    let mut acc = $zero;
                    let order: Vec<usize> = if rev { (0..d).rev().collect() } else { (0..d).collect() };
                    for &i in &order {
                        let p = (o * d + i) * inner + k;
                        let x = $v[p];
                        if excl {
                            out[p] = acc;
                            acc = acc + x;
                        } else {
                            acc = acc + x;
                            out[p] = acc;
                        }
                    }
                }
            }
            Data::$C(out)
        }};
    }
    let data = match &a.data {
        Data::I64(v) => go!(v, I64, 0i64),
        Data::I32(v) => go!(v, I32, 0i32),
        Data::F32(v) => go!(v, F32, 0.0f32),
        _ => return Err("CumSum: unsupported type".into()),
    };
    Ok(vec![Tensor { shape: a.shape.clone(), data }])
}

fn constant_of_shape(node: &Node, ins: &[Option<&Tensor>]) -> R {
    let s: Vec<usize> = get(ins, 0)?.to_i64_vec()?.iter().map(|&d| d as usize).collect();
    let n: usize = s.iter().product();
    let data = match node.attrs.get("value") {
        Some(Attr::Tensor(t)) => match &t.data {
            Data::F32(v) => Data::F32(vec![v[0]; n]),
            Data::I64(v) => Data::I64(vec![v[0]; n]),
            Data::I32(v) => Data::I32(vec![v[0]; n]),
            Data::Bool(v) => Data::Bool(vec![v[0]; n]),
            _ => return Err("ConstantOfShape: unsupported value type".into()),
        },
        _ => Data::F32(vec![0.0; n]),
    };
    Ok(vec![Tensor { shape: s, data }])
}

fn pad(node: &Node, ins: &[Option<&Tensor>]) -> R {
    let a = get(ins, 0)?;
    let x = a.as_f32()?;
    let pads = get(ins, 1)?.to_i64_vec()?;
    let cval = opt(ins, 2).map(|t| t.as_f32().map(|v| v.first().copied().unwrap_or(0.0))).transpose()?.unwrap_or(0.0);
    let mode = node.attr_s("mode").map(|m| String::from_utf8_lossy(m).into_owned()).unwrap_or_else(|| "constant".into());
    let rank = a.shape.len();
    let mut axes: Vec<usize> = (0..rank).collect();
    if let Some(t) = opt(ins, 3) {
        axes = t.to_i64_vec()?.iter().map(|&v| norm_axis(v, rank)).collect::<Result<_, _>>()?;
    }
    let mut before = vec![0i64; rank];
    let mut after = vec![0i64; rank];
    for (k, &ax) in axes.iter().enumerate() {
        before[ax] = pads[k];
        after[ax] = pads[k + axes.len()];
    }
    let shape: Vec<usize> = (0..rank).map(|d| (a.shape[d] as i64 + before[d] + after[d]) as usize).collect();
    let n: usize = shape.iter().product();
    let ost = strides(&shape);
    let ist = strides(&a.shape);
    // magi.313: constant padding row by row (the last dim) on the pool: a row is the fill or a copy of a source row
    // between its fills (same values, no per-element division)
    if mode == "constant" && rank > 0 && n > 0 && before.iter().chain(after.iter()).all(|&p| p >= 0) {
        let last = shape[rank - 1];
        let (b0, src_last) = (before[rank - 1] as usize, a.shape[rank - 1]);
        let rows = n / last;
        let per = (16384 / last).max(1);
        let nth = if n < 32768 { 1 } else { super::par::threads() };
        let mut out = vec![cval; n];
        super::par::chunks(&mut out, per * last, nth, |ci, chunk| {
            for (k, row) in chunk.chunks_mut(last).enumerate() {
                let r = ci * per + k;
                let o = r * last;
                let mut src = 0usize;
                let mut inside = true;
                for d in 0..rank - 1 {
                    let c = (o / ost[d]) % shape[d];
                    let i = c as i64 - before[d];
                    if i < 0 || i >= a.shape[d] as i64 { inside = false; break; }
                    src += i as usize * ist[d];
                }
                if inside && src_last > 0 { row[b0..b0 + src_last].copy_from_slice(&x[src..src + src_last]); }
            }
        });
        let _ = rows;
        return Ok(vec![Tensor::f32(shape, out)]);
    }
    let mut out = vec![cval; n];
    for (o, slot) in out.iter_mut().enumerate() {
        let mut src = 0usize;
        let mut inside = true;
        for d in 0..rank {
            let c = (o / ost[d]) % shape[d];
            let mut i = c as i64 - before[d];
            let dim = a.shape[d] as i64;
            if i < 0 || i >= dim {
                match mode.as_str() {
                    "reflect" => {
                        if dim == 1 {
                            i = 0;
                        } else {
                            let period = 2 * (dim - 1);
                            i = i.rem_euclid(period);
                            if i >= dim {
                                i = period - i;
                            }
                        }
                    }
                    "edge" => i = i.clamp(0, dim - 1),
                    _ => {
                        inside = false;
                        break;
                    }
                }
            }
            src += i as usize * ist[d];
        }
        if inside {
            *slot = x[src];
        }
    }
    Ok(vec![Tensor::f32(shape, out)])
}

fn reduce_max(node: &Node, ins: &[Option<&Tensor>]) -> R {
    let a = get(ins, 0)?;
    let rank = a.shape.len();
    let keep = node.attr_i("keepdims", 1) != 0;
    let axes: Vec<usize> = match node.attr_ints("axes").map(|v| v.to_vec()).or_else(|| opt(ins, 1).and_then(|t| t.to_i64_vec().ok())) {
        Some(v) if !v.is_empty() => v.iter().map(|&x| norm_axis(x, rank)).collect::<Result<_, _>>()?,
        _ => (0..rank).collect(),
    };
    let oshape_keep: Vec<usize> = (0..rank).map(|d| if axes.contains(&d) { 1 } else { a.shape[d] }).collect();
    let n: usize = oshape_keep.iter().product();
    let ist = strides(&a.shape);
    let ost = strides(&oshape_keep);
    let place = |i: usize| (0..rank).filter(|d| !axes.contains(d)).map(|d| (i / ist[d]) % a.shape[d] * ost[d]).sum::<usize>();
    macro_rules! go {
        ($x:expr, $low:expr) => {{
            let mut out = vec![$low; n];
            for (i, &v) in $x.iter().enumerate() {
                let o = &mut out[place(i)];
                if v > *o || v != v { *o = v; } // v != v: NaN
            }
            out
        }};
    }
    let data = match &a.data {
        Data::F32(x) => Data::F32(go!(x, f32::NEG_INFINITY)),
        Data::I64(x) => Data::I64(go!(x, i64::MIN)),
        _ => return Err(format!("ReduceMax: expected float or int64, got {}", a.type_name())),
    };
    let shape = if keep { oshape_keep } else { (0..rank).filter(|d| !axes.contains(d)).map(|d| a.shape[d]).collect() };
    Ok(vec![Tensor { shape, data }])
}

// ---------------------------------------------------------------- NN ops

fn softmax(node: &Node, ins: &[Option<&Tensor>]) -> R {
    let a = get(ins, 0)?;
    let x = a.as_f32()?;
    let axis = norm_axis(node.attr_i("axis", -1), a.shape.len())?;
    if axis != a.shape.len() - 1 {
        return Err("Softmax only over the last axis is supported".into());
    }
    let d = a.shape[axis];
    let mut out = x.to_vec();
    let rows = if a.shape.len() >= 2 { a.shape[a.shape.len() - 2] } else { 1 };
    if node.attr_i(super::CAUSAL_ROWS, 0) != 0 && rows > 1 {
        // S new tokens over L = past + S keys: row i sees the first past + i + 1 keys (see CAUSAL_ROWS)
        if rows > d { return Err("causal Softmax: more new tokens than keys".into()); }
        let past = d - rows;
        super::par::for_rows(&mut out, d, |r, row| {
            let seen = past + r % rows + 1;
            mlas_softmax_row(&mut row[..seen]);
            row[seen..].fill(0.0);
        });
    } else {
        super::par::for_rows(&mut out, d, |_, row| mlas_softmax_row(row));
    }
    Ok(vec![Tensor::f32(a.shape.clone(), out)])
}

fn layer_norm(node: &Node, ins: &[Option<&Tensor>], _skip: Option<()>) -> R {
    let a = get(ins, 0)?;
    let x = a.as_f32()?;
    let gamma = get(ins, 1)?.as_f32()?;
    let beta = opt(ins, 2).map(|t| t.as_f32()).transpose()?;
    let eps = node.attr_f("epsilon", 1e-5);
    let axis = norm_axis(node.attr_i("axis", -1), a.shape.len())?;
    let d: usize = a.shape[axis..].iter().product();
    Ok(vec![Tensor::f32(a.shape.clone(), layer_norm_rows(x, d, gamma, beta, eps))])
}

/// LayerNormalization over rows of `d` values (the op's arithmetic; also used by the native Whisper).
pub(crate) fn layer_norm_rows(x: &[f32], d: usize, gamma: &[f32], beta: Option<&[f32]>, eps: f32) -> Vec<f32> {
    let mut out = vec![0.0f32; x.len()];
    // arm64 onnxruntime 1.30.0 kernel: Welford online mean/variance,
    // std = sqrt(var + eps), y = fma(gamma, (x - mean) / std, beta).
    super::par::for_rows(&mut out, d, |r, orow| {
        let row = &x[r * d..(r + 1) * d];
        let (mut mean, mut m2) = (0.0f32, 0.0f32);
        for (i, &v) in row.iter().enumerate() {
            let delta = v - mean;
            mean += delta / (i + 1) as f32;
            m2 = delta.mul_add(v - mean, m2);
        }
        let std = (m2 / d as f32 + eps).sqrt();
        for i in 0..d {
            let n = (row[i] - mean) / std;
            orow[i] = match beta {
                Some(b) => gamma[i].mul_add(n, b[i]),
                None => n * gamma[i],
            };
        }
    });
    out
}

fn skip_layer_norm(node: &Node, ins: &[Option<&Tensor>]) -> R {
    // input, skip, gamma, beta?, bias?
    let a = get(ins, 0)?;
    let skip = get(ins, 1)?.as_f32()?;
    let x = a.as_f32()?;
    let bias = opt(ins, 4).map(|t| t.as_f32()).transpose()?;
    let d = *a.shape.last().unwrap();
    let mut sum = vec![0.0f32; x.len()];
    for i in 0..x.len() {
        sum[i] = x[i] + skip[i % skip.len()] + bias.map_or(0.0, |b| b[i % d]);
    }
    let t = Tensor::f32(a.shape.clone(), sum.clone());
    let mut outs = layer_norm(node, &[Some(&t), opt(ins, 2), opt(ins, 3)], None)?;
    // optional outputs: mean, inv_std_var, input_skip_bias_sum
    outs.push(Tensor::f32(vec![0], vec![]));
    outs.push(Tensor::f32(vec![0], vec![]));
    outs.push(Tensor::f32(a.shape.clone(), sum));
    Ok(outs)
}

/// Batched float MatMul with numpy broadcasting (optionally transposed
/// inner matrices and an output scale, as com.microsoft.FusedMatMul).
fn b_const(node: &Node) -> bool {
    node.const_inputs.get(1).copied().unwrap_or(false)
}

/// MLAS SGEMM K-block size: 256 when B is a constant (prepacked by ORT),
/// otherwise derived from N and K as MlasSgemmOperation does.
pub(crate) fn sgemm_stride_k(n: usize, k: usize, b_const: bool) -> usize {
    if b_const || k == 0 {
        return 256;
    }
    let (mut sn, mut sk) = (128usize, 128usize);
    if n >= k {
        while sk / 2 >= k {
            sn *= 2;
            sk /= 2;
        }
    } else {
        while sn > 16 && sn / 2 >= n {
            sk *= 2;
            sn /= 2;
        }
    }
    let _ = sn;
    sk
}

#[allow(dead_code)]
fn matmul(ins: &[Option<&Tensor>], ta: bool, tb: bool, alpha: f32, b_const: bool) -> R {
    matmul_shaped(ins, None, None, ta, tb, alpha, b_const, false)
}

/// `rows_as_one`: every row of A is computed as it would be alone (the K-blocking of one row), for a cached
/// decoder that reads several new tokens in one call (see onnx::PER_POSITION).
#[allow(clippy::too_many_arguments)]
fn matmul_shaped(ins: &[Option<&Tensor>], sa: Option<Vec<usize>>, sb: Option<Vec<usize>>, ta: bool, tb: bool, alpha: f32, b_const: bool, rows_as_one: bool) -> R {
    let (a, b) = (get(ins, 0)?, get(ins, 1)?);
    let (x, y) = (a.as_f32()?, b.as_f32()?);
    let a_shape: &[usize] = sa.as_deref().unwrap_or(&a.shape);
    let b_shape: &[usize] = sb.as_deref().unwrap_or(&b.shape);
    let (ar, br) = (a_shape.len(), b_shape.len());
    if ar < 2 || br < 2 {
        return Err("MatMul with rank < 2 not supported".into());
    }
    let (m, k) = if ta { (a_shape[ar - 1], a_shape[ar - 2]) } else { (a_shape[ar - 2], a_shape[ar - 1]) };
    let (k2, n) = if tb { (b_shape[br - 1], b_shape[br - 2]) } else { (b_shape[br - 2], b_shape[br - 1]) };
    if k != k2 {
        return Err(format!("MatMul inner dims {k} != {k2}"));
    }
    let batch = broadcast_shape(&a_shape[..ar - 2], &b_shape[..br - 2])?;
    let ia = broadcast_index(&a_shape[..ar - 2], &batch);
    let ib = broadcast_index(&b_shape[..br - 2], &batch);
    let mut out = vec![0.0f32; ia.len() * m * n];
    if k == 0 {
        // an empty sum: zeros, as ORT returns (and sgemm_stride_k would never end with k == 0)
        let mut shape = batch.clone();
        shape.extend([m, n]);
        return Ok(vec![Tensor::f32(shape, out)]);
    }
    // M == 1 with a dynamic B takes MLAS's GEMV path: one fma chain over K.
    let skb = if (m == 1 || rows_as_one) && !b_const { k.max(1) } else { sgemm_stride_k(n, k, b_const) };
    // one batch (attention head ...) per task when there are several: each output keeps its order
    // rows i0..i1 of one batch (attention head ...): each output keeps its own fma order, so a split by
    // batch or by rows cannot change any value; `m` below is the row count of this part
    let full_m = m;
    let run_rows = |bi: usize, i0: usize, i1: usize, o: &mut [f32]| {
        let m = i1 - i0;
        let (pa, pb) = (ia[bi], ib[bi]);
        let xa = if ta { &x[pa * full_m * k..(pa + 1) * full_m * k] } else { &x[pa * full_m * k + i0 * k..pa * full_m * k + i1 * k] };
        let yb_raw = &y[pb * k * n..(pb + 1) * k * n];
        // one row times a transposed B in one K-block (MLAS's GEMV case, attention q.K^T in a decoder step):
        // each output is the fma chain over k of a row of B as stored, then alpha, the same arithmetic as the
        // tiled path on the transposed copy, without building that copy every step
        if m == 1 && tb && skb >= k && !ta && std::env::var_os("RTRANSLATOR_NO_GEMV_TB").is_none() {
            super::par::for_column_chunks(o, 1, n, |j0, j1, o| {
                for j in j0..j1 {
                    let brow = &yb_raw[j * k..(j + 1) * k];
                    let mut c = 0f32;
                    for (av, bv) in xa.iter().zip(brow) { c = av.mul_add(*bv, c); }
                    o[j - j0] = if alpha == 1.0 { c } else { c * alpha };
                }
            });
            return;
        }
        // B as [k][n] so the column loop is contiguous.
        let yt: Vec<f32>;
        let yb: &[f32] = if tb {
            yt = (0..k * n).map(|idx| yb_raw[(idx % n) * k + idx / n]).collect();
            &yt
        } else {
            yb_raw
        };
        // MLAS SGEMM order per output: fma chain over k within K-blocks,
        // alpha per block, blocks added to C. Vectorised across columns only.
        super::par::for_column_chunks_k(o, m, n, k, |j0, j1, o| {
            #[cfg(target_arch = "aarch64")]
            {
                // SAFETY: xa holds m * k values, yb k * n, o m rows of j1 - j0 columns, j1 <= n; NEON is part of aarch64
                unsafe { sgemm_neon(xa, yb, m, n, k, ta, j0, j1, skb, alpha, o) };
                return;
            }
            #[allow(unreachable_code)]
            let w = j1 - j0;
            let mut acc = vec![0.0f32; w];
            for i in 0..m {
                let mut k0 = 0;
                while k0 < k {
                    acc.iter_mut().for_each(|v| *v = 0.0);
                    for t in k0..(k0 + skb).min(k) {
                        let av = if ta { xa[t * m + i] } else { xa[i * k + t] };
                        let brow = &yb[t * n + j0..t * n + j1];
                        for (c, &bv) in acc.iter_mut().zip(brow) {
                            *c = av.mul_add(bv, *c);
                        }
                    }
                    let orow = &mut o[i * w..(i + 1) * w];
                    for (c, &blk) in orow.iter_mut().zip(&acc) {
                        let blk = if alpha == 1.0 { blk } else { blk * alpha };
                        *c = if k0 == 0 { blk } else { *c + blk };
                    }
                    k0 += skb;
                }
            }
        });
        };
    let nb = ia.len();
    let nth = super::par::threads();
    // split by heads when the output is large, or when the work is (a decoder step's attention x V: 12 heads of
    // one row x 64 columns over 500 positions, 768 outputs but 384k multiply-adds, ran on one thread)
    if nb >= 2 && nth > 1 && (m * n * nb > 4096 || m * n * k * nb > (1 << 17)) {
        // enough tasks for every worker: each head split by rows (row-major A only) into parts of >= 8 rows
        let split = if ta || std::env::var_os("RTRANSLATOR_NO_ROW_SPLIT").is_some() { 1 } else { (4 * nth).div_ceil(nb).min(m / 8).max(1) };
        let rp = m.div_ceil(split);
        let parts = m.div_ceil(rp);
        let op = &super::par::SendPtr(out.as_mut_ptr());
        super::pool::run(nb * parts, nth, &|t| super::par::serial(|| {
            let (bi, pi) = (t / parts, t % parts);
            let (i0, i1) = (pi * rp, ((pi + 1) * rp).min(m));
            // SAFETY: disjoint rows of the output (nb * m * n values, which outlive the call), one task each
            let o = unsafe { std::slice::from_raw_parts_mut(op.0.add(bi * m * n + i0 * n), (i1 - i0) * n) };
            run_rows(bi, i0, i1, o);
        }));
    } else {
        for (bi, o) in out.chunks_mut(m * n).enumerate() { run_rows(bi, 0, m, o); }
    }
    let mut shape = batch;
    shape.push(m);
    shape.push(n);
    Ok(vec![Tensor::f32(shape, out)])
}

/// The SGEMM above as a NEON register-blocked kernel (4 rows x 16 columns of accumulators): per output the
/// same fma chain over each K-block (vfmaq_f32 is the fused multiply-add of `mul_add`), alpha per block,
/// blocks added to C, so the results are identical to the portable loop.
///
/// # Safety
/// `xa` holds m * k values, `yb` k * n, `o` m * (j1 - j0), and j0 <= j1 <= n.
#[cfg(target_arch = "aarch64")]
#[allow(clippy::too_many_arguments)]
unsafe fn sgemm_neon(xa: &[f32], yb: &[f32], m: usize, n: usize, k: usize, ta: bool, j0: usize, j1: usize, skb: usize, alpha: f32, o: &mut [f32]) {
    use std::arch::aarch64::*;
    let w = j1 - j0;
    let a_at = |i: usize, t: usize| if ta { *xa.get_unchecked(t * m + i) } else { *xa.get_unchecked(i * k + t) };
    let mut i = 0;
    // full 8-row blocks: A packed as [t][8] once per block, 8x12 register tile (24 accumulators), the same
    // fma chain per output (vfmaq_laneq is the fused multiply-add of the broadcast lane), then the 4x16 code
    // below for the columns and rows left over
    if std::env::var_os("RTRANSLATOR_NO_SGEMM8").is_none() && m >= 8 && w >= 12 {
        let blocks = m / 8;
        // A packed as [block][t][8] and B one 12-column strip [t][12] at a time, both read in order (B as stored
        // is a row of n per t: a new cache line every step); the strip serves every row block
        let mut apack = vec![0f32; blocks * k * 8];
        for bl in 0..blocks { for t in 0..k { for r in 0..8 { apack[(bl * k + t) * 8 + r] = a_at(bl * 8 + r, t); } } }
        let mut bpack = vec![0f32; k * 12];
        let mut j = j0;
        while j + 12 <= j1 {
            for t in 0..k { bpack[t * 12..t * 12 + 12].copy_from_slice(&yb[t * n + j..t * n + j + 12]); }
            for bl in 0..blocks {
                let i = bl * 8;
                let mut k0 = 0;
                while k0 < k {
                    let mut acc = [[vdupq_n_f32(0.0); 3]; 8];
                    for t in k0..(k0 + skb).min(k) {
                        let bp = bpack.as_ptr().add(t * 12);
                        let (b0, b1, b2) = (vld1q_f32(bp), vld1q_f32(bp.add(4)), vld1q_f32(bp.add(8)));
                        let ap = apack.as_ptr().add((bl * k + t) * 8);
                        let (a0, a1) = (vld1q_f32(ap), vld1q_f32(ap.add(4)));
                        macro_rules! row { ($r:expr, $a:expr, $l:expr) => {
                            acc[$r][0] = vfmaq_laneq_f32::<$l>(acc[$r][0], b0, $a);
                            acc[$r][1] = vfmaq_laneq_f32::<$l>(acc[$r][1], b1, $a);
                            acc[$r][2] = vfmaq_laneq_f32::<$l>(acc[$r][2], b2, $a);
                        } }
                        row!(0, a0, 0); row!(1, a0, 1); row!(2, a0, 2); row!(3, a0, 3);
                        row!(4, a1, 0); row!(5, a1, 1); row!(6, a1, 2); row!(7, a1, 3);
                    }
                    for r in 0..8 {
                        for v in 0..3 {
                            let mut blk = acc[r][v];
                            if alpha != 1.0 { blk = vmulq_n_f32(blk, alpha); }
                            let cp = o.as_mut_ptr().add((i + r) * w + (j - j0) + 4 * v);
                            let c = if k0 == 0 { blk } else { vaddq_f32(vld1q_f32(cp), blk) };
                            vst1q_f32(cp, c);
                        }
                    }
                    k0 += skb;
                }
            }
            j += 12;
        }
        // columns j..j1 of these rows: the 4x16 code, two 4-row passes per block
        for bl in 0..blocks { for half in 0..2 { sgemm_tail(&a_at, yb, n, k, bl * 8 + 4 * half, 4, j, j0, j1, w, skb, alpha, o); } }
        i = blocks * 8;
    }
    while i < m {
        let rows = (m - i).min(4);
        sgemm_tail(&a_at, yb, n, k, i, rows, j0, j0, j1, w, skb, alpha, o);
        i += 4;
    }
}

/// Rows i..i+rows (rows <= 4), columns js..j1 of the SGEMM: 4x16 vector tiles, scalar for < 4 columns.
///
/// # Safety
/// As `sgemm_neon`, with i + rows <= m and j0 <= js.
#[cfg(target_arch = "aarch64")]
#[allow(clippy::too_many_arguments)]
#[inline(always)]
unsafe fn sgemm_tail(a_at: &impl Fn(usize, usize) -> f32, yb: &[f32], n: usize, k: usize, i: usize, rows: usize, js: usize, j0: usize, j1: usize, w: usize, skb: usize, alpha: f32, o: &mut [f32]) {
    use std::arch::aarch64::*;
    {
        let mut j = js;
        while j < j1 {
            let vecs = ((j1 - j) / 4).min(4);
            if vecs == 0 {
                // fewer than 4 columns left: scalar, same order
                for r in 0..rows {
                    for jj in j..j1 {
                        let mut k0 = 0;
                        while k0 < k {
                            let mut blk = 0f32;
                            for t in k0..(k0 + skb).min(k) { blk = a_at(i + r, t).mul_add(*yb.get_unchecked(t * n + jj), blk); }
                            let blk = if alpha == 1.0 { blk } else { blk * alpha };
                            let c = o.get_unchecked_mut((i + r) * w + jj - j0);
                            *c = if k0 == 0 { blk } else { *c + blk };
                            k0 += skb;
                        }
                    }
                }
                break;
            }
            let mut k0 = 0;
            while k0 < k {
                let mut acc = [[vdupq_n_f32(0.0); 4]; 4];
                for t in k0..(k0 + skb).min(k) {
                    let bp = yb.as_ptr().add(t * n + j);
                    let mut bv = [vdupq_n_f32(0.0); 4];
                    for v in 0..vecs { bv[v] = vld1q_f32(bp.add(4 * v)); }
                    for r in 0..rows {
                        let av = vdupq_n_f32(a_at(i + r, t));
                        for v in 0..vecs { acc[r][v] = vfmaq_f32(acc[r][v], bv[v], av); }
                    }
                }
                for r in 0..rows {
                    for v in 0..vecs {
                        let mut blk = acc[r][v];
                        if alpha != 1.0 { blk = vmulq_n_f32(blk, alpha); }
                        let cp = o.as_mut_ptr().add((i + r) * w + (j - j0) + 4 * v);
                        let c = if k0 == 0 { blk } else { vaddq_f32(vld1q_f32(cp), blk) };
                        vst1q_f32(cp, c);
                    }
                }
                k0 += skb;
            }
            j += 4 * vecs;
        }
    }
}

/// ONNX Constant: the value from the one attribute it carries (value, value_float(s), value_int(s)).
fn constant(node: &Node) -> R {
    use super::model::Attr;
    for (k, v) in &node.attrs {
        let t = match (k.as_str(), v) {
            ("value", Attr::Tensor(t)) => t.clone(),
            ("value_float", Attr::Float(f)) => Tensor::f32(vec![], vec![*f]),
            ("value_floats", Attr::Floats(f)) => Tensor::f32(vec![f.len()], f.clone()),
            ("value_int", Attr::Int(i)) => Tensor::i64(vec![], vec![*i]),
            ("value_ints", Attr::Ints(i)) => Tensor::i64(vec![i.len()], i.clone()),
            _ => continue,
        };
        return Ok(vec![t]);
    }
    Err(format!("{} (Constant): no supported value attribute", node.name))
}

#[cfg(test)]
mod constant_tests {
    use super::super::model::{Attr, Node};
    use super::super::tensor::Tensor;
    fn node(k: &str, v: Attr) -> Node {
        Node { name: "c".into(), op_type: "Constant".into(), domain: String::new(), inputs: vec![], outputs: vec!["y".into()],
               attrs: [(k.to_string(), v)].into_iter().collect(), const_inputs: vec![] }
    }
    #[test]
    fn constant_values() {
        let t = Tensor::f32(vec![2], vec![1.5, -2.0]);
        assert_eq!(super::constant(&node("value", Attr::Tensor(t.clone()))).unwrap()[0], t);
        assert_eq!(super::constant(&node("value_float", Attr::Float(3.0))).unwrap()[0], Tensor::f32(vec![], vec![3.0]));
        assert_eq!(super::constant(&node("value_ints", Attr::Ints(vec![4, 5]))).unwrap()[0], Tensor::i64(vec![2], vec![4, 5]));
        assert_eq!(super::constant(&node("value_int", Attr::Int(7))).unwrap()[0], Tensor::i64(vec![], vec![7]));
        assert!(super::constant(&node("sparse_value", Attr::Int(0))).is_err());
    }
}

fn if_(node: &Node, ins: &[Option<&Tensor>], scope: &[&HashMap<String, Tensor>]) -> R {
    let c = get(ins, 0)?;
    let cond = match &c.data {
        Data::Bool(v) => v[0],
        _ => c.to_i64_vec()?[0] != 0,
    };
    let g = match node.attrs.get(if cond { "then_branch" } else { "else_branch" }) {
        Some(Attr::Graph(g)) => g,
        _ => return Err("If: missing branch".into()),
    };
    let mut env = HashMap::new();
    super::run_graph(g, &mut env, scope)?;
    g.outputs
        .iter()
        .map(|o| {
            env.get(o).or_else(|| g.initializers.get(o)).or_else(|| scope.iter().find_map(|m| m.get(o))).or_else(|| super::shared_input(o)).cloned().ok_or_else(|| format!("If branch output {o} missing"))
        })
        .collect()
}

/// MLAS exp polynomial as used by MlasComputeSumExpF32Kernel (arm64 NEON).
fn mlas_exp_sum(v: f32) -> f32 {
    let x = v.max(-88.376_26_f32);
    let bias = 12582912.0f32;
    let biased = x.mul_add(std::f32::consts::LOG2_E, bias);
    let m = biased - bias;
    let mut r = m.mul_add(-6.931_457_5e-1, x);
    r = m.mul_add(-1.428_606_8e-6, r);
    let normal = f32::from_bits((biased.to_bits() << 23).wrapping_add(0x3f80_0000));
    let mut p = f32::from_bits(0x3ab4_a000); // 0x1.694000p-10
    p = p.mul_add(r, f32::from_bits(0x3c09_2f6e)); // 0x1.125edcp-7
    p = p.mul_add(r, f32::from_bits(0x3d2a_adad)); // 0x1.555b5ap-5
    p = p.mul_add(r, f32::from_bits(0x3e2a_aa28)); // 0x1.555450p-3
    p = p.mul_add(r, f32::from_bits(0x3eff_fffb)); // 0x1.fffff6p-2
    p = p.mul_add(r, 1.0);
    p = p.mul_add(r, 1.0);
    p * normal
}

/// Which onnxruntime CPU kernel family to reproduce. The default is the
/// SVE path used on the target phone (Pixel 10 Pro XL, Tensor G5: Armv9.2,
/// SVE2 128-bit); `RTRANSLATOR_ORT_NEON=1` selects the NEON-only kernels.
pub fn use_sve() -> bool {
    static V: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
    *V.get_or_init(|| std::env::var("RTRANSLATOR_ORT_NEON").map_or(true, |v| v != "1"))
}

/// The Softmax op's row kernel (also used by the native Whisper).
pub(crate) fn mlas_softmax_row(row: &mut [f32]) {
    if use_sve() { sve_softmax_row(row) } else { neon_softmax_row(row) }
}

/// FEXPA (SVE): 2^(i/64) fraction table indexed by bits [5:0], exponent from
/// bits [13:6].
fn fexpa(z: f32) -> f32 {
    static T: std::sync::OnceLock<[u32; 64]> = std::sync::OnceLock::new();
    let t = T.get_or_init(|| {
        let mut t = [0u32; 64];
        for (i, e) in t.iter_mut().enumerate() {
            *e = ((2f64.powf(i as f64 / 64.0) - 1.0) * 8388608.0).round() as u32;
        }
        t
    });
    let b = z.to_bits();
    f32::from_bits((((b >> 6) & 0xff) << 23) | t[(b & 63) as usize])
}

/// MLAS SVE exp used by the SVE SumExp kernel.
fn sve_exp(x: f32) -> f32 {
    let x = x.max(-88.0);
    let sh = f32::from_bits(0x4848_1fc0);
    let z = x.mul_add(std::f32::consts::LOG2_E, sh);
    let s = fexpa(z);
    let n = z - sh;
    let mut r = n.mul_add(-0.693_145_75, x);
    r = n.mul_add(f32::from_bits(0xb5bf_be8e), r);
    let p = (r * r).mul_add(0.5, r);
    s.mul_add(p, s)
}

/// MLAS SVE softmax row (VL = 128 bit): two predicated 4-lane accumulators
/// over 8-element steps, lane-wise sum, FADDV tree, then * (1/sum).
fn sve_softmax_row(row: &mut [f32]) {
    let mut mx = f32::NEG_INFINITY;
    for &v in row.iter() { mx = mx.max(v); }
    let neg = -mx;
    let n = row.len();
    let (mut a0, mut a1) = ([0.0f32; 4], [0.0f32; 4]);
    let mut i = 0;
    // whole 8-value steps with NEON: the same per-lane operations as sve_exp (fma, max, the FEXPA table
    // read per lane) and the same two 4-lane accumulators, so every value and sum is unchanged
    #[cfg(target_arch = "aarch64")]
    if std::env::var_os("RTRANSLATOR_NO_SOFTMAX_NEON").is_none() {
        unsafe { i = sve_softmax_steps(row, neg, &mut a0, &mut a1); }
    }
    while i < n {
        for l in 0..4 {
            if i + l < n { let e = sve_exp(row[i + l] + neg); row[i + l] = e; a0[l] += e; }
            if i + 4 + l < n { let e = sve_exp(row[i + 4 + l] + neg); row[i + 4 + l] = e; a1[l] += e; }
        }
        i += 8;
    }
    let a: Vec<f32> = (0..4).map(|l| a0[l] + a1[l]).collect();
    let s = (a[0] + a[1]) + (a[2] + a[3]);
    let inv = 1.0 / s;
    for v in row.iter_mut() { *v *= inv; }
}

/// sve_softmax_row's exp-and-sum over whole 8-value steps (NEON); returns the index after the last one.
#[cfg(target_arch = "aarch64")]
unsafe fn sve_softmax_steps(row: &mut [f32], neg: f32, a0: &mut [f32; 4], a1: &mut [f32; 4]) -> usize {
    use std::arch::aarch64::*;
    #[inline(always)]
    unsafe fn exp4(v: float32x4_t, neg: float32x4_t) -> float32x4_t {
        let x = vmaxq_f32(vaddq_f32(v, neg), vdupq_n_f32(-88.0));
        let sh = vdupq_n_f32(f32::from_bits(0x4848_1fc0));
        let z = vfmaq_f32(sh, x, vdupq_n_f32(std::f32::consts::LOG2_E));
        let mut zb = [0u32; 4];
        vst1q_u32(zb.as_mut_ptr(), vreinterpretq_u32_f32(z));
        let sv = [fexpa(f32::from_bits(zb[0])), fexpa(f32::from_bits(zb[1])), fexpa(f32::from_bits(zb[2])), fexpa(f32::from_bits(zb[3]))];
        let s = vld1q_f32(sv.as_ptr());
        let nn = vsubq_f32(z, sh);
        let mut r = vfmaq_f32(x, nn, vdupq_n_f32(-0.693_145_75));
        r = vfmaq_f32(r, nn, vdupq_n_f32(f32::from_bits(0xb5bf_be8e)));
        let p = vfmaq_f32(r, vmulq_f32(r, r), vdupq_n_f32(0.5));
        vfmaq_f32(s, s, p)
    }
    let n = row.len();
    let negv = vdupq_n_f32(neg);
    let (mut s0, mut s1) = (vld1q_f32(a0.as_ptr()), vld1q_f32(a1.as_ptr()));
    let mut i = 0;
    let p = row.as_mut_ptr();
    while i + 8 <= n {
        let e0 = exp4(vld1q_f32(p.add(i)), negv);
        let e1 = exp4(vld1q_f32(p.add(i + 4)), negv);
        vst1q_f32(p.add(i), e0);
        vst1q_f32(p.add(i + 4), e1);
        s0 = vaddq_f32(s0, e0);
        s1 = vaddq_f32(s1, e1);
        i += 8;
    }
    vst1q_f32(a0.as_mut_ptr(), s0);
    vst1q_f32(a1.as_mut_ptr(), s1);
    i
}

/// MlasComputeSoftmax NEON (non-log) for one row: max, sum of exp in one 4-lane
/// accumulator reduced (l0+l1)+(l2+l3), scalar tail, then * (1/sum).
fn neon_softmax_row(row: &mut [f32]) {
    let mut mx = f32::NEG_INFINITY;
    for &v in row.iter() { mx = mx.max(v); }
    let neg = -mx;
    let n = row.len();
    let mut i = 0;
    let mut acc = [0.0f32; 4];
    while n - i >= 4 {
        for l in 0..4 { let e = mlas_exp_sum(row[i + l] + neg); row[i + l] = e; acc[l] += e; }
        i += 4;
    }
    let mut s = (acc[0] + acc[1]) + (acc[2] + acc[3]);
    while i < n { let e = mlas_exp_sum(row[i] + neg); row[i] = e; s += e; i += 1; }
    let inv = 1.0 / s;
    for v in row.iter_mut() { *v *= inv; }
}

/// Gelu (erf form) of one value: (x / 2) * (erf(x / sqrt 2) + 1) with mlas_erf.
#[inline]
pub fn gelu(x: f32) -> f32 { (0.5 * x) * (mlas_erf(x * std::f32::consts::FRAC_1_SQRT_2) + 1.0) }

/// NEON gelu unless RTRANSLATOR_NO_GELU_NEON is set (read once).
#[cfg(target_arch = "aarch64")]
pub(crate) fn gelu_neon_on() -> bool {
    static V: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
    *V.get_or_init(|| std::env::var_os("RTRANSLATOR_NO_GELU_NEON").is_none())
}

/// gelu over a slice: 4 lanes at a time with NEON (both branches of mlas_erf computed and selected per lane,
/// each lane the same operations in the same order as the scalar code: bit-identical), scalar tail.
pub fn gelu_in_place(v: &mut [f32]) {
    #[cfg(target_arch = "aarch64")]
    if gelu_neon_on() {
        let n4 = v.len() / 4 * 4;
        unsafe { gelu_neon(&mut v[..n4]) };
        for x in &mut v[n4..] { *x = gelu(*x); }
        return;
    }
    for x in v.iter_mut() { *x = gelu(*x); }
}

#[cfg(target_arch = "aarch64")]
unsafe fn gelu_neon(v: &mut [f32]) {
    use std::arch::aarch64::*;
    let h = |b: u32| vdupq_n_f32(f32::from_bits(b));
    let fma = |acc: float32x4_t, x: float32x4_t, c: float32x4_t| vfmaq_f32(c, acc, x);   // acc * x + c
    for ch in v.chunks_exact_mut(4) {
        let x = vld1q_f32(ch.as_ptr());
        let xe = vmulq_f32(x, vdupq_n_f32(std::f32::consts::FRAC_1_SQRT_2));
        let a = vminnmq_f32(vabsq_f32(xe), h(0x407b_3333));
        // |x| <= 0.921875
        let sq = vmulq_f32(a, a);
        let mut r1 = h(0xba1d_0d41);
        for c in [0x3ba3_9fa4, 0xbcdb_45e9, 0x3de7_0d23, 0xbec0_9370, 0x3e03_75d3] { r1 = fma(r1, sq, h(c)); }
        r1 = fma(r1, a, a);
        // else
        let mut r = h(0x3791_1480);
        for c in [0xb9c8_e966, 0x3b7e_899b, 0xbcc6_b180, 0x3dda_ae58, 0x3f22_8550, 0x3e03_ce86] { r = fma(r, a, h(c)); }
        r = vnegq_f32(fma(r, a, a));
        r = vminnmq_f32(vmaxnmq_f32(r, h(0xc2b0_c0a5)), h(0x42b0_c0a6));
        let bias = vdupq_n_f32(12582912.0);
        let c = vsubq_f32(fma(r, h(0x3fb8_aa3b), bias), bias);
        r = fma(c, h(0xbf31_7200), r);
        r = fma(c, h(0xb5bf_be8e), r);
        let mut p = h(0x3ab5_4c6d);
        for k in [0x3c09_3965, 0x3d2a_ad10, 0x3e2a_aa17, 0x3eff_fffb, 0x3f80_0000, 0x3f80_0000] { p = fma(p, r, h(k)); }
        let sc = vreinterpretq_f32_s32(vshlq_n_s32::<23>(vaddq_s32(vcvtq_s32_f32(c), vdupq_n_s32(127))));
        let r2 = vsubq_f32(vdupq_n_f32(1.0), vmulq_f32(p, sc));
        let small = vcleq_f32(a, vdupq_n_f32(0.921875));
        let e = vbslq_f32(small, r1, r2);
        // copysign(e, xe)
        let sign = vdupq_n_u32(0x8000_0000);
        let e = vreinterpretq_f32_u32(vorrq_u32(vandq_u32(vreinterpretq_u32_f32(xe), sign), vbicq_u32(vreinterpretq_u32_f32(e), sign)));
        let y = vmulq_f32(vmulq_f32(vdupq_n_f32(0.5), x), vaddq_f32(e, vdupq_n_f32(1.0)));
        vst1q_f32(ch.as_mut_ptr(), y);
    }
}

/// MlasComputeErf (NEON), bit-exact with arm64 onnxruntime 1.30.0.
pub fn mlas_erf(x: f32) -> f32 {
    let h = f32::from_bits;
    let a = x.abs().min(h(0x407b_3333));
    let r = if a <= 0.921875 {
        let sq = a * a;
        let mut r = h(0xba1d_0d41);
        for c in [0x3ba3_9fa4, 0xbcdb_45e9, 0x3de7_0d23, 0xbec0_9370, 0x3e03_75d3] {
            r = r.mul_add(sq, h(c));
        }
        r.mul_add(a, a)
    } else {
        let mut r = h(0x3791_1480);
        for c in [0xb9c8_e966, 0x3b7e_899b, 0xbcc6_b180, 0x3dda_ae58, 0x3f22_8550, 0x3e03_ce86] {
            r = r.mul_add(a, h(c));
        }
        let mut r = -(r.mul_add(a, a));
        r = r.max(h(0xc2b0_c0a5)).min(h(0x42b0_c0a6));
        let bias = 12582912.0f32;
        let c = r.mul_add(h(0x3fb8_aa3b), bias) - bias;
        r = c.mul_add(h(0xbf31_7200), r);
        r = c.mul_add(h(0xb5bf_be8e), r);
        let mut p = h(0x3ab5_4c6d);
        for k in [0x3c09_3965, 0x3d2a_ad10, 0x3e2a_aa17, 0x3eff_fffb, 0x3f80_0000, 0x3f80_0000] {
            p = p.mul_add(r, h(k));
        }
        let sc = h((((c as i32) + 127) << 23) as u32);
        1.0 - p * sc
    };
    r.copysign(x)
}

/// Eigen's vectorized plog (rational (3,3) approximation of log(1+x), as in
/// onnxruntime's Log kernel) for one value.
pub fn eigen_plog(v: f32) -> f32 {
    if v.is_nan() || v < 0.0 {
        return f32::NAN;
    }
    if v == 0.0 {
        return f32::NEG_INFINITY;
    }
    if v == f32::INFINITY {
        return v;
    }
    // pfrexp: mantissa in [0.5, 1), exponent as float.
    let (mut x, mut e) = {
        let (vv, adj) = if v < f32::MIN_POSITIVE { (v * 8388608.0, -23i32) } else { (v, 0) };
        let bits = vv.to_bits();
        let ex = ((bits >> 23) & 0xff) as i32 - 126 + adj;
        (f32::from_bits((bits & 0x807f_ffff) | 0x3f00_0000), ex as f32)
    };
    let mask = x < std::f32::consts::FRAC_1_SQRT_2;
    let tmp = if mask { x } else { 0.0 };
    x -= 1.0;
    if mask {
        e -= 1.0;
    }
    x += tmp;
    let (p1, p2, p3) = (1.000_000_019_028_113_6_f32, 1.000_000_019_028_106_3_f32, 0.182_562_963_498_492_54_f32);
    let (q1, q2, q3) = (1.499_999_999_999_992_7_f32, 0.599_232_495_908_235_2_f32, 0.049_616_247_954_120_038_f32);
    let mut p = x.mul_add(p3, p2);
    p = x.mul_add(p, p1);
    p *= x;
    let mut q = x.mul_add(q3, q2);
    q = x.mul_add(q, q1);
    q = x.mul_add(q, 1.0);
    let r = p / q;
    e.mul_add(std::f32::consts::LN_2, r)
}

/// fuse::fuse_swoosh: each value through the steps of the eleven operators, in their order (Max as binary_arith,
/// Exp as f32::exp, Log as eigen_log: its packet form but for the last len % 4 values).
fn swoosh(node: &Node, ins: &[Option<&Tensor>]) -> R {
    let a = get(ins, 0)?;
    let x = a.as_f32()?;
    let c: Vec<f32> = ["c0", "c1", "c2", "c3", "c4", "c5"].iter().map(|k| node.attr_f(k, f32::NAN)).collect();
    let body = x.len() / 4 * 4;
    let mut out = vec![0f32; x.len()];
    let len = 4096;
    let nth = if x.len() < 2 * len { 1 } else { super::par::threads() };
    // form 1 (fuse_swoosh_where): Log(Exp(t) + c3), and t itself where that is infinite
    if node.attr_i("form", 0) == 1 {
        super::par::chunks(&mut out, len, nth, |ci, chunk| {
            for (i, o) in chunk.iter_mut().enumerate() {
                let i = ci * len + i;
                let v = x[i];
                let t = v - c[0];
                let s = t.exp() + c[3];
                let l = if i < body { eigen_plog(s) } else { s.ln() };
                *o = ((if l == f32::INFINITY { t } else { l }) - v * c[4]) - c[5];
            }
        });
        return Ok(vec![Tensor::f32(a.shape.clone(), out)]);
    }
    super::par::chunks(&mut out, len, nth, |ci, chunk| {
        for (i, o) in chunk.iter_mut().enumerate() {
            let i = ci * len + i;
            let v = x[i];
            let t = v - c[0];
            let m = if c[1].is_nan() || t.is_nan() { f32::NAN } else { c[1].max(t) };
            let s = c[3] + (-(c[2] - t).abs()).exp();
            let l = if i < body { eigen_plog(s) } else { s.ln() };
            *o = ((m + l) - v * c[4]) - c[5];
        }
    });
    Ok(vec![Tensor::f32(a.shape.clone(), out)])
}

/// Log over a buffer as Eigen evaluates it: packets of 4, scalar logf tail.
fn eigen_log(ins: &[Option<&Tensor>]) -> R {
    let a = get(ins, 0)?;
    let x = a.as_f32()?;
    let body = x.len() / 4 * 4;
    let mut out = vec![0f32; x.len()];
    let len = 4096;
    super::par::chunks(&mut out, len, if x.len() < 2 * len { 1 } else { super::par::threads() }, |ci, chunk| {
        for (i, o) in chunk.iter_mut().enumerate() {
            let i = ci * len + i;
            *o = if i < body { eigen_plog(x[i]) } else { x[i].ln() };
        }
    });
    Ok(vec![Tensor::f32(a.shape.clone(), out)])
}

#[cfg(test)]
mod conv2d_tests {
    use super::super::model::{Attr, Node};
    use super::*;

    fn node(op: &str, attrs: &[(&str, Attr)]) -> Node {
        Node { name: op.into(), op_type: op.into(), domain: String::new(), inputs: vec![], outputs: vec![],
               attrs: attrs.iter().map(|(k, v)| (k.to_string(), v.clone())).collect(), const_inputs: vec![] }
    }

    fn values(n: usize, seed: usize) -> Vec<f32> { (0..n).map(|i| ((i * 37 + seed * 11) % 23) as f32 / 8.0 - 1.25).collect() }

    /// every (groups, stride, padding, dilation) against the definition; more rows than one block (64)
    #[test]
    fn conv2d_is_the_definition() {
        let (nb, h, l) = (2, 70, 9);
        for (g, c, m, k) in [(1, 3, 4, [3, 3]), (2, 4, 6, [2, 3]), (5, 5, 5, [3, 5]), (4, 4, 8, [3, 1]), (1, 4, 2, [1, 1])] {
            for (s, p, d) in [([1, 1], [0, 0, 0, 0], [1, 1]), ([2, 2], [1, 0, 2, 1], [1, 1]), ([1, 2], [0, 1, 0, 1], [2, 1]), ([3, 1], [3, 3, 3, 3], [1, 2])] {
                let x = Tensor::f32(vec![nb, c, h, l], values(nb * c * h * l, 1));
                let w = Tensor::f32(vec![m, c / g, k[0], k[1]], values(m * c / g * k[0] * k[1], 2));
                let b = Tensor::f32(vec![m], values(m, 3));
                let ints = |v: &[i64]| Attr::Ints(v.to_vec());
                let n = node("Conv", &[("group", Attr::Int(g as i64)), ("strides", ints(&s)), ("pads", ints(&p)), ("dilations", ints(&d))]);
                let y = conv(&n, &[Some(&x), Some(&w), Some(&b)]).unwrap().remove(0);
                let size = |n: usize, i: usize| (n + p[i] as usize + p[i + 2] as usize - d[i] as usize * (k[i] - 1) - 1) / s[i] as usize + 1;
                let (ho, lo) = (size(h, 0), size(l, 1));
                assert_eq!(y.shape, vec![nb, m, ho, lo]);
                let (xv, wv, yv) = (x.as_f32().unwrap(), w.as_f32().unwrap(), y.as_f32().unwrap());
                for (at, &got) in yv.iter().enumerate() {
                    let (j, i, o, n) = (at % lo, at / lo % ho, at / (lo * ho) % m, at / (lo * ho * m));
                    let mut want = b.as_f32().unwrap()[o];
                    for q in 0..c / g {
                        for ki in 0..k[0] {
                            for kj in 0..k[1] {
                                let (r, t) = ((i * s[0] as usize + ki * d[0] as usize) as i64 - p[0], (j * s[1] as usize + kj * d[1] as usize) as i64 - p[1]);
                                if r < 0 || t < 0 || r >= h as i64 || t >= l as i64 { continue; }
                                let ci = o / (m / g) * (c / g) + q;
                                want += wv[((o * (c / g) + q) * k[0] + ki) * k[1] + kj] * xv[((n * c + ci) * h + r as usize) * l + t as usize];
                            }
                        }
                    }
                    assert!((got - want).abs() < 1e-3, "group {g} stride {s:?} pads {p:?} dilation {d:?}: {got} != {want} at {at}");
                }
            }
        }
        let x = Tensor::f32(vec![1, 1, 2, 9], values(18, 1));
        assert!(conv(&node("Conv", &[]), &[Some(&x), Some(&Tensor::f32(vec![1, 1, 3, 3], values(9, 2)))]).is_err()); // shorter than the kernel
    }

    #[test]
    fn whole_numbers_in_clip_and_reduce_max() {
        let x = Tensor::i64(vec![2, 2], vec![-1, 5, 3, 900]);
        assert_eq!(clip(&[Some(&x), Some(&Tensor::i64(vec![], vec![0]))]).unwrap()[0], Tensor::i64(vec![2, 2], vec![0, 5, 3, 900]));
        assert_eq!(clip(&[Some(&x), None, Some(&Tensor::i64(vec![], vec![4]))]).unwrap()[0], Tensor::i64(vec![2, 2], vec![-1, 4, 3, 4]));
        assert_eq!(reduce_max(&node("ReduceMax", &[("keepdims", Attr::Int(0))]), &[Some(&x)]).unwrap()[0], Tensor::i64(vec![], vec![900]));
        assert_eq!(reduce_max(&node("ReduceMax", &[("axes", Attr::Ints(vec![0]))]), &[Some(&x)]).unwrap()[0], Tensor::i64(vec![1, 2], vec![3, 900]));
    }
}

#[cfg(test)]
mod matmul_tests {
    use super::*;

    /// K = 0 with a dynamic B: an all-zero [2, 3] result, not an endless stride search.
    #[test]
    fn empty_contraction_is_zero() {
        let a = Tensor::f32(vec![2, 0], vec![]);
        let b = Tensor::f32(vec![0, 3], vec![]);
        let out = matmul(&[Some(&a), Some(&b)], false, false, 1.0, false).unwrap();
        assert_eq!(out[0].shape, vec![2, 3]);
        assert_eq!(out[0].as_f32().unwrap(), &[0.0f32; 6][..]);
    }
}

#[cfg(test)]
mod position_slice_tests {
    use super::super::model::{Attr, Node};
    use super::super::tensor::Tensor;
    fn add(marked: bool) -> Node {
        let mut attrs = std::collections::HashMap::new();
        if marked { attrs.insert(super::super::SLICE_POSITIONS.to_string(), Attr::Int(1)); }
        Node { name: "/Add_2".into(), op_type: "Add".into(), domain: String::new(), inputs: vec!["x".into(), "embed_positions.weight".into()],
               outputs: vec!["y".into()], attrs, const_inputs: vec![false, true] }
    }
    #[test]
    fn a_shorter_sequence_takes_the_first_rows_of_a_marked_table() {
        let table = Tensor::f32(vec![4, 2], vec![0., 1., 10., 11., 20., 21., 30., 31.]);
        let x = Tensor::f32(vec![1, 2, 2], vec![1.; 4]);
        let y = super::binary_arith(&add(true), &[Some(&x), Some(&table)]).unwrap();
        assert_eq!(y[0], Tensor::f32(vec![1, 2, 2], vec![1., 2., 11., 12.]));
        // full length: unchanged
        let full = Tensor::f32(vec![1, 4, 2], vec![0.; 8]);
        assert_eq!(super::binary_arith(&add(true), &[Some(&full), Some(&table)]).unwrap()[0].as_f32().unwrap(), table.as_f32().unwrap());
        // unmarked (any other Add): still a broadcast error
        assert!(super::binary_arith(&add(false), &[Some(&x), Some(&table)]).is_err());
    }
}

#[cfg(test)]
mod gelu_tests {
    #[test]
    fn gelu_slice_matches_scalar() {
        let mut seed = 99u32;
        let mut v: Vec<f32> = (0..200_000).map(|i| {
            seed = seed.wrapping_mul(1664525).wrapping_add(1013904223);
            let u = (seed >> 8) as f32 / (1u32 << 24) as f32 - 0.5;
            if i % 3 == 0 { u * 30.0 } else if i % 3 == 1 { u * 3.0 } else { f32::from_bits(seed) }
        }).collect();
        v.extend([0.0, -0.0, f32::INFINITY, f32::NEG_INFINITY, f32::NAN, 1e-40, -1e-40, f32::MAX, f32::MIN, 1.3037, -1.3037]);
        let want: Vec<u32> = v.iter().map(|&x| super::gelu(x).to_bits()).collect();
        super::gelu_in_place(&mut v);
        for (i, (g, w)) in v.iter().map(|x| x.to_bits()).zip(&want).enumerate() {
            let both_nan = f32::from_bits(g).is_nan() && f32::from_bits(*w).is_nan();
            assert!(g == *w || both_nan, "{i}: {g:08x} != {w:08x}");
        }
    }
}

#[cfg(test)]
mod elementwise_tests {
    use super::super::model::Node;
    use super::super::tensor::{broadcast_index, broadcast_shape, Tensor};

    fn node(op: &str) -> Node {
        Node { name: op.into(), op_type: op.into(), domain: String::new(), inputs: vec![], outputs: vec![], attrs: Default::default(), const_inputs: vec![] }
    }

    fn values(shape: &[usize], seed: u32) -> Tensor {
        let n: usize = shape.iter().product();
        Tensor::f32(shape.to_vec(), (0..n).map(|i| ((i as u32).wrapping_mul(2654435761).wrapping_add(seed) % 2001) as f32 / 97.0 - 10.0).collect())
    }

    /// the block broadcast gives the values of the index-table form, in parallel and over several rows of 4096
    #[test]
    fn block_broadcast_matches_index_tables() {
        for (sa, sb) in [(vec![1, 7, 501, 40], vec![1, 7, 1, 1]), (vec![2, 3, 5000], vec![3, 1]), (vec![1, 1, 1], vec![4, 9000]), (vec![3, 1, 6000], vec![1, 2, 1])] {
            let (a, b) = (values(&sa, 1), values(&sb, 2));
            let shape = broadcast_shape(&sa, &sb).unwrap();
            let (ia, ib) = (broadcast_index(&sa, &shape), broadcast_index(&sb, &shape));
            for op in ["Add", "Sub", "Mul", "Div"] {
                let got = super::binary_arith(&node(op), &[Some(&a), Some(&b)]).unwrap().remove(0);
                let (x, y) = (a.as_f32().unwrap(), b.as_f32().unwrap());
                let want: Vec<f32> = ia.iter().zip(&ib).map(|(&i, &j)| match op { "Add" => x[i] + y[j], "Sub" => x[i] - y[j], "Mul" => x[i] * y[j], _ => x[i] / y[j] }).collect();
                assert_eq!(got.shape, shape);
                assert!(got.as_f32().unwrap().iter().zip(&want).all(|(p, q)| p.to_bits() == q.to_bits()), "{op} {sa:?} {sb:?}");
            }
        }
    }

    /// i32 -> f32 directly rounds as through f64
    #[test]
    fn cast_int32_to_float_as_through_f64() {
        let v: Vec<i32> = (0..40000).map(|i| (i as i32).wrapping_mul(1_000_003) ^ (i << 7)).chain([i32::MAX, i32::MIN, 16_777_217, -16_777_217]).collect();
        let t = Tensor { shape: vec![v.len()], data: super::Data::I32(v.clone()) };
        let mut n = node("Cast");
        n.attrs.insert("to".into(), super::super::model::Attr::Int(super::super::model::dtype::FLOAT as i64));
        let got = super::cast(&n, &[Some(&t)]).unwrap().remove(0);
        assert!(got.as_f32().unwrap().iter().zip(&v).all(|(&p, &q)| p.to_bits() == (q as f64 as f32).to_bits()));
    }
}
