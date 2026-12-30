//! Quantized operators (arm64 onnxruntime 1.30.0 semantics).

use super::tensor::{broadcast_index, broadcast_shape, Data, Tensor};

type R = Result<Vec<Tensor>, String>;

/// Integer view (as i32) of a uint8/int8 tensor.
fn ints(t: &Tensor) -> Result<Vec<i32>, String> {
    match &t.data {
        Data::U8(v) => Ok(v.iter().map(|&x| x as i32).collect()),
        Data::I8(v) => Ok(v.iter().map(|&x| x as i32).collect()),
        _ => Err(format!("expected 8-bit tensor, got {}", t.type_name())),
    }
}

/// Dynamic uint8 quantization parameters as ORT's GetQuantizationParameter:
/// range extended to include 0, scale = (max-min)/255, zp = round(-min/scale).
pub fn dyn_params(x: &[f32]) -> (f32, u8) {
    // min / max of the parts, then of those: the same values in any order
    let (mut mn, mut mx) = (0.0f32, 0.0f32);
    if x.len() >= 1 << 16 && super::par::threads() > 1 {
        let parts = std::sync::Mutex::new(Vec::new());
        super::par::for_ranges(x.len(), 1 << 14, &|lo, hi| {
            let (a, b) = min_max(&x[lo..hi]);
            parts.lock().unwrap_or_else(|e| e.into_inner()).push((a, b));
        });
        for (a, b) in parts.into_inner().unwrap_or_else(|e| e.into_inner()) { mn = mn.min(a); mx = mx.max(b); }
    } else {
        (mn, mx) = min_max(x);
    }
    let scale = (mx - mn) / 255.0;
    let zp = if scale == 0.0 { 0.0 } else { (0.0 - mn / scale).clamp(0.0, 255.0).round_ties_even() };
    (if scale == 0.0 { 1.0 } else { scale }, zp as u8)
}

fn min_max(x: &[f32]) -> (f32, f32) {
    let (mut mn, mut mx) = (0.0f32, 0.0f32);
    for &v in x {
        mn = mn.min(v);
        mx = mx.max(v);
    }
    (mn, mx)
}

/// MlasQuantizeLinear (NEON): round-to-nearest-even(x / scale) + zp, saturated.
pub fn quantize_u8(x: &[f32], scale: f32, zp: u8) -> Vec<u8> {
    let mut q = vec![0u8; x.len()];
    let qp = &super::par::SendPtr(q.as_mut_ptr());
    super::par::for_ranges(x.len(), 1 << 14, &|lo, hi| {
        // SAFETY: the ranges of for_ranges are disjoint parts of 0..q.len(), and q outlives the call
        let o = unsafe { std::slice::from_raw_parts_mut(qp.0.add(lo), hi - lo) };
        for (d, &v) in o.iter_mut().zip(&x[lo..hi]) { *d = ((v / scale).round_ties_even() + zp as f32).clamp(0.0, 255.0) as u8; }
    });
    q
}

/// Rows quantized on their own (see onnx::PER_POSITION): every row (token) of a marked node's input when there
/// are several, else 1 (one scale for the whole tensor, as onnxruntime).
fn positions(node: &super::model::Node, a: &Tensor) -> usize {
    let d = a.shape.last().copied().unwrap_or(1).max(1);
    let rows = a.shape.iter().product::<usize>() / d;
    if node.attr_i(super::PER_POSITION, 0) != 0 && a.shape.len() >= 2 && rows > 1 { rows } else { 1 }
}

/// Dynamic quantization of `x` with one (scale, zero point) per row (per token: ZeroQuant, LLM.int8()) when
/// `nrows` > 1, else one for the whole tensor.
fn quantize_positions(a: &Tensor, x: &[f32], nrows: usize) -> (Vec<u8>, Vec<f32>, Vec<u8>) {
    if nrows == 1 {
        let (s, z) = dyn_params(x);
        return (quantize_u8(x, s, z), vec![s], vec![z]);
    }
    let d = *a.shape.last().unwrap();
    let mut scales = vec![0f32; nrows];
    let mut zps = vec![0u8; nrows];
    let mut q = vec![0u8; x.len()];
    // rows on their own: in parallel (each row's values as alone)
    let (sp, zp, qp) = (&super::par::SendPtr(scales.as_mut_ptr()), &super::par::SendPtr(zps.as_mut_ptr()), &super::par::SendPtr(q.as_mut_ptr()));
    super::par::for_ranges(nrows, (1 << 14) / d.max(1) + 1, &|r0, r1| {
        for r in r0..r1 {
            let row = &x[r * d..(r + 1) * d];
            let (mn, mx) = min_max(row);
            let s = (mx - mn) / 255.0;
            let z = if s == 0.0 { 0.0 } else { (0.0 - mn / s).clamp(0.0, 255.0).round_ties_even() };
            let s = if s == 0.0 { 1.0 } else { s };
            let z = z as u8;
            // SAFETY: row r (in one range only) writes its own scale, zero point and d values; the vectors have nrows, nrows
            // and nrows * d values and outlive the call
            unsafe {
                *sp.0.add(r) = s;
                *zp.0.add(r) = z;
                let o = std::slice::from_raw_parts_mut(qp.0.add(r * d), d);
                for (dst, &v) in o.iter_mut().zip(row) { *dst = ((v / s).round_ties_even() + z as f32).clamp(0.0, 255.0) as u8; }
            }
        }
    });
    (q, scales, zps)
}

pub fn dynamic_quantize_linear(node: &super::model::Node, ins: &[Option<&Tensor>]) -> R {
    let a = ins[0].ok_or("missing input")?;
    let x = a.as_f32()?;
    let npos = positions(node, a);
    let (q, scales, zps) = quantize_positions(a, x, npos);
    // per row: [.., S, 1], so a scale multiplied by the weight's scale broadcasts row by row (the Nepali export
    // multiplies them with Mul nodes); MatMulIntegerToFloat reads them flat, one per row
    let sshape = if npos == 1 { vec![] } else { let mut s = a.shape[..a.shape.len() - 1].to_vec(); s.push(1); s };
    Ok(vec![
        Tensor { shape: a.shape.clone(), data: Data::U8(q) },
        Tensor::f32(sshape.clone(), scales),
        Tensor { shape: sshape, data: Data::U8(zps) },
    ])
}

pub fn dequantize_linear(axis: i64, ins: &[Option<&Tensor>]) -> R {
    let a = ins[0].ok_or("missing input")?;
    let x = match &a.data {
        Data::I32(v) => v.clone(),
        _ => ints(a)?,
    };
    let sc = ins[1].ok_or("missing scale")?.as_f32()?;
    let zp = match ins.get(2).copied().flatten() {
        Some(t) => match &t.data {
            Data::I32(v) => v.clone(),
            _ => ints(t)?,
        },
        None => vec![0; sc.len()],
    };
    let out: Vec<f32> = if sc.len() == 1 {
        x.iter().map(|&v| (v - zp[0]) as f32 * sc[0]).collect()
    } else {
        let r = a.shape.len() as i64;
        let ax = (if axis < 0 { axis + r } else { axis }) as usize;
        let inner: usize = a.shape[ax + 1..].iter().product();
        let d = a.shape[ax];
        x.iter().enumerate().map(|(i, &v)| { let c = (i / inner) % d; (v - zp[c]) as f32 * sc[c] }).collect()
    };
    Ok(vec![Tensor::f32(a.shape.clone(), out)])
}

/// Integer matmul A(u8/i8, zp scalar) x B(u8/i8, per-column zp) -> f32 with
/// output = acc * (a_scale * b_scale[j]) (+ bias[j]). a_scale / a_zp: one, or one per row of A (all its matrices).
/// A's integers for qgemm: the u8 a dynamic quantization made (in range by construction), or i32 read from a tensor.
#[derive(Clone, Copy)]
enum AInts<'a> { U8(&'a [u8]), I32(&'a [i32]) }

impl AInts<'_> {
    #[inline(always)]
    fn at(&self, i: usize) -> i32 { match self { AInts::U8(v) => v[i] as i32, AInts::I32(v) => v[i] } }
    #[cfg(target_arch = "aarch64")]
    fn all_u8(&self) -> bool { match self { AInts::U8(_) => true, AInts::I32(v) => v.iter().all(|&x| (0..=255).contains(&x)) } }
}

fn qgemm(a: &Tensor, aq: AInts, azps: &[i32], ascales: &[f32], b: &Tensor, bzp: &[i32], bscale: &[f32], bias: Option<&[f32]>) -> R {
    if !matches!(b.data, Data::U8(_) | Data::I8(_) | Data::Packed(..)) {
        return Err(format!("expected 8-bit tensor, got {}", b.type_name()));
    }
    let (ar, br) = (a.shape.len(), b.shape.len());
    let (m, k) = (a.shape[ar - 2], a.shape[ar - 1]);
    let (k2, n) = (b.shape[br - 2], b.shape[br - 1]);
    if k != k2 {
        return Err(format!("inner dims {k} != {k2}"));
    }
    // magi.226: A with batches ([2, 1, 768]: Whisper's two-language decoder step) and B without (the 768 x 51,865
    // output projection): one product over all rows of A. Per batch, B's packed copy was not cached (ib had 2
    // entries) and was rebuilt twice per step: device 12-09 ja+vi, 230 ms per step with both rows against 55 ms
    // once one row had ended. Each row's integer sums and scales are those of the batched form: identical output
    let a_batch: usize = a.shape[..ar - 2].iter().product();
    if a_batch > 1 && br <= ar && b.shape[..br - 2].iter().product::<usize>() == 1 {
        let flat = Tensor { shape: vec![a_batch * m, k], data: Data::F32(Vec::new()) };
        let mut r = qgemm(&flat, aq, azps, ascales, b, bzp, bscale, bias)?;
        let mut shape = a.shape[..ar - 2].to_vec();
        shape.push(m);
        shape.push(n);
        r[0].shape = shape;
        return Ok(r);
    }
    let batch = broadcast_shape(&a.shape[..ar - 2], &b.shape[..br - 2])?;
    let ia = broadcast_index(&a.shape[..ar - 2], &batch);
    let ib = broadcast_index(&b.shape[..br - 2], &batch);
    let mut out = vec![0.0f32; ia.len() * m * n];
    let a_rows = a.shape[..ar - 2].iter().product::<usize>() * m;
    if (azps.len() != 1 && azps.len() != a_rows) || ascales.len() != azps.len() {
        return Err(format!("a_scale / a_zero_point: {} / {} values for {a_rows} rows", ascales.len(), azps.len()));
    }
    let per_row = ascales.len() != 1;
    // b_scale per column (one value repeated when B has one scale)
    let bs: Vec<f32> = (0..n).map(|j| bscale[if bscale.len() == 1 { 0 } else { j }]).collect();
    let bz: Vec<i32> = (0..n).map(|j| bzp[if bzp.len() == 1 { 0 } else { j }]).collect();
    #[cfg(target_arch = "aarch64")]
    if super::qgemm_neon::available() && aq.all_u8() {   // u8 activations
        use super::qgemm_neon as q;
        // B as i8 (u8 weights shifted by 128, their zero points too), packed once per initializer
        let b_u8 = matches!(b.data, Data::U8(_) | Data::Packed(_, true));
        let shift = if b_u8 { 128 } else { 0 };
        let bz8: Vec<i32> = bz.iter().map(|&z| z - shift).collect();
        let za8: Vec<i32> = azps.iter().map(|&z| z - 128).collect();
        let addr = match &b.data { Data::U8(v) => v.as_ptr() as usize, Data::I8(v) => v.as_ptr() as usize, _ => 0 };
        let cacheable = addr != 0 && ib.len() == 1;
        for (bi, (&pa, &pb)) in ia.iter().zip(&ib).enumerate() {
            // B converted only when it is packed (once per initializer): converting the whole of B to i32 on every
            // call cost a Whisper decoder step ~200 ms for its 768 x 51,865 output projection (device log magi.29:
            // 17 tokens took 3.6 s), although the packed copy was cached
            let p = match &b.data {
                Data::Packed(p, _) => p.clone(),   // pack_only
                _ => q::packed(addr + pb, || match &b.data {
                    Data::U8(v) => v[pb * k * n..(pb + 1) * k * n].iter().map(|&x| (x as i32 - shift) as i8).collect(),
                    Data::I8(v) => v[pb * k * n..(pb + 1) * k * n].to_vec(),
                    _ => unreachable!(),
                }, k, n, cacheable),
            };
            let kp = p.kp;
            let mut a8 = vec![0i8; m * kp];
            let mut rowsum = vec![0i32; m];
            {
                let (ap, rp) = (&super::par::SendPtr(a8.as_mut_ptr()), &super::par::SendPtr(rowsum.as_mut_ptr()));
                super::par::for_ranges(m, (1 << 14) / k.max(1) + 1, &|i0, i1| {
                    for i in i0..i1 {
                        // SAFETY: row i alone writes its k (<= kp) bytes of a8 (m x kp) and rowsum[i] (below); each i is in one range
                        let (row, mut sum) = (unsafe { std::slice::from_raw_parts_mut(ap.0.add(i * kp), k) }, 0i32);
                        let base = pa * m * k + i * k;
                        match aq {
                            AInts::U8(v) => for (d, &x) in row.iter_mut().zip(&v[base..base + k]) { *d = (x ^ 0x80) as i8; sum += *d as i32; },
                            AInts::I32(v) => for (d, &x) in row.iter_mut().zip(&v[base..base + k]) { *d = (x - 128) as i8; sum += *d as i32; },
                        }
                        // SAFETY: as above, i < m = rowsum.len()
                        unsafe { *rp.0.add(i) = sum };
                    }
                });
            }
            let ai = if q::wants_interleaved(m) { q::interleave(&a8, m, kp) } else { Vec::new() };
            let o = &mut out[bi * m * n..(bi + 1) * m * n];
            let (a8, ai, rowsum, p, bz8, bs, za8) = (&a8, &ai, &rowsum, &p, &bz8, &bs, &za8);
            super::par::for_column_chunks_k(o, m, n, k, |j0, j1, o| {
                let w = j1 - j0;
                // the dot sums of this chunk, in a buffer each thread keeps (every value is written by dots_pre)
                thread_local! { static D: std::cell::RefCell<Vec<i32>> = const { std::cell::RefCell::new(Vec::new()) }; }
                D.with(|d| {
                let mut d = d.borrow_mut();
                if d.len() < m * w { d.resize(m * w, 0); }
                let d = &mut d[..m * w];
                // SAFETY: available() was asked above; p comes from q::pack
                unsafe { q::dots_pre(a8, ai, m, p, j0, j1, d) };
                // row by row over plain slices (vectorised): the same integer as sum((a - azp) * (b - bzp)), times
                // a_scale * b_scale computed as before, then the bias
                let (bz, cs, bsc) = (&bz8[j0..j1], &p.colsum[j0..j1], &bs[j0..j1]);
                for i in 0..m {
                    let r = if per_row { pa * m + i } else { 0 };
                    let (za, rs, sa) = (za8[r], rowsum[i], ascales[r]);
                    let kz = (k as i32) * za;
                    let (dr, orow) = (&d[i * w..(i + 1) * w], &mut o[i * w..(i + 1) * w]);
                    for jj in 0..w {
                        let v = dr[jj] - bz[jj] * rs - za * cs[jj] + kz * bz[jj];
                        orow[jj] = v as f32 * (sa * bsc[jj]);
                    }
                    if let Some(bv) = bias { for (y, &b) in orow.iter_mut().zip(&bv[j0..j1]) { *y += b; } }
                }
                });
            });
        }
        let mut shape = batch;
        shape.push(m);
        shape.push(n);
        return Ok(vec![Tensor::f32(shape, out)]);
    }
    // mul[r * n + j] = a_scale of row r of A * b_scale[j] (one row when A has one scale)
    let mul: Vec<f32> = ascales.iter().flat_map(|&s| bs.iter().map(move |&b| s * b)).collect();
    let bq = ints(b)?;
    for (bi, (&pa, &pb)) in ia.iter().zip(&ib).enumerate() {
        // a' = a - a_zp (exact, small), row sums for the B zero-point term.
        // 16-bit operands (a - azp and b fit; products are summed in i32: exact), so the loop below becomes
        // widening multiply-accumulates
        let ap: Vec<i16> = (pa * m * k..(pa + 1) * m * k).enumerate().map(|(t, i)| (aq.at(i) - azps[if per_row { pa * m + t / k } else { 0 }]) as i16).collect();
        let yb: Vec<i16> = bq[pb * k * n..(pb + 1) * k * n].iter().map(|&v| v as i16).collect();
        let yb = &yb[..];
        let o = &mut out[bi * m * n..(bi + 1) * m * n];
        super::par::for_column_chunks_k(o, m, n, k, |j0, j1, o| {
            let w = j1 - j0;
            let mut acc = vec![0i32; w];
            for i in 0..m {
                acc.iter_mut().for_each(|x| *x = 0);
                let arow = &ap[i * k..(i + 1) * k];
                let mut suma = 0i32;
                for (t, &av) in arow.iter().enumerate() {
                    suma += av as i32;
                    if av == 0 {
                        continue;
                    }
                    let brow = &yb[t * n + j0..t * n + j1];
                    let av = av as i32;
                    for (x, &bv) in acc.iter_mut().zip(brow) {
                        *x += av * bv as i32;
                    }
                }
                for jj in 0..w {
                    let j = j0 + jj;
                    // Same exact integer as sum((a-azp)*(b-bzp)).
                    let v = acc[jj] - bz[j] * suma;
                    let mut y = v as f32 * mul[if per_row { pa * m + i } else { 0 } * n + j];
                    if let Some(bv) = bias {
                        y += bv[j];
                    }
                    o[i * w + jj] = y;
                }
            }
        });
    }
    let mut shape = batch;
    shape.push(m);
    shape.push(n);
    Ok(vec![Tensor::f32(shape, out)])
}

fn opt_ints(t: Option<&Tensor>) -> Result<Vec<i32>, String> {
    t.map(ints).unwrap_or(Ok(vec![0]))
}

/// Constant weights whose packed copies (arm64: qgemm_neon) are kept while this lives. The owner of the weights holds
/// it and drops it before them.
pub struct Weights(#[cfg_attr(not(target_arch = "aarch64"), allow(dead_code))] Vec<(usize, usize)>);

impl Weights {
    pub fn new<'a>(ts: impl IntoIterator<Item = &'a Tensor>) -> Weights {
        let w = Weights(ts.into_iter().filter_map(|t| match &t.data {
            Data::U8(v) => Some((v.as_ptr() as usize, v.len())),
            Data::I8(v) => Some((v.as_ptr() as usize, v.len())),
            _ => None,
        }).collect());
        #[cfg(target_arch = "aarch64")]
        super::qgemm_neon::keep(&w.0);
        w
    }
}

#[cfg(target_arch = "aarch64")]
impl Drop for Weights {
    fn drop(&mut self) { super::qgemm_neon::forget(&self.0); }
}

/// Packs a constant B of DynamicQuantizeMatMul / MatMulIntegerToFloat at load (the same cache entry qgemm
/// looks up; B belongs to a `Weights`), so the first inference does not pay for it: about 2/3 of a cold decoder step
/// on arm64.
pub fn prepack(b: &Tensor) {
    #[cfg(target_arch = "aarch64")]
    {
        let br = b.shape.len();
        if br < 2 || b.shape[..br - 2].iter().product::<usize>() != 1 || !super::qgemm_neon::available() { return; }
        let (k, n) = (b.shape[br - 2], b.shape[br - 1]);
        let (addr, shift) = match &b.data { Data::U8(v) => (v.as_ptr() as usize, 128), Data::I8(v) => (v.as_ptr() as usize, 0), _ => return };
        let Ok(bq) = ints(b) else { return };
        super::qgemm_neon::packed(addr, || bq.iter().map(|&v| (v - shift) as i8).collect(), k, n, true);
    }
    #[cfg(not(target_arch = "aarch64"))]
    let _ = b;
}

/// Leaves a constant B [k, n] in its packed form only: the product reads nothing else on arm64 (A is always uint8),
/// and the source bytes beside it were as much memory again. For a B that only DynamicQuantizeMatMul reads. Unchanged
/// where the packed kernels are not used.
pub fn pack_only(b: &mut Tensor) {
    #[cfg(target_arch = "aarch64")]
    {
        if b.shape.len() != 2 || !super::qgemm_neon::available() { return; }
        let (k, n) = (b.shape[0], b.shape[1]);
        let (p, u8_) = match &b.data {
            Data::I8(v) => (super::qgemm_neon::pack(v, k, n), false),
            Data::U8(v) => (super::qgemm_neon::pack(&v.iter().map(|&x| (x as i32 - 128) as i8).collect::<Vec<_>>(), k, n), true),
            _ => return,
        };
        b.data = Data::Packed(std::sync::Arc::new(p), u8_);
    }
    #[cfg(not(target_arch = "aarch64"))]
    let _ = b;
}

/// com.microsoft.DynamicQuantizeMatMul: A f32, B, b_scale, b_zero_point?, bias?
/// `last_rows` > 0 (a cached decoder's logits, rows quantized on their own): only the last `last_rows` rows of each
/// A matrix are computed, the others are left 0 (their values would be those of the full product, unused).
pub fn dynamic_quantize_matmul(node: &super::model::Node, ins: &[Option<&Tensor>], last_rows: usize) -> R {
    let a = ins[0].ok_or("missing A")?;
    let r = a.shape.len();
    if last_rows > 0 && r >= 2 && a.shape[r - 2] > last_rows && positions(node, a) > 1 {
        let (m, k) = (a.shape[r - 2], a.shape[r - 1]);
        let batch: usize = a.shape[..r - 2].iter().product();
        let x = a.as_f32()?;
        let mut sub = Vec::with_capacity(batch * last_rows * k);
        for b in 0..batch { sub.extend_from_slice(&x[(b * m + m - last_rows) * k..(b * m + m) * k]); }
        let mut shape = a.shape.clone();
        shape[r - 2] = last_rows;
        let at = Tensor::f32(shape, sub);
        let mut ins2: Vec<Option<&Tensor>> = ins.to_vec();
        ins2[0] = Some(&at);
        let part = dynamic_quantize_matmul(node, &ins2, 0)?.remove(0);
        let n = *part.shape.last().unwrap();
        let pv = part.as_f32()?;
        let mut out = vec![0f32; batch * m * n];
        for b in 0..batch {
            out[(b * m + m - last_rows) * n..(b * m + m) * n].copy_from_slice(&pv[b * last_rows * n..(b + 1) * last_rows * n]);
        }
        let mut oshape = part.shape.clone();
        let orank = oshape.len();
        oshape[orank - 2] = m;
        return Ok(vec![Tensor::f32(oshape, out)]);
    }
    let x = a.as_f32()?;
    let (q, scales, zps) = quantize_positions(a, x, positions(node, a));
    let zps: Vec<i32> = zps.into_iter().map(|v| v as i32).collect();
    let b = ins[1].ok_or("missing B")?;
    let bs = ins[2].ok_or("missing b_scale")?.as_f32()?;
    let bz = opt_ints(ins.get(3).copied().flatten())?;
    let bias = ins.get(4).copied().flatten().map(|t| t.as_f32()).transpose()?;
    qgemm(a, AInts::U8(&q), &zps, &scales, b, &bz, bs, bias)
}

/// com.microsoft.MatMulIntegerToFloat: A, B, a_scale, b_scale, a_zp?, b_zp?, bias?
pub fn matmul_integer_to_float(ins: &[Option<&Tensor>]) -> R {
    let a = ins[0].ok_or("missing A")?;
    let aq = ints(a)?;
    let b = ins[1].ok_or("missing B")?;
    let asc = ins[2].ok_or("missing a_scale")?.as_f32()?;
    let bs = ins[3].ok_or("missing b_scale")?.as_f32()?;
    let az = opt_ints(ins.get(4).copied().flatten())?;
    let az = if az.len() == 1 && asc.len() > 1 { vec![az[0]; asc.len()] } else { az };
    let bz = opt_ints(ins.get(5).copied().flatten())?;
    let bias = ins.get(6).copied().flatten().map(|t| t.as_f32()).transpose()?;
    qgemm(a, AInts::I32(&aq), &az, asc, b, &bz, bs, bias)
}

/// MatMulInteger (ONNX): A (u8/i8) x B (u8/i8) -> int32, sum over k of (a - a_zp) * (b - b_zp); a_zero_point
/// a scalar (or one per row of A), b_zero_point a scalar or one per column. Exact integers. The fine-tuned Nepali
/// Whisper (tools/whisper_ne export, DynamicQuantizeLinear + MatMulInteger + Cast + Mul) uses it in every
/// projection; without it that model failed at its first run on the device. arm64: B packed once per initializer
/// and the SDOT / SMMLA dots of qgemm.
pub fn matmul_integer(ins: &[Option<&Tensor>], last_rows: usize) -> R {
    let a = ins[0].ok_or("missing A")?;
    let azp_t = ins.get(2).copied().flatten();
    let per_row_zp = azp_t.is_some_and(|t| t.len() > 1);
    let r = a.shape.len();
    if last_rows > 0 && r >= 2 && a.shape[r - 2] > last_rows && (per_row_zp || azp_t.map_or(true, |t| t.len() == 1)) {
        // only the last rows of each A matrix (a decoder's logits after a prompt read at once, see LOGITS_LAST_ROWS)
        let (m, k) = (a.shape[r - 2], a.shape[r - 1]);
        let batch: usize = a.shape[..r - 2].iter().product();
        let pick = |t: &Tensor, width: usize| -> Tensor {
            let mut shape = t.shape.clone();
            let tr = shape.len();
            shape[tr - 2] = last_rows;
            let rows: Vec<usize> = (0..batch).flat_map(|b| b * m + m - last_rows..b * m + m).collect();
            match &t.data {
                Data::U8(v) => Tensor { shape, data: Data::U8(rows.iter().flat_map(|&i| v[i * width..(i + 1) * width].iter().copied()).collect()) },
                Data::I8(v) => Tensor { shape, data: Data::I8(rows.iter().flat_map(|&i| v[i * width..(i + 1) * width].iter().copied()).collect()) },
                _ => t.clone(),
            }
        };
        let a2 = pick(a, k);
        let z2 = azp_t.map(|z| if per_row_zp { pick(z, 1) } else { z.clone() });
        let mut ins2: Vec<Option<&Tensor>> = ins.to_vec();
        ins2[0] = Some(&a2);
        if let (Some(z), true) = (z2.as_ref(), ins2.len() > 2) { ins2[2] = Some(z); }
        let part = matmul_integer(&ins2, 0)?.remove(0);
        let n = *part.shape.last().unwrap();
        let Data::I32(pv) = &part.data else { return Err("MatMulInteger: int32 expected".into()) };
        let mut out = vec![0i32; batch * m * n];
        for b in 0..batch { out[(b * m + m - last_rows) * n..(b * m + m) * n].copy_from_slice(&pv[b * last_rows * n..(b + 1) * last_rows * n]); }
        let mut oshape = part.shape.clone();
        let orank = oshape.len();
        oshape[orank - 2] = m;
        return Ok(vec![Tensor { shape: oshape, data: Data::I32(out) }]);
    }
    let b = ins[1].ok_or("missing B")?;
    let aq = ints(a)?;
    let azp = opt_ints(ins.get(2).copied().flatten())?;
    let bz_in = opt_ints(ins.get(3).copied().flatten())?;
    if !matches!(b.data, Data::U8(_) | Data::I8(_)) { return Err(format!("expected 8-bit tensor, got {}", b.type_name())); }
    let (ar, br) = (a.shape.len(), b.shape.len());
    if ar < 2 || br < 2 { return Err("MatMulInteger with rank < 2 not supported".into()); }
    let (m, k) = (a.shape[ar - 2], a.shape[ar - 1]);
    let (k2, n) = (b.shape[br - 2], b.shape[br - 1]);
    if k != k2 { return Err(format!("inner dims {k} != {k2}")); }
    let a_rows = a.shape[..ar - 2].iter().product::<usize>() * m;
    if azp.len() != 1 && azp.len() != a_rows { return Err(format!("a_zero_point: {} values for {a_rows} rows", azp.len())); }
    let batch = broadcast_shape(&a.shape[..ar - 2], &b.shape[..br - 2])?;
    let ia = broadcast_index(&a.shape[..ar - 2], &batch);
    let ib = broadcast_index(&b.shape[..br - 2], &batch);
    let bz: Vec<i32> = (0..n).map(|j| bz_in[if bz_in.len() == 1 { 0 } else { j }]).collect();
    // a_zero_point of row i of A matrix pa (one for all, or one per row of A)
    let za = |pa: usize, i: usize| azp[if azp.len() == 1 { 0 } else { pa * m + i }];
    let mut out = vec![0i32; ia.len() * m * n];
    #[cfg(target_arch = "aarch64")]
    if super::qgemm_neon::available() && aq.iter().all(|&v| (0..=255).contains(&v)) {
        use super::qgemm_neon as q;
        let b_u8 = matches!(b.data, Data::U8(_));
        let shift = if b_u8 { 128 } else { 0 };
        let bz8: Vec<i32> = bz.iter().map(|&z| z - shift).collect();
        let addr = match &b.data { Data::U8(v) => v.as_ptr() as usize, Data::I8(v) => v.as_ptr() as usize, _ => 0 };
        let cacheable = addr != 0 && ib.len() == 1;
        for (bi, (&pa, &pb)) in ia.iter().zip(&ib).enumerate() {
            let p = q::packed(addr + pb, || match &b.data {
                Data::U8(v) => v[pb * k * n..(pb + 1) * k * n].iter().map(|&x| (x as i32 - shift) as i8).collect(),
                Data::I8(v) => v[pb * k * n..(pb + 1) * k * n].to_vec(),
                _ => unreachable!(),
            }, k, n, cacheable);
            let kp = p.kp;
            let mut a8 = vec![0i8; m * kp];
            let mut rowsum = vec![0i32; m];
            for i in 0..m {
                for t in 0..k {
                    let v = (aq[pa * m * k + i * k + t] - 128) as i8;
                    a8[i * kp + t] = v;
                    rowsum[i] += v as i32;
                }
            }
            let o = &mut out[bi * m * n..(bi + 1) * m * n];
            let (a8, rowsum, p, bz8) = (&a8, &rowsum, &p, &bz8);
            super::par::for_column_chunks_k(o, m, n, k, |j0, j1, o| {
                let w = j1 - j0;
                let mut d = vec![0i32; m * w];
                // SAFETY: available() was asked above; p comes from q::pack
                unsafe { q::dots(a8, m, p, j0, j1, &mut d) };
                for i in 0..m {
                    let za8 = za(pa, i) - 128;
                    for jj in 0..w {
                        let j = j0 + jj;
                        // the same integer as sum((a - azp) * (b - bzp))
                        o[i * w + jj] = d[i * w + jj] - bz8[j] * rowsum[i] - za8 * p.colsum[j] + (k as i32) * za8 * bz8[j];
                    }
                }
            });
        }
        let mut shape = batch;
        shape.push(m);
        shape.push(n);
        return Ok(vec![Tensor { shape, data: Data::I32(out) }]);
    }
    let bq = ints(b)?;
    for (bi, (&pa, &pb)) in ia.iter().zip(&ib).enumerate() {
        let o = &mut out[bi * m * n..(bi + 1) * m * n];
        let (aq, bq, bz) = (&aq, &bq, &bz);
        super::par::for_column_chunks_k(o, m, n, k, |j0, j1, o| {
            let w = j1 - j0;
            for i in 0..m {
                let zi = za(pa, i);
                for jj in 0..w {
                    let j = j0 + jj;
                    let mut s = 0i32;
                    for t in 0..k { s += (aq[pa * m * k + i * k + t] - zi) * (bq[pb * k * n + t * n + j] - bz[j]); }
                    o[i * w + jj] = s;
                }
            }
        });
    }
    let mut shape = batch;
    shape.push(m);
    shape.push(n);
    Ok(vec![Tensor { shape, data: Data::I32(out) }])
}

/// ConvInteger (N, C, spatial...) with explicit pads/strides/dilations, group 1.
/// Exact int32 arithmetic.
pub fn conv_integer(node: &super::model::Node, ins: &[Option<&Tensor>]) -> R {
    let x = ins[0].ok_or("missing X")?;
    let w = ins[1].ok_or("missing W")?;
    let xq = ints(x)?;
    let wq = ints(w)?;
    let xz = opt_ints(ins.get(2).copied().flatten())?[0];
    let wz = opt_ints(ins.get(3).copied().flatten())?;
    let group = node.attr_i("group", 1).max(1) as usize;
    if group != 1 {
        // magi.240 (Parakeet ja: the FastConformer depthwise convolutions, int8 by quantize_dynamic)
        return conv_integer_grouped(node, x, w, &xq, &wq, xz, &wz, group);
    }
    if let Some(ap) = node.attr_s("auto_pad") {
        if ap != b"NOTSET" { return Err("ConvInteger: auto_pad not supported".into()); }
    }
    // magi.242 (device 12-10 20:01: Parakeet's warm-up, ConvInteger 679 ms of 1987 for 1 s): the FastConformer's
    // 1x1 convolutions (48 of 2048x1024 and 1024x1024) are matrix products: the NEON integer kernels of MatMulInteger
    #[cfg(target_arch = "aarch64")]
    if let Some(t) = conv_integer_pointwise_neon(node, x, w, &xq, xz, &wz) { return Ok(vec![t]); }
    let sd = x.shape.len() - 2;
    let (n, c) = (x.shape[0], x.shape[1]);
    let m = w.shape[0];
    let ks = &w.shape[2..];
    let ones = vec![1i64; sd];
    let zeros = vec![0i64; 2 * sd];
    let st = node.attr_ints("strides").unwrap_or(&ones).to_vec();
    let dl = node.attr_ints("dilations").unwrap_or(&ones).to_vec();
    let pd = node.attr_ints("pads").unwrap_or(&zeros).to_vec();
    let ins_sp = &x.shape[2..];
    let osp: Vec<usize> = (0..sd).map(|d| ((ins_sp[d] as i64 + pd[d] + pd[d + sd] - dl[d] * (ks[d] as i64 - 1) - 1) / st[d] + 1) as usize).collect();
    let on: usize = osp.iter().product();
    let kn: usize = ks.iter().product();
    let isz: usize = ins_sp.iter().product();
    let mut out = vec![0i32; n * m * on];
    let unravel = |mut i: usize, dims: &[usize]| { let mut v = vec![0usize; dims.len()]; for d in (0..dims.len()).rev() { v[d] = i % dims[d]; i /= dims[d]; } v };
    // input offsets per (kernel tap, output position); None = padding (contributes x - xz = 0)
    let taps: Vec<Vec<Option<usize>>> = (0..kn).map(|k| {
        let ki = unravel(k, ks);
        (0..on).map(|o| {
            let oi = unravel(o, &osp);
            let mut off = 0usize;
            for d in 0..sd {
                let p = oi[d] as i64 * st[d] - pd[d] + ki[d] as i64 * dl[d];
                if p < 0 || p >= ins_sp[d] as i64 { return None; }
                off = off * ins_sp[d] + p as usize;
            }
            Some(off)
        }).collect()
    }).collect();
    let kdim = c * kn;
    let wd: Vec<i32> = (0..m * kdim).map(|i| wq[i] - wz[if wz.len() == 1 { 0 } else { i / kdim }]).collect();
    // integer sums are exact: im2col (x - xz) and a plain product, any order, parallel over output channels
    for b in 0..n {
        let mut col = vec![0i32; kdim * on];
        for ic in 0..c {
            let xr = &xq[(b * c + ic) * isz..(b * c + ic + 1) * isz];
            for k in 0..kn {
                let row = &mut col[(ic * kn + k) * on..(ic * kn + k + 1) * on];
                for (o, r) in row.iter_mut().enumerate() { if let Some(off) = taps[k][o] { *r = xr[off] - xz; } }
            }
        }
        let ob = &mut out[b * m * on..(b + 1) * m * on];
        let nth = super::par::threads().min(m).max(1);
        let per = (m + nth - 1) / nth;
        let (col, wd) = (&col, &wd);
        super::par::chunks(ob, per * on, nth, |ci, chunk| {
            for (j, orow) in chunk.chunks_mut(on).enumerate() {
                let oc = ci * per + j;
                let wr = &wd[oc * kdim..(oc + 1) * kdim];
                for (kk, &wv) in wr.iter().enumerate() {
                    if wv == 0 { continue; }
                    let cr = &col[kk * on..(kk + 1) * on];
                    for (o, &cv) in orow.iter_mut().zip(cr) { *o = o.wrapping_add(wv.wrapping_mul(cv)); }
                }
            }
        });
    }
    let mut shape = vec![n, m];
    shape.extend(osp);
    Ok(vec![Tensor { shape, data: Data::I32(out) }])
}

/// magi.242: a 1x1 ConvInteger (kernel all ones, stride 1, no padding, no dilation) as Y[co][t] = W[co][:] . X[:][t]
/// on the packed NEON kernels (weights packed once, cached by the address of W, as MatMulInteger's B). Integer sums:
/// exactly the generic path's values (conv_pointwise_matches_generic, under qemu). None: not this case.
#[cfg(target_arch = "aarch64")]
pub(crate) fn conv_integer_pointwise_neon(node: &super::model::Node, x: &Tensor, w: &Tensor, xq: &[i32], xz: i32, wz: &[i32]) -> Option<Tensor> {
    use super::qgemm_neon as q;
    if !q::available() || x.shape.len() < 3 || w.shape.len() != x.shape.len() { return None; }
    let sd = x.shape.len() - 2;
    if w.shape[2..].iter().any(|&k| k != 1) || w.shape[1] != x.shape[1] { return None; }
    if node.attr_ints("strides").is_some_and(|v| v.iter().any(|&s| s != 1)) { return None; }
    if node.attr_ints("dilations").is_some_and(|v| v.iter().any(|&s| s != 1)) { return None; }
    if node.attr_ints("pads").is_some_and(|v| v.iter().any(|&s| s != 0)) { return None; }
    if !xq.iter().all(|&v| (0..=255).contains(&v)) || !(0..=255).contains(&xz) { return None; }
    let (nb, c, m) = (x.shape[0], x.shape[1], w.shape[0]);
    let on: usize = x.shape[2..].iter().product();
    let w_u8 = matches!(w.data, Data::U8(_));
    let shift = if w_u8 { 128 } else { 0 };
    let addr = match &w.data { Data::U8(v) => v.as_ptr() as usize, Data::I8(v) => v.as_ptr() as usize, _ => return None };
    // B[k = ci][n = co] = W[co][ci] (minus 128 for u8 weights)
    let p = q::packed(addr, || {
        let mut b = vec![0i8; c * m];
        match &w.data {
            Data::U8(v) => for co in 0..m { for ci in 0..c { b[ci * m + co] = (v[co * c + ci] as i32 - shift) as i8; } },
            Data::I8(v) => for co in 0..m { for ci in 0..c { b[ci * m + co] = v[co * c + ci]; } },
            _ => unreachable!(),
        }
        b
    }, c, m, true);
    let bz8: Vec<i32> = (0..m).map(|j| wz[if wz.len() == 1 { 0 } else { j }] - shift).collect();
    let za8 = xz - 128;
    let kp = p.kp;
    let mut out = vec![0i32; nb * m * on];
    for b in 0..nb {
        // A[t][ci] = X[ci][t] - 128
        let mut a8 = vec![0i8; on * kp];
        let mut rowsum = vec![0i32; on];
        for ci in 0..c {
            let xr = &xq[(b * c + ci) * on..(b * c + ci + 1) * on];
            for t in 0..on {
                let v = (xr[t] - 128) as i8;
                a8[t * kp + ci] = v;
                rowsum[t] += v as i32;
            }
        }
        let mut yt = vec![0i32; on * m];   // [t][co]
        let (a8r, rowsum, p, bz8) = (&a8, &rowsum, &p, &bz8);
        super::par::for_column_chunks_k(&mut yt, on, m, c, |j0, j1, o| {
            let wdt = j1 - j0;
            let mut d = vec![0i32; on * wdt];
            // SAFETY: available() was asked above; p comes from q::pack
            unsafe { q::dots(a8r, on, p, j0, j1, &mut d) };
            for i in 0..on {
                for jj in 0..wdt {
                    let j = j0 + jj;
                    o[i * wdt + jj] = d[i * wdt + jj] - bz8[j] * rowsum[i] - za8 * p.colsum[j] + (c as i32) * za8 * bz8[j];
                }
            }
        });
        let ob = &mut out[b * m * on..(b + 1) * m * on];
        for t in 0..on { for co in 0..m { ob[co * on + t] = yt[t * m + co]; } }
    }
    let _ = sd;
    let mut shape = vec![nb, m];
    shape.extend_from_slice(&x.shape[2..]);
    Some(Tensor { shape, data: Data::I32(out) })
}

/// Grouped ConvInteger, 1-D (the depthwise case: group = channels = output channels, one kernel per channel).
/// Integer sums, exact, in any order: the same values as ORT's kernel.
#[allow(clippy::too_many_arguments)]
fn conv_integer_grouped(node: &super::model::Node, x: &Tensor, w: &Tensor, xq: &[i32], wq: &[i32], xz: i32, wz: &[i32], g: usize) -> R {
    if x.shape.len() != 3 || w.shape.len() != 3 {
        return conv_integer_grouped_nd(node, x, w, xz, wz, g);
    }
    if let Some(ap) = node.attr_s("auto_pad") {
        if ap != b"NOTSET" { return Err("ConvInteger: auto_pad not supported".into()); }
    }
    let (n, c, l) = (x.shape[0], x.shape[1], x.shape[2]);
    let (m, cg, k) = (w.shape[0], w.shape[1], w.shape[2]);
    if cg * g != c || m % g != 0 {
        return Err("ConvInteger: channel / group mismatch".into());
    }
    let mg = m / g;
    let st = node.attr_ints("strides").map_or(1, |v| v[0]) as i64;
    let dl = node.attr_ints("dilations").map_or(1, |v| v[0]) as i64;
    let (p0, p1) = node.attr_ints("pads").map_or((0, 0), |v| (v[0], v[1]));
    let ol = ((l as i64 + p0 + p1 - dl * (k as i64 - 1) - 1) / st + 1).max(0) as usize;
    let mut out = vec![0i32; n * m * ol];
    let nth = super::par::threads().min(m).max(1);
    let per = m.div_ceil(nth);
    for b in 0..n {
        let ob = &mut out[b * m * ol..(b + 1) * m * ol];
        super::par::chunks(ob, per * ol, nth, |ci, chunk| {
            for (j, orow) in chunk.chunks_mut(ol).enumerate() {
                let oc = ci * per + j;
                let gi = oc / mg;
                let wzv = wz[if wz.len() == 1 { 0 } else { oc }];
                for icl in 0..cg {
                    let ic = gi * cg + icl;
                    let xr = &xq[(b * c + ic) * l..(b * c + ic + 1) * l];
                    for kk in 0..k {
                        let wv = wq[(oc * cg + icl) * k + kk] - wzv;
                        if wv == 0 { continue; }
                        for (o, r) in orow.iter_mut().enumerate() {
                            let p = o as i64 * st - p0 + kk as i64 * dl;
                            if p >= 0 && (p as usize) < l {
                                *r = r.wrapping_add(wv.wrapping_mul(xr[p as usize] - xz));
                            }
                        }
                    }
                }
            }
        });
    }
    Ok(vec![Tensor { shape: vec![n, m, ol], data: Data::I32(out) }])
}

/// Grouped ConvInteger of any rank (the 2-D depthwise convolutions of Parakeet's subsampling): each group is a
/// group-1 ConvInteger on its channels, the outputs put side by side.
fn conv_integer_grouped_nd(node: &super::model::Node, x: &Tensor, w: &Tensor, xz: i32, wz: &[i32], g: usize) -> R {
    // magi.242 (NEON stage 3, A): the 2-D depthwise case (Parakeet's subsampling, 256 channels, 3x3, stride 2),
    // computed per channel directly instead of 256 one-channel convolutions (an im2col and its tables each)
    if x.shape.len() == 4 && w.shape.len() == 4 && w.shape[1] == 1 && g == x.shape[1] && w.shape[0] == g {
        if let Some(t) = conv_integer_depthwise_2d(node, x, w, xz, wz)? { return Ok(vec![t]); }
    }
    conv_integer_grouped_nd_split(node, x, w, xz, wz, g)
}

/// Depthwise 2-D ConvInteger: Y[b][ch][oy][ox] = sum (X - xz)(W[ch] - wz[ch]) over the kernel. Exact integer sums,
/// the values of the per-group path (depthwise_2d_matches_split). None: auto_pad set (left to the general path).
fn conv_integer_depthwise_2d(node: &super::model::Node, x: &Tensor, w: &Tensor, xz: i32, wz: &[i32]) -> Result<Option<Tensor>, String> {
    if node.attr_s("auto_pad").is_some_and(|a| a != b"NOTSET") { return Ok(None); }
    let (nb, c, ih, iw) = (x.shape[0], x.shape[1], x.shape[2], x.shape[3]);
    let (kh, kw) = (w.shape[2], w.shape[3]);
    let st = node.attr_ints("strides").map(|v| v.to_vec()).unwrap_or(vec![1, 1]);
    let dl = node.attr_ints("dilations").map(|v| v.to_vec()).unwrap_or(vec![1, 1]);
    let pd = node.attr_ints("pads").map(|v| v.to_vec()).unwrap_or(vec![0, 0, 0, 0]);
    if st.len() != 2 || dl.len() != 2 || pd.len() != 4 { return Ok(None); }
    let oh = ((ih as i64 + pd[0] + pd[2] - dl[0] * (kh as i64 - 1) - 1) / st[0] + 1).max(0) as usize;
    let ow = ((iw as i64 + pd[1] + pd[3] - dl[1] * (kw as i64 - 1) - 1) / st[1] + 1).max(0) as usize;
    let xq = ints(x)?;
    let wq = ints(w)?;
    let mut out = vec![0i32; nb * c * oh * ow];
    let osz = oh * ow;
    let nth = super::par::threads().min(nb * c).max(1);
    let per = (nb * c + nth - 1) / nth;
    let (xq, wq) = (&xq, &wq);
    super::par::chunks(&mut out, per * osz, nth, |ci, chunk| {
        for (j, o) in chunk.chunks_mut(osz).enumerate() {
            let bc = ci * per + j;
            let ch = bc % c;
            let xb = &xq[bc * ih * iw..(bc + 1) * ih * iw];
            let wb = &wq[ch * kh * kw..(ch + 1) * kh * kw];
            let z = wz[if wz.len() == 1 { 0 } else { ch }];
            for oy in 0..oh {
                for ox in 0..ow {
                    let mut acc = 0i32;
                    for ky in 0..kh {
                        let y = oy as i64 * st[0] - pd[0] + ky as i64 * dl[0];
                        if y < 0 || y >= ih as i64 { continue; }
                        for kx in 0..kw {
                            let xx = ox as i64 * st[1] - pd[1] + kx as i64 * dl[1];
                            if xx < 0 || xx >= iw as i64 { continue; }
                            acc += (xb[y as usize * iw + xx as usize] - xz) * (wb[ky * kw + kx] - z);
                        }
                    }
                    o[oy * ow + ox] = acc;
                }
            }
        }
    });
    Ok(Some(Tensor { shape: vec![nb, c, oh, ow], data: Data::I32(out) }))
}

fn conv_integer_grouped_nd_split(node: &super::model::Node, x: &Tensor, w: &Tensor, xz: i32, wz: &[i32], g: usize) -> R {
    let (n, c) = (x.shape[0], x.shape[1]);
    let m = w.shape[0];
    let cg = w.shape[1];
    if cg * g != c || m % g != 0 {
        return Err("ConvInteger: channel / group mismatch".into());
    }
    let mg = m / g;
    let xsp: usize = x.shape[2..].iter().product();
    let wsz: usize = w.shape[1..].iter().product();
    let mut sub = node.clone();
    sub.attrs.remove("group");
    let mut outs: Vec<Tensor> = Vec::with_capacity(g);
    for gi in 0..g {
        let mut xi = Vec::with_capacity(n * cg * xsp);
        for b in 0..n {
            let base = (b * c + gi * cg) * xsp;
            xi.extend(base..base + cg * xsp);
        }
        let mut xs = x.shape.clone();
        xs[1] = cg;
        let xt = x.take(&xi, xs);
        let wi: Vec<usize> = (gi * mg * wsz..(gi + 1) * mg * wsz).collect();
        let mut ws = w.shape.clone();
        ws[0] = mg;
        let wt = w.take(&wi, ws);
        // zero points as 8-bit tensors of the input's types; per-channel weight zero points follow their channels
        let zt = |v: i32, like: &Tensor| -> Tensor {
            match &like.data { Data::U8(_) => Tensor { shape: vec![], data: Data::U8(vec![v as u8]) }, _ => Tensor { shape: vec![], data: Data::I8(vec![v as i8]) } }
        };
        let xzt = zt(xz, x);
        let wzt = if wz.len() == 1 {
            zt(wz[0], w)
        } else {
            let part = &wz[gi * mg..(gi + 1) * mg];
            match &w.data {
                Data::U8(_) => Tensor { shape: vec![mg], data: Data::U8(part.iter().map(|&v| v as u8).collect()) },
                _ => Tensor { shape: vec![mg], data: Data::I8(part.iter().map(|&v| v as i8).collect()) },
            }
        };
        let r = conv_integer(&sub, &[Some(&xt), Some(&wt), Some(&xzt), Some(&wzt)])?;
        outs.push(r.into_iter().next().ok_or("ConvInteger: no output")?);
    }
    let osp: usize = outs[0].shape[2..].iter().product();
    let mut data = vec![0i32; n * m * osp];
    for (gi, o) in outs.iter().enumerate() {
        let v = match &o.data { Data::I32(v) => v, _ => return Err("ConvInteger: int32 expected".into()) };
        for b in 0..n {
            let dst = (b * m + gi * mg) * osp;
            data[dst..dst + mg * osp].copy_from_slice(&v[b * mg * osp..(b + 1) * mg * osp]);
        }
    }
    let mut shape = vec![n, m];
    shape.extend_from_slice(&outs[0].shape[2..]);
    Ok(vec![Tensor { shape, data: Data::I32(data) }])
}

/// com.microsoft.MatMulNBits with accuracy_level 4 (int8 activations), as
/// onnxruntime 1.31.1 runs it on arm64 with i8mm (Pixel 10: Tensor G5):
/// * 4 bit: A is quantised per K-block (q = rne(a * 127/amax), sa = 1/(127/amax)),
///   per block acc = fma(sb*(8-zp), sa*sum(q), acc) then
///   acc = fma(float(16*sum(q*(w-8))), (sb/16)*sa, acc)  (smmla kernel);
/// * 8 bit: sa = amax/127, acc = fma(float(sum(q*w)), sb*sa, acc) over blocks
///   (usdot kernel), plus a correction sum_b fma(sa*sum(q), -(zp*sb)) added at the end.
pub fn matmul_nbits(node: &super::model::Node, ins: &[Option<&Tensor>]) -> R {
    let a = ins[0].ok_or("missing A")?;
    let x = a.as_f32()?;
    let k = node.attr_i("K", 0) as usize;
    let n = node.attr_i("N", 0) as usize;
    let bits = node.attr_i("bits", 4) as usize;
    let bl = node.attr_i("block_size", 0) as usize;
    if node.attr_i("accuracy_level", 0) != 4 {
        return Err("MatMulNBits: only accuracy_level 4 is supported".into());
    }
    if !(bits == 4 || bits == 8) || bl == 0 || k % bl != 0 {
        return Err(format!("MatMulNBits: unsupported bits {bits} / block {bl} / K {k}"));
    }
    let nb = k / bl;
    let bdata = match &ins[1].ok_or("missing B")?.data {
        Data::U8(v) => v,
        _ => return Err("MatMulNBits: B must be uint8".into()),
    };
    let scales = ins[2].ok_or("missing scales")?.as_f32()?;
    let zpt = ins.get(3).copied().flatten();
    let zps: Vec<u8> = match zpt.map(|t| &t.data) {
        Some(Data::U8(v)) => v.clone(),
        None => vec![],
        _ => return Err("MatMulNBits: zero points must be uint8".into()),
    };
    let bias = ins.get(5).copied().flatten().map(|t| t.as_f32()).transpose()?;
    if ins.get(4).copied().flatten().is_some() {
        return Err("MatMulNBits: g_idx is not supported".into());
    }
    let mid = 1i32 << (bits - 1);
    let zp_of = |j: usize, b: usize| -> i32 {
        if zps.is_empty() {
            return mid;
        }
        if bits == 4 {
            let per = (nb + 1) / 2;
            let byte = zps[j * per + b / 2];
            (if b % 2 == 0 { byte & 15 } else { byte >> 4 }) as i32
        } else {
            zps[j * nb + b] as i32
        }
    };
    let blob = bl * bits / 8;
    if a.shape.last() != Some(&k) {
        return Err("MatMulNBits: A's last dimension must be K".into());
    }
    let m = x.len() / k.max(1);
    // A quantisation per row and block (cheap: O(m*k)), once for all columns.
    let mut q = vec![0i16; m * k];   // in -128..127: 16-bit operands for widening SIMD multiply-adds
    let mut sa = vec![0.0f32; m * nb];
    let mut at = vec![0.0f32; m * nb];
    for i in 0..m {
        let row = &x[i * k..(i + 1) * k];
        for b in 0..nb {
            let blk = &row[b * bl..(b + 1) * bl];
            let amax = blk.iter().fold(0.0f32, |m, &v| m.max(v.abs()));
            let r = if amax != 0.0 { 127.0f32 / amax } else { 0.0 };
            let s = if bits == 4 { if r != 0.0 { 1.0 / r } else { 0.0 } } else { amax / 127.0 };
            let mut sum = 0i32;
            for (t, &v) in blk.iter().enumerate() {
                let qv = (v * r).round_ties_even().clamp(-128.0, 127.0) as i32;
                let qv = if bits == 4 { qv.max(-127) } else { qv };
                q[i * k + b * bl + t] = qv as i16;
                sum += qv;
            }
            sa[i * nb + b] = s;
            at[i * nb + b] = s * sum as f32;
        }
    }
    // SDOT (arm64 dotprod): the same integer block sums from i8 operands (q in -127..127, 4-bit w - 8 in -8..7)
    #[cfg(target_arch = "aarch64")]
    let use_sdot = bits == 4 && super::qgemm_neon::available();
    // 4-bit blocks of 16k bytes: SDOT straight on the packed bytes (nibbles unpacked in registers, no column buffer)
    #[cfg(target_arch = "aarch64")]
    let packed_dot = use_sdot && blob % 16 == 0 && m <= 2;   // decoder steps: re-unpacking per row loses from 3 rows up
    // encoders (2+ rows): SMMLA (i8mm, Tensor G5) computes the block sums of two rows x two columns per instruction
    #[cfg(target_arch = "aarch64")]
    let use_mmla = use_sdot && !packed_dot && m >= 2 && bl % 8 == 0 && super::qgemm_neon::i8mm();
    // 8 bit (HY-MT): USDOT / USMMLA (i8mm) straight on the u8 weight bytes against the i8 activations
    #[cfg(target_arch = "aarch64")]
    let use_u8 = bits == 8 && super::qgemm_neon::i8mm();
    // 8+ rows (prompt prefill): USMMLA, two rows x two columns per instruction. Fewer rows (decoder steps, beams
    // of 2-6 in text translation) take USDOT, as qgemm_neon::dots does for Whisper: there SMMLA on 2 decoder rows
    // measured 620-900 ms per step against ~190 ms with SDOT. Integer sums: identical either way.
    #[cfg(target_arch = "aarch64")]
    let use_u8mm = use_u8 && m >= 8 && bl % 8 == 0;
    #[cfg(target_arch = "aarch64")]
    let q8: Vec<i8> = if use_sdot || use_u8 { q.iter().map(|&v| v as i8).collect() } else { Vec::new() };
    // Columns split over the worker threads once for all rows: each thread unpacks only its own columns of B
    // (w - 8 for 4 bit, w for 8 bit), once, and uses them for every row. Each output element is computed with
    // exactly the arithmetic of the former per-row loop, so the results do not change.
    let mut out = vec![0.0f32; m * n];
    super::par::for_column_chunks_k(&mut out, m, n, k, |j0, j1, o| {
        let w = j1 - j0;
        let mut wc = vec![0i16; k];
        #[cfg(target_arch = "aarch64")]
        let mut wc8 = vec![0i8; if use_sdot { k } else { 0 }];
        // SMMLA: integer block sums of a column pair for all rows, computed when the pair starts (d_cur: column j,
        // d_next: column j + 1, used on the next iteration)
        #[cfg(target_arch = "aarch64")]
        let (mut d_cur, mut d_next, mut wc8b) = (vec![0i32; if use_mmla { m * nb } else { 0 }], vec![0i32; if use_mmla { m * nb } else { 0 }], vec![0i8; if use_mmla { k } else { 0 }]);
        #[cfg(target_arch = "aarch64")]
        let mut have_next = false;
        // the same pairing for 8-bit columns (USMMLA): e_cur column j, e_next column j + 1
        #[cfg(target_arch = "aarch64")]
        let (mut e_cur, mut e_next) = (vec![0i32; if use_u8mm { m * nb } else { 0 }], vec![0i32; if use_u8mm { m * nb } else { 0 }]);
        #[cfg(target_arch = "aarch64")]
        let mut have_next8 = false;
        // per-column constants, computed once for all rows (the same float expressions as before)
        let (mut bt4, mut sb16, mut bz) = (vec![0.0f32; nb], vec![0.0f32; nb], vec![0.0f32; nb]);
        for j in j0..j1 {
            for b in 0..nb {
                let sb = scales[j * nb + b];
                let zp = zp_of(j, b);
                bt4[b] = sb * (8 - zp) as f32;
                sb16[b] = sb / 16.0;
                bz[b] = -((zp as f32) * sb);
            }
            // straight from the packed bytes of column j (blocks are contiguous): low nibble first
            let col = &bdata[j * nb * blob..(j + 1) * nb * blob];
            #[cfg(target_arch = "aarch64")]
            let skip_unpack = packed_dot;
            #[cfg(not(target_arch = "aarch64"))]
            let skip_unpack = false;
            if skip_unpack {
            } else if bits == 4 {
                for (t, &byte) in col.iter().enumerate() {
                    wc[2 * t] = (byte & 15) as i16 - 8;
                    wc[2 * t + 1] = (byte >> 4) as i16 - 8;
                }
            } else {
                // the u8 kernels read the bytes directly: only the column remainder (scalar lanes) needs wc
                #[cfg(target_arch = "aarch64")]
                let direct = use_u8 && j < n - n % 4;
                #[cfg(not(target_arch = "aarch64"))]
                let direct = false;
                if !direct { for (v, &byte) in wc.iter_mut().zip(col) { *v = byte as i16; } }
            }
            #[cfg(target_arch = "aarch64")]
            if use_sdot && !packed_dot { for (d, &v) in wc8.iter_mut().zip(wc.iter()) { *d = v as i8; } }
            #[cfg(target_arch = "aarch64")]
            let pre: bool = if !use_mmla {
                false
            } else if have_next {
                std::mem::swap(&mut d_cur, &mut d_next);
                have_next = false;
                true
            } else if j + 1 < j1 {
                let col2 = &bdata[(j + 1) * nb * blob..(j + 2) * nb * blob];
                for (t, &byte) in col2.iter().enumerate() {
                    wc8b[2 * t] = (byte & 15) as i8 - 8;
                    wc8b[2 * t + 1] = (byte >> 4) as i8 - 8;
                }
                let mut i = 0;
                while i < m {
                    for b in 0..nb {
                        let (lo, hi) = (b * bl, (b + 1) * bl);
                        if i + 1 < m {
                            // SAFETY: i8mm checked by qgemm_neon::i8mm(); bl % 8 == 0
                            let r = unsafe { super::qgemm_neon::dots_2x2(&q8[i * k + lo..i * k + hi], &q8[(i + 1) * k + lo..(i + 1) * k + hi], &wc8[lo..hi], &wc8b[lo..hi]) };
                            d_cur[i * nb + b] = r[0];
                            d_next[i * nb + b] = r[1];
                            d_cur[(i + 1) * nb + b] = r[2];
                            d_next[(i + 1) * nb + b] = r[3];
                        } else {
                            // SAFETY: dotprod (implied by i8mm on the Tensor G5, checked by use_sdot)
                            d_cur[i * nb + b] = unsafe { super::qgemm_neon::dot_i8(&q8[i * k + lo..i * k + hi], &wc8[lo..hi]) };
                            d_next[i * nb + b] = unsafe { super::qgemm_neon::dot_i8(&q8[i * k + lo..i * k + hi], &wc8b[lo..hi]) };
                        }
                    }
                    i += 2;
                }
                have_next = true;
                true
            } else {
                false
            };
            #[cfg(target_arch = "aarch64")]
            let pre8: bool = if !use_u8mm || j >= n - n % 4 {
                false
            } else if have_next8 {
                std::mem::swap(&mut e_cur, &mut e_next);
                have_next8 = false;
                true
            } else if j + 1 < j1 && j + 1 < n - n % 4 {
                let col2 = &bdata[(j + 1) * nb * blob..(j + 2) * nb * blob];
                let mut i = 0;
                while i < m {
                    for b in 0..nb {
                        let (lo, hi) = (b * bl, (b + 1) * bl);
                        let r0 = &q8[i * k + lo..i * k + hi];
                        if i + 1 < m {
                            // SAFETY: i8mm checked by qgemm_neon::i8mm(); bl % 8 == 0
                            let r = unsafe { super::qgemm_neon::dots_2x2_u8(r0, &q8[(i + 1) * k + lo..(i + 1) * k + hi], &col[lo..hi], &col2[lo..hi]) };
                            e_cur[i * nb + b] = r[0];
                            e_next[i * nb + b] = r[1];
                            e_cur[(i + 1) * nb + b] = r[2];
                            e_next[(i + 1) * nb + b] = r[3];
                        } else {
                            // SAFETY: i8mm checked by use_u8
                            e_cur[i * nb + b] = unsafe { super::qgemm_neon::dot_u8s8(&col[lo..hi], r0) };
                            e_next[i * nb + b] = unsafe { super::qgemm_neon::dot_u8s8(&col2[lo..hi], r0) };
                        }
                    }
                    i += 2;
                }
                have_next8 = true;
                true
            } else {
                false
            };
            for i in 0..m {
                let q = &q[i * k..(i + 1) * k];
                let sa = &sa[i * nb..(i + 1) * nb];
                let at = &at[i * nb..(i + 1) * nb];
                let mut acc = 0.0f32;
                if bits == 4 {
                    for b in 0..nb {
                        acc = bt4[b].mul_add(at[b], acc);
                        #[cfg(target_arch = "aarch64")]
                        let dot = if pre {
                            d_cur[i * nb + b]
                        } else if packed_dot {
                            // SAFETY: dotprod checked by qgemm_neon::available(); blob % 16 == 0
                            unsafe { super::qgemm_neon::dot_q4(&q8[i * k + b * bl..i * k + (b + 1) * bl], &col[b * blob..(b + 1) * blob]) }
                        } else if use_sdot {
                            // SAFETY: dotprod checked by qgemm_neon::available()
                            unsafe { super::qgemm_neon::dot_i8(&q8[i * k + b * bl..i * k + (b + 1) * bl], &wc8[b * bl..(b + 1) * bl]) }
                        } else {
                            let mut dot = 0i32;
                            for t in b * bl..(b + 1) * bl { dot += q[t] as i32 * wc[t] as i32; }
                            dot
                        };
                        #[cfg(not(target_arch = "aarch64"))]
                        let dot = { let mut dot = 0i32; for t in b * bl..(b + 1) * bl { dot += q[t] as i32 * wc[t] as i32; } dot };
                        acc = ((dot * 16) as f32).mul_add(sb16[b] * sa[b], acc);
                    }
                } else if j >= n - n % 4 {
                    // Column remainder (N mod 4): usdot into 4 lanes (lane l gets
                    // k = 16c+4l..16c+4l+3), per block lane-wise fma, then
                    // faddp twice: (l0+l1)+(l2+l3).
                    let mut lanes = [0.0f32; 4];
                    for b in 0..nb {
                        let scl = scales[j * nb + b] * sa[b];
                        let mut d = [0i32; 4];
                        for t in b * bl..(b + 1) * bl {
                            d[(t % 16) / 4] += q[t] as i32 * wc[t] as i32;
                        }
                        for l in 0..4 {
                            lanes[l] = (d[l] as f32).mul_add(scl, lanes[l]);
                        }
                    }
                    acc = (lanes[0] + lanes[1]) + (lanes[2] + lanes[3]);
                    let mut corr = 0.0f32;
                    for b in 0..nb {
                        corr = at[b].mul_add(bz[b], corr);
                    }
                    acc += corr;
                } else {
                    for b in 0..nb {
                        let sb = scales[j * nb + b];
                        #[cfg(target_arch = "aarch64")]
                        let dot = if pre8 {
                            e_cur[i * nb + b]
                        } else if use_u8 {
                            // SAFETY: i8mm checked by qgemm_neon::i8mm()
                            unsafe { super::qgemm_neon::dot_u8s8(&col[b * bl..(b + 1) * bl], &q8[i * k + b * bl..i * k + (b + 1) * bl]) }
                        } else {
                            let mut dot = 0i32;
                            for t in b * bl..(b + 1) * bl { dot += q[t] as i32 * wc[t] as i32; }
                            dot
                        };
                        #[cfg(not(target_arch = "aarch64"))]
                        let dot = { let mut dot = 0i32; for t in b * bl..(b + 1) * bl { dot += q[t] as i32 * wc[t] as i32; } dot };
                        acc = (dot as f32).mul_add(sb * sa[b], acc);
                    }
                    let mut corr = 0.0f32;
                    for b in 0..nb {
                        corr = at[b].mul_add(bz[b], corr);
                    }
                    acc = corr + acc;
                }
                if let Some(bv) = bias {
                    acc += bv[j];
                }
                o[i * w + (j - j0)] = acc;
            }
        }
    });
    let mut shape = a.shape.clone();
    *shape.last_mut().unwrap() = n;
    Ok(vec![Tensor::f32(shape, out)])
}

#[cfg(test)]
mod batched_a_tests {
    use super::super::model::{Attr, Node};
    use super::super::tensor::{Data, Tensor};
    use std::collections::HashMap;

    /// magi.226: A [2, 1, k] (two decoder rows) against a 2-D B gives exactly the rows of A [2, k], per-row
    /// quantization on and off, with and without bias
    #[test]
    fn batched_a_equals_flat_rows() {
        let mut seed = 0x1234_5678u64;
        let mut rnd = move || { seed ^= seed << 13; seed ^= seed >> 7; seed ^= seed << 17; seed };
        let (k, n) = (96usize, 70usize);
        let w = Tensor { shape: vec![k, n], data: Data::U8((0..k * n).map(|_| rnd() as u8).collect()) };
        let scale = Tensor { shape: vec![n], data: Data::F32((0..n).map(|_| (rnd() % 1000) as f32 / 1e5 + 1e-4).collect()) };
        let zp = Tensor { shape: vec![n], data: Data::U8((0..n).map(|_| rnd() as u8).collect()) };
        let bias = Tensor { shape: vec![n], data: Data::F32((0..n).map(|_| (rnd() % 100) as f32 / 10.0 - 5.0).collect()) };
        for per_row in [false, true] {
            for with_bias in [false, true] {
                let mut attrs = HashMap::new();
                if per_row { attrs.insert(super::super::PER_POSITION.to_string(), Attr::Int(1)); }
                let node = Node { name: "t".into(), op_type: "DynamicQuantizeMatMul".into(), domain: "com.microsoft".into(),
                    inputs: vec![], outputs: vec![], attrs, const_inputs: vec![] };
                let x: Vec<f32> = (0..2 * k).map(|_| (rnd() % 2001) as f32 / 1000.0 - 1.0).collect();
                let batched = Tensor { shape: vec![2, 1, k], data: Data::F32(x.clone()) };
                let flat = Tensor { shape: vec![2, k], data: Data::F32(x) };
                let b = if with_bias { Some(&bias) } else { None };
                let o1 = super::dynamic_quantize_matmul(&node, &[Some(&batched), Some(&w), Some(&scale), Some(&zp), b], 0).unwrap().remove(0);
                let o2 = super::dynamic_quantize_matmul(&node, &[Some(&flat), Some(&w), Some(&scale), Some(&zp), b], 0).unwrap().remove(0);
                assert_eq!(o1.shape, vec![2, 1, n]);
                assert_eq!(o1.as_f32().unwrap(), o2.as_f32().unwrap(), "per_row {per_row} bias {with_bias}");
            }
        }
    }
}

#[cfg(test)]
mod matmul_integer_tests {
    use super::super::tensor::{Data, Tensor};

    /// MatMulInteger equals the definition sum((a - a_zp) * (b - b_zp)), u8 / i8 weights, scalar and per-row /
    /// per-column zero points, batches, and the last-rows variant on the rows it computes
    #[test]
    fn matches_the_definition() {
        let mut seed = 0x5eed_1234u64;
        let mut rnd = move || { seed ^= seed << 13; seed ^= seed >> 7; seed ^= seed << 17; seed };
        for &(bt, m, k, n, b_signed, per_row) in &[(1, 1, 768, 37, false, false), (1, 5, 33, 9, true, false), (2, 3, 64, 20, false, true), (1, 11, 96, 51, true, true)] {
            let a: Vec<u8> = (0..bt * m * k).map(|_| rnd() as u8).collect();
            let bv: Vec<u8> = (0..k * n).map(|_| rnd() as u8).collect();
            let azp: Vec<u8> = (0..if per_row { bt * m } else { 1 }).map(|_| rnd() as u8).collect();
            let bzp: Vec<u8> = (0..n).map(|_| rnd() as u8).collect();
            let at = Tensor { shape: vec![bt, m, k], data: Data::U8(a.clone()) };
            let bt_ = if b_signed { Tensor { shape: vec![k, n], data: Data::I8(bv.iter().map(|&x| x as i8).collect()) } } else { Tensor { shape: vec![k, n], data: Data::U8(bv.clone()) } };
            let azt = Tensor { shape: if per_row { vec![bt, m, 1] } else { vec![] }, data: Data::U8(azp.clone()) };
            let bzt = if b_signed { Tensor { shape: vec![n], data: Data::I8(bzp.iter().map(|&x| x as i8).collect()) } } else { Tensor { shape: vec![n], data: Data::U8(bzp.clone()) } };
            let bval = |t: usize, j: usize| if b_signed { bv[t * n + j] as i8 as i32 } else { bv[t * n + j] as i32 };
            let bz = |j: usize| if b_signed { bzp[j] as i8 as i32 } else { bzp[j] as i32 };
            for last in [0usize, 2] {
                let out = super::matmul_integer(&[Some(&at), Some(&bt_), Some(&azt), Some(&bzt)], last).unwrap().remove(0);
                assert_eq!(out.shape, vec![bt, m, n]);
                let Data::I32(o) = &out.data else { panic!("int32") };
                for b in 0..bt { for i in 0..m {
                    if last > 0 && m > last && i < m - last { continue; }
                    let z = azp[if per_row { b * m + i } else { 0 }] as i32;
                    for j in 0..n {
                        let want: i32 = (0..k).map(|t| (a[(b * m + i) * k + t] as i32 - z) * (bval(t, j) - bz(j))).sum();
                        assert_eq!(o[(b * m + i) * n + j], want, "bt {bt} m {m} k {k} n {n} b {b} i {i} j {j} last {last}");
                    }
                } }
            }
        }
    }
}

#[cfg(test)]
mod nbits8_tests {
    use super::super::model::{Attr, Node};
    use super::super::tensor::{Data, Tensor};
    use std::collections::HashMap;

    /// 8-bit MatMulNBits (HY-MT) gives bit-identical floats to the former scalar loop, whatever kernel runs
    /// (USDOT for 1 row, USMMLA pairs for 2+ rows, odd rows, odd column counts, the N mod 4 remainder)
    #[test]
    fn eight_bit_matches_the_scalar_loop() {
        let mut seed = 99u32;
        let mut r = || { seed = seed.wrapping_mul(1664525).wrapping_add(1013904223); seed >> 8 };
        for &(m, k, n, bl) in &[(1usize, 256usize, 10usize, 128usize), (2, 256, 9, 128), (3, 128, 7, 32), (5, 384, 13, 128), (30, 256, 6, 64)] {
            let nb = k / bl;
            let x: Vec<f32> = (0..m * k).map(|_| (r() % 2001) as f32 / 1000.0 - 1.0).collect();
            let bdata: Vec<u8> = (0..n * k).map(|_| r() as u8).collect();
            let scales: Vec<f32> = (0..n * nb).map(|_| (r() % 1000 + 1) as f32 / 50000.0).collect();
            let zps: Vec<u8> = (0..n * nb).map(|_| r() as u8).collect();
            let mut attrs = HashMap::new();
            for (a, v) in [("K", k), ("N", n), ("bits", 8), ("block_size", bl), ("accuracy_level", 4)] { attrs.insert(a.to_string(), Attr::Int(v as i64)); }
            let node = Node { name: String::new(), op_type: "MatMulNBits".into(), domain: "com.microsoft".into(), inputs: vec![], outputs: vec![], attrs, const_inputs: vec![] };
            let a = Tensor::f32(vec![m, k], x.clone());
            let b = Tensor { shape: vec![n, nb, bl], data: Data::U8(bdata.clone()) };
            let s = Tensor::f32(vec![n * nb], scales.clone());
            let z = Tensor { shape: vec![n * nb], data: Data::U8(zps.clone()) };
            let got = super::matmul_nbits(&node, &[Some(&a), Some(&b), Some(&s), Some(&z)]).unwrap();
            let got = got[0].as_f32().unwrap();
            for i in 0..m {
                let (mut q, mut sa, mut at) = (vec![0i32; k], vec![0f32; nb], vec![0f32; nb]);
                for bb in 0..nb {
                    let blk = &x[i * k + bb * bl..i * k + (bb + 1) * bl];
                    let amax = blk.iter().fold(0.0f32, |m, &v| m.max(v.abs()));
                    let rr = if amax != 0.0 { 127.0f32 / amax } else { 0.0 };
                    let mut sum = 0;
                    for (t, &v) in blk.iter().enumerate() { let qv = (v * rr).round_ties_even().clamp(-128.0, 127.0) as i32; q[bb * bl + t] = qv; sum += qv; }
                    sa[bb] = amax / 127.0;
                    at[bb] = sa[bb] * sum as f32;
                }
                for j in 0..n {
                    let col = &bdata[j * k..(j + 1) * k];
                    let bz = |bb: usize| -((zps[j * nb + bb] as f32) * scales[j * nb + bb]);
                    let acc = if j >= n - n % 4 {
                        let mut lanes = [0.0f32; 4];
                        for bb in 0..nb {
                            let scl = scales[j * nb + bb] * sa[bb];
                            let mut d = [0i32; 4];
                            for t in bb * bl..(bb + 1) * bl { d[(t % 16) / 4] += q[t] * col[t] as i32; }
                            for l in 0..4 { lanes[l] = (d[l] as f32).mul_add(scl, lanes[l]); }
                        }
                        let mut acc = (lanes[0] + lanes[1]) + (lanes[2] + lanes[3]);
                        let mut corr = 0.0f32;
                        for bb in 0..nb { corr = at[bb].mul_add(bz(bb), corr); }
                        acc += corr;
                        acc
                    } else {
                        let mut acc = 0.0f32;
                        for bb in 0..nb {
                            let mut dot = 0i32;
                            for t in bb * bl..(bb + 1) * bl { dot += q[t] * col[t] as i32; }
                            acc = (dot as f32).mul_add(scales[j * nb + bb] * sa[bb], acc);
                        }
                        let mut corr = 0.0f32;
                        for bb in 0..nb { corr = at[bb].mul_add(bz(bb), corr); }
                        corr + acc
                    };
                    assert_eq!(got[i * n + j].to_bits(), acc.to_bits(), "m{m} k{k} n{n} i{i} j{j}");
                }
            }
        }
    }
}

#[cfg(test)]
mod conv_pointwise_tests {
    use super::*;
    use crate::onnx::model::{Attr, Node};

    fn node() -> Node {
        let mut attrs = std::collections::HashMap::new();
        attrs.insert("kernel_shape".to_string(), Attr::Ints(vec![1]));
        Node { name: "c".into(), op_type: "ConvInteger".into(), domain: String::new(), inputs: vec![], outputs: vec!["y".into()], attrs, const_inputs: vec![] }
    }

    /// magi.242: the 1x1 ConvInteger (NEON on aarch64, checked under qemu) equals the plain integer sums
    #[test]
    fn conv_pointwise_matches_generic() {
        let (c, m, t) = (70usize, 50usize, 37usize);
        let mut s = 12345u32;
        let mut r = || { s = s.wrapping_mul(1103515245).wrapping_add(12345); (s >> 16) as u8 };
        let xv: Vec<u8> = (0..c * t).map(|_| r()).collect();
        for w_u8 in [false, true] {
            let wraw: Vec<u8> = (0..m * c).map(|_| r()).collect();
            let wzr: Vec<u8> = (0..m).map(|_| r()).collect();
            let x = Tensor { shape: vec![1, c, t], data: Data::U8(xv.clone()) };
            let xz = Tensor { shape: vec![], data: Data::U8(vec![131]) };
            let (w, wz) = if w_u8 {
                (Tensor { shape: vec![m, c, 1], data: Data::U8(wraw.clone()) }, Tensor { shape: vec![m], data: Data::U8(wzr.clone()) })
            } else {
                (Tensor { shape: vec![m, c, 1], data: Data::I8(wraw.iter().map(|&v| v as i8).collect()) },
                 Tensor { shape: vec![m], data: Data::I8(wzr.iter().map(|&v| v as i8).collect()) })
            };
            let y = conv_integer(&node(), &[Some(&x), Some(&w), Some(&xz), Some(&wz)]).unwrap().remove(0);
            assert_eq!(y.shape, vec![1, m, t]);
            let Data::I32(yv) = &y.data else { panic!() };
            let wi = |i: usize| if w_u8 { wraw[i] as i32 } else { wraw[i] as i8 as i32 };
            let wzi = |j: usize| if w_u8 { wzr[j] as i32 } else { wzr[j] as i8 as i32 };
            for co in 0..m {
                for tt in 0..t {
                    let mut want = 0i32;
                    for ci in 0..c { want += (xv[ci * t + tt] as i32 - 131) * (wi(co * c + ci) - wzi(co)); }
                    assert_eq!(yv[co * t + tt], want, "w_u8={w_u8} co={co} t={tt}");
                }
            }
        }
    }
}

#[cfg(test)]
mod depthwise_tests {
    use super::*;
    use crate::onnx::model::{Attr, Node};

    /// magi.242: the direct 2-D depthwise ConvInteger equals the per-group split
    #[test]
    fn depthwise_2d_matches_split() {
        let (c, h, wd) = (6usize, 11usize, 9usize);
        let mut s = 777u32;
        let mut r = || { s = s.wrapping_mul(1103515245).wrapping_add(12345); (s >> 16) as u8 };
        let x = Tensor { shape: vec![1, c, h, wd], data: Data::U8((0..c * h * wd).map(|_| r()).collect()) };
        let w = Tensor { shape: vec![c, 1, 3, 3], data: Data::I8((0..c * 9).map(|_| r() as i8).collect()) };
        let wz: Vec<i32> = (0..c).map(|_| r() as i8 as i32).collect();
        for (stride, pad) in [(2i64, 1i64), (1, 0), (1, 1)] {
            let mut attrs = std::collections::HashMap::new();
            attrs.insert("group".to_string(), Attr::Int(c as i64));
            attrs.insert("kernel_shape".to_string(), Attr::Ints(vec![3, 3]));
            attrs.insert("strides".to_string(), Attr::Ints(vec![stride, stride]));
            attrs.insert("pads".to_string(), Attr::Ints(vec![pad, pad, pad, pad]));
            let node = Node { name: "d".into(), op_type: "ConvInteger".into(), domain: String::new(), inputs: vec![], outputs: vec!["y".into()], attrs, const_inputs: vec![] };
            let a = conv_integer_depthwise_2d(&node, &x, &w, 128, &wz).unwrap().unwrap();
            let b = conv_integer_grouped_nd_split(&node, &x, &w, 128, &wz, c).unwrap().remove(0);
            assert_eq!(a.shape, b.shape, "stride {stride} pad {pad}");
            let (Data::I32(av), Data::I32(bv)) = (&a.data, &b.data) else { panic!() };
            assert_eq!(av, bv, "stride {stride} pad {pad}");
        }
    }
}

#[cfg(all(test, target_arch = "aarch64"))]
mod packed_weights_tests {
    use super::super::model::Node;
    use super::super::tensor::{Data, Tensor};
    use std::collections::HashMap;

    const K: usize = 37;
    const N: usize = 21;

    fn product(b: &Tensor) -> Tensor {
        let node = Node { name: String::new(), op_type: "DynamicQuantizeMatMul".into(), domain: "com.microsoft".into(), inputs: vec![], outputs: vec![], attrs: HashMap::new(), const_inputs: vec![] };
        let a = Tensor::f32(vec![9, K], (0..9 * K).map(|i| ((i * 131) % 97) as f32 * 0.03 - 1.1).collect());
        let zp = Tensor { shape: vec![], data: if matches!(b.data, Data::U8(_) | Data::Packed(_, true)) { Data::U8(vec![131]) } else { Data::I8(vec![-3]) } };
        super::dynamic_quantize_matmul(&node, &[Some(&a), Some(b), Some(&Tensor::f32(vec![], vec![0.5])), Some(&zp), None], 0).unwrap().remove(0)
    }

    fn weight(uint8: bool) -> Tensor {
        let v = (0..K * N).map(|i| ((i * 7919) % 255) as i32 - 127);
        Tensor { shape: vec![K, N], data: if uint8 { Data::U8(v.map(|x| (x + 128) as u8).collect()) } else { Data::I8(v.map(|x| x as i8).collect()) } }
    }

    /// the packed form alone gives the product of the source bytes
    #[test]
    fn packed_weights_only() {
        for uint8 in [false, true] {
            let mut b = weight(uint8);
            let want = product(&b);
            super::pack_only(&mut b);
            assert_eq!(matches!(b.data, Data::Packed(..)), super::super::qgemm_neon::available());
            assert!(b.len() == K * N && product(&b) == want);
        }
    }

    /// kept while their owner lives; after it (and without one) other bytes at the same address are not taken for them
    #[test]
    fn packed_weights_go_with_their_owner() {
        let mut b = weight(false);
        let turn = |b: &mut Tensor| if let Data::I8(v) = &mut b.data { v.iter_mut().for_each(|x| *x = -*x) };
        let want = product(&b);
        let owner = super::Weights::new([&b]);
        super::prepack(&b);
        assert_eq!(product(&b), want);
        drop(owner);
        turn(&mut b);
        assert_ne!(product(&b), want);
        turn(&mut b);
        assert_eq!(product(&b), want);
    }
}
