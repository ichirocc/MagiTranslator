//! JNI of the Vietnamese recogniser (src/zipformer.rs) for VietAsr: one call per part.

use jni::objects::{JClass, JDoubleArray, JFloatArray, JString};
use jni::sys::{jfloat, jlong, jstring};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

use crate::zipformer::Zipformer;

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_VietAsr_nativeLoad(mut env: JNIEnv, _: JClass, dir: JString, prefix: JString, blank_less: jfloat) -> jlong {
    let (Ok(d), Ok(p)) = (env.get_string(&dir).map(String::from), env.get_string(&prefix).map(String::from)) else { return 0 };
    match catch_unwind(|| Zipformer::load(&d, &p, blank_less)) {
        Ok(Ok(z)) => crate::handles::insert_shared(z),
        Ok(Err(e)) => { crate::log::info("viet_asr", &format!("native load: {e}")); 0 }
        Err(_) => 0,
    }
}

/// the text, or null on an error; stats: log prob, feature ms, encoder ms, decoding ms, tokens, 1 when a lone word was
/// dropped because the sound has no voice in it
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_VietAsr_nativeTranscribe<'l>(env: JNIEnv<'l>, _: JClass, handle: jlong, pcm: JFloatArray<'l>, stats: JDoubleArray<'l>) -> jstring {
    let Ok(z) = crate::handles::get_shared::<Zipformer>(handle) else { return std::ptr::null_mut() };
    let mut a = vec![0f32; env.get_array_length(&pcm).unwrap_or(0) as usize];
    if env.get_float_array_region(&pcm, 0, &mut a).is_err() { return std::ptr::null_mut(); }
    match catch_unwind(AssertUnwindSafe(|| z.transcribe(&a))) {
        Ok(Ok(o)) => {
            let s = [o.log_prob, o.feat_ms as f64, o.enc_ms as f64, o.dec_ms as f64, o.tokens as f64, o.sound.is_some() as u8 as f64];
            let m = (env.get_array_length(&stats).unwrap_or(0) as usize).min(s.len());
            let _ = env.set_double_array_region(&stats, 0, &s[..m]);
            env.new_string(o.text).map(|j| j.into_raw()).unwrap_or(std::ptr::null_mut())
        }
        Ok(Err(e)) => { crate::log::info("viet_asr", &format!("native transcribe: {e}")); std::ptr::null_mut() }
        Err(_) => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_VietAsr_nativeFree(_: JNIEnv, _: JClass, handle: jlong) {
    crate::handles::remove(handle);
}
