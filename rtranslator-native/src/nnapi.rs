//! magi.193: what the phone's NPU can do through NNAPI (libneuralnetworks.so, part of Android).
//!
//! The Tensor NPU through LiteRT needs models compiled ahead of time by the Google Tensor SDK, which needs a
//! registration. NNAPI needs nothing: a graph is built at run time from weights the app already has (the Whisper
//! encoder's), and the vendor driver compiles it on the phone. Whether Pixel 10's NNAPI offers its TPU at all, which
//! operations it takes and how fast it is, only the phone can tell; [probe] measures it:
//!  - the NNAPI devices (name, type, feature level);
//!  - for every operation the Whisper encoder would need (float32 relaxed to float16, float16, int8), which device
//!    takes it;
//!  - the encoder's largest matrix product (1500 x 768 -> 3072, fc1 of whisper-small) on every device that takes it:
//!    compile time, run time, GFLOP/s and the largest difference from an exact CPU result on 16 rows.
//!
//! Every line is written (and flushed) to a file as soon as it is known, so a crash inside a vendor driver still
//! leaves the steps before it; the app runs this in a process of its own.

#![cfg_attr(not(any(target_os = "android", nnapi_check)), allow(dead_code))]

use std::io::Write;

#[cfg(any(target_os = "android", nnapi_check))]
pub(crate) mod ffi {
    use std::ffi::{c_char, c_void};
    pub type P = *mut c_void;

    #[repr(C)]
    pub struct OperandType {
        pub ty: i32,
        pub dim_count: u32,
        pub dims: *const u32,
        pub scale: f32,
        pub zero_point: i32,
    }

    #[repr(C)]
    pub struct PerChannel {
        pub channel_dim: u32,
        pub scale_count: u32,
        pub scales: *const f32,
    }

    extern "C" {
        fn dlopen(name: *const c_char, flags: i32) -> P;
        fn dlsym(handle: P, name: *const c_char) -> P;
    }

    macro_rules! api {
        ($($field:ident : $sym:literal => fn($($a:ty),*) -> $r:ty;)*) => {
            pub struct Api { $(pub $field: unsafe extern "C" fn($($a),*) -> $r,)* }
            impl Api {
                pub fn load() -> Result<Api, String> {
                    unsafe {
                        let h = dlopen(c"libneuralnetworks.so".as_ptr(), 2 /* RTLD_NOW */);
                        if h.is_null() { return Err("libneuralnetworks.so not found".into()); }
                        Ok(Api { $($field: {
                            let s = dlsym(h, concat!($sym, "\0").as_ptr() as *const c_char);
                            if s.is_null() { return Err(format!("{} missing", $sym)); }
                            std::mem::transmute::<P, unsafe extern "C" fn($($a),*) -> $r>(s)
                        },)* })
                    }
                }
            }
        };
    }

    api! {
        device_count: "ANeuralNetworks_getDeviceCount" => fn(*mut u32) -> i32;
        get_device: "ANeuralNetworks_getDevice" => fn(u32, *mut P) -> i32;
        device_name: "ANeuralNetworksDevice_getName" => fn(P, *mut *const c_char) -> i32;
        device_type: "ANeuralNetworksDevice_getType" => fn(P, *mut i32) -> i32;
        device_version: "ANeuralNetworksDevice_getVersion" => fn(P, *mut *const c_char) -> i32;
        device_level: "ANeuralNetworksDevice_getFeatureLevel" => fn(P, *mut i64) -> i32;
        model_create: "ANeuralNetworksModel_create" => fn(*mut P) -> i32;
        model_free: "ANeuralNetworksModel_free" => fn(P) -> ();
        model_finish: "ANeuralNetworksModel_finish" => fn(P) -> i32;
        add_operand: "ANeuralNetworksModel_addOperand" => fn(P, *const OperandType) -> i32;
        set_value: "ANeuralNetworksModel_setOperandValue" => fn(P, i32, *const c_void, usize) -> i32;
        set_per_channel: "ANeuralNetworksModel_setOperandSymmPerChannelQuantParams" => fn(P, i32, *const PerChannel) -> i32;
        add_operation: "ANeuralNetworksModel_addOperation" => fn(P, i32, u32, *const u32, u32, *const u32) -> i32;
        identify: "ANeuralNetworksModel_identifyInputsAndOutputs" => fn(P, u32, *const u32, u32, *const u32) -> i32;
        relax: "ANeuralNetworksModel_relaxComputationFloat32toFloat16" => fn(P, bool) -> i32;
        supported: "ANeuralNetworksModel_getSupportedOperationsForDevices" => fn(P, *const P, u32, *mut bool) -> i32;
        compile_for: "ANeuralNetworksCompilation_createForDevices" => fn(P, *const P, u32, *mut P) -> i32;
        set_preference: "ANeuralNetworksCompilation_setPreference" => fn(P, i32) -> i32;
        compile_finish: "ANeuralNetworksCompilation_finish" => fn(P) -> i32;
        compile_free: "ANeuralNetworksCompilation_free" => fn(P) -> ();
        exec_create: "ANeuralNetworksExecution_create" => fn(P, *mut P) -> i32;
        exec_free: "ANeuralNetworksExecution_free" => fn(P) -> ();
        set_input: "ANeuralNetworksExecution_setInput" => fn(P, i32, *const OperandType, *const c_void, usize) -> i32;
        set_output: "ANeuralNetworksExecution_setOutput" => fn(P, i32, *const OperandType, *mut c_void, usize) -> i32;
        compute: "ANeuralNetworksExecution_compute" => fn(P) -> i32;
        set_caching: "ANeuralNetworksCompilation_setCaching" => fn(P, *const c_char, *const u8) -> i32;
    }
}

// operand types and operations (NeuralNetworksTypes.h)
pub(crate) const T_INT32: i32 = 1;
pub(crate) const T_FLOAT32: i32 = 0;
pub(crate) const T_BOOL: i32 = 6;
pub(crate) const T_FLOAT16: i32 = 10;
pub(crate) const TT_F32: i32 = 3;
pub(crate) const TT_I32: i32 = 4;
pub(crate) const TT_F16: i32 = 8;
pub(crate) const TT_Q8_PER_CHANNEL: i32 = 11;
pub(crate) const TT_Q8S: i32 = 14;

pub(crate) const OP_ADD: i32 = 0;
pub(crate) const OP_CONCATENATION: i32 = 2;
pub(crate) const OP_CONV_2D: i32 = 3;
pub(crate) const OP_FC: i32 = 9;
pub(crate) const OP_LOGISTIC: i32 = 14;
pub(crate) const OP_MUL: i32 = 18;
pub(crate) const OP_RESHAPE: i32 = 22;
pub(crate) const OP_SOFTMAX: i32 = 25;
pub(crate) const OP_TANH: i32 = 28;
pub(crate) const OP_DIV: i32 = 30;
pub(crate) const OP_MEAN: i32 = 31;
pub(crate) const OP_SUB: i32 = 36;
pub(crate) const OP_TRANSPOSE: i32 = 37;
pub(crate) const OP_RSQRT: i32 = 83;
pub(crate) const OP_BATCH_MATMUL: i32 = 102;

/// magi.196: NNAPI loaded once for the process (None when the phone has none)
#[cfg(any(target_os = "android", nnapi_check))]
pub(crate) fn api() -> Option<&'static ffi::Api> {
    static API: std::sync::OnceLock<Option<ffi::Api>> = std::sync::OnceLock::new();
    API.get_or_init(|| ffi::Api::load().ok()).as_ref()
}

/// Lines to the file (flushed at once) and to logcat (tag "npu").
struct Out {
    file: Option<std::fs::File>,
    lines: Vec<String>,
}

impl Out {
    fn line(&mut self, s: String) {
        crate::log::info("npu", &s);
        if let Some(f) = self.file.as_mut() {
            let _ = writeln!(f, "{s}");
            let _ = f.flush();
            let _ = f.sync_data();
        }
        self.lines.push(s);
    }
}

/// Runs the probe; every line also goes to `out_path` (when given) as soon as it is known. Returns all lines.
pub fn probe(out_path: Option<&str>, start_step: usize) -> String {
    let file = out_path.and_then(|p| std::fs::File::create(p).ok());
    let mut out = Out { file, lines: Vec::new() };
    out.line(format!("npu probe start (from step {start_step})"));
    #[cfg(any(target_os = "android", nnapi_check))]
    imp::run(&mut out, start_step);
    #[cfg(not(any(target_os = "android", nnapi_check)))]
    out.line("npu probe: not Android".into());
    out.line("npu probe end".into());
    out.lines.join("\n")
}

/// fc1 of the encoder: rows x inner -> outs, the exact product on the first `check` rows (f64 sums)
fn reference_fc(x: &[f32], w: &[f32], b: &[f32], inner: usize, outs: usize, check: usize) -> Vec<f32> {
    let mut r = vec![0f32; check * outs];
    for i in 0..check {
        for o in 0..outs {
            let mut s = b[o] as f64;
            for k in 0..inner {
                s += x[i * inner + k] as f64 * w[o * inner + k] as f64;
            }
            r[i * outs + o] = s as f32;
        }
    }
    r
}

/// deterministic values in [-a, a) (xorshift), so every run and device sees the same data
fn values(n: usize, seed: u64, a: f32) -> Vec<f32> {
    let mut s = seed | 1;
    (0..n)
        .map(|_| {
            s ^= s << 13;
            s ^= s >> 7;
            s ^= s << 17;
            ((s >> 40) as f32 / (1u64 << 24) as f32 * 2.0 - 1.0) * a
        })
        .collect()
}

pub(crate) fn f16_bits(v: f32) -> u16 {
    // round to nearest even, subnormals included (desk check magi.196: LayerNorm's eps is one); NaN stays NaN
    let x = v.to_bits();
    let sign = ((x >> 16) & 0x8000) as u16;
    let e32 = ((x >> 23) & 0xff) as i32;
    let man = x & 0x7f_ffff;
    if e32 == 0xff {
        return sign | 0x7c00 | if man != 0 { 0x200 } else { 0 };
    }
    let exp = e32 - 127 + 15;
    if exp >= 31 {
        return sign | 0x7c00;
    }
    if exp <= 0 {
        if exp < -10 {
            return sign;
        }
        // subnormal: the implicit 1 joins the mantissa, shifted right by 14 - exp in all
        let m = man | 0x80_0000;
        let shift = (14 - exp) as u32;
        let mut h = m >> shift;
        let rest = m & ((1 << shift) - 1);
        let halfway = 1 << (shift - 1);
        if rest > halfway || (rest == halfway && (h & 1) == 1) {
            h += 1;
        }
        return sign | h as u16;
    }
    let mut h = ((exp as u32) << 10) | (man >> 13);
    let rest = man & 0x1fff;
    if rest > 0x1000 || (rest == 0x1000 && (h & 1) == 1) {
        h += 1;
    }
    sign | h as u16
}

pub(crate) fn f16_value(h: u16) -> f32 {
    let sign = if h & 0x8000 != 0 { -1.0 } else { 1.0 };
    let exp = ((h >> 10) & 0x1f) as i32;
    let man = (h & 0x3ff) as f32;
    if exp == 0 {
        return sign * man * 2f32.powi(-24);
    }
    if exp == 31 {
        return sign * f32::INFINITY;
    }
    sign * (1.0 + man / 1024.0) * 2f32.powi(exp - 15)
}

#[cfg(any(target_os = "android", nnapi_check))]
pub(crate) mod imp {
    use super::ffi::{Api, OperandType, PerChannel, P};
    use super::*;
    use std::ffi::CStr;
    use std::time::Instant;

    pub(crate) struct Dev {
        pub(crate) h: P,
        pub(crate) name: String,
        pub(crate) ty: i32,
    }

    /// One model; the constant buffers live as long as it does (NNAPI keeps pointers to values over 128 bytes).
    pub(crate) struct Model<'a> {
        api: &'a Api,
        pub(crate) m: P,
        n: u32,
        keep: Vec<Vec<u8>>,
        pub(crate) ops: usize,
    }

    impl<'a> Model<'a> {
        pub(crate) fn new(api: &'a Api) -> Result<Model<'a>, String> {
            let mut m: P = std::ptr::null_mut();
            let rc = unsafe { (api.model_create)(&mut m) };
            if rc != 0 { return Err(format!("Model_create {rc}")); }
            Ok(Model { api, m, n: 0, keep: Vec::new(), ops: 0 })
        }
        pub(crate) fn operand(&mut self, ty: i32, dims: &[u32], scale: f32, zp: i32) -> Result<u32, String> {
            let t = OperandType { ty, dim_count: dims.len() as u32, dims: if dims.is_empty() { std::ptr::null() } else { dims.as_ptr() }, scale, zero_point: zp };
            let rc = unsafe { (self.api.add_operand)(self.m, &t) };
            if rc != 0 { return Err(format!("addOperand type {ty} {rc}")); }
            self.n += 1;
            Ok(self.n - 1)
        }
        pub(crate) fn tensor(&mut self, ty: i32, dims: &[u32]) -> Result<u32, String> { self.operand(ty, dims, 0.0, 0) }
        pub(crate) fn constant(&mut self, ty: i32, dims: &[u32], scale: f32, bytes: Vec<u8>) -> Result<u32, String> {
            let i = self.operand(ty, dims, scale, 0)?;
            let rc = unsafe { (self.api.set_value)(self.m, i as i32, bytes.as_ptr() as *const _, bytes.len()) };
            if rc != 0 { return Err(format!("setOperandValue {rc}")); }
            self.keep.push(bytes);
            Ok(i)
        }
        pub(crate) fn f32s(&mut self, dims: &[u32], v: &[f32]) -> Result<u32, String> {
            self.constant(TT_F32, dims, 0.0, v.iter().flat_map(|x| x.to_le_bytes()).collect())
        }
        pub(crate) fn f16s(&mut self, dims: &[u32], v: &[f32]) -> Result<u32, String> {
            self.constant(TT_F16, dims, 0.0, v.iter().flat_map(|x| f16_bits(*x).to_le_bytes()).collect())
        }
        pub(crate) fn i32s(&mut self, dims: &[u32], v: &[i32]) -> Result<u32, String> {
            self.constant(TT_I32, dims, 0.0, v.iter().flat_map(|x| x.to_le_bytes()).collect())
        }
        pub(crate) fn int(&mut self, v: i32) -> Result<u32, String> { self.constant(T_INT32, &[], 0.0, v.to_le_bytes().to_vec()) }
        pub(crate) fn float(&mut self, v: f32) -> Result<u32, String> { self.constant(T_FLOAT32, &[], 0.0, v.to_le_bytes().to_vec()) }
        pub(crate) fn half(&mut self, v: f32) -> Result<u32, String> { self.constant(T_FLOAT16, &[], 0.0, f16_bits(v).to_le_bytes().to_vec()) }
        pub(crate) fn boolean(&mut self, v: bool) -> Result<u32, String> { self.constant(T_BOOL, &[], 0.0, vec![v as u8]) }
        pub(crate) fn op(&mut self, ty: i32, ins: &[u32], outs: &[u32]) -> Result<(), String> {
            let rc = unsafe { (self.api.add_operation)(self.m, ty, ins.len() as u32, ins.as_ptr(), outs.len() as u32, outs.as_ptr()) };
            if rc != 0 { return Err(format!("addOperation {ty} {rc}")); }
            self.ops += 1;
            Ok(())
        }
        /// magi.208: per-output-channel scales of a TENSOR_QUANT8_SYMM_PER_CHANNEL constant (kept with the model)
        pub(crate) fn per_channel(&mut self, id: u32, dim: u32, scales: Vec<f32>) -> Result<(), String> {
            let pc = PerChannel { channel_dim: dim, scale_count: scales.len() as u32, scales: scales.as_ptr() };
            let rc = unsafe { (self.api.set_per_channel)(self.m, id as i32, &pc) };
            if rc != 0 { return Err(format!("per-channel params {rc}")); }
            self.keep.push(scales.iter().flat_map(|v| v.to_le_bytes()).collect());
            Ok(())
        }
        pub(crate) fn finish(&mut self, ins: &[u32], outs: &[u32], relax: bool) -> Result<(), String> {
            unsafe {
                let rc = (self.api.identify)(self.m, ins.len() as u32, ins.as_ptr(), outs.len() as u32, outs.as_ptr());
                if rc != 0 { return Err(format!("identifyInputsAndOutputs {rc}")); }
                if relax { (self.api.relax)(self.m, true); }
                let rc = (self.api.model_finish)(self.m);
                if rc != 0 { return Err(format!("Model_finish {rc}")); }
            }
            Ok(())
        }
        /// for each device: every operation of the model is supported
        pub(crate) fn supported_on(&self, d: &Dev) -> Result<bool, String> {
            let mut ok = vec![false; self.ops];
            let rc = unsafe { (self.api.supported)(self.m, &d.h, 1, ok.as_mut_ptr()) };
            if rc != 0 { return Err(format!("rc {rc}")); }
            Ok(ok.iter().all(|&b| b))
        }
    }

    impl Drop for Model<'_> {
        fn drop(&mut self) { unsafe { (self.api.model_free)(self.m) } }
    }

    pub(crate) struct Compiled<'a> {
        api: &'a Api,
        pub(crate) c: P,
    }

    impl Drop for Compiled<'_> {
        fn drop(&mut self) { unsafe { (self.api.compile_free)(self.c) } }
    }

    pub(crate) fn compile<'a>(api: &'a Api, m: &Model, d: &Dev) -> Result<Compiled<'a>, String> {
        compile_on(api, m, &[d], None)
    }

    /// on one or more devices (NNAPI splits the graph between them), with the compilation cache when given
    pub(crate) fn compile_on<'a>(api: &'a Api, m: &Model, ds: &[&Dev], cache: Option<(&std::ffi::CStr, &[u8; 32])>) -> Result<Compiled<'a>, String> {
        let mut c: P = std::ptr::null_mut();
        let hs: Vec<P> = ds.iter().map(|d| d.h).collect();
        unsafe {
            let rc = (api.compile_for)(m.m, hs.as_ptr(), hs.len() as u32, &mut c);
            if rc != 0 { return Err(format!("createForDevices {rc}")); }
            let comp = Compiled { api, c };
            (api.set_preference)(c, 2 /* SUSTAINED_SPEED */);
            if let Some((dir, token)) = cache { (api.set_caching)(c, dir.as_ptr(), token.as_ptr()); }
            let rc = (api.compile_finish)(c);
            if rc != 0 { return Err(format!("Compilation_finish {rc}")); }
            Ok(comp)
        }
    }

    pub(crate) fn execute(api: &Api, c: &Compiled, inputs: &[&[u8]], output: &mut [u8]) -> Result<(), String> {
        execute_into(api, c, inputs, &mut [output])
    }

    /// magi.208: a model with several outputs, in the order given to finish
    pub(crate) fn execute_into(api: &Api, c: &Compiled, inputs: &[&[u8]], outputs: &mut [&mut [u8]]) -> Result<(), String> {
        unsafe {
            let mut e: P = std::ptr::null_mut();
            let rc = (api.exec_create)(c.c, &mut e);
            if rc != 0 { return Err(format!("Execution_create {rc}")); }
            let mut res = Ok(());
            for (i, b) in inputs.iter().enumerate() {
                let rc = (api.set_input)(e, i as i32, std::ptr::null(), b.as_ptr() as *const _, b.len());
                if rc != 0 { res = Err(format!("setInput {i} {rc}")); }
            }
            for (i, o) in outputs.iter_mut().enumerate() {
                if res.is_err() { break; }
                let rc = (api.set_output)(e, i as i32, std::ptr::null(), o.as_mut_ptr() as *mut _, o.len());
                if rc != 0 { res = Err(format!("setOutput {i} {rc}")); }
            }
            if res.is_ok() {
                let rc = (api.compute)(e);
                if rc != 0 { res = Err(format!("compute {rc}")); }
            }
            (api.exec_free)(e);
            res
        }
    }

    /// the NNAPI devices, quietly
    pub(crate) fn list_devices(api: &Api) -> Vec<Dev> {
        let mut n = 0u32;
        unsafe { (api.device_count)(&mut n) };
        let mut v = Vec::new();
        for i in 0..n {
            let mut h: P = std::ptr::null_mut();
            if unsafe { (api.get_device)(i, &mut h) } != 0 { continue; }
            let (mut name, mut ty) = (std::ptr::null(), 0i32);
            unsafe { (api.device_name)(h, &mut name); (api.device_type)(h, &mut ty); }
            let name = if name.is_null() { "?".to_string() } else { unsafe { CStr::from_ptr(name) }.to_string_lossy().into_owned() };
            v.push(Dev { h, name, ty });
        }
        v
    }

    fn devices(api: &Api, out: &mut Out) -> Vec<Dev> {
        let mut n = 0u32;
        unsafe { (api.device_count)(&mut n) };
        let mut v = Vec::new();
        for i in 0..n {
            let mut h: P = std::ptr::null_mut();
            if unsafe { (api.get_device)(i, &mut h) } != 0 { continue; }
            let (mut name, mut ver) = (std::ptr::null(), std::ptr::null());
            let (mut ty, mut level) = (0i32, 0i64);
            unsafe {
                (api.device_name)(h, &mut name);
                (api.device_version)(h, &mut ver);
                (api.device_type)(h, &mut ty);
                (api.device_level)(h, &mut level);
            }
            let s = |p: *const std::ffi::c_char| if p.is_null() { "?".to_string() } else { unsafe { CStr::from_ptr(p) }.to_string_lossy().into_owned() };
            let name = s(name);
            let kind = match ty { 2 => "CPU", 3 => "GPU", 4 => "ACCELERATOR", 1 => "OTHER", _ => "UNKNOWN" };
            out.line(format!("npu device {i}: {name} type={kind} version={} featureLevel={level}", s(ver)));
            v.push(Dev { h, name, ty });
        }
        if v.is_empty() { out.line("npu: no NNAPI device".into()); }
        v
    }

    #[derive(Clone, Copy)]
    enum Kind { F32Relaxed, F16, Int8 }

    impl Kind {
        fn name(self) -> &'static str { match self { Kind::F32Relaxed => "f32relaxed", Kind::F16 => "f16", Kind::Int8 => "int8" } }
    }

    /// a one-operation model of `op` on small shapes, `kind` types; None when the kind has no form of the op
    fn tiny<'a>(api: &'a Api, op: i32, kind: Kind) -> Result<Option<Model<'a>>, String> {
        let mut m = Model::new(api)?;
        let tt = match kind { Kind::F32Relaxed => TT_F32, Kind::F16 => TT_F16, Kind::Int8 => TT_Q8S };
        let act = |m: &mut Model| m.int(0);
        let x = if let Kind::Int8 = kind { m.operand(tt, &[4, 8], 0.05, 0)? } else { m.tensor(tt, &[4, 8])? };
        let y_like = |m: &mut Model, dims: &[u32]| if let Kind::Int8 = kind { m.operand(tt, dims, 0.05, 0) } else { m.tensor(tt, dims) };
        match op {
            OP_FC => {
                let (w, b) = match kind {
                    Kind::F32Relaxed => (m.f32s(&[16, 8], &values(128, 1, 0.5))?, m.f32s(&[16], &values(16, 2, 0.1))?),
                    Kind::F16 => (m.f16s(&[16, 8], &values(128, 1, 0.5))?, m.f16s(&[16], &values(16, 2, 0.1))?),
                    Kind::Int8 => (m.constant(TT_Q8S, &[16, 8], 0.01, vec![1u8; 128])?, m.constant(TT_I32, &[16], 0.0005, vec![0u8; 64])?),
                };
                let a = act(&mut m)?;
                let y = y_like(&mut m, &[4, 16])?;
                m.op(op, &[x, w, b, a], &[y])?;
                m.finish(&[x], &[y], matches!(kind, Kind::F32Relaxed))?;
            }
            OP_BATCH_MATMUL => {
                let r = y_like(&mut m, &[8, 4])?;
                let (fx, fy) = (m.boolean(false)?, m.boolean(false)?);
                let y = y_like(&mut m, &[4, 4])?;
                m.op(op, &[x, r, fx, fy], &[y])?;
                m.finish(&[x, r], &[y], matches!(kind, Kind::F32Relaxed))?;
            }
            OP_ADD | OP_MUL | OP_SUB | OP_DIV => {
                if matches!(kind, Kind::Int8) && op == OP_DIV { return Ok(None); }
                let r = y_like(&mut m, &[4, 8])?;
                let a = act(&mut m)?;
                let y = y_like(&mut m, &[4, 8])?;
                m.op(op, &[x, r, a], &[y])?;
                m.finish(&[x, r], &[y], matches!(kind, Kind::F32Relaxed))?;
            }
            OP_SOFTMAX => {
                let beta = match kind { Kind::F16 => m.half(1.0)?, _ => m.float(1.0)? };
                let y = if let Kind::Int8 = kind { m.operand(tt, &[4, 8], 1.0 / 256.0, -128)? } else { m.tensor(tt, &[4, 8])? };
                m.op(op, &[x, beta], &[y])?;
                m.finish(&[x], &[y], matches!(kind, Kind::F32Relaxed))?;
            }
            OP_MEAN => {
                let axes = m.i32s(&[1], &[1])?;
                let keep = m.int(1)?;
                let y = y_like(&mut m, &[4, 1])?;
                m.op(op, &[x, axes, keep], &[y])?;
                m.finish(&[x], &[y], matches!(kind, Kind::F32Relaxed))?;
            }
            OP_RSQRT | OP_TANH | OP_LOGISTIC => {
                let y = match (kind, op) {
                    (Kind::Int8, OP_TANH) => m.operand(tt, &[4, 8], 1.0 / 128.0, 0)?,
                    (Kind::Int8, OP_LOGISTIC) => m.operand(tt, &[4, 8], 1.0 / 256.0, -128)?,
                    _ => y_like(&mut m, &[4, 8])?,
                };
                m.op(op, &[x], &[y])?;
                m.finish(&[x], &[y], matches!(kind, Kind::F32Relaxed))?;
            }
            OP_TRANSPOSE => {
                let perm = m.i32s(&[2], &[1, 0])?;
                let y = y_like(&mut m, &[8, 4])?;
                m.op(op, &[x, perm], &[y])?;
                m.finish(&[x], &[y], matches!(kind, Kind::F32Relaxed))?;
            }
            OP_RESHAPE => {
                let shape = m.i32s(&[3], &[4, 2, 4])?;
                let y = y_like(&mut m, &[4, 2, 4])?;
                m.op(op, &[x, shape], &[y])?;
                m.finish(&[x], &[y], matches!(kind, Kind::F32Relaxed))?;
            }
            _ => return Ok(None),
        }
        Ok(Some(m))
    }

    /// support of the operations the Whisper encoder needs, per device and type
    fn support_table(api: &Api, devs: &[Dev], out: &mut Out) {
        let ops = [
            (OP_FC, "FULLY_CONNECTED"), (OP_BATCH_MATMUL, "BATCH_MATMUL"), (OP_SOFTMAX, "SOFTMAX"), (OP_ADD, "ADD"),
            (OP_MUL, "MUL"), (OP_SUB, "SUB"), (OP_DIV, "DIV"), (OP_MEAN, "MEAN"), (OP_RSQRT, "RSQRT"), (OP_TANH, "TANH"),
            (OP_LOGISTIC, "LOGISTIC"), (OP_TRANSPOSE, "TRANSPOSE"), (OP_RESHAPE, "RESHAPE"),
        ];
        for kind in [Kind::F32Relaxed, Kind::F16, Kind::Int8] {
            for (op, name) in ops {
                let line = match tiny(api, op, kind) {
                    Ok(Some(m)) => devs.iter().map(|d| format!("{}={}", d.name, match m.supported_on(d) { Ok(true) => "yes".to_string(), Ok(false) => "no".to_string(), Err(e) => e })).collect::<Vec<_>>().join(" "),
                    Ok(None) => continue,
                    Err(e) => format!("model not built: {e}"),
                };
                out.line(format!("npu op {} {name}: {line}", kind.name()));
            }
        }
    }

    /// magi.195: float16 limits on each device, before anything is built on them. Reported: an fp16 path underflowed
    /// in a pooling head on every accelerator of a Pixel 9 Pro, and its Edge TPU returned NaN for POW with a
    /// fractional exponent. Whisper's residual stream reaches hundreds, so LayerNorm's x*x (300^2 = 90000) is past
    /// float16's largest value (65504): this shows whether a device computes it in float16 (inf / clipped) or wider.
    fn numerics(api: &Api, devs: &[Dev], out: &mut Out) {
        let xs = [300.0f32, 0.001, 3.0, 255.0];
        let cases: [(&str, i32, [f32; 4]); 2] = [
            ("x*x", OP_MUL, [90000.0, 1e-6, 9.0, 65025.0]),
            ("rsqrt", OP_RSQRT, [1.0 / 300f32.sqrt(), 1.0 / 0.001f32.sqrt(), 1.0 / 3f32.sqrt(), 1.0 / 255f32.sqrt()]),
        ];
        let bytes: Vec<u8> = xs.iter().flat_map(|v| v.to_le_bytes()).collect();
        for (name, op, want) in cases {
            for d in devs {
                let res = (|| -> Result<String, String> {
                    let mut m = Model::new(api)?;
                    let x = m.tensor(TT_F32, &[4])?;
                    let y = m.tensor(TT_F32, &[4])?;
                    if op == OP_MUL {
                        let a = m.int(0)?;
                        m.op(op, &[x, x, a], &[y])?;
                    } else {
                        m.op(op, &[x], &[y])?;
                    }
                    m.finish(&[x], &[y], true)?;
                    if !m.supported_on(d)? { return Ok("not supported".into()); }
                    let c = compile(api, &m, d)?;
                    let mut o = vec![0u8; 16];
                    execute(api, &c, &[&bytes], &mut o)?;
                    let got: Vec<f32> = o.chunks(4).map(|b| f32::from_le_bytes([b[0], b[1], b[2], b[3]])).collect();
                    let worst = got.iter().zip(want.iter()).map(|(g, w)| if g.is_finite() { ((g - w) / w).abs() } else { f32::INFINITY }).fold(0f32, f32::max);
                    Ok(format!("{got:?} (worst relative error {worst:.2e})"))
                })();
                out.line(format!("npu numerics {name} f32relaxed {}: {}", d.name, res.unwrap_or_else(|e| format!("failed: {e}"))));
            }
        }
    }

    const T: usize = 1500;
    const D: usize = 768;
    const F: usize = 3072;
    const CHECK: usize = 16;

    /// fc1 of the encoder (1500 x 768 -> 3072) on one device: as FULLY_CONNECTED in `kind`, or as a 1x1 CONV_2D with
    /// int8 per-channel weights (the form NPUs usually run fastest)
    fn bench(api: &Api, d: &Dev, kind: Kind, conv: bool, t: usize, x: &[f32], w: &[f32], b: &[f32], reference: &[f32], out: &mut Out) {
        let x = &x[..t * D];
        let label = format!("npu fc1 {t}x{D}->{F} {} {}{}", d.name, kind.name(), if conv { " conv1x1-perchannel" } else { "" });
        let res = (|| -> Result<String, String> {
            let mut m = Model::new(api)?;
            // int8: activations symmetric per tensor, weights per output channel (conv) or per tensor (FC)
            let xs = x.iter().fold(0f32, |a, v| a.max(v.abs())) / 127.0;
            let input_bytes: Vec<u8>;
            let out_scale = 0.05f32;
            let (xin, y, elem) = match kind {
                Kind::F32Relaxed | Kind::F16 => {
                    let tt = if let Kind::F16 = kind { TT_F16 } else { TT_F32 };
                    let xi = m.tensor(tt, &[t as u32, D as u32])?;
                    let (wi, bi) = if let Kind::F16 = kind { (m.f16s(&[F as u32, D as u32], w)?, m.f16s(&[F as u32], b)?) } else { (m.f32s(&[F as u32, D as u32], w)?, m.f32s(&[F as u32], b)?) };
                    let a = m.int(0)?;
                    let y = m.tensor(tt, &[t as u32, F as u32])?;
                    m.op(OP_FC, &[xi, wi, bi, a], &[y])?;
                    input_bytes = if let Kind::F16 = kind { x.iter().flat_map(|v| f16_bits(*v).to_le_bytes()).collect() } else { x.iter().flat_map(|v| v.to_le_bytes()).collect() };
                    (xi, y, if let Kind::F16 = kind { 2 } else { 4 })
                }
                Kind::Int8 => {
                    let xq: Vec<u8> = x.iter().map(|v| ((v / xs).round().clamp(-127.0, 127.0) as i8) as u8).collect();
                    input_bytes = xq;
                    if conv {
                        let xi = m.operand(TT_Q8S, &[1, 1, t as u32, D as u32], xs, 0)?;
                        let mut scales = vec![0f32; F];
                        let mut wq = vec![0u8; F * D];
                        for o in 0..F {
                            let s = w[o * D..(o + 1) * D].iter().fold(0f32, |a, v| a.max(v.abs())).max(1e-8) / 127.0;
                            scales[o] = s;
                            for k in 0..D { wq[o * D + k] = ((w[o * D + k] / s).round().clamp(-127.0, 127.0) as i8) as u8; }
                        }
                        let wi = m.constant(TT_Q8_PER_CHANNEL, &[F as u32, 1, 1, D as u32], 0.0, wq)?;
                        let pc = PerChannel { channel_dim: 0, scale_count: F as u32, scales: scales.as_ptr() };
                        let rc = unsafe { (api.set_per_channel)(m.m, wi as i32, &pc) };
                        if rc != 0 { return Err(format!("per-channel params {rc}")); }
                        let bq: Vec<u8> = (0..F).flat_map(|o| ((b[o] / (xs * scales[o])).round() as i32).to_le_bytes()).collect();
                        let bi = m.constant(TT_I32, &[F as u32], 0.0, bq)?;
                        let mut ins = vec![xi, wi, bi];
                        for v in [0, 0, 0, 0, 1, 1, 0] { ins.push(m.int(v)?); }   //pads l r t b, strides w h, activation
                        let y = m.operand(TT_Q8S, &[1, 1, t as u32, F as u32], out_scale, 0)?;
                        m.op(OP_CONV_2D, &ins, &[y])?;
                        (xi, y, 1)
                    } else {
                        let xi = m.operand(TT_Q8S, &[t as u32, D as u32], xs, 0)?;
                        let ws = w.iter().fold(0f32, |a, v| a.max(v.abs())) / 127.0;
                        let wq: Vec<u8> = w.iter().map(|v| ((v / ws).round().clamp(-127.0, 127.0) as i8) as u8).collect();
                        let wi = m.constant(TT_Q8S, &[F as u32, D as u32], ws, wq)?;
                        let bq: Vec<u8> = b.iter().flat_map(|v| ((v / (xs * ws)).round() as i32).to_le_bytes()).collect();
                        let bi = m.constant(TT_I32, &[F as u32], xs * ws, bq)?;
                        let a = m.int(0)?;
                        let y = m.operand(TT_Q8S, &[t as u32, F as u32], out_scale, 0)?;
                        m.op(OP_FC, &[xi, wi, bi, a], &[y])?;
                        (xi, y, 1)
                    }
                }
            };
            m.finish(&[xin], &[y], matches!(kind, Kind::F32Relaxed))?;
            if !m.supported_on(d)? { return Ok("not supported".into()); }
            let t0 = Instant::now();
            let c = compile(api, &m, d)?;
            let compile_ms = t0.elapsed().as_secs_f64() * 1e3;
            let mut y_bytes = vec![0u8; t * F * elem];
            let mut best = f64::MAX;
            let mut first = 0.0;
            for i in 0..4 {
                let t = Instant::now();
                execute(api, &c, &[&input_bytes], &mut y_bytes)?;
                let ms = t.elapsed().as_secs_f64() * 1e3;
                if i == 0 { first = ms; } else { best = best.min(ms); }
            }
            let value = |i: usize| -> f32 {
                match kind {
                    Kind::F32Relaxed => f32::from_le_bytes([y_bytes[4 * i], y_bytes[4 * i + 1], y_bytes[4 * i + 2], y_bytes[4 * i + 3]]),
                    Kind::F16 => f16_value(u16::from_le_bytes([y_bytes[2 * i], y_bytes[2 * i + 1]])),
                    Kind::Int8 => (y_bytes[i] as i8) as f32 * out_scale,
                }
            };
            let (mut max_err, mut max_ref) = (0f32, 0f32);
            for i in 0..CHECK * F {
                max_err = max_err.max((value(i) - reference[i]).abs());
                max_ref = max_ref.max(reference[i].abs());
            }
            let gflops = 2.0 * (t * D * F) as f64 / (best * 1e-3) / 1e9;
            Ok(format!("compile {compile_ms:.0} ms, first run {first:.1} ms, best {best:.1} ms ({gflops:.0} GFLOP/s), max error {max_err:.4} of {max_ref:.2}"))
        })();
        out.line(format!("{label}: {}", res.unwrap_or_else(|e| format!("failed: {e}"))));
    }

    pub(super) fn run(out: &mut Out, start_step: usize) {
        let api = match Api::load() {
            Ok(a) => a,
            Err(e) => { out.line(format!("npu: NNAPI unavailable: {e}")); return; }
        };
        let devs = devices(&api, out);
        if devs.is_empty() { return; }
        support_table(&api, &devs, out);
        numerics(&api, &devs, out);
        // fc1 on every device but NNAPI's own reference CPU (slow by design; the app's CPU path is the comparison:
        // its "Encoder done in" lines)
        let x = values(T * D, 11, 1.0);
        let w = values(F * D, 12, 0.08);
        let b = values(F, 13, 0.1);
        let reference = reference_fc(&x, &w, &b, D, F, CHECK);
        out.line(format!("npu fc1 reference: {CHECK} rows, CPU exact"));
        // magi.194: numbered steps, the small size first (Tensor drivers have crashed on large shapes only, e.g.
        // Stable Diffusion on Pixel 7 at 512x512 but not 384x512); "step k" is written before step k runs, so a crash
        // names its step and the next run (start_step) goes on after it
        let mut step = 0usize;
        for d in devs.iter().filter(|d| !(d.ty == 2 && d.name == "nnapi-reference")) {
            // magi.210: no 1,500-row steps any more: the float ones crash the Edge TPU driver (logs magi.208, steps 4
            // and 5), and the probe starts again at every version, so each update crashed once or twice. 500 rows
            // (the app's Japanese input, the stage-1 graph) in int8 only: float does not compile on the device at all
            for t in [256usize, 500] {
                for (kind, conv) in [(Kind::F32Relaxed, false), (Kind::F16, false), (Kind::Int8, false), (Kind::Int8, true)] {
                    if t > 256 && !matches!(kind, Kind::Int8) { continue; }
                    let k = step;
                    step += 1;
                    if k < start_step { continue; }
                    out.line(format!("npu step {k}: {} {t} rows {}{}", d.name, kind.name(), if conv { " conv" } else { "" }));
                    bench(&api, d, kind, conv, t, &x, &w, &b, &reference, out);
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn f16_round_trip() {
        for v in [0.0f32, 1.0, -2.5, 0.333, 1000.0, -0.0001] {
            let back = f16_value(f16_bits(v));
            assert!((back - v).abs() <= v.abs() * 1e-3 + 1e-4, "{v} -> {back}");
        }
        assert_eq!(f16_bits(1.0), 0x3c00);
        // subnormals (desk check magi.196) and the edges
        assert_eq!(f16_bits(5.960464477539063e-8), 0x0001);   // the smallest
        assert_eq!(f16_bits(6.0e-8), 0x0001);
        assert_eq!(f16_bits(2.0e-8), 0x0000);                  // below half of the smallest
        assert_eq!(f16_bits(6.097555160522461e-5), 0x03ff);   // the largest subnormal
        assert_eq!(f16_bits(6.103515625e-5), 0x0400);         // the smallest normal
        assert_eq!(f16_bits(65504.0), 0x7bff);
        assert_eq!(f16_bits(1.0e6), 0x7c00);
        assert!(f16_value(f16_bits(f32::NAN)).is_nan() || !f16_value(f16_bits(f32::NAN)).is_finite());
        for h in 1u16..0x400 { assert_eq!(f16_bits(f16_value(h)), h, "subnormal {h:#x}"); }
        assert_eq!(f16_bits(-2.0), 0xc000);
    }

    #[test]
    fn probe_runs_off_android() {
        let s = probe(None, 0);
        assert!(s.contains("npu probe start") && s.contains("npu probe end"));
    }

    #[test]
    fn reference_fc_small() {
        let x = [1.0f32, 2.0, 3.0, 4.0];
        let w = [1.0f32, 0.0, 0.0, 1.0];
        let b = [0.5f32, -0.5];
        assert_eq!(reference_fc(&x, &w, &b, 2, 2, 2), vec![1.5, 1.5, 3.5, 3.5]);
    }
}
