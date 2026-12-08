//! magi.196: the Whisper encoder's layers on the phone's NPU through NNAPI (setting npuEncoder, off by default).
//!
//! The graph is built on the phone from the weights the CPU encoder already holds (int8 per column, dequantized),
//! so nothing is converted, downloaded or registered. The front (two convolutions and the positions) and the final
//! LayerNorm stay on the CPU; the 12 layers (LayerNorm, attention, MLP) go to the device in one graph of fixed shape
//! (1500 positions, the app's Japanese export; other lengths stay on the CPU).
//!
//! Float16 needs care (reports: an fp16 head underflowed on every Pixel 9 Pro accelerator, POW returned NaN on its
//! TPU): LayerNorm works on x / 64 (Whisper's residual stream reaches hundreds; 300^2, and a row's sum, are past
//! float16's 65504), no POW anywhere, GELU in its tanh form (no erf in NNAPI; differs from the exact GELU by < 1e-3).
//! So the result is close to, not bit-identical with, the CPU encoder: the first runs are checked against the CPU
//! (cosine of the hidden states); a poor match or a NaN switches the NPU off for the session.
//!
//! Environment (set by Global from the settings): RTRANSLATOR_NPU_ENCODER = "f16" or "f32" (float32 relaxed to
//! float16), RTRANSLATOR_NPU_DEVICE = part of a device name (default: the first accelerator, else the first GPU),
//! RTRANSLATOR_NPU_CACHE = a directory for NNAPI's compilation cache.

#![cfg_attr(not(any(target_os = "android", nnapi_check)), allow(dead_code))]

use super::{ELayer, Lin, NativeEncoder, Norm, D, HD, HEADS};
use crate::onnx::tensor::Data;
use std::sync::atomic::{AtomicBool, AtomicU32, Ordering};

/// positions the graph is built for
pub(crate) const POSITIONS: usize = 1500;
/// runs checked against the CPU encoder before the NPU result is used alone
const CHECKS: u32 = 2;
/// below this cosine (hidden states, after the final LayerNorm) the NPU is switched off
const MIN_COSINE: f64 = 0.995;

static OFF: AtomicBool = AtomicBool::new(false);

pub(crate) fn wanted() -> Option<bool> {
    if OFF.load(Ordering::Relaxed) { return None; }
    match std::env::var("RTRANSLATOR_NPU_ENCODER").ok().as_deref() {
        Some("f16") => Some(true),
        Some("f32") => Some(false),
        _ => None,
    }
}

/// weight [k, n] int8 with per-column (or one) scale and zero point -> [n][k] float (rows = output columns)
pub(super) fn dequant_t(l: &Lin) -> Result<(Vec<f32>, usize, usize), String> {
    let (k, n) = (l.w.shape[0], l.w.shape[1]);
    let sc = l.scale.as_f32()?;
    let zp: Vec<f32> = match &l.zp.data {
        Data::U8(v) => v.iter().map(|&x| x as f32).collect(),
        Data::I8(v) => v.iter().map(|&x| x as f32).collect(),
        _ => return Err("npu: zero point type".into()),
    };
    let q: Vec<f32> = match &l.w.data {
        Data::U8(v) => v.iter().map(|&x| x as f32).collect(),
        Data::I8(v) => v.iter().map(|&x| x as f32).collect(),
        _ => return Err("npu: weight type".into()),
    };
    if q.len() != k * n { return Err("npu: weight size".into()); }
    let at = |v: &[f32], c: usize| if v.len() == 1 { v[0] } else { v[c] };
    let mut t = vec![0f32; k * n];
    for r in 0..k {
        for c in 0..n {
            t[c * k + r] = (q[r * n + c] - at(&zp, c)) * at(sc, c);
        }
    }
    Ok((t, k, n))
}

/// the rows of `w` ([n][k]) for output columns c0..c1, each times `s`
fn rows(w: &[f32], k: usize, c0: usize, c1: usize, s: f32) -> Vec<f32> {
    w[c0 * k..c1 * k].iter().map(|v| v * s).collect()
}

/// cosine and largest difference of two vectors
pub(crate) fn compare(a: &[f32], b: &[f32]) -> (f64, f32) {
    let (mut ab, mut aa, mut bb, mut mx) = (0f64, 0f64, 0f64, 0f32);
    for (x, y) in a.iter().zip(b) {
        ab += *x as f64 * *y as f64;
        aa += *x as f64 * *x as f64;
        bb += *y as f64 * *y as f64;
        mx = mx.max((x - y).abs());
    }
    (ab / (aa.sqrt() * bb.sqrt()).max(1e-30), mx)
}

/// what the graph builder needs from a graph: NNAPI's model on the phone, the emulator in the host tests
pub(crate) trait Graph {
    fn tensor(&mut self, ty: i32, dims: &[u32]) -> Result<u32, String>;
    fn f16s(&mut self, dims: &[u32], v: &[f32]) -> Result<u32, String>;
    fn f32s(&mut self, dims: &[u32], v: &[f32]) -> Result<u32, String>;
    fn i32s(&mut self, dims: &[u32], v: &[i32]) -> Result<u32, String>;
    fn int(&mut self, v: i32) -> Result<u32, String>;
    fn float(&mut self, v: f32) -> Result<u32, String>;
    fn half(&mut self, v: f32) -> Result<u32, String>;
    fn boolean(&mut self, v: bool) -> Result<u32, String>;
    fn op(&mut self, ty: i32, ins: &[u32], outs: &[u32]) -> Result<(), String>;
}

use crate::nnapi::{OP_ADD, OP_BATCH_MATMUL, OP_FC, OP_MEAN, OP_MUL, OP_RESHAPE, OP_RSQRT, OP_SOFTMAX, OP_SUB, OP_TANH, OP_TRANSPOSE, TT_F16, TT_F32};

/// graph builder over float16 or float32 tensors
struct B<G: Graph> {
    m: G,
    f16: bool,
}

impl<G: Graph> B<G> {
    fn tt(&self) -> i32 { if self.f16 { TT_F16 } else { TT_F32 } }
    fn t(&mut self, dims: &[u32]) -> Result<u32, String> { let tt = self.tt(); self.m.tensor(tt, dims) }
    fn w(&mut self, dims: &[u32], v: &[f32]) -> Result<u32, String> { if self.f16 { self.m.f16s(dims, v) } else { self.m.f32s(dims, v) } }
    fn c(&mut self, v: f32) -> Result<u32, String> { self.w(&[1], &[v]) }
    fn bin(&mut self, op: i32, a: u32, b: u32, dims: &[u32]) -> Result<u32, String> {
        let act = self.m.int(0)?;
        let y = self.t(dims)?;
        self.m.op(op, &[a, b, act], &[y])?;
        Ok(y)
    }
    fn un(&mut self, op: i32, a: u32, dims: &[u32]) -> Result<u32, String> {
        let y = self.t(dims)?;
        self.m.op(op, &[a], &[y])?;
        Ok(y)
    }
    fn fc(&mut self, x: u32, w: &[f32], b: &[f32], rows: u32, k: u32, n: u32) -> Result<u32, String> {
        let wi = self.w(&[n, k], w)?;
        let bi = self.w(&[n], b)?;
        let act = self.m.int(0)?;
        let y = self.t(&[rows, n])?;
        self.m.op(OP_FC, &[x, wi, bi, act], &[y])?;
        Ok(y)
    }
    fn mean_last(&mut self, x: u32, rows: u32) -> Result<u32, String> {
        let axes = self.m.i32s(&[1], &[1])?;
        let keep = self.m.int(1)?;
        let y = self.t(&[rows, 1])?;
        self.m.op(OP_MEAN, &[x, axes, keep], &[y])?;
        Ok(y)
    }
    fn reshape(&mut self, x: u32, shape: &[u32]) -> Result<u32, String> {
        let s: Vec<i32> = shape.iter().map(|&v| v as i32).collect();
        let si = self.m.i32s(&[s.len() as u32], &s)?;
        let y = self.t(shape)?;
        self.m.op(OP_RESHAPE, &[x, si], &[y])?;
        Ok(y)
    }
    fn transpose(&mut self, x: u32, perm: &[i32], out: &[u32]) -> Result<u32, String> {
        let p = self.m.i32s(&[perm.len() as u32], perm)?;
        let y = self.t(out)?;
        self.m.op(OP_TRANSPOSE, &[x, p], &[y])?;
        Ok(y)
    }
    fn bmm(&mut self, a: u32, b: u32, adj_y: bool, out: &[u32]) -> Result<u32, String> {
        let (fx, fy) = (self.m.boolean(false)?, self.m.boolean(adj_y)?);
        let y = self.t(out)?;
        self.m.op(OP_BATCH_MATMUL, &[a, b, fx, fy], &[y])?;
        Ok(y)
    }
    fn softmax(&mut self, x: u32, dims: &[u32]) -> Result<u32, String> {
        let beta = if self.f16 { self.m.half(1.0)? } else { self.m.float(1.0)? };
        let y = self.t(dims)?;
        self.m.op(OP_SOFTMAX, &[x, beta], &[y])?;
        Ok(y)
    }
    /// LayerNorm on x / 64 (desk check magi.196): MEAN sums 768 values, and a float16 accumulator overflows at
    /// 65504 (a row of 300s sums to 230400; its squares much sooner); x / 64 keeps both sums in range for values to a
    /// few thousand. LayerNorm does not change with the scale; eps is scaled to match, floored at float16's smallest
    /// value so it is not 0 (0 would give rsqrt(0) = inf on a constant row)
    fn layer_norm(&mut self, x: u32, n: &Norm, rows: u32) -> Result<u32, String> {
        let dims = [rows, D as u32];
        let s = self.c(1.0 / 64.0)?;
        let xs = self.bin(OP_MUL, x, s, &dims)?;
        let mean = self.mean_last(xs, rows)?;
        let d = self.bin(OP_SUB, xs, mean, &dims)?;
        let sq = self.bin(OP_MUL, d, d, &dims)?;
        let var = self.mean_last(sq, rows)?;
        let eps = self.c((n.eps / 4096.0).max(6.0e-8))?;
        let ve = self.bin(OP_ADD, var, eps, &[rows, 1])?;
        let r = self.un(OP_RSQRT, ve, &[rows, 1])?;
        let nrm = self.bin(OP_MUL, d, r, &dims)?;
        let g = self.w(&[D as u32], &n.gamma)?;
        let gx = self.bin(OP_MUL, nrm, g, &dims)?;
        let b = self.w(&[D as u32], &n.beta)?;
        self.bin(OP_ADD, gx, b, &dims)
    }
    /// GELU, tanh form: 0.5 x (1 + tanh(sqrt(2/pi) (x + 0.044715 x^3)))
    fn gelu(&mut self, x: u32, dims: &[u32]) -> Result<u32, String> {
        let x2 = self.bin(OP_MUL, x, x, dims)?;
        let x3 = self.bin(OP_MUL, x2, x, dims)?;
        let a = self.c(0.044715)?;
        let ax3 = self.bin(OP_MUL, x3, a, dims)?;
        let inner = self.bin(OP_ADD, x, ax3, dims)?;
        let k = self.c((2.0f32 / std::f32::consts::PI).sqrt())?;
        let ki = self.bin(OP_MUL, inner, k, dims)?;
        let th = self.un(OP_TANH, ki, dims)?;
        let one = self.c(1.0)?;
        let t1 = self.bin(OP_ADD, th, one, dims)?;
        let half = self.c(0.5)?;
        let hx = self.bin(OP_MUL, x, half, dims)?;
        self.bin(OP_MUL, hx, t1, dims)
    }
    fn layer(&mut self, x: u32, l: &ELayer, t: u32) -> Result<u32, String> {
        let (dd, h, hd) = (D as u32, HEADS as u32, HD as u32);
        let dims = [t, dd];
        let hn = self.layer_norm(x, &l.ln1, t)?;
        let (wqkv, k, _) = dequant_t(&l.qkv)?;
        let zero = vec![0f32; D];
        let bq: Vec<f32> = l.bq.iter().map(|v| v * l.q_scale).collect();
        let q = self.fc(hn, &rows(&wqkv, k, 0, D, l.q_scale), &bq, t, dd, dd)?;
        let kk = self.fc(hn, &rows(&wqkv, k, D, 2 * D, 1.0), &zero, t, dd, dd)?;
        let v = self.fc(hn, &rows(&wqkv, k, 2 * D, 3 * D, 1.0), &l.bv, t, dd, dd)?;
        drop(wqkv);
        let heads = |b: &mut Self, y: u32| -> Result<u32, String> {
            let r = b.reshape(y, &[t, h, hd])?;
            b.transpose(r, &[1, 0, 2], &[h, t, hd])
        };
        let (qh, kh, vh) = (heads(self, q)?, heads(self, kk)?, heads(self, v)?);
        let scores = self.bmm(qh, kh, true, &[h, t, t])?;
        let p = self.softmax(scores, &[h, t, t])?;
        let att = self.bmm(p, vh, false, &[h, t, hd])?;
        let back = self.transpose(att, &[1, 0, 2], &[t, h, hd])?;
        let flat = self.reshape(back, &dims)?;
        let (wo, ko, no) = dequant_t(&l.out)?;
        let o = self.fc(flat, &wo, &l.bo, t, ko as u32, no as u32)?;
        let x = self.bin(OP_ADD, x, o, &dims)?;
        let h2 = self.layer_norm(x, &l.ln2, t)?;
        let (w1, k1, n1) = dequant_t(&l.fc1)?;
        let f = self.fc(h2, &w1, &l.b1, t, k1 as u32, n1 as u32)?;
        let g = self.gelu(f, &[t, n1 as u32])?;
        let (w2, k2, n2) = dequant_t(&l.fc2)?;
        let o2 = self.fc(g, &w2, &l.b2, t, k2 as u32, n2 as u32)?;
        self.bin(OP_ADD, x, o2, &dims)
    }
}


#[cfg(any(target_os = "android", nnapi_check))]
mod imp {
    use super::*;
    use crate::nnapi::imp::{compile_on, execute, list_devices, Compiled, Dev, Model};

    pub(crate) struct NpuEncoder {
        // dropped in this order: the compilation before the model it was made from
        comp: Compiled<'static>,
        _model: Model<'static>,
        f16: bool,
        pub(crate) desc: String,
    }
    // NNAPI objects used by one thread at a time (the encoder's Mutex)
    unsafe impl Send for NpuEncoder {}

    pub(crate) type Slot = std::sync::OnceLock<Option<std::sync::Mutex<NpuEncoder>>>;

    impl Graph for Model<'_> {
        fn tensor(&mut self, ty: i32, dims: &[u32]) -> Result<u32, String> { Model::tensor(self, ty, dims) }
        fn f16s(&mut self, dims: &[u32], v: &[f32]) -> Result<u32, String> { Model::f16s(self, dims, v) }
        fn f32s(&mut self, dims: &[u32], v: &[f32]) -> Result<u32, String> { Model::f32s(self, dims, v) }
        fn i32s(&mut self, dims: &[u32], v: &[i32]) -> Result<u32, String> { Model::i32s(self, dims, v) }
        fn int(&mut self, v: i32) -> Result<u32, String> { Model::int(self, v) }
        fn float(&mut self, v: f32) -> Result<u32, String> { Model::float(self, v) }
        fn half(&mut self, v: f32) -> Result<u32, String> { Model::half(self, v) }
        fn boolean(&mut self, v: bool) -> Result<u32, String> { Model::boolean(self, v) }
        fn op(&mut self, ty: i32, ins: &[u32], outs: &[u32]) -> Result<(), String> { Model::op(self, ty, ins, outs) }
    }

    fn token(enc: &NativeEncoder, f16: bool, dev: &str) -> [u8; 32] {
        let mut h = [0xcbf29ce484222325u64, 0x84222325cbf29ce4, 0x9e3779b97f4a7c15, 0x7f4a7c159e3779b9];
        let mut feed = |b: &[u8]| for (i, x) in h.iter_mut().enumerate() { for &c in b { *x ^= c as u64 ^ i as u64; *x = x.wrapping_mul(0x100000001b3); } };
        feed(b"magi.196 whisper encoder");
        feed(&[f16 as u8]);
        feed(dev.as_bytes());
        feed(&(enc.layers.len() as u64).to_le_bytes());
        for l in &enc.layers {
            if let Data::I8(v) = &l.fc1.w.data { feed(&v.iter().take(256).map(|&x| x as u8).collect::<Vec<_>>()); }
            if let Data::U8(v) = &l.fc1.w.data { feed(&v[..v.len().min(256)]); }
            feed(&l.b2.iter().take(32).flat_map(|v| v.to_le_bytes()).collect::<Vec<_>>());
        }
        let mut t = [0u8; 32];
        for (i, x) in h.iter().enumerate() { t[i * 8..i * 8 + 8].copy_from_slice(&x.to_le_bytes()); }
        t
    }

    fn build(enc: &NativeEncoder, f16: bool) -> Result<NpuEncoder, String> {
        let api = crate::nnapi::api().ok_or("NNAPI unavailable")?;
        let devs = list_devices(api);
        let want = std::env::var("RTRANSLATOR_NPU_DEVICE").unwrap_or_default();
        let dev: &Dev = if !want.is_empty() {
            devs.iter().find(|d| d.name.contains(&want)).ok_or_else(|| format!("no NNAPI device named like {want}"))?
        } else {
            devs.iter().find(|d| d.ty == 4).or_else(|| devs.iter().find(|d| d.ty == 3)).ok_or("no NNAPI accelerator or GPU")?
        };
        let t0 = std::time::Instant::now();
        let mut b = B { m: Model::new(api)?, f16 };
        let t = POSITIONS as u32;
        let x0 = b.t(&[t, D as u32])?;
        let mut x = x0;
        for l in &enc.layers { x = b.layer(x, l, t)?; }
        b.m.finish(&[x0], &[x], !f16)?;
        let build_ms = t0.elapsed().as_millis();
        // every operation on the device; else NNAPI splits the graph with its reference CPU (logged: slow parts)
        let mut ok = vec![false; b.m.ops];
        unsafe { (api.supported)(b.m.m, &dev.h, 1, ok.as_mut_ptr()) };
        let missing = ok.iter().filter(|&&s| !s).count();
        let reference = devs.iter().find(|d| d.name == "nnapi-reference");
        let mut list: Vec<&Dev> = vec![dev];
        if missing > 0 {
            // desk check magi.196: the parts left to NNAPI's reference CPU (a plain loop implementation) can make the
            // encoder far slower than the app's own CPU path; only when asked (RTRANSLATOR_NPU_PARTITION=1)
            let allow = std::env::var("RTRANSLATOR_NPU_PARTITION").map(|v| v == "1").unwrap_or(false);
            match reference {
                Some(r) if allow => list.push(r),
                _ => return Err(format!("{missing} of {} operations not on {} (the probe's op table says which)", b.m.ops, dev.name)),
            }
        }
        let cache_dir = std::env::var("RTRANSLATOR_NPU_CACHE").ok().and_then(|d| std::ffi::CString::new(d).ok());
        let tok = token(enc, f16, &dev.name);
        let t1 = std::time::Instant::now();
        let comp = compile_on(api, &b.m, &list, cache_dir.as_deref().map(|d| (d, &tok)))?;
        let desc = format!("{} {} ({} ops, {missing} on the CPU reference; graph {build_ms} ms, compile {} ms)",
            dev.name, if f16 { "f16" } else { "f32relaxed" }, b.m.ops, t1.elapsed().as_millis());
        crate::log::info("npu", &format!("npu encoder ready: {desc}"));
        Ok(NpuEncoder { comp, _model: b.m, f16, desc })
    }

    /// the 12 layers on the NPU for x [POSITIONS, D] (before the final LayerNorm); None: not used now
    pub(crate) fn run(enc: &NativeEncoder, x: &[f32], t: usize) -> Option<Vec<f32>> {
        let f16 = wanted()?;
        if t != POSITIONS || x.len() != POSITIONS * D {
            //magi.197: the app's Japanese input is not always 1500 positions (device log: 1000 frames = 500), so say
            //once why the NPU is not used instead of staying silent
            static SAID: AtomicBool = AtomicBool::new(false);
            if !SAID.swap(true, Ordering::Relaxed) {
                crate::log::info("npu", &format!("npu encoder not used: the graph is for {POSITIONS} positions, this input has {t}"));
            }
            return None;
        }
        let slot = enc.npu.get_or_init(|| match build(enc, f16) {
            Ok(e) => Some(std::sync::Mutex::new(e)),
            Err(e) => { crate::log::info("npu", &format!("npu encoder not built: {e}")); None }
        });
        let e = slot.as_ref()?.lock().ok()?;
        let input: Vec<u8> = if e.f16 { x.iter().flat_map(|v| crate::nnapi::f16_bits(*v).to_le_bytes()).collect() } else { x.iter().flat_map(|v| v.to_le_bytes()).collect() };
        let mut out = vec![0u8; x.len() * if e.f16 { 2 } else { 4 }];
        let api = crate::nnapi::api()?;
        let t0 = std::time::Instant::now();
        if let Err(err) = execute(api, &e.comp, &[&input], &mut out) {
            crate::log::info("npu", &format!("npu encoder run failed ({err}): CPU"));
            return None;
        }
        let y: Vec<f32> = if e.f16 { out.chunks(2).map(|b| crate::nnapi::f16_value(u16::from_le_bytes([b[0], b[1]]))).collect() } else { out.chunks(4).map(|b| f32::from_le_bytes([b[0], b[1], b[2], b[3]])).collect() };
        if y.iter().any(|v| !v.is_finite()) {
            OFF.store(true, Ordering::Relaxed);
            crate::log::info("npu", "npu encoder gave inf/NaN: switched off for this session");
            return None;
        }
        crate::log::info("npu", &format!("npu encoder layers done in {} ms ({})", t0.elapsed().as_millis(), e.desc));
        Some(y)
    }
}

#[cfg(not(any(target_os = "android", nnapi_check)))]
mod imp {
    use super::*;
    pub(crate) type Slot = ();
    pub(crate) fn run(_: &NativeEncoder, _: &[f32], _: usize) -> Option<Vec<f32>> { None }
}

pub(crate) use imp::{run, Slot};

/// whether this run is still one of the checked ones (the CPU encoder runs too and the results are compared)
pub(crate) fn checking(count: &AtomicU32) -> bool { count.load(Ordering::Relaxed) < CHECKS }

/// compares the NPU's and the CPU's hidden states (after the final LayerNorm) of a checked run
pub(crate) fn check(count: &AtomicU32, npu: &[f32], cpu: &[f32]) {
    let (cos, max) = compare(npu, cpu);
    let n = count.fetch_add(1, Ordering::Relaxed) + 1;
    crate::log::info("npu", &format!("npu encoder check {n}/{CHECKS}: cosine {cos:.5}, largest difference {max:.3}"));
    crate::log::info("metrics", &format!("npu_check n={n} cos={cos:.5} max={max:.3}"));
    if cos.is_nan() || cos < MIN_COSINE {
        OFF.store(true, Ordering::Relaxed);
        crate::log::info("npu", &format!("npu encoder off for this session: cosine {cos:.5} < {MIN_COSINE}"));
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::onnx::tensor::Tensor;

    /// NNAPI's operations as the encoder graph uses them, in plain Rust: the graph's wiring (layouts, heads,
    /// transposes, scaling) is checked on the host against a straight Whisper layer
    #[derive(Default)]
    struct Emu {
        dims: Vec<Vec<usize>>,
        vals: Vec<Option<Vec<f32>>>,
        ints: Vec<Option<Vec<i32>>>,
        ops: Vec<(i32, Vec<u32>, Vec<u32>)>,
        f16: Vec<bool>,
    }

    impl Emu {
        fn add(&mut self, dims: &[u32], v: Option<Vec<f32>>, i: Option<Vec<i32>>, f16: bool) -> u32 {
            self.dims.push(dims.iter().map(|&d| d as usize).collect());
            self.vals.push(v);
            self.ints.push(i);
            self.f16.push(f16);
            (self.dims.len() - 1) as u32
        }
        fn run(&mut self, input: u32, x: Vec<f32>, output: u32) -> Vec<f32> {
            self.vals[input as usize] = Some(x);
            let ops = std::mem::take(&mut self.ops);
            for (code, ins, outs) in &ops {
                let v = |s: &Self, i: u32| s.vals[i as usize].clone().unwrap();
                let d = |s: &Self, i: u32| s.dims[i as usize].clone();
                let o = outs[0] as usize;
                let od = self.dims[o].clone();
                let n: usize = od.iter().product();
                let bcast = |a: &[f32], ad: &[usize], b: &[f32], bd: &[usize], f: &dyn Fn(f32, f32) -> f32| -> Vec<f32> {
                    // rank-aligned broadcasting from the right, as NNAPI's ADD/MUL/SUB
                    let r = od.len();
                    let idx = |flat: usize, sd: &[usize]| -> usize {
                        let mut rem = flat;
                        let mut pos = vec![0; r];
                        for k in (0..r).rev() { pos[k] = rem % od[k]; rem /= od[k]; }
                        let off = r - sd.len();
                        let mut j = 0;
                        for k in 0..sd.len() { j = j * sd[k] + if sd[k] == 1 { 0 } else { pos[off + k] }; }
                        j
                    };
                    (0..n).map(|q| f(a[idx(q, ad)], b[idx(q, bd)])).collect()
                };
                let y: Vec<f32> = match *code {
                    OP_ADD | OP_MUL | OP_SUB => {
                        let (a, b) = (v(self, ins[0]), v(self, ins[1]));
                        let (ad, bd) = (d(self, ins[0]), d(self, ins[1]));
                        let f: &dyn Fn(f32, f32) -> f32 = match *code { OP_ADD => &|x, y| x + y, OP_MUL => &|x, y| x * y, _ => &|x, y| x - y };
                        bcast(&a, &ad, &b, &bd, f)
                    }
                    OP_FC => {
                        let (x, w, b) = (v(self, ins[0]), v(self, ins[1]), v(self, ins[2]));
                        let wd = d(self, ins[1]);
                        let (nn, k) = (wd[0], wd[1]);
                        let rows = x.len() / k;
                        let mut y = vec![0f32; rows * nn];
                        for r in 0..rows { for c in 0..nn { y[r * nn + c] = b[c] + (0..k).map(|i| x[r * k + i] * w[c * k + i]).sum::<f32>(); } }
                        y
                    }
                    OP_MEAN => {
                        let x = v(self, ins[0]);
                        let xd = d(self, ins[0]);
                        let k = xd[1];
                        // a float16 graph sums in float16 here (the worst a driver may do): overflow shows as inf
                        let r16 = |v: f32| crate::nnapi::f16_value(crate::nnapi::f16_bits(v));
                        let f16 = self.f16[o];
                        (0..xd[0]).map(|r| {
                            let sum = x[r * k..(r + 1) * k].iter().fold(0f32, |a, v| if f16 { r16(a + v) } else { a + v });
                            sum / k as f32
                        }).collect()
                    }
                    OP_RSQRT => v(self, ins[0]).iter().map(|x| 1.0 / x.sqrt()).collect(),
                    OP_TANH => v(self, ins[0]).iter().map(|x| x.tanh()).collect(),
                    OP_RESHAPE => v(self, ins[0]),
                    OP_TRANSPOSE => {
                        let x = v(self, ins[0]);
                        let xd = d(self, ins[0]);
                        let p = self.ints[ins[1] as usize].clone().unwrap();
                        assert_eq!(p, vec![1, 0, 2]);
                        let (a, b, c) = (xd[0], xd[1], xd[2]);
                        let mut y = vec![0f32; n];
                        for i in 0..a { for j in 0..b { for k in 0..c { y[(j * a + i) * c + k] = x[(i * b + j) * c + k]; } } }
                        y
                    }
                    OP_BATCH_MATMUL => {
                        let (a, b) = (v(self, ins[0]), v(self, ins[1]));
                        let (ad, bd) = (d(self, ins[0]), d(self, ins[1]));
                        let adj_y = self.ints[ins[3] as usize].clone().unwrap()[0] != 0;
                        let (bt, m, k) = (ad[0], ad[1], ad[2]);
                        let nn = if adj_y { bd[1] } else { bd[2] };
                        let mut y = vec![0f32; bt * m * nn];
                        for q in 0..bt { for i in 0..m { for j in 0..nn {
                            let mut acc = 0f32;
                            for t in 0..k {
                                let bv = if adj_y { b[(q * nn + j) * k + t] } else { b[(q * k + t) * nn + j] };
                                acc += a[(q * m + i) * k + t] * bv;
                            }
                            y[(q * m + i) * nn + j] = acc;
                        } } }
                        y
                    }
                    OP_SOFTMAX => {
                        let x = v(self, ins[0]);
                        let last = *od.last().unwrap();
                        let mut y = x.clone();
                        for row in y.chunks_mut(last) {
                            let mx = row.iter().cloned().fold(f32::MIN, f32::max);
                            let s: f32 = row.iter().map(|v| (v - mx).exp()).sum();
                            for v in row.iter_mut() { *v = (*v - mx).exp() / s; }
                        }
                        y
                    }
                    c => panic!("op {c} not emulated"),
                };
                assert_eq!(y.len(), n, "op {code}: output size");
                // float16 graphs keep float16 values between operations
                let y = if self.f16[o] { y.iter().map(|v| crate::nnapi::f16_value(crate::nnapi::f16_bits(*v))).collect() } else { y };
                self.vals[o] = Some(y);
            }
            self.vals[output as usize].clone().unwrap()
        }
    }

    impl Graph for Emu {
        fn tensor(&mut self, ty: i32, dims: &[u32]) -> Result<u32, String> { Ok(self.add(dims, None, None, ty == TT_F16)) }
        fn f16s(&mut self, dims: &[u32], v: &[f32]) -> Result<u32, String> { Ok(self.add(dims, Some(v.iter().map(|x| crate::nnapi::f16_value(crate::nnapi::f16_bits(*x))).collect()), None, true)) }
        fn f32s(&mut self, dims: &[u32], v: &[f32]) -> Result<u32, String> { Ok(self.add(dims, Some(v.to_vec()), None, false)) }
        fn i32s(&mut self, dims: &[u32], v: &[i32]) -> Result<u32, String> { Ok(self.add(dims, None, Some(v.to_vec()), false)) }
        fn int(&mut self, v: i32) -> Result<u32, String> { Ok(self.add(&[], None, Some(vec![v]), false)) }
        fn float(&mut self, v: f32) -> Result<u32, String> { Ok(self.add(&[], Some(vec![v]), None, false)) }
        fn half(&mut self, v: f32) -> Result<u32, String> { Ok(self.add(&[], Some(vec![v]), None, true)) }
        fn boolean(&mut self, v: bool) -> Result<u32, String> { Ok(self.add(&[], None, Some(vec![v as i32]), false)) }
        fn op(&mut self, ty: i32, ins: &[u32], outs: &[u32]) -> Result<(), String> { self.ops.push((ty, ins.to_vec(), outs.to_vec())); Ok(()) }
    }

    fn rnd(n: usize, seed: u64, a: f32) -> Vec<f32> {
        let mut s = seed | 1;
        (0..n).map(|_| { s ^= s << 13; s ^= s >> 7; s ^= s << 17; ((s >> 40) as f32 / (1u64 << 24) as f32 * 2.0 - 1.0) * a }).collect()
    }

    fn lin(k: usize, n: usize, seed: u64) -> Lin {
        let q: Vec<i8> = rnd(k * n, seed, 127.0).iter().map(|v| v.round() as i8).collect();
        let scale = rnd(n, seed + 1, 0.0004).iter().map(|v| v.abs() + 0.0004).collect();
        let zp: Vec<i8> = rnd(n, seed + 2, 3.0).iter().map(|v| v.round() as i8).collect();
        Lin::new(Tensor { shape: vec![k, n], data: Data::I8(q) }, Tensor::f32(vec![n], scale), Tensor { shape: vec![n], data: Data::I8(zp) }, false)
    }

    fn norm(seed: u64) -> Norm {
        Norm { gamma: rnd(D, seed, 0.5).iter().map(|v| v + 1.0).collect(), beta: rnd(D, seed + 1, 0.1), eps: 1e-5 }
    }

    fn layer() -> ELayer {
        ELayer {
            ln1: norm(1), qkv: lin(D, 3 * D, 10), bq: rnd(D, 20, 0.1), bv: rnd(D, 21, 0.1), q_scale: 0.125,
            out: lin(D, D, 30), bo: rnd(D, 31, 0.1), ln2: norm(2),
            fc1: lin(D, 4 * D, 40), b1: rnd(4 * D, 41, 0.1), fc2: lin(4 * D, D, 50), b2: rnd(D, 51, 0.1),
        }
    }

    /// one Whisper encoder layer written plainly (exact LayerNorm and erf GELU), the weights dequantized as the graph's
    fn reference(l: &ELayer, x: &[f32], t: usize) -> Vec<f32> {
        let ln = |x: &[f32], n: &Norm| -> Vec<f32> {
            let mut y = vec![0f32; x.len()];
            for r in 0..t {
                let row = &x[r * D..(r + 1) * D];
                let m = row.iter().sum::<f32>() / D as f32;
                let var = row.iter().map(|v| (v - m) * (v - m)).sum::<f32>() / D as f32;
                for c in 0..D { y[r * D + c] = (row[c] - m) / (var + n.eps).sqrt() * n.gamma[c] + n.beta[c]; }
            }
            y
        };
        let fc = |x: &[f32], w: &[f32], b: &[f32], k: usize, n: usize| -> Vec<f32> {
            let rows = x.len() / k;
            let mut y = vec![0f32; rows * n];
            for r in 0..rows { for c in 0..n { y[r * n + c] = b[c] + (0..k).map(|i| x[r * k + i] * w[c * k + i]).sum::<f32>(); } }
            y
        };
        let (wqkv, k, _) = dequant_t(&l.qkv).unwrap();
        let h = ln(x, &l.ln1);
        let q: Vec<f32> = fc(&h, &wqkv[..D * k], &l.bq, D, D).iter().map(|v| v * l.q_scale).collect();
        let kk = fc(&h, &wqkv[D * k..2 * D * k], &vec![0.0; D], D, D);
        let v = fc(&h, &wqkv[2 * D * k..], &l.bv, D, D);
        let mut att = vec![0f32; t * D];
        for hh in 0..HEADS {
            for i in 0..t {
                let s: Vec<f32> = (0..t).map(|j| (0..HD).map(|e| q[i * D + hh * HD + e] * kk[j * D + hh * HD + e]).sum()).collect();
                let mx = s.iter().cloned().fold(f32::MIN, f32::max);
                let z: f32 = s.iter().map(|v| (v - mx).exp()).sum();
                for e in 0..HD { att[i * D + hh * HD + e] = (0..t).map(|j| (s[j] - mx).exp() / z * v[j * D + hh * HD + e]).sum(); }
            }
        }
        let (wo, _, _) = dequant_t(&l.out).unwrap();
        let o = fc(&att, &wo, &l.bo, D, D);
        let x1: Vec<f32> = x.iter().zip(&o).map(|(a, b)| a + b).collect();
        let h2 = ln(&x1, &l.ln2);
        let (w1, _, _) = dequant_t(&l.fc1).unwrap();
        let f: Vec<f32> = fc(&h2, &w1, &l.b1, D, 4 * D).iter().map(|&v| 0.5 * v * (1.0 + erf(v / 2f32.sqrt()))).collect();
        let (w2, _, _) = dequant_t(&l.fc2).unwrap();
        let o2 = fc(&f, &w2, &l.b2, 4 * D, D);
        x1.iter().zip(&o2).map(|(a, b)| a + b).collect()
    }

    fn erf(x: f32) -> f32 {
        // Abramowitz-Stegun 7.1.26 in f64 (|error| < 1.5e-7)
        let x = x as f64;
        let s = x.signum();
        let x = x.abs();
        let t = 1.0 / (1.0 + 0.3275911 * x);
        let y = 1.0 - (((((1.061405429 * t - 1.453152027) * t) + 1.421413741) * t - 0.284496736) * t + 0.254829592) * t * (-x * x).exp();
        (s * y) as f32
    }

    fn graph_layer(l: &ELayer, x: &[f32], t: usize, f16: bool) -> Vec<f32> {
        let mut b = B { m: Emu::default(), f16 };
        let x0 = b.t(&[t as u32, D as u32]).unwrap();
        let y = b.layer(x0, l, t as u32).unwrap();
        b.m.run(x0, x.to_vec(), y)
    }

    #[test]
    fn encoder_layer_graph_matches_plain_layer() {
        let l = layer();
        let t = 5;
        // a residual stream in the hundreds, as Whisper's (LayerNorm's x*x is past float16 there)
        // outlier channels to 3000 and whole rows near 300 (a float16 sum of such a row overflows unscaled)
        let x: Vec<f32> = rnd(t * D, 7, 1.0).iter().enumerate().map(|(i, v)| {
            if i % 97 == 0 { v * 3000.0 } else if i / D == 2 { 300.0 + v * 5.0 } else { v * 3.0 }
        }).collect();
        let want = reference(&l, &x, t);
        for f16 in [false, true] {
            let got = graph_layer(&l, &x, t, f16);
            let (cos, max) = compare(&got, &want);
            let scale = want.iter().fold(0f32, |a, v| a.max(v.abs()));
            assert!(got.iter().all(|v| v.is_finite()), "f16={f16}: not finite");
            assert!(cos > 0.9999, "f16={f16}: cosine {cos}");
            assert!(max < scale * if f16 { 5e-3 } else { 1e-4 } + 2e-3, "f16={f16}: largest difference {max} (values up to {scale})");
        }
    }

    #[test]
    fn compare_same_and_opposite() {
        let (c, m) = compare(&[1.0, 2.0, 3.0], &[1.0, 2.0, 3.0]);
        assert!((c - 1.0).abs() < 1e-12 && m == 0.0);
        let (c, _) = compare(&[1.0, 0.0], &[-1.0, 0.0]);
        assert!((c + 1.0).abs() < 1e-12);
    }

    #[test]
    fn rows_slice_scaled() {
        let w = [1.0f32, 2.0, 3.0, 4.0, 5.0, 6.0];   // n = 3 rows of k = 2
        assert_eq!(rows(&w, 2, 1, 3, 2.0), vec![6.0, 8.0, 10.0, 12.0]);
    }
}
