//! JNI of the voice comparison (src/speaker.rs) for SpeakerSplit: one call per recording.

use jni::objects::{JBooleanArray, JClass, JFloatArray, JObject, JString, JValue};
use jni::sys::{jboolean, jfloat, jfloatArray, jintArray, jlong};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

use crate::speaker::{self, Speaker, FIXED_BATCH, VOICE};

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
    let Some((a, b)) = sound(&env, &pcm, &speech) else { return null };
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

/// Java's SpeakerTpu.Run: the features of one batch in, its vectors out; an exception or null there is an error here
fn run_java(env: &mut JNIEnv, run: &JObject, x: &[f32]) -> Result<Vec<f32>, String> {
    let r = env.with_local_frame(4, |env| -> Result<Vec<f32>, jni::errors::Error> {
        let a = env.new_float_array(x.len() as i32)?;
        env.set_float_array_region(&a, 0, x)?;
        let y = JFloatArray::from(env.call_method(run, "run", "([F)[F", &[JValue::Object(&a)])?.l()?);
        if y.is_null() { return Ok(vec![]); }
        let mut v = vec![0f32; env.get_array_length(&y)? as usize];
        env.get_float_array_region(&y, 0, &mut v)?;
        Ok(v)
    });
    if env.exception_check().unwrap_or(false) { let _ = env.exception_clear(); }
    match r {
        Ok(v) if v.len() == FIXED_BATCH * VOICE => Ok(v),
        Ok(v) => Err(format!("{} numbers from the TPU", v.len())),
        Err(e) => Err(e.to_string()),
    }
}

/// speaker::cuts_fixed with the voices of `run`; null on an error (the caller then uses nativeCuts)
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_SpeakerSplit_nativeCutsFixed<'l>(mut env: JNIEnv<'l>, _: JClass, pcm: JFloatArray<'l>, speech: JBooleanArray<'l>, inside: jboolean, run: JObject<'l>) -> jintArray {
    let null = std::ptr::null_mut();
    let Some((a, b)) = sound(&env, &pcm, &speech) else { return null };
    match catch_unwind(AssertUnwindSafe(|| speaker::cuts_fixed(&a, &b, inside != 0, &mut |x| run_java(&mut env, &run, x)))) {
        Ok(Ok(c)) => {
            let c: Vec<i32> = c.iter().map(|&v| v as i32).collect();
            let Ok(out) = env.new_int_array(c.len() as i32) else { return null };
            if env.set_int_array_region(&out, 0, &c).is_err() { return null; }
            out.into_raw()
        }
        Ok(Err(e)) => { crate::log::info("speaker_split", &format!("native cuts, TPU: {e}")); null }
        Err(_) => null,
    }
}

/// Speaker::nearness of `run` to the model of the CPU, -2 on an error
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_SpeakerSplit_nativeNearness<'l>(mut env: JNIEnv<'l>, _: JClass, handle: jlong, pcm: JFloatArray<'l>, speech: JBooleanArray<'l>, run: JObject<'l>) -> jfloat {
    let Ok(s) = crate::handles::get_shared::<Speaker>(handle) else { return -2.0 };
    let Some((a, b)) = sound(&env, &pcm, &speech) else { return -2.0 };
    match catch_unwind(AssertUnwindSafe(|| s.nearness(&a, &b, &mut |x| run_java(&mut env, &run, x)))) {
        Ok(Ok(v)) => v,
        Ok(Err(e)) => { crate::log::info("speaker_split", &format!("native nearness: {e}")); -2.0 }
        Err(_) => -2.0,
    }
}

fn sound(env: &JNIEnv, pcm: &JFloatArray, speech: &JBooleanArray) -> Option<(Vec<f32>, Vec<bool>)> {
    let mut a = vec![0f32; env.get_array_length(pcm).ok()? as usize];
    let mut b = vec![0u8; env.get_array_length(speech).ok()? as usize];
    env.get_float_array_region(pcm, 0, &mut a).ok()?;
    env.get_boolean_array_region(speech, 0, &mut b).ok()?;
    Some((a, b.iter().map(|&v| v != 0).collect()))
}
