//! JNI layer of the Rust PLaMo engine for nie.translator.rtranslator.plamo.PlamoEngine, with the
//! signatures of plamo_engine.cpp. Text crosses the boundary as UTF-8 byte arrays.

use jni::objects::{JByteArray, JClass, JObject, JObjectArray, JString, JValue};
use jni::sys::{jboolean, jbyteArray, jfloat, jint, jlong, jlongArray, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

use crate::plamo::engine::Engine;

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_plamo_PlamoEngine_nativePerformanceCores(_: JNIEnv, _: JClass) -> jint {
    Engine::performance_cores() as jint
}

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_plamo_PlamoEngine_nativeLoad(mut env: JNIEnv, _: JClass, path: JString, threads: jint, slot_ctx: jint) -> jlong {
    let Ok(p) = env.get_string(&path) else { return 0 };
    let p: String = p.into();
    match catch_unwind(|| Engine::open(&p, threads.max(1) as usize, slot_ctx.max(1) as usize)) {
        Ok(Ok(mut e)) => {
            // drafts of up to 3 tokens (prompt lookup, the datastore set by nativeSetDatastore); the engine keeps
            // them only while they make generation faster on this device
            e.draft = 3;
            // each slot generates its target language's tokens only (slot 0 ja->ne: Nepali, slot 1 ne->ja: Japanese):
            // the vocabulary projection reads 1,101 / 50,327 of 107,520 rows; the test set's 40 translations were
            // identical, ja->ne generation 23% faster (examples/plamo_pld_check.rs with VOCAB=1)
            e.set_vocab(0, Some("ne"));
            e.set_vocab(1, Some("ja"));
            crate::handles::insert(e)
        }
        _ => 0,
    }
}

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_plamo_PlamoEngine_nativeComplete<'l>(mut env: JNIEnv<'l>, _: JClass, handle: jlong, slot: jint, prompt: JByteArray<'l>, max_tokens: jint, stops: JObjectArray<'l>, listener: JObject<'l>) -> jbyteArray {
    if handle == 0 || slot < 0 || max_tokens < 0 { return std::ptr::null_mut(); }
    let Ok(eh) = crate::handles::get::<Engine>(handle) else { return std::ptr::null_mut() };
    let mut eg = crate::handles::lock(&eh);
    let e = &mut *eg;
    let Ok(pb) = env.convert_byte_array(&prompt) else { return std::ptr::null_mut() };
    let prompt = String::from_utf8_lossy(&pb).into_owned();
    let mut stop_s: Vec<String> = vec![];
    if !stops.is_null() {
        let n = env.get_array_length(&stops).unwrap_or(0);
        for i in 0..n {
            let Ok(o) = env.get_object_array_element(&stops, i) else { continue };
            let b = JByteArray::from(o);
            if let Ok(v) = env.convert_byte_array(&b) { stop_s.push(String::from_utf8_lossy(&v).into_owned()); }
            let _ = env.delete_local_ref(b);
        }
    }
    let stop_refs: Vec<&str> = stop_s.iter().map(|s| s.as_str()).collect();
    // the listener's optional methods (onPartial([B)V, isCancelled()Z), called on this thread
    let has = |env: &mut JNIEnv, name: &str, sig: &str| -> bool {
        if listener.is_null() { return false; }
        let Ok(cls) = env.get_object_class(&listener) else { return false };
        let ok = env.get_method_id(&cls, name, sig).is_ok();
        if !ok { let _ = env.exception_clear(); }
        ok
    };
    let has_partial = has(&mut env, "onPartial", "([B)V");
    let has_cancel = has(&mut env, "isCancelled", "()Z");
    let mut env_p = unsafe { env.unsafe_clone() };
    let env_c = std::cell::RefCell::new(unsafe { env.unsafe_clone() });
    let mut on_text = |text: &[u8]| {
        let Ok(b) = env_p.byte_array_from_slice(text) else { let _ = env_p.exception_clear(); return };
        if env_p.call_method(&listener, "onPartial", "([B)V", &[JValue::Object(&b)]).is_err() { let _ = env_p.exception_clear(); }
        let _ = env_p.delete_local_ref(b);
    };
    let should_stop = || -> bool {
        let mut en = env_c.borrow_mut();
        match en.call_method(&listener, "isCancelled", "()Z", &[]).and_then(|v| v.z()) {
            Ok(c) => c,
            Err(_) => { let _ = en.exception_clear(); false }
        }
    };
    let r = catch_unwind(AssertUnwindSafe(|| e.complete(slot as usize, &prompt, max_tokens as usize, &stop_refs,
        if has_partial { Some(&mut on_text as &mut dyn FnMut(&[u8])) } else { None },
        if has_cancel { Some(&should_stop as &dyn Fn() -> bool) } else { None })));
    match r {
        Ok(Some(out)) => env.byte_array_from_slice(&out).map_or(std::ptr::null_mut(), |a| a.into_raw()),
        _ => std::ptr::null_mut(),
    }
}

/// Engine::set_sampling: the next calls draw their tokens (temperature > 0) or are greedy again (0).
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_plamo_PlamoEngine_nativeSetSampling(_: JNIEnv, _: JClass, handle: jlong, temperature: jfloat, seed: jlong) {
    if handle == 0 { return; }
    if let Ok(eh) = crate::handles::get::<Engine>(handle) { crate::handles::lock(&eh).set_sampling(temperature, seed as u64); }
}

/// Engine::score; NaN on error.
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_plamo_PlamoEngine_nativeScore(env: JNIEnv, _: JClass, handle: jlong, slot: jint, prompt: JByteArray, text: JByteArray) -> jfloat {
    if handle == 0 { return f32::NAN; }
    let Ok(eh) = crate::handles::get::<Engine>(handle) else { return f32::NAN };
    let (Ok(p), Ok(t)) = (env.convert_byte_array(&prompt), env.convert_byte_array(&text)) else { return f32::NAN };
    let mut e = crate::handles::lock(&eh);
    catch_unwind(AssertUnwindSafe(|| e.score(slot.max(0) as usize, &String::from_utf8_lossy(&p), &String::from_utf8_lossy(&t)))).ok().flatten().unwrap_or(f32::NAN)
}

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_plamo_PlamoEngine_nativeSetAdapter(mut env: JNIEnv, _: JClass, handle: jlong, path: JString, scale: jfloat) -> jboolean {
    if handle == 0 { return JNI_FALSE; }
    let Ok(eh) = crate::handles::get::<Engine>(handle) else { return JNI_FALSE };
    let mut eg = crate::handles::lock(&eh);
    let e = &mut *eg;
    let p: Option<String> = if path.is_null() { None } else { match env.get_string(&path) { Ok(s) => Some(s.into()), Err(_) => return JNI_FALSE } };
    let p = p.filter(|s| !s.is_empty());
    match catch_unwind(AssertUnwindSafe(|| e.set_adapter(p.as_deref(), scale))) { Ok(true) => JNI_TRUE, _ => JNI_FALSE }
}

/// The target-language texts slot `slot` may draft from (Engine::set_datastore); null or empty clears it.
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_plamo_PlamoEngine_nativeSetDatastore<'l>(mut env: JNIEnv<'l>, _: JClass, handle: jlong, slot: jint, texts: JObjectArray<'l>) -> jboolean {
    if handle == 0 || slot < 0 { return JNI_FALSE; }
    let Ok(eh) = crate::handles::get::<Engine>(handle) else { return JNI_FALSE };
    let mut v: Vec<String> = vec![];
    if !texts.is_null() {
        let Ok(n) = env.get_array_length(&texts) else { return JNI_FALSE };
        for i in 0..n {
            let Ok(o) = env.get_object_array_element(&texts, i) else { return JNI_FALSE };
            if o.is_null() { continue; }
            let js = JString::from(o);
            if let Ok(t) = env.get_string(&js) { v.push(t.into()); }
            let _ = env.delete_local_ref(js);
        }
    }
    let mut eg = crate::handles::lock(&eh);
    let e = &mut *eg;
    match catch_unwind(AssertUnwindSafe(|| e.set_datastore(slot as usize, &v))) { Ok(()) => JNI_TRUE, _ => JNI_FALSE }
}

/// prompt tokens, reused, generated, prompt us, generation us, then generation calls, drafted, accepted, drafts used
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_plamo_PlamoEngine_nativeLastStats(env: JNIEnv, _: JClass, handle: jlong) -> jlongArray {
    let v: [i64; 9] = crate::handles::get::<Engine>(handle).map(|h| { let e = crate::handles::lock(&h); let mut v = [0i64; 9]; v[..5].copy_from_slice(&e.stats); v[5..].copy_from_slice(&e.draft_stats); v }).unwrap_or([0; 9]);
    match env.new_long_array(9) {
        Ok(a) => { let _ = env.set_long_array_region(&a, 0, &v); a.into_raw() }
        Err(_) => std::ptr::null_mut(),
    }
}

/// magi.212: threads for the next calls (PlamoEngine.contention)
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_plamo_PlamoEngine_nativeSetThreads(_: JNIEnv, _: JClass, handle: jlong, threads: jint) {
    if let Ok(h) = crate::handles::get::<Engine>(handle) { crate::handles::lock(&h).set_threads(threads.max(1) as usize); }
}

/// magi.401: the thread cap of every forward pass from now on (0 = none), also inside a call generating
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_plamo_PlamoEngine_nativeSetThreadCap(_: JNIEnv, _: JClass, cap: jint) {
    crate::plamo::engine::THREAD_CAP.store(cap.max(0) as usize, std::sync::atomic::Ordering::Relaxed);
}

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_plamo_PlamoEngine_nativeFree(_: JNIEnv, _: JClass, handle: jlong) {
    crate::handles::remove(handle);
}

