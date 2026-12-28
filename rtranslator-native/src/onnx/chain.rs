//! A run of element-wise operators as one pass over the data (fuse::fuse_elementwise_chain): the subsampling's
//! Cast -> Mul -> Add -> Mul(Expand(mask)) -> Relu at [1, 256, 501, 40] read and wrote five tensors of 5M values.
//! Each step is the operator's own arithmetic on the same operands in the same order, so the values are the same.

use super::model::Node;
use super::tensor::{broadcast_shape, Data, Tensor};

type R = Result<Vec<Tensor>, String>;

/// step codes of the `steps` attribute; + EXPANDED: the operand is Expand(data, shape) (two inputs)
pub const MUL: i64 = 1;
pub const ADD: i64 = 2;
pub const SUB: i64 = 3;
pub const DIV: i64 = 4;
pub const RELU: i64 = 5;
pub const EXPANDED: i64 = 10;

/// what an output position reads in a source of shape `s` (right-aligned to `out`; 0 where it is broadcast)
fn strides_in(s: &[usize], out: &[usize]) -> Vec<usize> {
    let off = out.len() - s.len();
    let mut st = vec![0usize; out.len()];
    let mut acc = 1;
    for d in (0..s.len()).rev() {
        if s[d] != 1 { st[off + d] = acc; }
        acc *= s[d];
    }
    st
}

/// input 0, cast to float when `cast` is 1, then the steps in order, each with its operand(s)
pub fn elementwise_chain(node: &Node, ins: &[Option<&Tensor>]) -> R {
    let get = |i: usize| ins.get(i).copied().flatten().ok_or_else(|| format!("ElementwiseChain: input {i} missing"));
    let steps = node.attr_ints("steps").ok_or("ElementwiseChain: no steps")?;
    let first = get(0)?;
    let mut shape = first.shape.clone();
    // (operand values, shape) per step that has one; the Expand targets only widen the output
    let mut ops: Vec<Option<(&[f32], &[usize])>> = Vec::with_capacity(steps.len());
    let mut k = 1;
    for &s in steps {
        if s % EXPANDED == RELU {
            ops.push(None);
            continue;
        }
        let t = get(k)?;
        k += 1;
        let v = t.as_f32()?;
        shape = broadcast_shape(&shape, &t.shape)?;
        if s >= EXPANDED {
            let target: Vec<usize> = get(k)?.to_i64_vec()?.iter().map(|&d| d as usize).collect();
            k += 1;
            shape = broadcast_shape(&shape, &broadcast_shape(&t.shape, &target)?)?;
        }
        ops.push(Some((v, &t.shape)));
    }
    let n: usize = shape.iter().product();
    let rank = shape.len();
    let last = if rank == 0 { 1 } else { shape[rank - 1] };
    let st0 = strides_in(&first.shape, &shape);
    let sts: Vec<Vec<usize>> = ops.iter().map(|o| o.map(|(_, s)| strides_in(s, &shape)).unwrap_or_default()).collect();
    let cast = node.attr_i("cast", 0) != 0;
    let mut out = vec![0f32; n];
    // the offset of row r (all dims but the last) in a source with strides st
    let base = |r: usize, st: &[usize]| -> usize {
        let (mut r, mut b) = (r, 0);
        for d in (0..rank.saturating_sub(1)).rev() {
            b += (r % shape[d]) * st[d];
            r /= shape[d];
        }
        b
    };
    let lst = |st: &[usize]| if rank == 0 { 0 } else { st[rank - 1] };
    let fill = |row: &mut [f32], b: usize, l: usize| -> Result<(), String> {
        macro_rules! go { ($v:expr) => {{ for (j, o) in row.iter_mut().enumerate() { *o = $v[b + j * l] as f32; } }} }
        match (&first.data, cast) {
            (Data::F32(v), _) => { for (j, o) in row.iter_mut().enumerate() { *o = v[b + j * l]; } }
            (Data::I32(v), true) => go!(v),
            (Data::I64(v), true) => go!(v),
            _ => return Err("ElementwiseChain: input 0 is not a float, nor cast".into()),
        }
        Ok(())
    };
    // the dtype is checked once here, not per row
    match (&first.data, cast) {
        (Data::F32(_), _) | (Data::I32(_), true) | (Data::I64(_), true) => {}
        _ => return Err("ElementwiseChain: input 0 is not a float, nor cast".into()),
    }
    super::par::for_rows(&mut out, last, |r, row| {
        let _ = fill(row, base(r, &st0), lst(&st0));
        for (i, &s) in steps.iter().enumerate() {
            let code = s % EXPANDED;
            if code == RELU {
                for x in row.iter_mut() { *x = if *x > 0.0 { *x } else { 0.0 }; }
                continue;
            }
            let (v, _) = ops[i].unwrap();
            let (b, l) = (base(r, &sts[i]), lst(&sts[i]));
            macro_rules! apply { ($f:expr) => {{
                if l == 0 { let q = v[b]; for x in row.iter_mut() { *x = $f(*x, q); } }
                else { for (j, x) in row.iter_mut().enumerate() { *x = $f(*x, v[b + j * l]); } }
            }} }
            match code {
                MUL => apply!(|p: f32, q: f32| p * q),
                ADD => apply!(|p: f32, q: f32| p + q),
                SUB => apply!(|p: f32, q: f32| p - q),
                _ => apply!(|p: f32, q: f32| p / q),
            }
        }
    });
    Ok(vec![Tensor::f32(shape, out)])
}
