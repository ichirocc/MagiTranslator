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
        Ok(Ok(e)) => crate::handles::insert(e),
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

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_plamo_PlamoEngine_nativeLastStats(env: JNIEnv, _: JClass, handle: jlong) -> jlongArray {
    let v: [i64; 5] = crate::handles::get::<Engine>(handle).map(|h| crate::handles::lock(&h).stats).unwrap_or([0; 5]);
    match env.new_long_array(5) {
        Ok(a) => { let _ = env.set_long_array_region(&a, 0, &v); a.into_raw() }
        Err(_) => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_plamo_PlamoEngine_nativeFree(_: JNIEnv, _: JClass, handle: jlong) {
    crate::handles::remove(handle);
}

