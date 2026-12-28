//! Dense tensors for the ONNX interpreter.

#[derive(Debug, Clone, PartialEq)]
pub enum Data {
    F32(Vec<f32>),
    I64(Vec<i64>),
    I32(Vec<i32>),
    U8(Vec<u8>),
    I8(Vec<i8>),
    Bool(Vec<bool>),
    Str(Vec<Vec<u8>>),
    /// An 8-bit B [k, n] of DynamicQuantizeMatMul in its packed form only (quant::pack_only); true: it was uint8,
    /// packed as b - 128.
    Packed(std::sync::Arc<PackedB>, bool),
}

/// B (k x n, row-major, as i8 after the shift) transposed to n rows of kp bytes, with column sums (qgemm_neon).
#[derive(Debug, PartialEq)]
/// B of an integer product packed for the arm64 kernels (onnx::qgemm_neon): columns in pairs, each pair 2 x kp bytes as
/// [t/8][column 2p, column 2p+1] 8 bytes each (one 128-bit load is a pair's 8 k: SMMLA's B operand, two SDOT columns),
/// k zero-padded to kp (a multiple of 16), an odd n's last pair padded with a zero column.
pub struct PackedB { pub n: usize, pub k: usize, pub kp: usize, pub data: Vec<i8>, pub colsum: Vec<i32> }

impl PackedB {
    /// Index in `data` of column j, position t.
    #[inline(always)]
    pub fn index(kp: usize, j: usize, t: usize) -> usize { (j / 2) * 2 * kp + (t / 8) * 16 + (j % 2) * 8 + t % 8 }
    /// From n rows of kp bytes (row j = column j of B); column sums 0 (for callers that do not read them).
    pub fn from_rows(rows: &[i8], n: usize, kp: usize) -> PackedB {
        let mut data = vec![0i8; n.div_ceil(2) * 2 * kp];
        for j in 0..n { for t in 0..kp { data[Self::index(kp, j, t)] = rows[j * kp + t]; } }
        PackedB { n, k: kp, kp, data, colsum: vec![0; n] }
    }
    pub fn at(&self, j: usize, t: usize) -> i8 { self.data[Self::index(self.kp, j, t)] }
}

#[derive(Debug, Clone, PartialEq)]
pub struct Tensor {
    pub shape: Vec<usize>,
    pub data: Data,
}

impl Tensor {
    pub fn f32(shape: Vec<usize>, v: Vec<f32>) -> Tensor {
        Tensor { shape, data: Data::F32(v) }
    }
    pub fn i64(shape: Vec<usize>, v: Vec<i64>) -> Tensor {
        Tensor { shape, data: Data::I64(v) }
    }
    pub fn len(&self) -> usize {
        match &self.data {
            Data::F32(v) => v.len(),
            Data::I64(v) => v.len(),
            Data::I32(v) => v.len(),
            Data::U8(v) => v.len(),
            Data::I8(v) => v.len(),
            Data::Bool(v) => v.len(),
            Data::Str(v) => v.len(),
            Data::Packed(p, _) => p.k * p.n,
        }
    }
    pub fn is_empty(&self) -> bool {
        self.len() == 0
    }
    pub fn type_name(&self) -> &'static str {
        match &self.data {
            Data::F32(_) => "float",
            Data::I64(_) => "int64",
            Data::I32(_) => "int32",
            Data::U8(_) => "uint8",
            Data::I8(_) => "int8",
            Data::Bool(_) => "bool",
            Data::Str(_) => "string",
            Data::Packed(..) => "packed int8",
        }
    }
    pub fn as_f32(&self) -> Result<&[f32], String> {
        match &self.data {
            Data::F32(v) => Ok(v),
            _ => Err(format!("expected float tensor, got {}", self.type_name())),
        }
    }
    /// Integer view of int64/int32 tensors (used for shapes, indices, axes).
    pub fn to_i64_vec(&self) -> Result<Vec<i64>, String> {
        match &self.data {
            Data::I64(v) => Ok(v.clone()),
            Data::I32(v) => Ok(v.iter().map(|&x| x as i64).collect()),
            Data::U8(v) => Ok(v.iter().map(|&x| x as i64).collect()),
            Data::I8(v) => Ok(v.iter().map(|&x| x as i64).collect()),
            Data::Bool(v) => Ok(v.iter().map(|&x| x as i64).collect()),
            _ => Err(format!("expected integer tensor, got {}", self.type_name())),
        }
    }
    /// Gathers elements by flat index, keeping the data type.
    pub fn take(&self, idx: &[usize], shape: Vec<usize>) -> Tensor {
        macro_rules! t {
            ($v:expr, $c:ident) => {
                Data::$c(idx.iter().map(|&i| $v[i].clone()).collect())
            };
        }
        let data = match &self.data {
            Data::F32(v) => t!(v, F32),
            Data::I64(v) => t!(v, I64),
            Data::I32(v) => t!(v, I32),
            Data::U8(v) => t!(v, U8),
            Data::I8(v) => t!(v, I8),
            Data::Bool(v) => t!(v, Bool),
            Data::Str(v) => t!(v, Str),
            Data::Packed(..) => unreachable!("packed weights are read by DynamicQuantizeMatMul only"),
        };
        Tensor { shape, data }
    }
}

impl Tensor {
    /// The blocks `[start, start + block)` of this tensor, one after another (see `broadcast_blocks`).
    pub fn take_blocks(&self, block: usize, starts: &[usize], shape: Vec<usize>) -> Tensor {
        macro_rules! t {
            ($v:expr, $c:ident) => {{
                let mut out = Vec::with_capacity(block * starts.len());
                for &s in starts {
                    out.extend_from_slice(&$v[s..s + block]);
                }
                Data::$c(out)
            }};
        }
        let data = match &self.data {
            Data::F32(v) => t!(v, F32),
            Data::I64(v) => t!(v, I64),
            Data::I32(v) => t!(v, I32),
            Data::U8(v) => t!(v, U8),
            Data::I8(v) => t!(v, I8),
            Data::Bool(v) => t!(v, Bool),
            Data::Str(v) => t!(v, Str),
            Data::Packed(..) => unreachable!("packed weights are read by DynamicQuantizeMatMul only"),
        };
        Tensor { shape, data }
    }
}

/// `broadcast_index` as contiguous blocks: the trailing dims where `shape` is not broadcast form one block of
/// `block` elements; the result lists the start of each block, in output order (same elements as broadcast_index).
pub fn broadcast_blocks(shape: &[usize], out_shape: &[usize]) -> (usize, Vec<usize>) {
    let rank = out_shape.len();
    let off = rank - shape.len();
    let dim = |i: usize| if i >= off { shape[i - off] } else { 1 };
    let mut k = rank;   //dims k.. are copied whole
    let mut block = 1usize;
    while k > 0 && dim(k - 1) == out_shape[k - 1] {
        k -= 1;
        block *= out_shape[k];
    }
    let n: usize = out_shape.iter().product();
    if block == 0 || n == 0 {
        return (0, Vec::new());
    }
    let outer = &out_shape[..k];
    let mut short = vec![1usize; k];
    for i in 0..k { short[i] = dim(i); }
    let idx = broadcast_index(&short, outer);   //the block number in the input for each outer position
    (block, idx.into_iter().map(|b| b * block).collect())
}

pub fn strides(shape: &[usize]) -> Vec<usize> {
    let mut s = vec![1usize; shape.len()];
    for i in (0..shape.len().saturating_sub(1)).rev() {
        s[i] = s[i + 1] * shape[i + 1];
    }
    s
}

/// Numpy-style broadcast of shapes.
pub fn broadcast_shape(a: &[usize], b: &[usize]) -> Result<Vec<usize>, String> {
    let n = a.len().max(b.len());
    let mut out = vec![0; n];
    for i in 0..n {
        let x = if i + a.len() >= n { a[i + a.len() - n] } else { 1 };
        let y = if i + b.len() >= n { b[i + b.len() - n] } else { 1 };
        out[i] = if x == y || y == 1 {
            x
        } else if x == 1 {
            y
        } else {
            return Err(format!("cannot broadcast {a:?} and {b:?}"));
        };
    }
    Ok(out)
}

/// For every element of `out_shape`, the flat index into a tensor of
/// `shape` broadcast to it.
pub fn broadcast_index(shape: &[usize], out_shape: &[usize]) -> Vec<usize> {
    let n: usize = out_shape.iter().product();
    let rank = out_shape.len();
    let off = rank - shape.len();
    let st = strides(shape);
    let mut eff = vec![0usize; rank];
    for i in 0..shape.len() {
        eff[i + off] = if shape[i] == 1 { 0 } else { st[i] };
    }
    if shape == out_shape {
        return (0..n).collect();
    }
    let mut idx = Vec::with_capacity(n);
    let mut counter = vec![0usize; rank];
    let mut cur = 0usize;
    for _ in 0..n {
        idx.push(cur);
        for d in (0..rank).rev() {
            counter[d] += 1;
            cur += eff[d];
            if counter[d] < out_shape[d] {
                break;
            }
            cur -= eff[d] * counter[d];
            counter[d] = 0;
        }
    }
    idx
}

#[cfg(test)]
mod broadcast_blocks_tests {
    use super::*;

    #[test]
    fn same_elements_as_broadcast_index() {
        let cases: &[(&[usize], &[usize])] = &[
            (&[2, 1, 5, 4], &[2, 3, 5, 4]),    //GQA repeat of a KV cache
            (&[1, 2, 1, 7, 3], &[1, 2, 4, 7, 3]),
            (&[3, 1], &[2, 3, 4]),
            (&[1], &[5]),
            (&[4], &[3, 4]),
            (&[2, 3], &[2, 3]),
            (&[1, 1], &[1, 1]),
            (&[2, 1, 3], &[2, 0, 3]),
        ];
        for (a, o) in cases {
            let n: usize = a.iter().product();
            let t = Tensor { shape: a.to_vec(), data: Data::F32((0..n).map(|x| x as f32).collect()) };
            let want = t.take(&broadcast_index(a, o), o.to_vec());
            let (block, starts) = broadcast_blocks(a, o);
            let got = t.take_blocks(block, &starts, o.to_vec());
            assert_eq!(got, want, "{a:?} -> {o:?}");
        }
    }
}
