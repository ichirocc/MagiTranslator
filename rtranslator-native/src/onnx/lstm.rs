//! ONNX LSTM (forward, no peepholes / clip) as ORT's DeepCPU kernel on MLAS computes it.

use super::model::Node;
use super::ops2::{mlas_logistic, mlas_tanh};
use super::tensor::Tensor;

type R = Result<Vec<Tensor>, String>;

/// Fitting switch for the cell update (LSTM_VARIANT): 0 fma(f, c, i*g), 1 fma(i, g, f*c), 2 unfused.
fn variant() -> u8 { std::env::var("LSTM_VARIANT").ok().and_then(|v| v.parse().ok()).unwrap_or(0) }

pub fn lstm(node: &Node, ins: &[Option<&Tensor>]) -> R {
    let get = |i: usize| ins.get(i).copied().flatten();
    let x = get(0).ok_or("LSTM: missing X")?;
    let w = get(1).ok_or("LSTM: missing W")?;
    let r = get(2).ok_or("LSTM: missing R")?;
    let hs = node.attr_i("hidden_size", 0) as usize;
    if !matches!(node.attr_s("direction"), None | Some(b"forward")) { return Err("LSTM: only forward".into()); }
    if node.attr_i("layout", 0) != 0 { return Err("LSTM: layout 1 not supported".into()); }
    if get(3 + 1).is_some() { /* sequence_lens: all steps used */ }
    let (seq, batch, isz) = (x.shape[0], x.shape[1], x.shape[2]);
    let (xv, wv, rv) = (x.as_f32()?, w.as_f32()?, r.as_f32()?);
    let g4 = 4 * hs;
    let bias: Vec<f32> = match get(3) {
        Some(b) => { let b = b.as_f32()?; (0..g4).map(|j| b[j] + b[g4 + j]).collect() }
        None => vec![0.0; g4],
    };
    let mut h = match get(5) { Some(t) => t.as_f32()?.to_vec(), None => vec![0.0; batch * hs] };
    let mut c = match get(6) { Some(t) => t.as_f32()?.to_vec(), None => vec![0.0; batch * hs] };
    let var = variant();
    let mut y = vec![0f32; seq * batch * hs];
    for t in 0..seq {
        for b in 0..batch {
            let xr = &xv[(t * batch + b) * isz..(t * batch + b + 1) * isz];
            let hr = h[b * hs..(b + 1) * hs].to_vec();
            let mut gates = vec![0f32; g4];
            for j in 0..g4 {
                // input GEMM (W prepacked, K = input size: one fma chain), then the recurrent GEMM with beta = 1
                let mut a = 0f32;
                for k in 0..isz { a = xr[k].mul_add(wv[j * isz + k], a); }
                let mut rr = 0f32;
                for k in 0..hs { rr = hr[k].mul_add(rv[j * hs + k], rr); }
                gates[j] = (a + rr) + bias[j];
            }
            for k in 0..hs {
                let i = mlas_logistic(gates[k]);
                let o = mlas_logistic(gates[hs + k]);
                let f = mlas_logistic(gates[2 * hs + k]);
                let g = mlas_tanh(gates[3 * hs + k]);
                let cp = c[b * hs + k];
                let cn = match var { 0 => f.mul_add(cp, i * g), 1 => i.mul_add(g, f * cp), _ => f * cp + i * g };
                c[b * hs + k] = cn;
                let hn = o * mlas_tanh(cn);
                h[b * hs + k] = hn;
                y[(t * batch + b) * hs + k] = hn;
            }
        }
    }
    Ok(vec![
        Tensor::f32(vec![seq, 1, batch, hs], y),
        Tensor::f32(vec![1, batch, hs], h),
        Tensor::f32(vec![1, batch, hs], c),
    ])
}
