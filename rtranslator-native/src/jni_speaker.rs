//! JNI of the voice comparison (src/speaker.rs) for SpeakerSplit: one call per recording.

use jni::objects::{JBooleanArray, JClass, JFloatArray, JString};
use jni::sys::{jboolean, jfloatArray, jintArray, jlong};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

use crate::speaker::Speaker;

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_SpeakerSplit_nativeLoad(mut env: JNIEnv, _: JClass, path: JString) -> jlong {
    let Ok(p) = env.get_string(&path).map(String::from) else { return 0 };
    match catch_unwind(|| Speaker::load(&p)) {
        Ok(Ok(s)) => crate::handles::insert_shared(s),
        Ok(Err(e)) => { crate::log::info("speaker_split", &format!("native load: {e}")); 0 }
        Err(_) => 0,
    }
}

/// the samples where another voice begins (none: an empty array), or null on an error; `inside`: see Speaker::cuts
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_SpeakerSplit_nativeCuts<'l>(env: JNIEnv<'l>, _: JClass, handle: jlong, pcm: JFloatArray<'l>, speech: JBooleanArray<'l>, inside: jboolean) -> jintArray {
    let null = std::ptr::null_mut();
    let Ok(s) = crate::handles::get_shared::<Speaker>(handle) else { return null };
    let mut a = vec![0f32; env.get_array_length(&pcm).unwrap_or(0) as usize];
    let mut b = vec![0u8; env.get_array_length(&speech).unwrap_or(0) as usize];
    if env.get_float_array_region(&pcm, 0, &mut a).is_err() || env.get_boolean_array_region(&speech, 0, &mut b).is_err() { return null; }
    let b: Vec<bool> = b.iter().map(|&v| v != 0).collect();
    match catch_unwind(AssertUnwindSafe(|| s.cuts(&a, &b, inside != 0))) {
        Ok(Ok(c)) => {
            let c: Vec<i32> = c.iter().map(|&v| v as i32).collect();
            let Ok(out) = env.new_int_array(c.len() as i32) else { return null };
            if env.set_int_array_region(&out, 0, &c).is_err() { return null; }
            out.into_raw()
        }
        Ok(Err(e)) => { crate::log::info("speaker_split", &format!("native cuts: {e}")); null }
        Err(_) => null,
    }
}

/// the voice in the sound (Speaker::voice), or null on an error
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_SpeakerSplit_nativeVoice<'l>(env: JNIEnv<'l>, _: JClass, handle: jlong, pcm: JFloatArray<'l>) -> jfloatArray {
    let null = std::ptr::null_mut();
    let Ok(s) = crate::handles::get_shared::<Speaker>(handle) else { return null };
    let mut a = vec![0f32; env.get_array_length(&pcm).unwrap_or(0) as usize];
    if env.get_float_array_region(&pcm, 0, &mut a).is_err() { return null; }
    match catch_unwind(AssertUnwindSafe(|| s.voice(&a))) {
        Ok(Ok(v)) => {
            let Ok(out) = env.new_float_array(v.len() as i32) else { return null };
            if env.set_float_array_region(&out, 0, &v).is_err() { return null; }
            out.into_raw()
        }
        Ok(Err(e)) => { crate::log::info("speaker_split", &format!("native voice: {e}")); null }
        Err(_) => null,
    }
}

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_SpeakerSplit_nativeFree(_: JNIEnv, _: JClass, handle: jlong) {
    crate::handles::remove(handle);
}
