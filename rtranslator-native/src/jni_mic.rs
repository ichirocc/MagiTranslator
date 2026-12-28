//! JNI of the AAudio microphone (src/mic.rs) for RustMic.

use jni::objects::{JClass, JFloatArray};
use jni::sys::{jint, jlong, jstring};
use jni::JNIEnv;
use std::panic::catch_unwind;
use std::time::Duration;

use crate::mic::Mic;

const TAG: &str = "rust_mic";
/// The longest wait for sound in one read (see `Shared::read_blocking`).
const READ_TIMEOUT: Duration = Duration::from_secs(1);

/// a started stream, or 0 (the reason is logged)
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustMic_nativeOpen(_: JNIEnv, _: JClass, rate: jint, preset: jint) -> jlong {
    match catch_unwind(|| Mic::open(rate, preset)) {
        Ok(Ok(m)) => { crate::log::info(TAG, &format!("open: {}", m.describe)); crate::handles::insert_shared(m) }
        Ok(Err(e)) => { crate::log::info(TAG, &format!("open: {e}")); 0 }
        Err(_) => 0,
    }
}

/// `size` samples into `buf` from `offset`, as AudioRecord.read(..., READ_BLOCKING): fewer once stopped, < 0 on an error
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustMic_nativeRead(env: JNIEnv, _: JClass, handle: jlong, buf: JFloatArray, offset: jint, size: jint) -> jint {
    let Ok(mic) = crate::handles::get_shared::<Mic>(handle) else { return -1 };
    if offset < 0 || size < 0 { return -1; }
    let mut x = vec![0f32; size as usize];
    let n = mic.shared.read_blocking(&mut x, READ_TIMEOUT);
    if n > 0 && env.set_float_array_region(&buf, offset, &x[..n as usize]).is_err() { return -1; }
    n
}

/// stops the recording and lets the stream go (closed once no read is using it)
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustMic_nativeClose(_: JNIEnv, _: JClass, handle: jlong) {
    if let Ok(mic) = crate::handles::get_shared::<Mic>(handle) {
        mic.stop();
        crate::log::info(TAG, &format!("close: {}", mic.stats()));
    }
    crate::handles::remove(handle);
}

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustMic_nativeStats<'l>(env: JNIEnv<'l>, _: JClass, handle: jlong) -> jstring {
    let s = crate::handles::get_shared::<Mic>(handle).map(|m| m.stats()).unwrap_or_else(|e| e);
    env.new_string(s).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}
