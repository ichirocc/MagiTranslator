//! magi.208: NPU stage 1. Encoder layer 0 as an int8 graph on the phone's NPU, built and measured once. It is
//! never used for recognition.
//!
//! Probes so far (magi.193-196): the Edge TPU refuses float FULLY_CONNECTED and runs int8 (about the CPU's speed
//! at 256 rows), the 1,500-row float graph crashed, and MEAN and RESHAPE are not on it. So this graph is int8
//! (TENSOR_QUANT8_ASYMM_SIGNED), 500 positions, made only of CONV_2D 1x1 (per-channel weights), ADD, SUB, MUL,
//! RSQRT, BATCH_MATMUL, SOFTMAX, CONCATENATION and LOGISTIC, all tensors [1, 1, T, C]:
//! - LayerNorm: the means are a 1x1 convolution with weights 1/768 (no MEAN); gamma and beta are folded into the
//!   next projections (W' = W diag(gamma), b' = b + W beta), so no int8 constant vectors lose them.
//! - attention: Whisper's q scale (1/8) folded into Wq and bq (the scores' range is the scaled one, nothing
//!   saturates); one head's q, k, v are 64-channel convolutions (no RESHAPE); scores q k^T by BATCH_MATMUL with
//!   adj_y (no TRANSPOSE); the heads joined by CONCATENATION before one out projection (no 12-way ADD tree).
//! - GELU: x * sigmoid(1.702 x) (no erf in NNAPI); compared with the app's exact GELU, so the error counts.
//! - every activation range measured on the CPU with a first recording (calibration); the NPU is measured
//!   against the CPU on a second, different recording (a range fitted to its own test input would flatter it).
//!
//! The report (log tags "npu" and "metrics"): which operations the NPU takes, compile time, first and best run,
//! the app's CPU layer on the same 500 positions, and the cosine at four points (normed input of each LayerNorm,
//! the residual after attention, the layer's output). Goal: every op on the NPU, faster than the CPU layer,
//! cosine >= 0.99 at the output.
//!
//! Environment (set by Global from the setting npuStage1): RTRANSLATOR_NPU_STAGE1=1; RTRANSLATOR_NPU_DEVICE as the
//! encoder's (default: the first accelerator).

#![cfg_attr(not(any(target_os = "android", nnapi_check)), allow(dead_code))]

use super::npu::{compare, dequant_t};
use super::{ELayer, NativeEncoder, Norm, D, HD, HEADS};
use crate::nnapi::{OP_ADD, OP_BATCH_MATMUL, OP_CONCATENATION, OP_CONV_2D, OP_LOGISTIC, OP_MUL, OP_RSQRT, OP_SOFTMAX, OP_SUB, OP_TRANSPOSE};
use std::sync::Mutex;

/// positions of the probe's graph (the app's Japanese input: 1,000 frames)
pub(crate) const POSITIONS: usize = 500;
const F: usize = 4 * D;
const GELU_K: f32 = 1.702;
/// the output cosine the probe counts as a pass
pub(crate) const MIN_COSINE: f64 = 0.99;

pub(crate) fn wanted() -> bool {
    static ON: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
    *ON.get_or_init(|| matches!(std::env::var("RTRANSLATOR_NPU_STAGE1").as_deref(), Ok("1")))
}

/// int8 (signed) scale and zero point
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) struct Qp {
    pub(crate) scale: f32,
    pub(crate) zp: i32,
}

impl Qp {
    pub(crate) fn q(self, v: f32) -> i8 { ((v / self.scale).round() + self.zp as f32).clamp(-128.0, 127.0) as i8 }
    pub(crate) fn dq(self, q: i8) -> f32 { (q as i32 - self.zp) as f32 * self.scale }
}

/// the fixed output form of SOFTMAX and LOGISTIC for signed int8 (NNAPI: scale 1/256, zero point -128)
const UNIT: Qp = Qp { scale: 1.0 / 256.0, zp: -128 };

/// a measured range (always containing 0, as int8 has an exact zero)
#[derive(Clone, Copy, Debug, Default)]
pub(crate) struct R {
    lo: f32,
    hi: f32,
}

impl R {
    fn of(v: &[f32]) -> R {
        let mut r = R::default();
        for &x in v { r.add(x); }
        r
    }
    #[inline]
    fn add(&mut self, x: f32) {
        if x.is_finite() {
            if x < self.lo { self.lo = x; }
            if x > self.hi { self.hi = x; }
        }
    }
    fn qp(self) -> Qp {
        let scale = ((self.hi - self.lo) / 255.0).max(1e-8);
        Qp { scale, zp: (-128.0 - self.lo / scale).round().clamp(-128.0, 127.0) as i32 }
    }
}

/// a LayerNorm's ranges: mean, x - mean, its square, variance, 1/sqrt(variance), the normed values
#[derive(Clone, Copy, Debug, Default)]
pub(crate) struct LnR { mu: R, d: R, sq: R, var: R, inv: R, n: R }

#[derive(Clone, Copy, Debug, Default)]
pub(crate) struct Ranges { x: R, ln1: LnR, q: R, k: R, v: R, scores: R, ctx: R, ao: R, res1: R, ln2: LnR, f: R, g: R, o2: R, y: R }

/// one CPU pass of the layer: the ranges, and the values at the probe's four outputs
pub(crate) struct Pass { r: Ranges, n1: Vec<f32>, res1: Vec<f32>, n2: Vec<f32>, y: Vec<f32> }

fn ln_stats(x: &[f32], t: usize, eps: f32) -> (Vec<f32>, LnR) {
    let mut r = LnR::default();
    let mut n = vec![0f32; t * D];
    for row in 0..t {
        let xr = &x[row * D..(row + 1) * D];
        let m = xr.iter().sum::<f32>() / D as f32;
        r.mu.add(m);
        let mut s = 0f32;
        for &v in xr { let d = v - m; r.d.add(d); r.sq.add(d * d); s += d * d; }
        let var = s / D as f32;
        r.var.add(var);
        let inv = 1.0 / (var + eps).sqrt();
        r.inv.add(inv);
        for c in 0..D { let v = (xr[c] - m) * inv; r.n.add(v); n[row * D + c] = v; }
    }
    (n, r)
}

fn affine(n: &[f32], ln: &Norm) -> Vec<f32> {
    n.iter().enumerate().map(|(i, v)| v * ln.gamma[i % D] + ln.beta[i % D]).collect()
}

/// exact attention over q (scaled), k, v [t][D]; the scores' range into `sr`
fn attention(q: &[f32], k: &[f32], v: &[f32], t: usize, sr: &mut R) -> Vec<f32> {
    let mut ctx = vec![0f32; t * D];
    let mut s = vec![0f32; t];
    for h in 0..HEADS {
        let o = h * HD;
        for i in 0..t {
            let qi = &q[i * D + o..i * D + o + HD];
            let mut mx = f32::MIN;
            for j in 0..t {
                let kj = &k[j * D + o..j * D + o + HD];
                let d: f32 = qi.iter().zip(kj).map(|(a, b)| a * b).sum();
                sr.add(d);
                s[j] = d;
                mx = mx.max(d);
            }
            let mut z = 0f32;
            for e in s.iter_mut() { *e = (*e - mx).exp(); z += *e; }
            let c = &mut ctx[i * D + o..i * D + o + HD];
            for j in 0..t {
                let p = s[j] / z;
                let vj = &v[j * D + o..j * D + o + HD];
                for e in 0..HD { c[e] += p * vj[e]; }
            }
        }
    }
    ctx
}

/// layer `l` on the CPU over x [t][D] with the app's projections and exact GELU, recording every range the graph
/// needs
pub(super) fn pass(l: &ELayer, x: &[f32], t: usize) -> Result<Pass, String> {
    let mut r = Ranges { x: R::of(x), ..Default::default() };
    let (n1, ln1) = ln_stats(x, t, l.ln1.eps);
    r.ln1 = ln1;
    let qkv = l.qkv.apply(affine(&n1, &l.ln1), t, 0)?;
    let (mut q, mut k, mut v) = (vec![0f32; t * D], vec![0f32; t * D], vec![0f32; t * D]);
    for row in 0..t {
        let src = &qkv[row * 3 * D..(row + 1) * 3 * D];
        for c in 0..D {
            q[row * D + c] = (l.bq[c] + src[c]) * l.q_scale;
            k[row * D + c] = src[D + c];
            v[row * D + c] = l.bv[c] + src[2 * D + c];
        }
    }
    r.q = R::of(&q);
    r.k = R::of(&k);
    r.v = R::of(&v);
    let ctx = attention(&q, &k, &v, t, &mut r.scores);
    r.ctx = R::of(&ctx);
    let mut ao = l.out.apply(ctx, t, 0)?;
    for (i, a) in ao.iter_mut().enumerate() { *a += l.bo[i % D]; }
    r.ao = R::of(&ao);
    let res1: Vec<f32> = x.iter().zip(&ao).map(|(a, b)| a + b).collect();
    r.res1 = R::of(&res1);
    let (n2, ln2) = ln_stats(&res1, t, l.ln2.eps);
    r.ln2 = ln2;
    let mut f = l.fc1.apply(affine(&n2, &l.ln2), t, 0)?;
    for (i, a) in f.iter_mut().enumerate() { *a += l.b1[i % F]; }
    r.f = R::of(&f);
    let mut g = f;
    for row in g.chunks_mut(F) { crate::onnx::ops::gelu_in_place(row); }
    r.g = R::of(&g);
    let mut o2 = l.fc2.apply(g, t, 0)?;
    for (i, a) in o2.iter_mut().enumerate() { *a += l.b2[i % D]; }
    r.o2 = R::of(&o2);
    let y: Vec<f32> = res1.iter().zip(&o2).map(|(a, b)| a + b).collect();
    r.y = R::of(&y);
    Ok(Pass { r, n1, res1, n2, y })
}

/// float weights of the graph, rows = output channels ([n][k]), LayerNorm and q scale folded in
pub(crate) struct Weights { q: Vec<f32>, bq: Vec<f32>, k: Vec<f32>, bk: Vec<f32>, v: Vec<f32>, bv: Vec<f32>, o: Vec<f32>, bo: Vec<f32>, w1: Vec<f32>, b1: Vec<f32>, w2: Vec<f32>, b2: Vec<f32> }

/// W' = s W diag(gamma), b' = s (b + W beta) for w [n][k]
fn fold(w: &[f32], b: Option<&[f32]>, n: usize, k: usize, ln: &Norm, s: f32) -> (Vec<f32>, Vec<f32>) {
    let mut wf = vec![0f32; n * k];
    let mut bf = vec![0f32; n];
    for o in 0..n {
        let mut acc = b.map(|b| b[o] as f64).unwrap_or(0.0);
        for i in 0..k {
            let x = w[o * k + i];
            wf[o * k + i] = x * ln.gamma[i] * s;
            acc += x as f64 * ln.beta[i] as f64;
        }
        bf[o] = (acc * s as f64) as f32;
    }
    (wf, bf)
}

pub(super) fn weights(l: &ELayer) -> Result<Weights, String> {
    let (wqkv, k, n) = dequant_t(&l.qkv)?;
    if k != D || n != 3 * D { return Err(format!("stage1: qkv {k}x{n}")); }
    let (q, bq) = fold(&wqkv[..D * D], Some(&l.bq), D, D, &l.ln1, l.q_scale);
    let (kk, bk) = fold(&wqkv[D * D..2 * D * D], None, D, D, &l.ln1, 1.0);
    let (v, bv) = fold(&wqkv[2 * D * D..], Some(&l.bv), D, D, &l.ln1, 1.0);
    drop(wqkv);
    let (o, ko, no) = dequant_t(&l.out)?;
    let (w1, k1, n1) = dequant_t(&l.fc1)?;
    let (w1, b1) = fold(&w1, Some(&l.b1), n1, k1, &l.ln2, 1.0);
    let (w2, k2, n2) = dequant_t(&l.fc2)?;
    if (ko, no, k1, n1, k2, n2) != (D, D, D, F, F, D) { return Err("stage1: projection shapes".into()); }
    Ok(Weights { q, bq, k: kk, bk, v, bv, o, bo: l.bo.clone(), w1, b1, w2, b2: l.b2.clone() })
}

/// what the builder needs from a graph: NNAPI's model on the phone, the int8 emulator in the host tests
pub(crate) trait Q8 {
    /// an int8 activation tensor
    fn q8(&mut self, dims: &[u32], qp: Qp) -> Result<u32, String>;
    /// an int8 constant (zero point 0)
    fn q8_const(&mut self, dims: &[u32], scale: f32, v: Vec<i8>) -> Result<u32, String>;
    /// int8 weights [n, 1, 1, k], one scale per output channel (dimension 0)
    fn q8_per_channel(&mut self, dims: &[u32], scales: Vec<f32>, v: Vec<i8>) -> Result<u32, String>;
    /// a convolution bias (int32, scale = input scale x channel scale)
    fn bias(&mut self, v: Vec<i32>) -> Result<u32, String>;
    fn int(&mut self, v: i32) -> Result<u32, String>;
    /// an int32 vector constant (a permutation)
    fn ints(&mut self, v: Vec<i32>) -> Result<u32, String>;
    fn float(&mut self, v: f32) -> Result<u32, String>;
    fn boolean(&mut self, v: bool) -> Result<u32, String>;
    fn op(&mut self, ty: i32, ins: &[u32], outs: &[u32]) -> Result<(), String>;
}

/// the graph's input, outputs (normed 1, residual 1, normed 2, layer output) and their forms; the op list for
/// naming the ones a device refuses
pub(crate) struct Built { pub(crate) input: u32, pub(crate) xq: Qp, pub(crate) outs: [u32; 4], pub(crate) outq: [Qp; 4], pub(crate) ops: Vec<i32>, pub(crate) widened: usize }

struct Gb<'g, G: Q8> {
    g: &'g mut G,
    t: u32,
    ops: Vec<i32>,
    /// the form of every int8 tensor made here (MUL's rule needs its inputs' scales)
    qps: std::collections::HashMap<u32, Qp>,
    /// MUL outputs whose scale was raised to meet NNAPI's rule
    widened: usize,
}

impl<G: Q8> Gb<'_, G> {
    fn op(&mut self, ty: i32, ins: &[u32], outs: &[u32]) -> Result<(), String> { self.ops.push(ty); self.g.op(ty, ins, outs) }
    fn q8(&mut self, dims: &[u32], qp: Qp) -> Result<u32, String> {
        let id = self.g.q8(dims, qp)?;
        self.qps.insert(id, qp);
        Ok(id)
    }
    fn bin(&mut self, ty: i32, a: u32, b: u32, c: u32, qp: Qp) -> Result<u32, String> {
        let mut qp = qp;
        // magi.209: NNAPI's MUL on quantized tensors requires output_scale > input1_scale * input2_scale
        // (NeuralNetworksTypes.h, MUL; no feature-level exception): a calibrated range too narrow for that is widened
        // (same zero value; the range only grows)
        if ty == OP_MUL {
            let sc = |i: &u32| self.qps.get(i).map(|q| q.scale).unwrap_or(0.0);
            let need = sc(&a) * sc(&b);
            if qp.scale <= need {
                let s = need * 1.001;
                let real0 = -(qp.zp as f32 + 128.0) * qp.scale;   // the range's low end, kept
                qp = Qp { scale: s, zp: (-128.0 - real0 / s).round().clamp(-128.0, 127.0) as i32 };
                self.widened += 1;
            }
        }
        let act = self.g.int(0)?;
        let y = self.q8(&[1, 1, self.t, c], qp)?;
        self.op(ty, &[a, b, act], &[y])?;
        Ok(y)
    }
    /// 1x1 convolution: x [1, 1, t, k] (scale xs) times w [n][k] plus b -> [1, 1, t, n]
    fn conv(&mut self, x: u32, xs: f32, w: &[f32], b: &[f32], n: usize, k: usize, qp: Qp) -> Result<u32, String> {
        let mut scales = vec![0f32; n];
        let mut wq = vec![0i8; n * k];
        for o in 0..n {
            let row = &w[o * k..(o + 1) * k];
            let s = row.iter().fold(0f32, |a, v| a.max(v.abs())).max(1e-12) / 127.0;
            scales[o] = s;
            for i in 0..k { wq[o * k + i] = (row[i] / s).round().clamp(-127.0, 127.0) as i8; }
        }
        let bq: Vec<i32> = (0..n).map(|o| (b[o] as f64 / (xs as f64 * scales[o] as f64)).round().clamp(-2.1e9, 2.1e9) as i32).collect();
        let wi = self.g.q8_per_channel(&[n as u32, 1, 1, k as u32], scales, wq)?;
        let bi = self.g.bias(bq)?;
        let mut ins = vec![x, wi, bi];
        for v in [0, 0, 0, 0, 1, 1, 0] { ins.push(self.g.int(v)?); }   // pads l r t b, strides w h, activation
        let y = self.q8(&[1, 1, self.t, n as u32], qp)?;
        self.op(OP_CONV_2D, &ins, &[y])?;
        Ok(y)
    }
    /// LayerNorm's normed values (gamma and beta are in the next projection); eps is below int8's resolution of the
    /// variance and left out (a variance that rounds to 0 gives the largest 1/sqrt the range holds)
    fn ln(&mut self, x: u32, xq: Qp, r: &LnR) -> Result<(u32, Qp), String> {
        let mean = vec![1.0 / D as f32; D];
        let (dq, sqq) = (r.d.qp(), r.sq.qp());
        let mu = self.conv(x, xq.scale, &mean, &[0.0], 1, D, r.mu.qp())?;
        let d = self.bin(OP_SUB, x, mu, D as u32, dq)?;
        let sq = self.bin(OP_MUL, d, d, D as u32, sqq)?;
        let var = self.conv(sq, sqq.scale, &mean, &[0.0], 1, D, r.var.qp())?;
        let inv = self.q8(&[1, 1, self.t, 1], r.inv.qp())?;
        self.op(OP_RSQRT, &[var], &[inv])?;
        let n = self.bin(OP_MUL, d, inv, D as u32, r.n.qp())?;
        let nq = self.qps[&n];
        Ok((n, nq))
    }
}

impl<G: Q8> Gb<'_, G> {
    /// one head's context [1, 1, t, HD] from the normed input: q, k, v convolutions, scores q k^T (BATCH_MATMUL with
    /// adj_y, or k transposed first when `transpose`), SOFTMAX, times v
    fn head(&mut self, n1: u32, n1q: Qp, w: &Weights, r: &Ranges, h: usize, transpose: bool) -> Result<u32, String> {
        let (tt, hd) = (self.t, HD as u32);
        let (w0, w1, c0, c1) = (h * HD * D, (h + 1) * HD * D, h * HD, (h + 1) * HD);
        let qh = self.conv(n1, n1q.scale, &w.q[w0..w1], &w.bq[c0..c1], HD, D, r.q.qp())?;
        let kh = self.conv(n1, n1q.scale, &w.k[w0..w1], &w.bk[c0..c1], HD, D, r.k.qp())?;
        let vh = self.conv(n1, n1q.scale, &w.v[w0..w1], &w.bv[c0..c1], HD, D, r.v.qp())?;
        let p = self.scores_softmax(qh, kh, r, transpose)?;
        let (fx, fy) = (self.g.boolean(false)?, self.g.boolean(false)?);
        let c = self.q8(&[1, 1, tt, hd], r.ctx.qp())?;
        self.op(OP_BATCH_MATMUL, &[p, vh, fx, fy], &[c])?;
        Ok(c)
    }
    fn scores_softmax(&mut self, qh: u32, kh: u32, r: &Ranges, transpose: bool) -> Result<u32, String> {
        let (tt, hd) = (self.t, HD as u32);
        let s = self.q8(&[1, 1, tt, tt], r.scores.qp())?;
        if transpose {
            let perm = self.g.ints(vec![0, 1, 3, 2])?;
            let kt = self.q8(&[1, 1, hd, tt], r.k.qp())?;
            self.op(OP_TRANSPOSE, &[kh, perm], &[kt])?;
            let (fx, fy) = (self.g.boolean(false)?, self.g.boolean(false)?);
            self.op(OP_BATCH_MATMUL, &[qh, kt, fx, fy], &[s])?;
        } else {
            let (fx, fy) = (self.g.boolean(false)?, self.g.boolean(true)?);
            self.op(OP_BATCH_MATMUL, &[qh, kh, fx, fy], &[s])?;
        }
        let beta = self.g.float(1.0)?;
        let p = self.q8(&[1, 1, tt, tt], UNIT)?;
        self.op(OP_SOFTMAX, &[s, beta], &[p])?;
        Ok(p)
    }
    /// x sigmoid(1.702 x): 1.702 f is f's bytes at 1.702 times its scale (the MUL only rescales)
    fn gelu(&mut self, f: u32, fq: Qp, gq: Qp) -> Result<u32, String> {
        let k = self.g.q8_const(&[1], GELU_K / 127.0, vec![127])?;
        self.qps.insert(k, Qp { scale: GELU_K / 127.0, zp: 0 });
        let fs = self.bin(OP_MUL, f, k, F as u32, Qp { scale: fq.scale * GELU_K, zp: fq.zp })?;
        let sig = self.q8(&[1, 1, self.t, F as u32], UNIT)?;
        self.op(OP_LOGISTIC, &[fs], &[sig])?;
        self.bin(OP_MUL, f, sig, F as u32, gq)
    }
}

pub(crate) fn build<G: Q8>(g: &mut G, w: &Weights, r: &Ranges, t: usize) -> Result<Built, String> {
    let mut b = Gb { g, t: t as u32, ops: Vec::new(), qps: Default::default(), widened: 0 };
    let tt = t as u32;
    let xq = r.x.qp();
    let x = b.q8(&[1, 1, tt, D as u32], xq)?;
    let (n1, n1q) = b.ln(x, xq, &r.ln1)?;
    let cq = r.ctx.qp();
    let mut heads = Vec::with_capacity(HEADS + 1);
    for h in 0..HEADS { heads.push(b.head(n1, n1q, w, r, h, false)?); }
    heads.push(b.g.int(3)?);
    let ctx = b.q8(&[1, 1, tt, D as u32], cq)?;
    b.op(OP_CONCATENATION, &heads, &[ctx])?;
    let ao = b.conv(ctx, cq.scale, &w.o, &w.bo, D, D, r.ao.qp())?;
    let rq = r.res1.qp();
    let res1 = b.bin(OP_ADD, x, ao, D as u32, rq)?;
    let (n2, n2q) = b.ln(res1, rq, &r.ln2)?;
    let fq = r.f.qp();
    let f = b.conv(n2, n2q.scale, &w.w1, &w.b1, F, D, fq)?;
    let gl = b.gelu(f, fq, r.g.qp())?;
    let gs = b.qps[&gl].scale;
    let o2 = b.conv(gl, gs, &w.w2, &w.b2, D, F, r.o2.qp())?;
    let yq = r.y.qp();
    let y = b.bin(OP_ADD, res1, o2, D as u32, yq)?;
    Ok(Built { input: x, xq, outs: [n1, res1, n2, y], outq: [n1q, rq, n2q, yq], ops: b.ops, widened: b.widened })
}

/// magi.210: parts of the layer compiled on their own. The whole layer passed every op check on the Edge TPU and
/// still failed in the driver's compiler (magi.208: prepareModel GENERAL_FAILURE, Compilation_finish 5); the parts
/// say which one it refuses and what each costs
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) enum Piece { Fc1, Gelu, LayerNorm, ScoresSoftmax, HeadAdjY, HeadTranspose, ConcatOut, Fc2, Heads4, Attention, Mlp, Layer256 }

/// magi.212: device 12-09 04:26: the seven parts each compiled (fc1 4.6 ms, gelu 8.4, layernorm 3.6, one head 3.8,
/// concat+out 5.5) and the whole layer still did not: fc2 (3072 inputs), four heads together, the attention half, the
/// MLP half and the whole layer at 256 positions tell size from structure
pub(crate) const PIECES: [Piece; 12] = [Piece::Fc1, Piece::Gelu, Piece::LayerNorm, Piece::ScoresSoftmax, Piece::HeadAdjY, Piece::HeadTranspose,
    Piece::ConcatOut, Piece::Fc2, Piece::Heads4, Piece::Attention, Piece::Mlp, Piece::Layer256];

impl Piece {
    pub(crate) fn name(self) -> &'static str {
        match self {
            Piece::Fc1 => "fc1", Piece::Gelu => "gelu", Piece::LayerNorm => "layernorm", Piece::ScoresSoftmax => "scores+softmax",
            Piece::HeadAdjY => "head(adj_y)", Piece::HeadTranspose => "head(transpose)", Piece::ConcatOut => "concat+out",
            Piece::Fc2 => "fc2", Piece::Heads4 => "ln+4heads", Piece::Attention => "attention(ln..res1)", Piece::Mlp => "mlp(ln..y)",
            Piece::Layer256 => "layer(t=256)",
        }
    }
}

/// a part's inputs and outputs (operand, bytes) and its op list
pub(crate) struct PieceGraph { pub(crate) ins: Vec<(u32, usize)>, pub(crate) outs: Vec<(u32, usize)>, pub(crate) ops: Vec<i32> }

pub(crate) fn build_piece<G: Q8>(g: &mut G, w: &Weights, r: &Ranges, t: usize, p: Piece) -> Result<PieceGraph, String> {
    let mut b = Gb { g, t: t as u32, ops: Vec::new(), qps: Default::default(), widened: 0 };
    let (tt, dd, ff, hd) = (t as u32, D as u32, F as u32, HD as u32);
    let mut ins = Vec::new();
    let outs = match p {
        Piece::Fc1 => {
            let q = r.ln2.n.qp();
            let x = b.q8(&[1, 1, tt, dd], q)?;
            ins.push((x, t * D));
            vec![(b.conv(x, q.scale, &w.w1, &w.b1, F, D, r.f.qp())?, t * F)]
        }
        Piece::Gelu => {
            let fq = r.f.qp();
            let f = b.q8(&[1, 1, tt, ff], fq)?;
            ins.push((f, t * F));
            vec![(b.gelu(f, fq, r.g.qp())?, t * F)]
        }
        Piece::LayerNorm => {
            let xq = r.x.qp();
            let x = b.q8(&[1, 1, tt, dd], xq)?;
            ins.push((x, t * D));
            vec![(b.ln(x, xq, &r.ln1)?.0, t * D)]
        }
        Piece::ScoresSoftmax => {
            let q = b.q8(&[1, 1, tt, hd], r.q.qp())?;
            let k = b.q8(&[1, 1, tt, hd], r.k.qp())?;
            ins.push((q, t * HD));
            ins.push((k, t * HD));
            vec![(b.scores_softmax(q, k, r, false)?, t * t)]
        }
        Piece::HeadAdjY | Piece::HeadTranspose => {
            let nq = r.ln1.n.qp();
            let n1 = b.q8(&[1, 1, tt, dd], nq)?;
            ins.push((n1, t * D));
            vec![(b.head(n1, nq, w, r, 0, p == Piece::HeadTranspose)?, t * HD)]
        }
        Piece::ConcatOut => {
            let cq = r.ctx.qp();
            let mut heads = Vec::with_capacity(HEADS + 1);
            for _ in 0..HEADS {
                let c = b.q8(&[1, 1, tt, hd], cq)?;
                ins.push((c, t * HD));
                heads.push(c);
            }
            heads.push(b.g.int(3)?);
            let ctx = b.q8(&[1, 1, tt, dd], cq)?;
            b.op(OP_CONCATENATION, &heads, &[ctx])?;
            vec![(b.conv(ctx, cq.scale, &w.o, &w.bo, D, D, r.ao.qp())?, t * D)]
        }
        Piece::Fc2 => {
            let gq = r.g.qp();
            let gl = b.q8(&[1, 1, tt, ff], gq)?;
            ins.push((gl, t * F));
            vec![(b.conv(gl, gq.scale, &w.w2, &w.b2, D, F, r.o2.qp())?, t * D)]
        }
        Piece::Heads4 => {
            let xq = r.x.qp();
            let x = b.q8(&[1, 1, tt, dd], xq)?;
            ins.push((x, t * D));
            let (n1, n1q) = b.ln(x, xq, &r.ln1)?;
            let mut heads = Vec::with_capacity(5);
            for h in 0..4 { heads.push(b.head(n1, n1q, w, r, h, false)?); }
            heads.push(b.g.int(3)?);
            let c4 = b.q8(&[1, 1, tt, 4 * hd], r.ctx.qp())?;
            b.op(OP_CONCATENATION, &heads, &[c4])?;
            vec![(c4, t * 4 * HD)]
        }
        Piece::Attention => {
            let xq = r.x.qp();
            let x = b.q8(&[1, 1, tt, dd], xq)?;
            ins.push((x, t * D));
            let (n1, n1q) = b.ln(x, xq, &r.ln1)?;
            let cq = r.ctx.qp();
            let mut heads = Vec::with_capacity(HEADS + 1);
            for h in 0..HEADS { heads.push(b.head(n1, n1q, w, r, h, false)?); }
            heads.push(b.g.int(3)?);
            let ctx = b.q8(&[1, 1, tt, dd], cq)?;
            b.op(OP_CONCATENATION, &heads, &[ctx])?;
            let ao = b.conv(ctx, cq.scale, &w.o, &w.bo, D, D, r.ao.qp())?;
            vec![(b.bin(OP_ADD, x, ao, dd, r.res1.qp())?, t * D)]
        }
        Piece::Mlp => {
            let rq = r.res1.qp();
            let res1 = b.q8(&[1, 1, tt, dd], rq)?;
            ins.push((res1, t * D));
            let (n2, n2q) = b.ln(res1, rq, &r.ln2)?;
            let fq = r.f.qp();
            let f = b.conv(n2, n2q.scale, &w.w1, &w.b1, F, D, fq)?;
            let gl = b.gelu(f, fq, r.g.qp())?;
            let gs = b.qps[&gl].scale;
            let o2 = b.conv(gl, gs, &w.w2, &w.b2, D, F, r.o2.qp())?;
            vec![(b.bin(OP_ADD, res1, o2, dd, r.y.qp())?, t * D)]
        }
        Piece::Layer256 => {
            let t2 = t.min(256);
            drop(b);
            let bl = build(g, w, r, t2)?;
            return Ok(PieceGraph { ins: vec![(bl.input, t2 * D)], outs: vec![(bl.outs[3], t2 * D)], ops: bl.ops });
        }
    };
    Ok(PieceGraph { ins, outs, ops: b.ops })
}

pub(crate) fn op_name(ty: i32) -> &'static str {
    match ty {
        OP_ADD => "ADD", OP_SUB => "SUB", OP_MUL => "MUL", OP_CONV_2D => "CONV_2D", OP_RSQRT => "RSQRT",
        OP_BATCH_MATMUL => "BATCH_MATMUL", OP_SOFTMAX => "SOFTMAX", OP_CONCATENATION => "CONCATENATION", OP_LOGISTIC => "LOGISTIC",
        OP_TRANSPOSE => "TRANSPOSE",
        _ => "?",
    }
}

/// the four cosines of the probe's outputs against a CPU pass
pub(crate) fn cosines(outs: &[Vec<f32>; 4], p: &Pass) -> [f64; 4] {
    [compare(&outs[0], &p.n1).0, compare(&outs[1], &p.res1).0, compare(&outs[2], &p.n2).0, compare(&outs[3], &p.y).0]
}

fn ranges_line(r: &Ranges) -> String {
    let f = |n: &str, r: R| format!("{n}[{:.3},{:.3}]", r.lo, r.hi);
    [f("x", r.x), f("var1", r.ln1.var), f("n1", r.ln1.n), f("q", r.q), f("scores", r.scores), f("ctx", r.ctx), f("res1", r.res1),
        f("var2", r.ln2.var), f("n2", r.ln2.n), f("fc1", r.f), f("gelu", r.g), f("y", r.y)].join(" ")
}

struct State {
    calib: Option<Pass>,
    done: bool,
    said_short: bool,
    checked_marker: bool,
}

static STATE: Mutex<State> = Mutex::new(State { calib: None, done: false, said_short: false, checked_marker: false });

/// magi.210: the stage the probe is in, kept in a file while the driver works (RTRANSLATOR_NPU_STAGE1_DIR, set by
/// Global): a driver crash ends the process, and the next session finds the file, says where it stopped and does not
/// run the probe again (Global removes the file when the setting is turned off)
fn marker_path() -> Option<std::path::PathBuf> {
    std::env::var_os("RTRANSLATOR_NPU_STAGE1_DIR").map(|d| std::path::Path::new(&d).join("npu_stage1_marker"))
}

pub(crate) fn set_marker(stage: &str) {
    if let Some(p) = marker_path() {
        if let Ok(mut f) = std::fs::File::create(&p) {
            use std::io::Write;
            let _ = f.write_all(stage.as_bytes());
            let _ = f.sync_all();
        }
    }
}

fn clear_marker() {
    if let Some(p) = marker_path() { let _ = std::fs::remove_file(p); }
}

/// called with each single input of the encoder's layers (front output x [t][D]): the first input of at least
/// POSITIONS positions calibrates, the second is measured; then nothing more this session. Costs the recognition
/// it runs in a few seconds, once, and only with the setting on.
pub(crate) fn observe(enc: &NativeEncoder, x: &[f32], t: usize) {
    if !wanted() { return; }
    let Ok(mut st) = STATE.lock() else { return };
    if st.done || enc.layers.is_empty() { return; }
    if !st.checked_marker {
        st.checked_marker = true;
        if let Some(stage) = marker_path().and_then(|p| std::fs::read_to_string(p).ok()) {
            st.done = true;
            let line = format!("npu_stage1 skipped: the last session ended during \"{stage}\" (a driver crash); turn the setting off and on to try again");
            crate::log::info("npu", &line);
            crate::log::info("metrics", &line);
            return;
        }
    }
    // magi.210: the first run of this encoder is the warm-up on 1 s of silence (Recognizer.warmUpEncoder, device log
    // magi.208: it calibrated the probe); the probe uses real speech only
    if enc.stage1_runs.fetch_add(1, std::sync::atomic::Ordering::Relaxed) == 0 { return; }
    if t < POSITIONS {
        if !st.said_short {
            st.said_short = true;
            crate::log::info("npu", &format!("npu stage1: waiting for an input of {POSITIONS} positions or more (this one {t})"));
        }
        return;
    }
    let x = &x[..POSITIONS * D];
    let l = &enc.layers[0];
    let t0 = std::time::Instant::now();
    match st.calib.take() {
        None => match pass(l, x, POSITIONS) {
            Ok(p) => {
                crate::log::info("npu", &format!("npu stage1 calibrated on input 1 ({} ms): {}", t0.elapsed().as_millis(), ranges_line(&p.r)));
                st.calib = Some(p);
            }
            Err(e) => { st.done = true; crate::log::info("npu", &format!("npu stage1 calibration failed: {e}")); }
        },
        Some(cal) => {
            st.done = true;
            // the app's own CPU layer on the same positions: best of 3
            let mut cpu_ms = f64::MAX;
            for _ in 0..3 {
                let mut xv = x.to_vec();
                let tc = std::time::Instant::now();
                if super::cpu_layer(l, &mut xv, 1, POSITIONS, &mut |_| {}).is_err() { break; }
                cpu_ms = cpu_ms.min(tc.elapsed().as_secs_f64() * 1e3);
            }
            let line = match pass(l, x, POSITIONS) {
                Ok(test) => imp::probe(l, &cal, &test, x, cpu_ms),
                Err(e) => format!("npu_stage1 failed: reference pass {e}"),
            };
            crate::log::info("npu", &line);
            crate::log::info("metrics", &line);
            // magi.210: each part of the layer on its own (which one the compiler refuses, what each costs)
            for p in imp::pieces(l, &cal) {
                crate::log::info("npu", &p);
                crate::log::info("metrics", &p);
            }
            clear_marker();
            crate::log::info("npu", &format!("npu stage1 done in {} ms (once per session; setting npuStage1)", t0.elapsed().as_millis()));
        }
    }
}

#[cfg(any(target_os = "android", nnapi_check))]
mod imp {
    use super::*;
    use crate::nnapi::imp::{compile_on, execute_into, list_devices, Dev, Model};
    use crate::nnapi::{TT_I32, TT_Q8S, TT_Q8_PER_CHANNEL};

    impl Q8 for Model<'_> {
        fn q8(&mut self, dims: &[u32], qp: Qp) -> Result<u32, String> { self.operand(TT_Q8S, dims, qp.scale, qp.zp) }
        fn q8_const(&mut self, dims: &[u32], scale: f32, v: Vec<i8>) -> Result<u32, String> { self.constant(TT_Q8S, dims, scale, v.into_iter().map(|x| x as u8).collect()) }
        fn q8_per_channel(&mut self, dims: &[u32], scales: Vec<f32>, v: Vec<i8>) -> Result<u32, String> {
            let id = self.constant(TT_Q8_PER_CHANNEL, dims, 0.0, v.into_iter().map(|x| x as u8).collect())?;
            self.per_channel(id, 0, scales)?;
            Ok(id)
        }
        fn bias(&mut self, v: Vec<i32>) -> Result<u32, String> { let n = v.len() as u32; self.constant(TT_I32, &[n], 0.0, v.iter().flat_map(|x| x.to_le_bytes()).collect()) }
        fn int(&mut self, v: i32) -> Result<u32, String> { Model::int(self, v) }
        fn ints(&mut self, v: Vec<i32>) -> Result<u32, String> { let n = v.len() as u32; Model::i32s(self, &[n], &v) }
        fn float(&mut self, v: f32) -> Result<u32, String> { Model::float(self, v) }
        fn boolean(&mut self, v: bool) -> Result<u32, String> { Model::boolean(self, v) }
        fn op(&mut self, ty: i32, ins: &[u32], outs: &[u32]) -> Result<(), String> { Model::op(self, ty, ins, outs) }
    }

    fn device(api: &crate::nnapi::ffi::Api) -> Option<Dev> {
        let want = std::env::var("RTRANSLATOR_NPU_DEVICE").unwrap_or_default();
        list_devices(api).into_iter().find(|d| if want.is_empty() { d.ty == 4 } else { d.name.contains(&want) })
    }

    /// refused op types of a finished model on a device, "OPxN,..." (empty: all taken)
    fn refused(api: &crate::nnapi::ffi::Api, m: &Model, dev: &Dev, ops: &[i32]) -> Result<String, String> {
        let mut ok = vec![false; m.ops];
        let rc = unsafe { (api.supported)(m.m, &dev.h, 1, ok.as_mut_ptr()) };
        if rc != 0 { return Err(format!("getSupportedOperations {rc}")); }
        let mut list: Vec<(&str, usize)> = Vec::new();
        for (ty, s) in ops.iter().zip(&ok) {
            if *s { continue; }
            let n = op_name(*ty);
            match list.iter_mut().find(|(k, _)| *k == n) { Some(p) => p.1 += 1, None => list.push((n, 1)) }
        }
        Ok(list.iter().map(|(n, c)| format!("{n}x{c}")).collect::<Vec<_>>().join(","))
    }

    /// magi.210: each part compiled and timed on its own (zero inputs: the time does not depend on the values)
    pub(super) fn pieces(l: &ELayer, cal: &Pass) -> Vec<String> {
        let Some(api) = crate::nnapi::api() else { return vec![] };
        let Some(dev) = device(api) else { return vec![] };
        let Ok(w) = weights(l) else { return vec![] };
        let mut lines = Vec::new();
        for p in PIECES {
            let name = p.name();
            set_marker(&format!("piece {name}"));
            let res = (|| -> Result<String, String> {
                let mut m = Model::new(api)?;
                let pg = build_piece(&mut m, &w, &cal.r, POSITIONS, p)?;
                let ins: Vec<u32> = pg.ins.iter().map(|x| x.0).collect();
                let outs: Vec<u32> = pg.outs.iter().map(|x| x.0).collect();
                m.finish(&ins, &outs, false)?;
                let r = refused(api, &m, &dev, &pg.ops)?;
                if !r.is_empty() { return Ok(format!("refused={r}")); }
                let tc = std::time::Instant::now();
                let comp = compile_on(api, &m, &[&dev], None).map_err(|e| format!("compile failed ({e})"))?;
                let compile_ms = tc.elapsed().as_secs_f64() * 1e3;
                let inputs: Vec<Vec<u8>> = pg.ins.iter().map(|x| vec![0u8; x.1]).collect();
                let in_refs: Vec<&[u8]> = inputs.iter().map(|v| v.as_slice()).collect();
                let mut bufs: Vec<Vec<u8>> = pg.outs.iter().map(|x| vec![0u8; x.1]).collect();
                let mut best = f64::MAX;
                for i in 0..4 {
                    let mut o: Vec<&mut [u8]> = bufs.iter_mut().map(|b| b.as_mut_slice()).collect();
                    let tr = std::time::Instant::now();
                    execute_into(api, &comp, &in_refs, &mut o).map_err(|e| format!("compile={compile_ms:.0}ms run failed ({e})"))?;
                    if i > 0 { best = best.min(tr.elapsed().as_secs_f64() * 1e3); }
                }
                Ok(format!("ok compile={compile_ms:.0}ms best={best:.2}ms"))
            })();
            lines.push(format!("npu_stage1_piece {name}: {}", res.unwrap_or_else(|e| format!("failed: {e}"))));
        }
        lines
    }

    pub(super) fn probe(l: &ELayer, cal: &Pass, test: &Pass, x: &[f32], cpu_ms: f64) -> String {
        match run(l, cal, test, x, cpu_ms) {
            Ok(s) | Err(s) => s,
        }
    }

    fn run(l: &ELayer, cal: &Pass, test: &Pass, x: &[f32], cpu_ms: f64) -> Result<String, String> {
        let head = format!("npu_stage1 t={POSITIONS} cpu_layer={cpu_ms:.1}ms");
        let api = crate::nnapi::api().ok_or_else(|| format!("{head} failed: NNAPI unavailable"))?;
        let devs = list_devices(api);
        let want = std::env::var("RTRANSLATOR_NPU_DEVICE").unwrap_or_default();
        let dev: &Dev = if want.is_empty() { devs.iter().find(|d| d.ty == 4) } else { devs.iter().find(|d| d.name.contains(&want)) }
            .ok_or_else(|| format!("{head} failed: no accelerator"))?;
        // magi.209: the driver's NNAPI feature level (RSQRT on int8 needs level 7: 1000007)
        let mut level = 0i64;
        unsafe { (api.device_level)(dev.h, &mut level) };
        let head = format!("{head} dev={} level={level}", dev.name);
        let e = |s: String| format!("{head} failed: {s}");
        let t0 = std::time::Instant::now();
        let w = weights(l).map_err(e)?;
        let mut m = Model::new(api).map_err(e)?;
        let built = build(&mut m, &w, &cal.r, POSITIONS).map_err(e)?;
        drop(w);
        m.finish(&[built.input], &built.outs, false).map_err(e)?;
        let graph_ms = t0.elapsed().as_millis();
        let mut ok = vec![false; m.ops];
        let rc = unsafe { (api.supported)(m.m, &dev.h, 1, ok.as_mut_ptr()) };
        if rc != 0 { return Err(e(format!("getSupportedOperations {rc}"))); }
        let mut refused: Vec<(&str, usize)> = Vec::new();
        for (ty, s) in built.ops.iter().zip(&ok) {
            if *s { continue; }
            let n = op_name(*ty);
            match refused.iter_mut().find(|(k, _)| *k == n) { Some(p) => p.1 += 1, None => refused.push((n, 1)) }
        }
        let head = format!("{head} ops={} graph={graph_ms}ms", m.ops);
        if !refused.is_empty() {
            let list: Vec<String> = refused.iter().map(|(n, c)| format!("{n}x{c}")).collect();
            return Ok(format!("{head} refused={} (not compiled)", list.join(",")));
        }
        set_marker("layer compile");
        let tc = std::time::Instant::now();
        let comp = compile_on(api, &m, &[dev], None).map_err(|s| format!("{head} compile failed: {s}"))?;
        set_marker("layer run");
        let compile_ms = tc.elapsed().as_secs_f64() * 1e3;
        let input: Vec<u8> = x.iter().map(|&v| built.xq.q(v) as u8).collect();
        let mut bufs: Vec<Vec<u8>> = (0..4).map(|_| vec![0u8; POSITIONS * D]).collect();
        let mut times = Vec::new();
        for _ in 0..6 {
            let mut outs: Vec<&mut [u8]> = bufs.iter_mut().map(|b| b.as_mut_slice()).collect();
            let tr = std::time::Instant::now();
            execute_into(api, &comp, &[&input], &mut outs).map_err(|s| format!("{head} compile={compile_ms:.0}ms run failed: {s}"))?;
            times.push(tr.elapsed().as_secs_f64() * 1e3);
        }
        let best = times[1..].iter().cloned().fold(f64::MAX, f64::min);
        let deq: Vec<Vec<f32>> = bufs.iter().zip(built.outq.iter()).map(|(b, q)| b.iter().map(|&v| q.dq(v as i8)).collect()).collect();
        let outs: [Vec<f32>; 4] = [deq[0].clone(), deq[1].clone(), deq[2].clone(), deq[3].clone()];
        let c = cosines(&outs, test);
        let pass = c[3] >= MIN_COSINE && best < cpu_ms;
        let head = format!("{head} mul_widened={}", built.widened);
        Ok(format!("{head} refused=none compile={compile_ms:.0}ms first={:.1}ms best={best:.1}ms cos_n1={:.4} cos_res1={:.4} cos_n2={:.4} cos_y={:.4} faster={} pass={pass}",
            times[0], c[0], c[1], c[2], c[3], best < cpu_ms))
    }
}

#[cfg(not(any(target_os = "android", nnapi_check)))]
mod imp {
    use super::*;
    pub(super) fn probe(_: &ELayer, _: &Pass, _: &Pass, _: &[f32], cpu_ms: f64) -> String {
        format!("npu_stage1 t={POSITIONS} cpu_layer={cpu_ms:.1}ms failed: not Android")
    }
    pub(super) fn pieces(_: &ELayer, _: &Pass) -> Vec<String> { vec![] }
}

#[cfg(test)]
mod tests {
    use super::super::Lin;
    use super::*;
    use crate::onnx::tensor::{Data, Tensor};

    /// NNAPI's int8 operations as the graph uses them: inputs dequantized, the float result requantized to the
    /// output's form (the arithmetic a quantized kernel approximates)
    #[derive(Default)]
    struct Emu {
        dims: Vec<Vec<usize>>,
        qp: Vec<Option<Qp>>,
        pc: Vec<Option<Vec<f32>>>,
        vals: Vec<Option<Vec<f32>>>,
        ints: Vec<Option<Vec<i32>>>,
        ops: Vec<(i32, Vec<u32>, Vec<u32>)>,
    }

    impl Emu {
        fn add(&mut self, dims: &[u32], qp: Option<Qp>) -> u32 {
            self.dims.push(dims.iter().map(|&d| d as usize).collect());
            self.qp.push(qp);
            self.pc.push(None);
            self.vals.push(None);
            self.ints.push(None);
            (self.dims.len() - 1) as u32
        }
        fn requant(v: Vec<f32>, q: Qp) -> Vec<f32> { v.into_iter().map(|x| q.dq(q.q(x))).collect() }
        fn run(&mut self, input: u32, x: &[f32], outs: &[u32]) -> Vec<Vec<f32>> {
            let q = self.qp[input as usize].unwrap();
            self.vals[input as usize] = Some(Self::requant(x.to_vec(), q));
            let ops = std::mem::take(&mut self.ops);
            for (code, ins, os) in &ops {
                let o = os[0] as usize;
                let od = self.dims[o].clone();
                let n: usize = od.iter().product();
                let v = |s: &Self, i: u32| s.vals[i as usize].clone().unwrap();
                let d = |s: &Self, i: u32| s.dims[i as usize].clone();
                let y: Vec<f32> = match *code {
                    OP_ADD | OP_SUB | OP_MUL => {
                        let (a, b, ad, bd) = (v(self, ins[0]), v(self, ins[1]), d(self, ins[0]), d(self, ins[1]));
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
                        (0..n).map(|i| {
                            let (x, y) = (a[idx(i, &ad)], b[idx(i, &bd)]);
                            match *code { OP_ADD => x + y, OP_SUB => x - y, _ => x * y }
                        }).collect()
                    }
                    OP_CONV_2D => {
                        let (x, xd) = (v(self, ins[0]), d(self, ins[0]));
                        let w = v(self, ins[1]);
                        let wd = d(self, ins[1]);
                        let (nn, k) = (wd[0], wd[3]);
                        let sc = self.pc[ins[1] as usize].clone().unwrap();
                        let xs = self.qp[ins[0] as usize].unwrap().scale;
                        let bias: Vec<f32> = self.ints[ins[2] as usize].clone().unwrap().iter().enumerate().map(|(c, &b)| b as f32 * xs * sc[c]).collect();
                        let rows = xd[2];
                        let mut y = vec![0f32; rows * nn];
                        for r in 0..rows { for c in 0..nn { y[r * nn + c] = bias[c] + (0..k).map(|i| x[r * k + i] * w[c * k + i]).sum::<f32>(); } }
                        y
                    }
                    OP_RSQRT => v(self, ins[0]).iter().map(|x| 1.0 / x.sqrt()).collect(),
                    OP_LOGISTIC => v(self, ins[0]).iter().map(|x| 1.0 / (1.0 + (-x).exp())).collect(),
                    OP_SOFTMAX => {
                        let mut y = v(self, ins[0]);
                        let last = *od.last().unwrap();
                        for row in y.chunks_mut(last) {
                            let mx = row.iter().cloned().fold(f32::MIN, f32::max);
                            let z: f32 = row.iter().map(|v| (v - mx).exp()).sum();
                            for e in row.iter_mut() { *e = (*e - mx).exp() / z; }
                        }
                        y
                    }
                    OP_BATCH_MATMUL => {
                        let (a, b, ad, bd) = (v(self, ins[0]), v(self, ins[1]), d(self, ins[0]), d(self, ins[1]));
                        let adj_y = self.ints[ins[3] as usize].clone().unwrap()[0] != 0;
                        let (m, k) = (ad[2], ad[3]);
                        let nn = if adj_y { bd[2] } else { bd[3] };
                        let mut y = vec![0f32; m * nn];
                        for i in 0..m { for j in 0..nn {
                            y[i * nn + j] = (0..k).map(|t| a[i * k + t] * if adj_y { b[j * k + t] } else { b[t * nn + j] }).sum();
                        } }
                        y
                    }
                    OP_TRANSPOSE => {
                        let (x, xd) = (v(self, ins[0]), d(self, ins[0]));
                        assert_eq!(self.ints[ins[1] as usize].clone().unwrap(), vec![0, 1, 3, 2]);
                        let (r, c) = (xd[2], xd[3]);
                        let mut y = vec![0f32; n];
                        for i in 0..r { for j in 0..c { y[j * r + i] = x[i * c + j]; } }
                        y
                    }
                    OP_CONCATENATION => {
                        let parts: Vec<(Vec<f32>, usize)> = ins[..ins.len() - 1].iter().map(|&i| (v(self, i), *self.dims[i as usize].last().unwrap())).collect();
                        let rows = od[2];
                        let mut y = Vec::with_capacity(n);
                        for r in 0..rows { for (p, c) in &parts { y.extend_from_slice(&p[r * c..(r + 1) * c]); } }
                        y
                    }
                    c => panic!("op {c} not emulated"),
                };
                assert_eq!(y.len(), n, "op {code}");
                let q = self.qp[o].unwrap();
                self.vals[o] = Some(Self::requant(y, q));
            }
            outs.iter().map(|&o| self.vals[o as usize].clone().unwrap()).collect()
        }
    }

    impl Q8 for Emu {
        fn q8(&mut self, dims: &[u32], qp: Qp) -> Result<u32, String> { Ok(self.add(dims, Some(qp))) }
        fn q8_const(&mut self, dims: &[u32], scale: f32, v: Vec<i8>) -> Result<u32, String> {
            let i = self.add(dims, Some(Qp { scale, zp: 0 }));
            self.vals[i as usize] = Some(v.iter().map(|&x| x as f32 * scale).collect());
            Ok(i)
        }
        fn q8_per_channel(&mut self, dims: &[u32], scales: Vec<f32>, v: Vec<i8>) -> Result<u32, String> {
            let i = self.add(dims, None);
            let k = dims[3] as usize;
            self.vals[i as usize] = Some(v.iter().enumerate().map(|(j, &x)| x as f32 * scales[j / k]).collect());
            self.pc[i as usize] = Some(scales);
            Ok(i)
        }
        fn bias(&mut self, v: Vec<i32>) -> Result<u32, String> { let i = self.add(&[v.len() as u32], None); self.ints[i as usize] = Some(v); Ok(i) }
        fn int(&mut self, v: i32) -> Result<u32, String> { let i = self.add(&[], None); self.ints[i as usize] = Some(vec![v]); Ok(i) }
        fn ints(&mut self, v: Vec<i32>) -> Result<u32, String> { let i = self.add(&[v.len() as u32], None); self.ints[i as usize] = Some(v); Ok(i) }
        fn float(&mut self, v: f32) -> Result<u32, String> { let i = self.add(&[], None); self.vals[i as usize] = Some(vec![v]); Ok(i) }
        fn boolean(&mut self, v: bool) -> Result<u32, String> { let i = self.add(&[], None); self.ints[i as usize] = Some(vec![v as i32]); Ok(i) }
        fn op(&mut self, ty: i32, ins: &[u32], outs: &[u32]) -> Result<(), String> { self.ops.push((ty, ins.to_vec(), outs.to_vec())); Ok(()) }
    }

    fn rnd(n: usize, seed: u64, a: f32) -> Vec<f32> {
        let mut s = seed | 1;
        (0..n).map(|_| { s ^= s << 13; s ^= s >> 7; s ^= s << 17; ((s >> 40) as f32 / (1u64 << 24) as f32 * 2.0 - 1.0) * a }).collect()
    }

    fn lin(k: usize, n: usize, seed: u64) -> Lin {
        let q: Vec<i8> = rnd(k * n, seed, 127.0).iter().map(|v| v.round() as i8).collect();
        let scale = rnd(n, seed + 1, 0.0004).iter().map(|v| v.abs() + 0.0004).collect();
        let zp: Vec<i8> = vec![0; n];
        Lin::new(Tensor { shape: vec![k, n], data: Data::I8(q) }, Tensor::f32(vec![n], scale), Tensor { shape: vec![n], data: Data::I8(zp) }, false)
    }

    fn norm(seed: u64) -> Norm {
        Norm { gamma: rnd(D, seed, 0.5).iter().map(|v| v + 1.0).collect(), beta: rnd(D, seed + 1, 0.1), eps: 1e-5 }
    }

    fn layer() -> ELayer {
        ELayer {
            ln1: norm(1), qkv: lin(D, 3 * D, 10), bq: rnd(D, 20, 0.1), bv: rnd(D, 21, 0.1), q_scale: 0.125,
            out: lin(D, D, 30), bo: rnd(D, 31, 0.1), ln2: norm(2),
            fc1: lin(D, F, 40), b1: rnd(F, 41, 0.1), fc2: lin(F, D, 50), b2: rnd(D, 51, 0.1),
        }
    }

    /// layer-0-like input: values of a few units, a few louder channels, rows of different loudness
    fn input(t: usize, seed: u64) -> Vec<f32> {
        rnd(t * D, seed, 1.5).iter().enumerate().map(|(i, v)| {
            let row = (i / D) as f32;
            let loud = 0.5 + (row * 0.37).sin().abs();
            if i % 131 == 0 { v * 6.0 } else { v * loud }
        }).collect()
    }

    #[test]
    fn folded_weights_equal_layernorm_then_projection() {
        let l = layer();
        let w = weights(&l).unwrap();
        let x = input(3, 5);
        let (n, _) = ln_stats(&x, 3, l.ln1.eps);
        let h = affine(&n, &l.ln1);
        let (wqkv, k, _) = dequant_t(&l.qkv).unwrap();
        // float projection of LayerNorm's output (the app's own quantizes the activations: not exact)
        let proj = |r: usize, c: usize| -> f32 { (0..k).map(|i| h[r * D + i] as f64 * wqkv[c * k + i] as f64).sum::<f64>() as f32 };
        for r in 0..3 { for c in [0usize, 77, 700] {
            let want = (l.bq[c] + proj(r, c)) * l.q_scale;
            let got = w.bq[c] + (0..D).map(|i| n[r * D + i] * w.q[c * D + i]).sum::<f32>();
            assert!((got - want).abs() < 1e-4 * want.abs().max(1.0), "q[{r}][{c}] {got} vs {want}");
            let want_k = proj(r, D + c);
            let got_k = w.bk[c] + (0..D).map(|i| n[r * D + i] * w.k[c * D + i]).sum::<f32>();
            assert!((got_k - want_k).abs() < 1e-4 * want_k.abs().max(1.0), "k[{r}][{c}] {got_k} vs {want_k}");
        } }
    }

    /// NNAPI's MUL rule (output_scale > input1_scale * input2_scale) holds for every MUL the builder makes, also
    /// when a calibrated range is far too narrow for it
    #[test]
    fn every_mul_meets_nnapi_scale_rule() {
        let l = layer();
        let t = 8;
        let x = input(t, 9);
        let mut cal = pass(&l, &x, t).unwrap();
        cal.r.ln1.n = R { lo: -1e-4, hi: 1e-4 };   // a normed range that breaks the rule unless widened
        let w = weights(&l).unwrap();
        let mut e = Emu::default();
        let built = build(&mut e, &w, &cal.r, t).unwrap();
        assert!(built.widened >= 1);
        for (code, ins, outs) in &e.ops {
            if *code != OP_MUL { continue; }
            let s = |i: u32| e.qp[i as usize].map(|q| q.scale).unwrap_or(0.0);
            assert!(s(outs[0]) > s(ins[0]) * s(ins[1]), "MUL {ins:?} -> {outs:?}");
        }
    }

    /// every part builds, and a head through TRANSPOSE gives the head through adj_y
    #[test]
    fn pieces_build_and_head_forms_agree() {
        let l = layer();
        let t = 12;
        let x = input(t, 3);
        let cal = pass(&l, &x, t).unwrap();
        let w = weights(&l).unwrap();
        for p in PIECES {
            let mut e = Emu::default();
            let pg = build_piece(&mut e, &w, &cal.r, t, p).unwrap();
            assert!(!pg.ins.is_empty() && !pg.outs.is_empty(), "{}", p.name());
        }
        let run = |p: Piece| {
            let mut e = Emu::default();
            let pg = build_piece(&mut e, &w, &cal.r, t, p).unwrap();
            e.run(pg.ins[0].0, &cal.n1, &[pg.outs[0].0]).remove(0)
        };
        let (a, b) = (run(Piece::HeadAdjY), run(Piece::HeadTranspose));
        assert_eq!(a, b);
    }

    #[test]
    fn qp_covers_range_with_exact_zero() {
        let r = R { lo: -3.0, hi: 5.0 };
        let q = r.qp();
        assert_eq!(q.dq(q.q(0.0)), 0.0);
        assert!((q.dq(q.q(-3.0)) + 3.0).abs() <= q.scale && (q.dq(q.q(5.0)) - 5.0).abs() <= q.scale);
        let p = R { lo: 0.0, hi: 2.0 }.qp();
        assert_eq!(p.zp, -128);
    }

    #[test]
    fn int8_graph_follows_cpu_layer_on_another_input() {
        let l = layer();
        let t = 20;
        let (a, b) = (input(t, 7), input(t, 8));
        let cal = pass(&l, &a, t).unwrap();
        let test = pass(&l, &b, t).unwrap();
        let w = weights(&l).unwrap();
        let mut e = Emu::default();
        let built = build(&mut e, &w, &cal.r, t).unwrap();
        assert_eq!(built.ops.iter().filter(|&&o| o == OP_CONV_2D).count(), 3 * HEADS + 4 + 3);
        let outs = e.run(built.input, &b, &built.outs);
        let c = cosines(&[outs[0].clone(), outs[1].clone(), outs[2].clone(), outs[3].clone()], &test);
        eprintln!("int8 emulation cosines on an unseen input: n1 {:.4} res1 {:.4} n2 {:.4} y {:.4}", c[0], c[1], c[2], c[3]);
        assert!(c.iter().all(|v| v.is_finite()));
        eprintln!("MUL outputs widened: {}", built.widened);
        assert!(c[0] > 0.98 && c[1] > 0.98 && c[3] > 0.97, "cosines {c:?}");
    }
}
