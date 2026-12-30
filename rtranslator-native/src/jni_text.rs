//! JNI of the shared text rules (magi-text) for MagiText.java: a rule by its Parity kind name and its fields.

use jni::objects::{JByteArray, JClass, JObject, JObjectArray, JString, JValue};
use jni::sys::{jboolean, jint, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

/// None: one of them is not a string
fn strings<'l>(env: &mut JNIEnv<'l>, fields: &JObjectArray<'l>) -> Option<Vec<String>> {
    let n = env.get_array_length(fields).ok()?;
    let mut a = Vec::with_capacity(n as usize);
    for i in 0..n {
        let o = env.get_object_array_element(fields, i).ok()?;
        a.push(env.get_string(&JString::from(o)).ok()?.into());
    }
    Some(a)
}

/// The rule's output, or null for an unknown kind, a field that is not a string, or a panic (the Java rule is used)
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_jane_MagiText_nativeRun<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, kind: JString<'l>, fields: JObjectArray<'l>) -> jstring {
    let Ok(kind): Result<String, _> = env.get_string(&kind).map(Into::into) else { return std::ptr::null_mut() };
    let Some(a) = strings(&mut env, &fields) else { return std::ptr::null_mut() };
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

/// The app's side of a sentence that is translated (RustPlamo.Asked)
struct JavaAsk<'a, 'l> {
    env: &'a mut JNIEnv<'l>,
    asked: &'a JObject<'l>,
}

impl JavaAsk<'_, '_> {
    /// In a frame of its own: the references of each call are gone after it
    fn answer(&mut self, what: &str, args: &[&str]) -> jni::errors::Result<String> {
        let asked = self.asked;
        self.env.with_local_frame(args.len() as i32 + 8, |env| {
            let of = env.find_class("java/lang/String")?;
            let a = env.new_object_array(args.len() as i32, of, JObject::null())?;
            for (i, arg) in args.iter().enumerate() {
                let arg = env.new_string(arg)?;
                env.set_object_array_element(&a, i as i32, arg)?;
            }
            let what = env.new_string(what)?;
            let types = "(Ljava/lang/String;[Ljava/lang/String;)Ljava/lang/String;";
            let r = env.call_method(asked, "ask", types, &[JValue::Object(&what), JValue::Object(&a)])?.l()?;
            Ok(env.get_string(&JString::from(r))?.into())
        })
    }
}

impl magi_text::plamo::asked::Ask for JavaAsk<'_, '_> {
    fn ask(&mut self, what: &str, args: &[&str]) -> String {
        self.answer(what, args).unwrap_or_else(|_| {
            // RustPlamo.Asked throws nothing: what comes here is no answer of the app
            let _ = self.env.exception_clear();
            "!jni".to_string()
        })
    }
}

/// A sentence translated, or the conversation read ahead (`magi_text::plamo::asked::run`); null: not by the Rust
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_jane_RustPlamo_nativeRun<'l>(mut env: JNIEnv<'l>, _: JClass<'l>, asked: JObject<'l>, fields: JObjectArray<'l>) -> jstring {
    let Some(a) = strings(&mut env, &fields) else { return std::ptr::null_mut() };
    let a: Vec<&str> = a.iter().map(String::as_str).collect();
    let mut java = JavaAsk { env: &mut env, asked: &asked };
    match catch_unwind(AssertUnwindSafe(|| magi_text::plamo::asked::run(&mut java, &a))) {
        Ok(Some(out)) => env.new_string(out).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut()),
        _ => std::ptr::null_mut(),
    }
}

/// The ruled lines of a picture, `grey` a byte for each pixel (`magi_text::photo::grid::find`); null: not by the Rust
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_jane_RustPhoto_nativeGrid(env: JNIEnv, _: JClass, grey: JByteArray, width: jint, height: jint) -> jstring {
    let Ok(grey) = env.convert_byte_array(&grey) else { return std::ptr::null_mut() };
    let (Ok(w), Ok(h)) = (usize::try_from(width), usize::try_from(height)) else { return std::ptr::null_mut() };
    match catch_unwind(AssertUnwindSafe(|| magi_text::photo::page::write_grid(&magi_text::photo::grid::find(&grey, w, h)))) {
        Ok(out) => env.new_string(out).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut()),
        _ => std::ptr::null_mut(),
    }
}
