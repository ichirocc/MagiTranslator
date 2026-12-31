//! JNI of the noise reduction (src/denoise.rs) for NoiseReducer.

use jni::objects::{JByteArray, JClass, JFloatArray};
use jni::sys::{jboolean, jfloat, jfloatArray, jlong};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

use crate::denoise::{Ear, Heard};

const TAG: &str = "noise_reducer";

fn samples(env: &JNIEnv, pcm: &JFloatArray) -> Option<Vec<f32>> {
    let mut x = vec![0f32; env.get_array_length(pcm).ok()? as usize];
    env.get_float_array_region(pcm, 0, &mut x).ok()?;
    Some(x)
}

/// Runs `f` on the reducer of this handle; an error or a panic is logged and gives None.
fn with<T>(handle: jlong, f: impl FnOnce(&mut Ear) -> Result<T, String>) -> Option<T> { with_hurry(handle, false, f) }

/// As [`with`]; `hurry`: a feed that holds the reducer lets go of it at its next frame.
fn with_hurry<T>(handle: jlong, hurry: bool, f: impl FnOnce(&mut Ear) -> Result<T, String>) -> Option<T> {
    let ear = crate::handles::get::<Ear>(handle).ok()?;
    let waiting = hurry.then(crate::denoise::hurry);
    let mut ear = ear.lock().unwrap_or_else(|e| e.into_inner());
    drop(waiting);
    match catch_unwind(AssertUnwindSafe(|| f(&mut ear))) {
        Ok(Ok(v)) => Some(v),
        Ok(Err(e)) => { crate::log::info(TAG, &e); None }
        Err(_) => None,
    }
}

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_NoiseReducer_nativeLoad(env: JNIEnv, _: JClass, file: JByteArray) -> jlong {
    let Ok(file) = env.convert_byte_array(&file) else { return 0 };
    match catch_unwind(|| Ear::load(&file)) {
        Ok(Ok(e)) => crate::handles::insert(e),
        Ok(Err(e)) => { crate::log::info(TAG, &format!("load: {e}")); 0 }
        Err(_) => 0,
    }
}

/// the recording so far; false: too slow on this phone, or an error
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_NoiseReducer_nativeFeed(env: JNIEnv, _: JClass, handle: jlong, pcm: JFloatArray) -> jboolean {
    let Some(x) = samples(&env, &pcm) else { return 0 };
    with(handle, |e| e.feed(&x)).unwrap_or(false) as jboolean
}

/// what the recognizer should hear: null = the sound as it came, no samples = nobody speaks;
/// hurry: a feed that is running stops for it, instead of being waited for
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_NoiseReducer_nativeHeard<'l>(env: JNIEnv<'l>, _: JClass, handle: jlong, pcm: JFloatArray<'l>, hurry: jboolean) -> jfloatArray {
    let null = std::ptr::null_mut();
    let Some(x) = samples(&env, &pcm) else { return null };
    let (heard, before, db) = match with_hurry(handle, hurry != 0, |e| {
        e.before_end = None;
        e.last_db = None;
        e.heard(&x).map(|h| (h, e.before_end, e.last_db))
    }) {
        Some((h, b, d)) => (Some(h), b, d),
        None => (None, None, None),
    };
    // how far the work done while the person spoke had come (device log magi.649: mostly too far behind, cause unknown)
    let before = before.map_or(String::new(), |(feeds, done)| format!("; before its end fed {feeds} times, {} ms of it worked out", done / 16));
    let y = match heard {
        Some(Heard::Mixed(y)) => y,
        Some(Heard::NoVoice) => Vec::new(),
        Some(Heard::Late) => {
            crate::log::info(TAG, &format!("{} ms of audio, heard as it came: the noise reduction is too far behind{before}", x.len() / 16));
            return null;
        }
        Some(Heard::Raw) | None => return null,
    };
    // below -20 is "no voice"; it does not tell music alone from talk buried in music: their values overlap (desk 12-31)
    let db = db.map_or(String::new(), |(noisy, drop)| format!("; loud {noisy:.1} dB over the quiet, {drop:.1} dB after the reduction"));
    crate::log::info(TAG, &format!("{} ms of audio, worked on{before}{db}", x.len() / 16));
    let Ok(out) = env.new_float_array(y.len() as i32) else { return null };
    if env.set_float_array_region(&out, 0, &y).is_err() { return null; }
    out.into_raw()
}

/// time for the time of the sound, of late
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_NoiseReducer_nativePace(_: JNIEnv, _: JClass, handle: jlong) -> jfloat {
    with(handle, |e| Ok(e.pace() as f32)).unwrap_or(0.0)
}

/// true: only loud noise is worked on, while the phone is too hot for the rest
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_NoiseReducer_nativeLoudOnly(_: JNIEnv, _: JClass, handle: jlong, on: jboolean) {
    with(handle, |e| { e.loud_only = on != 0; Ok(()) });
}

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_NoiseReducer_nativeFree(_: JNIEnv, _: JClass, handle: jlong) {
    crate::handles::remove(handle);
}
