//! JNI of the shared text rules (magi-text) for MagiText.java: a rule by its Parity kind name and its fields.

use jni::objects::{JClass, JObjectArray, JString};
use jni::sys::{jboolean, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

/// The rule's output, or null for an unknown kind, a field that is not a string, or a panic (the Java rule is used)
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_jane_MagiText_nativeRun(mut env: JNIEnv, _: JClass, kind: JString, fields: JObjectArray) -> jstring {
    let Ok(kind): Result<String, _> = env.get_string(&kind).map(Into::into) else { return std::ptr::null_mut() };
    let Ok(n) = env.get_array_length(&fields) else { return std::ptr::null_mut() };
    let mut a = Vec::with_capacity(n as usize);
    for i in 0..n {
        let Ok(o) = env.get_object_array_element(&fields, i) else { return std::ptr::null_mut() };
        let Ok(s): Result<String, _> = env.get_string(&JString::from(o)).map(Into::into) else { return std::ptr::null_mut() };
        a.push(s);
    }
    let a: Vec<&str> = a.iter().map(String::as_str).collect();
    match catch_unwind(AssertUnwindSafe(|| magi_text::parity::run(&kind, &a))) {
        Ok(Some(out)) => env.new_string(out).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut()),
        _ => std::ptr::null_mut(),
    }
}

/// A dictionary as the user changed it (`magi_text::use_table`), the built-in one for null; false: not one the rules read,
/// or a text that cannot be read (the Java rule is used)
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_jane_MagiText_nativeTable(mut env: JNIEnv, _: JClass, id: JString, text: JString) -> jboolean {
    let Ok(id): Result<String, _> = env.get_string(&id).map(Into::into) else { return JNI_FALSE };
    let text: Option<String> = if text.is_null() {
        None
    } else {
        let Ok(text) = env.get_string(&text) else { return JNI_FALSE };
        Some(text.into())
    };
    let known = catch_unwind(AssertUnwindSafe(|| magi_text::use_table(&id, text.as_deref())));
    if known.unwrap_or(false) { JNI_TRUE } else { JNI_FALSE }
}
