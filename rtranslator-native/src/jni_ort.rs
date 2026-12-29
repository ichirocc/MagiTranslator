//! JNI backend of the drop-in `ai.onnxruntime` Java package (java/ai/onnxruntime):
//! sessions run on the pure-Rust ONNX interpreter instead of ONNX Runtime.
//!
//! Tensors cross the boundary as (dtype code, shape, little-endian bytes);
//! string tensors as Java String[] created with NewStringUTF, exactly as
//! onnxruntime's Java binding does (so strings stop at the first NUL byte).

use jni::objects::{JByteArray, JClass, JLongArray, JObject, JObjectArray, JString};
use jni::sys::{jint, jlong, jobjectArray, jsize};
use jni::JNIEnv;
use std::collections::HashMap;
use std::panic::{catch_unwind, AssertUnwindSafe};

use crate::onnx::tensor::{Data, Tensor};
use crate::onnx::Session;

fn throw(env: &mut JNIEnv, msg: &str) {
    let _ = env.throw_new("ai/onnxruntime/OrtException", msg);
}

fn guard<'l, T>(env: &mut JNIEnv<'l>, default: T, f: impl FnOnce(&mut JNIEnv<'l>) -> Result<T, String>) -> T {
    match catch_unwind(AssertUnwindSafe(|| f(env))) {
        Ok(Ok(v)) => v,
        Ok(Err(e)) => {
            throw(env, &e);
            default
        }
        Err(p) => {
            let msg = p.downcast_ref::<String>().cloned().or_else(|| p.downcast_ref::<&str>().map(|s| s.to_string())).unwrap_or_else(|| "native panic".into());
            throw(env, &msg);
            default
        }
    }
}

const FLOAT: i32 = 1;
const UINT8: i32 = 2;
const INT8: i32 = 3;
const INT32: i32 = 6;
const INT64: i32 = 7;
const STRING: i32 = 8;
const BOOL: i32 = 9;

fn tensor_from_bytes(code: i32, shape: Vec<usize>, b: &[u8]) -> Result<Tensor, String> {
    let n: usize = shape.iter().product();
    let es = match code {
        FLOAT | INT32 => 4,
        INT64 => 8,
        UINT8 | INT8 | BOOL => 1,
        _ => return Err(format!("unsupported input tensor type {code}")),
    };
    if b.len() != n * es {
        return Err(format!("tensor data has {} bytes, shape {:?} needs {}", b.len(), shape, n * es));
    }
    let data = match code {
        FLOAT => Data::F32(b.chunks_exact(4).map(|c| f32::from_le_bytes(c.try_into().unwrap())).collect()),
        INT32 => Data::I32(b.chunks_exact(4).map(|c| i32::from_le_bytes(c.try_into().unwrap())).collect()),
        INT64 => Data::I64(b.chunks_exact(8).map(|c| i64::from_le_bytes(c.try_into().unwrap())).collect()),
        UINT8 => Data::U8(b.to_vec()),
        INT8 => Data::I8(b.iter().map(|&x| x as i8).collect()),
        _ => Data::Bool(b.iter().map(|&x| x != 0).collect()),
    };
    Ok(Tensor { shape, data })
}

fn tensor_bytes_code(t: &Tensor) -> i32 {
    match &t.data {
        Data::F32(_) => FLOAT, Data::I32(_) => INT32, Data::I64(_) => INT64, Data::U8(_) => UINT8,
        Data::I8(_) => INT8, Data::Bool(_) => BOOL, Data::Str(_) => STRING, Data::Packed(..) => unreachable!("packed weights are read by DynamicQuantizeMatMul only"),
    }
}

/// The data of a native tensor (OnnxTensor reading a run's output for the first time).
#[no_mangle]
pub extern "system" fn Java_ai_onnxruntime_OnnxTensor_nativeBytes<'l>(mut env: JNIEnv<'l>, _c: JClass, h: jlong) -> jni::sys::jbyteArray {
    guard(&mut env, std::ptr::null_mut(), |env| {
        let t = crate::handles::get_shared::<Tensor>(h)?;
        let (_, b) = tensor_bytes(&t);
        Ok(env.byte_array_from_slice(&b).map_err(|e| e.to_string())?.into_raw())
    })
}

/// magi.290: index of the largest value in the last row of a float tensor, read in place: a decoder step's
/// logits are not copied into Java (each step made a vocabulary-sized array, the prompt step a prompt x vocabulary one).
/// Same rule as Utils.getIndexOfLargest: the first strictly larger value wins; -1 when not a float tensor.
#[no_mangle]
pub extern "system" fn Java_ai_onnxruntime_OnnxTensor_nativeArgmaxLastRow(mut env: JNIEnv, _c: JClass, h: jlong, row: jint) -> jint {
    guard(&mut env, -1, |_env| {
        let t = crate::handles::get_shared::<Tensor>(h)?;
        Ok(match &t.data {
            Data::F32(v) => argmax_last_row(v, row as usize),
            _ => -1,
        })
    })
}

fn argmax_last_row(v: &[f32], row: usize) -> i32 {
    if row == 0 || v.len() < row { return -1; }
    let r = &v[v.len() - row..];
    let (mut best, mut largest) = (0usize, -f32::MAX);
    for (i, &x) in r.iter().enumerate() {
        if x > largest { best = i; largest = x; }
    }
    best as i32
}

/// Frees a native tensor (OnnxTensor.close or its cleaner).
#[no_mangle]
pub extern "system" fn Java_ai_onnxruntime_OnnxTensor_nativeFree(_env: JNIEnv, _c: JClass, h: jlong) {
    crate::handles::remove(h);
}

fn tensor_bytes(t: &Tensor) -> (i32, Vec<u8>) {
    match &t.data {
        Data::F32(v) => (FLOAT, v.iter().flat_map(|x| x.to_le_bytes()).collect()),
        Data::I32(v) => (INT32, v.iter().flat_map(|x| x.to_le_bytes()).collect()),
        Data::I64(v) => (INT64, v.iter().flat_map(|x| x.to_le_bytes()).collect()),
        Data::U8(v) => (UINT8, v.clone()),
        Data::I8(v) => (INT8, v.iter().map(|&x| x as u8).collect()),
        Data::Bool(v) => (BOOL, v.iter().map(|&x| x as u8).collect()),
        Data::Str(_) => (STRING, vec![]),
        Data::Packed(..) => unreachable!("packed weights are read by DynamicQuantizeMatMul only"),
    }
}

/// NewStringUTF on the raw bytes, as onnxruntime's Java binding does.
fn new_string_utf<'l>(env: &mut JNIEnv<'l>, b: &[u8]) -> Result<JObject<'l>, String> {
    let end = b.iter().position(|&c| c == 0).unwrap_or(b.len());
    let c = std::ffi::CString::new(&b[..end]).unwrap();
    let raw = env.get_raw();
    // SAFETY: `raw` is this thread's live JNIEnv, the function table always has NewStringUTF, and `c` is NUL-terminated
    let s = unsafe { ((**raw).NewStringUTF.unwrap())(raw, c.as_ptr()) };
    if s.is_null() {
        return Err("NewStringUTF failed".into());
    }
    // SAFETY: a non-null local reference just made in this frame
    Ok(unsafe { JObject::from_raw(s) })
}

fn string_array<'l>(env: &mut JNIEnv<'l>, v: &[String]) -> Result<JObjectArray<'l>, String> {
    let a = env.new_object_array(v.len() as jsize, "java/lang/String", JObject::null()).map_err(|e| e.to_string())?;
    for (i, s) in v.iter().enumerate() {
        let js = env.new_string(s).map_err(|e| e.to_string())?;
        env.set_object_array_element(&a, i as jsize, js).map_err(|e| e.to_string())?;
    }
    Ok(a)
}

#[no_mangle]
pub extern "system" fn Java_ai_onnxruntime_OrtSession_nativeLoad(mut env: JNIEnv, _c: JClass, path: JString, opt_level: jni::sys::jint) -> jlong {
    guard(&mut env, 0, |env| {
        let p: String = env.get_string(&path).map_err(|e| e.to_string())?.into();
        let s = std::sync::Arc::new(Session::load_with_level(&p, opt_level)?);
        // the base Whisper's native encoder / cache initializer / decoder are built (weights repacked) on a background
        // thread now instead of during the first recognition (device log magi.50: the first one took 2.1 s, the next
        // ones 0.9 s; the first decoder step 258 ms instead of 15 ms). A run meanwhile waits for the build.
        if crate::whisper_native::is_candidate(&s) {
            let s2 = s.clone();
            let _ = std::thread::Builder::new().name("whisper-prepare".into()).spawn(move || crate::whisper_native::prepare(&s2));
        }
        Ok(crate::handles::insert_arc(s))
    })
}

#[no_mangle]
pub extern "system" fn Java_ai_onnxruntime_OrtSession_nativeClose(_env: JNIEnv, _c: JClass, h: jlong) {
    if h != 0 {
        crate::handles::remove(h);
    }
}

#[no_mangle]
pub extern "system" fn Java_ai_onnxruntime_OrtSession_nativeNames(mut env: JNIEnv, _c: JClass, h: jlong, outputs: jni::sys::jboolean) -> jobjectArray {
    guard(&mut env, std::ptr::null_mut(), |env| {
        let s = crate::handles::get_shared::<Session>(h)?;
        let s = &*s;
        let v = if outputs != 0 { s.output_names() } else { s.input_names() };
        Ok(string_array(env, v)?.into_raw())
    })
}

/// Runs the session. `datas[i]` is a byte[] (or String[] for strings);
/// returns [Integer-coded int[]{type}, long[] shape, byte[]|String[] data] * n.
#[no_mangle]
pub extern "system" fn Java_ai_onnxruntime_OrtSession_nativeRun<'l>(
    mut env: JNIEnv<'l>,
    _c: JClass,
    h: jlong,
    names: JObjectArray<'l>,
    types: jni::objects::JIntArray<'l>,
    shapes: JObjectArray<'l>,
    datas: JObjectArray<'l>,
    tensor_handles: JLongArray<'l>,
    out_names: JObjectArray<'l>,
    run_options: jlong,
) -> jobjectArray {
    guard(&mut env, std::ptr::null_mut(), |env| {
        let s = crate::handles::get_shared::<Session>(h)?;
        let s = &*s;
        let n = env.get_array_length(&names).map_err(|e| e.to_string())? as usize;
        let mut ty = vec![0i32; n];
        env.get_int_array_region(&types, 0, &mut ty).map_err(|e| e.to_string())?;
        let mut th = vec![0i64; n];
        env.get_long_array_region(&tensor_handles, 0, &mut th).map_err(|e| e.to_string())?;
        let mut inputs = HashMap::new();
        let mut shared: HashMap<String, std::sync::Arc<Tensor>> = HashMap::new();
        for i in 0..n {
            let name: String = {
                let o = env.get_object_array_element(&names, i as jsize).map_err(|e| e.to_string())?;
                env.get_string(&JString::from(o)).map_err(|e| e.to_string())?.into()
            };
            let sh = JLongArray::from(env.get_object_array_element(&shapes, i as jsize).map_err(|e| e.to_string())?);
            let sl = env.get_array_length(&sh).map_err(|e| e.to_string())? as usize;
            let mut shape = vec![0i64; sl];
            env.get_long_array_region(&sh, 0, &mut shape).map_err(|e| e.to_string())?;
            let shape: Vec<usize> = shape.iter().map(|&d| d.max(0) as usize).collect();
            let t = if th[i] != 0 {
                // a previous run's output kept native: shared by reference, no copy at all (Whisper's encoder
                // cache: 110 MB a decoder step, copied through Java before, then cloned here)
                let src = crate::handles::get_shared::<Tensor>(th[i])?;
                if src.shape != shape { return Err(format!("native tensor shape {:?} != {:?}", src.shape, shape)); }
                shared.insert(name, src);
                continue;
            } else if ty[i] == STRING {
                let d = env.get_object_array_element(&datas, i as jsize).map_err(|e| e.to_string())?;
                let arr = JObjectArray::from(d);
                let len = env.get_array_length(&arr).map_err(|e| e.to_string())?;
                let mut v = Vec::new();
                for k in 0..len {
                    let o = env.get_object_array_element(&arr, k).map_err(|e| e.to_string())?;
                    let st: String = env.get_string(&JString::from(o)).map_err(|e| e.to_string())?.into();
                    v.push(st.into_bytes());
                }
                Tensor { shape, data: Data::Str(v) }
            } else {
                let d = env.get_object_array_element(&datas, i as jsize).map_err(|e| e.to_string())?;
                let b = env.convert_byte_array(JByteArray::from(d)).map_err(|e| e.to_string())?;
                tensor_from_bytes(ty[i], shape, &b)?
            };
            inputs.insert(name, t);
        }
        let flag_h = if run_options == 0 { None } else { Some(crate::handles::get_shared::<std::sync::atomic::AtomicBool>(run_options)?) };
        let flag = flag_h.as_deref();
        let mut all = crate::onnx::with_shared_inputs(&shared, || crate::onnx::with_terminate_flag(flag, || s.run_outputs(inputs)))?;
        let on = env.get_array_length(&out_names).map_err(|e| e.to_string())? as usize;
        let res = env.new_object_array((3 * on) as jsize, "java/lang/Object", JObject::null()).map_err(|e| e.to_string())?;
        for i in 0..on {
            let name: String = {
                let o = env.get_object_array_element(&out_names, i as jsize).map_err(|e| e.to_string())?;
                env.get_string(&JString::from(o)).map_err(|e| e.to_string())?.into()
            };
            // an output that is a shared input (passed through unchanged): the same Arc, no copy
            if let (None, Some(a)) = (all.get(&name), shared.get(&name)) {
                let ta = env.new_int_array(1).map_err(|e| e.to_string())?;
                env.set_int_array_region(&ta, 0, &[tensor_bytes_code(a)]).map_err(|e| e.to_string())?;
                let sh: Vec<i64> = a.shape.iter().map(|&d| d as i64).collect();
                let sa = env.new_long_array(sh.len() as jsize).map_err(|e| e.to_string())?;
                env.set_long_array_region(&sa, 0, &sh).map_err(|e| e.to_string())?;
                let ha = env.new_long_array(1).map_err(|e| e.to_string())?;
                env.set_long_array_region(&ha, 0, &[crate::handles::insert_arc(a.clone())]).map_err(|e| e.to_string())?;
                env.set_object_array_element(&res, (3 * i) as jsize, ta).map_err(|e| e.to_string())?;
                env.set_object_array_element(&res, (3 * i + 1) as jsize, sa).map_err(|e| e.to_string())?;
                env.set_object_array_element(&res, (3 * i + 2) as jsize, ha).map_err(|e| e.to_string())?;
                continue;
            }
            let t = match all.remove(&name) {
                Some(t) => t,
                None => s.model.graph.initializers.get(&name).cloned().ok_or_else(|| format!("output {name} not produced"))?,
            };
            let code = tensor_bytes_code(&t);
            let ta = env.new_int_array(1).map_err(|e| e.to_string())?;
            env.set_int_array_region(&ta, 0, &[code]).map_err(|e| e.to_string())?;
            let sh: Vec<i64> = t.shape.iter().map(|&d| d as i64).collect();
            let sa = env.new_long_array(sh.len() as jsize).map_err(|e| e.to_string())?;
            env.set_long_array_region(&sa, 0, &sh).map_err(|e| e.to_string())?;
            let data: JObject = if let Data::Str(v) = &t.data {
                let a = env.new_object_array(v.len() as jsize, "java/lang/String", JObject::null()).map_err(|e| e.to_string())?;
                for (k, b) in v.iter().enumerate() {
                    let js = new_string_utf(env, b)?;
                    env.set_object_array_element(&a, k as jsize, js).map_err(|e| e.to_string())?;
                }
                a.into()
            } else {
                // numeric outputs stay native: Java holds a handle and copies the data only when it reads it
                let h = crate::handles::insert_shared(t);
                let ha = env.new_long_array(1).map_err(|e| e.to_string())?;
                env.set_long_array_region(&ha, 0, &[h]).map_err(|e| e.to_string())?;
                ha.into()
            };
            env.set_object_array_element(&res, (3 * i) as jsize, ta).map_err(|e| e.to_string())?;
            env.set_object_array_element(&res, (3 * i + 1) as jsize, sa).map_err(|e| e.to_string())?;
            env.set_object_array_element(&res, (3 * i + 2) as jsize, data).map_err(|e| e.to_string())?;
        }
        Ok(res.into_raw())
    })
}

/// OrtSession.RunOptions: a terminate flag shared with running sessions.
#[no_mangle]
pub extern "system" fn Java_ai_onnxruntime_OrtSession_00024RunOptions_nativeNew(_: JNIEnv, _: JClass) -> jlong {
    crate::handles::insert_shared(std::sync::atomic::AtomicBool::new(false))
}

#[no_mangle]
pub extern "system" fn Java_ai_onnxruntime_OrtSession_00024RunOptions_nativeSetTerminate(_: JNIEnv, _: JClass, h: jlong, v: jni::sys::jboolean) {
    if let Ok(f) = crate::handles::get_shared::<std::sync::atomic::AtomicBool>(h) { f.store(v != 0, std::sync::atomic::Ordering::Relaxed) }
}

#[no_mangle]
pub extern "system" fn Java_ai_onnxruntime_OrtSession_00024RunOptions_nativeFree(_: JNIEnv, _: JClass, h: jlong) {
    crate::handles::remove(h);
}

/// OrtEnvironment.ThreadingOptions' global intra-op thread count.
#[no_mangle]
pub extern "system" fn Java_ai_onnxruntime_OrtEnvironment_nativeSetThreads(_: JNIEnv, _: JClass, n: jni::sys::jint) {
    crate::onnx::par::set_threads(n.max(0) as usize);
}

/// The vocabulary's bytes for the Nepali rows' whole-UTF-8 rule (WhisperDecoder.setTokenBytes); None until given.
static TOKEN_BYTES: std::sync::RwLock<Option<std::sync::Arc<crate::whisper_decode::TokenBytes>>> = std::sync::RwLock::new(None);

/// WhisperDecoder.nativeSetTokenBytes: token t is `bytes[ends[t - 1]..ends[t]]` (ends[-1] = 0). Ends that go back
/// or past the bytes are refused (an OrtException), and the bytes given before stay.
#[no_mangle]
pub extern "system" fn Java_ai_onnxruntime_WhisperDecoder_nativeSetTokenBytes<'l>(
    mut env: JNIEnv<'l>,
    _c: JClass,
    bytes: JByteArray<'l>,
    ends: jni::objects::JIntArray<'l>,
) {
    guard(&mut env, (), |env| {
        let b = env.convert_byte_array(&bytes).map_err(|e| e.to_string())?;
        let n = env.get_array_length(&ends).map_err(|e| e.to_string())? as usize;
        let mut e = vec![0i32; n];
        env.get_int_array_region(&ends, 0, &mut e).map_err(|e| e.to_string())?;
        let mut prev = 0i64;
        for &x in &e {
            if (x as i64) < prev || x as usize > b.len() { return Err(format!("token bytes: end {x} after {prev} of {} bytes", b.len())); }
            prev = x as i64;
        }
        let tb = crate::whisper_decode::TokenBytes { bytes: b, ends: e.iter().map(|&x| x as u32).collect() };
        *TOKEN_BYTES.write().map_err(|e| e.to_string())? = Some(std::sync::Arc::new(tb));
        Ok(())
    })
}

/// WhisperDecoder.nativeDecode: Whisper's whole greedy decode loop in one call (src/whisper_decode.rs).
/// `enc` = encoder key/value handles per layer (2 * layers), `prefixes` = the rows' prefixes back to back,
/// `modes` per row: 0 no timestamps, 1 Nepali (with `ne_mask`, one byte per token), 2 none.
/// Returns [int[] tokens of row 0, int[] of row 1 (or null), double[] stats]: per row (logprob sum, scored,
/// no-speech probability, hit max, looped), then steps, total ms, max ms.
#[no_mangle]
pub extern "system" fn Java_ai_onnxruntime_WhisperDecoder_nativeDecode<'l>(
    mut env: JNIEnv<'l>,
    _c: JClass,
    h: jlong,
    enc: JLongArray<'l>,
    prefixes: jni::objects::JIntArray<'l>,
    batch: jni::sys::jint,
    modes: jni::objects::JIntArray<'l>,
    ne_mask: JByteArray<'l>,
    max_tokens: jni::sys::jint,
    prefix_at_once: jni::sys::jboolean,
) -> jobjectArray {
    use crate::whisper_decode::*;
    guard(&mut env, std::ptr::null_mut(), |env| {
        let s = crate::handles::get_shared::<Session>(h)?;
        let n = env.get_array_length(&enc).map_err(|e| e.to_string())? as usize;
        let mut eh = vec![0i64; n];
        env.get_long_array_region(&enc, 0, &mut eh).map_err(|e| e.to_string())?;
        let enc_kv: Vec<(std::sync::Arc<Tensor>, std::sync::Arc<Tensor>)> = (0..n / 2)
            .map(|i| Ok((crate::handles::get_shared::<Tensor>(eh[2 * i])?, crate::handles::get_shared::<Tensor>(eh[2 * i + 1])?)))
            .collect::<Result<_, String>>()?;
        let batch = batch.max(1) as usize;
        let pl = env.get_array_length(&prefixes).map_err(|e| e.to_string())? as usize;
        let mut p = vec![0i32; pl];
        env.get_int_array_region(&prefixes, 0, &mut p).map_err(|e| e.to_string())?;
        let mut m = vec![0i32; batch];
        env.get_int_array_region(&modes, 0, &mut m).map_err(|e| e.to_string())?;
        let mask = if ne_mask.is_null() { Vec::new() } else { env.convert_byte_array(&ne_mask).map_err(|e| e.to_string())? };
        let pieces = TOKEN_BYTES.read().map_err(|e| e.to_string())?.clone();
        let mask = std::sync::Arc::new(NeMask { allowed: mask.iter().map(|&b| b != 0).collect(), pieces });
        if pl % batch != 0 || enc_kv.iter().any(|(k, _)| k.shape.first() != Some(&batch)) {
            return Err(format!("whisper decode: {pl} prefix ids or encoder batch do not fit batch {batch}"));
        }
        let per = pl / batch;
        let rows: Vec<RowSpec> = (0..batch)
            .map(|r| RowSpec {
                prefix: p[r * per..(r + 1) * per].iter().map(|&x| x as i64).collect(),
                constraint: match m[r] { 1 => Constraint::Nepali(mask.clone()), 2 => Constraint::Raw, _ => Constraint::NoTimestamps },
            })
            .collect();
        let opt = Options { max_tokens: max_tokens.max(1) as usize, prefix_at_once: prefix_at_once != 0, keep_finished: false, parallel_rows: true };
        let out = decode(&s, enc_kv, &rows, &opt, None)?;
        let res = env.new_object_array(3, "java/lang/Object", JObject::null()).map_err(|e| e.to_string())?;
        let mut stats = Vec::new();
        for (r, o) in out.rows.iter().enumerate() {
            let a = env.new_int_array(o.tokens.len() as jsize).map_err(|e| e.to_string())?;
            env.set_int_array_region(&a, 0, &o.tokens).map_err(|e| e.to_string())?;
            env.set_object_array_element(&res, r as jsize, a).map_err(|e| e.to_string())?;
            stats.extend([o.logprob_sum, o.scored as f64, o.no_speech, o.hit_max as i32 as f64, o.looped as i32 as f64]);
        }
        while stats.len() < 10 { stats.push(0.0); }
        stats.extend([out.steps as f64, out.ms_total, out.ms_max]);
        let d = env.new_double_array(stats.len() as jsize).map_err(|e| e.to_string())?;
        env.set_double_array_region(&d, 0, &stats).map_err(|e| e.to_string())?;
        env.set_object_array_element(&res, 2, d).map_err(|e| e.to_string())?;
        Ok(res.into_raw())
    })
}

/// Settings: the trial of two worker lanes with the performance cores shared between them (onnx::pool).
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_tools_CpuSplit_nativeSet(_: JNIEnv, _: JClass, on: jni::sys::jboolean) {
    crate::log::report_panics();   // the first call of the app's start
    crate::onnx::pool::set_split(on != 0);
}

/// Settings, changeable at run time: thread count (0 auto), core preset (onnx::pool::set_core_preset), thread cap
/// for 1-2 row products (0 none) and the adaptive share between the two lanes.
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_tools_CpuSplit_nativeConfigure(_: JNIEnv, _: JClass, threads: jni::sys::jint, cores: jni::sys::jint, small_m: jni::sys::jint, adaptive: jni::sys::jboolean) {
    crate::onnx::par::set_user_threads(threads.max(0) as usize);
    crate::onnx::pool::set_core_preset(cores.max(0) as usize);
    crate::onnx::par::set_small_m_threads(small_m.max(0) as usize);
    crate::onnx::pool::set_adaptive_share(adaptive != 0);
}

/// Settings: the coordinator's trial, hearing before translation on the CPU: a translation pauses while an encoder
/// runs (onnx::pool::set_pause_for_hearing), and what still runs together shares the cores by kind of work.
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_tools_CpuSplit_nativeHearingFirst(_: JNIEnv, _: JClass, on: jni::sys::jboolean) {
    crate::onnx::pool::set_hearing_first(on != 0);
    crate::onnx::pool::set_pause_for_hearing(on != 0);
}

/// Cores of their own while an encoder runs (onnx::pool::set_own_cores): the recognition on its `hearing` fastest
/// cores, every other job on the rest; 0 = off.
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_tools_CpuSplit_nativeSetOwnCores(_: JNIEnv, _: JClass, hearing: jint) {
    crate::onnx::pool::set_own_cores(hearing.max(0) as usize);
}

/// the screen went off or came on: off, hearing goes before translating (pool::set_screen_off)
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_tools_CpuSplit_nativeScreenOff(_: JNIEnv, _: JClass, off: jni::sys::jboolean) {
    crate::onnx::pool::set_screen_off(off != 0, 0);
}

/// Android's thermal status (PowerManager: 0 none, 1 light, 2 moderate, 3 severe ...) for the coordinator, which counts
/// from moderate as hot.
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_tools_CpuSplit_nativeHeat(_: JNIEnv, _: JClass, status: jni::sys::jint) {
    crate::coordinator::global().set_heat((status - 1).max(0) as usize);
}

/// A turn for a model that Java runs (tools.DeviceTurn, coordinator::enter): waits, then the turn's number * 4 + the
/// device (0 CPU, 1 GPU, 2 TPU); -1 when the work is put off. `devices`: bit per device it may run on; `work`: 0
/// hearing, 1 translation, 2 hearing again.
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_tools_DeviceTurn_nativeEnter(mut env: JNIEnv, _: JClass, job: jni::objects::JString, work: jni::sys::jint, units: jni::sys::jdouble, devices: jni::sys::jint) -> jni::sys::jlong {
    use crate::{coordinator::Device, onnx::pool::Work};
    let Ok(job) = env.get_string(&job).map(String::from) else { return -1 };
    let work = match work { 0 => Work::Hearing, 1 => Work::Translation, _ => Work::Rehearing };
    let devices: Vec<Device> = [Device::Cpu, Device::Gpu, Device::Tpu].into_iter().filter(|d| devices >> *d as i32 & 1 == 1).collect();
    let units = if units.is_finite() { units } else { 1.0 };
    crate::coordinator::global().enter(&job, work, units, &devices).map_or(-1, |(t, d)| t as i64 * 4 + d as i64)
}

/// The end of the work of a turn; `ok`: it gave a result.
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_tools_DeviceTurn_nativeLeave(_: JNIEnv, _: JClass, turn: jni::sys::jlong, ok: jni::sys::jboolean) {
    crate::coordinator::global().leave((turn / 4) as u64, ok != 0);
}

/// The memory kept between the steps of a model goes back to the system (Android asks for memory, onTrimMemory).
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_tools_CpuSplit_nativeTrimMemory(_: JNIEnv, _: JClass) {
    crate::MEMORY.trim();
}

/// The allocator is asked to give freed memory back now (setting modelSwap, some seconds after the speech models left).
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_tools_ModelMemory_nativePurge(_: JNIEnv, _: JClass) -> jni::sys::jboolean {
    crate::keep_alloc::purge() as jni::sys::jboolean
}

/// The configuration in effect, for the log: threads, cores in use, cap, share mode.
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_tools_CpuSplit_nativeDescribe<'l>(env: JNIEnv<'l>, _: JClass<'l>) -> jni::sys::jstring {
    let s = format!("threads={} cores={:?} (preset {}) smallMThreads={} adaptiveShare={} hearingFirst={} cpus={}",
        crate::onnx::par::threads(), crate::onnx::pool::active_cpus(), crate::onnx::pool::core_preset(),
        crate::onnx::par::small_m_threads(), crate::onnx::pool::adaptive_share(), crate::onnx::pool::hearing_first(), crate::onnx::pool::cpu_count());
    env.new_string(s).map(|j| j.into_raw()).unwrap_or(std::ptr::null_mut())
}
