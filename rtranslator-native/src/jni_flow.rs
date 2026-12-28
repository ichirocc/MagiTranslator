//! JNI of the shadow of the conversation flow (src/flow/shadow.rs) for FlowShadow.java: numbers and outcome codes only.

use crate::flow::shadow::{line, with_book, Answer};
use jni::objects::{JClass, JString};
use jni::sys::{jint, jlong, jstring};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

/// a part handed to the recognizer with the log's utterance (0: not known): its number, 0 after a panic
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_tools_FlowShadow_nativeCut(_: JNIEnv, _: JClass, utterance: jlong) -> jlong {
    catch_unwind(|| with_book(|b, now| b.cut(utterance, now))).unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_tools_FlowShadow_nativeGivenUp(_: JNIEnv, _: JClass, part: jlong) {
    let _ = catch_unwind(|| with_book(|b, _| b.given_up(part)));
}

/// answer: 0 a text, 1 nothing, 2 an error
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_tools_FlowShadow_nativeAnswered(_: JNIEnv, _: JClass, part: jlong, answer: jint) {
    let _ = catch_unwind(|| with_book(|b, now| b.answered(part, Answer::from_code(answer), now)));
}

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_tools_FlowShadow_nativeMatched(_: JNIEnv, _: JClass, part: jlong, utterance: jlong) {
    let _ = catch_unwind(|| with_book(|b, _| b.matched(part, utterance)));
}

/// outcome: the log's code (ok, joined, discarded:...), never a text
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_tools_FlowShadow_nativeEnded(mut env: JNIEnv, _: JClass, utterance: jlong, outcome: JString) {
    let Ok(outcome): Result<String, _> = env.get_string(&outcome).map(Into::into) else { return };
    let _ = catch_unwind(AssertUnwindSafe(|| with_book(|b, _| b.ended(utterance, &outcome))));
}

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_tools_FlowShadow_nativeLine<'l>(env: JNIEnv<'l>, _: JClass) -> jstring {
    let s = catch_unwind(line).unwrap_or_default();
    env.new_string(s).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}
