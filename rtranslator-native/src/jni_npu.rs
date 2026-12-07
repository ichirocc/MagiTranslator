//! magi.193: JNI entry of the NNAPI probe (nie.translator.rtranslator.npu.NpuProbe)

use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_npu_NpuProbe_nativeProbe(mut env: JNIEnv, _: JClass, path: JString, start_step: jni::sys::jint) -> jstring {
    let p: Option<String> = env.get_string(&path).ok().map(|s| s.into());
    let text = catch_unwind(AssertUnwindSafe(|| crate::nnapi::probe(p.as_deref(), start_step.max(0) as usize))).unwrap_or_else(|_| "npu probe panicked".into());
    env.new_string(text).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}
