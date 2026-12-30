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

/// setting rustFlow: what the recorder does with the recording at this read (flow::cut::choose); -1 after a panic
#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_CutRule_nativeChoose(
    _: JNIEnv, _: JClass, flags: jint, samples: jint, sample_rate: jint, now: jlong, voice_start: jlong, pre_roll: jlong, speech_timeout: jlong,
    last_speech: jlong, last_cut: jlong, last_recognised: jlong, session_start: jlong, ahead_at: jlong, sentence_for: jlong, part_speech_start: jlong,
) -> jint {
    use crate::flow::cut::{choose, Mode, State};
    catch_unwind(|| choose(&State {
        mode: Mode::from_bits(flags), samples: samples as i64, sample_rate: sample_rate as i64, now, voice_start, pre_roll, speech_timeout,
        last_speech, last_cut, last_recognised, session_start, ahead_at, sentence_for, part_speech_start,
    }) as jint).unwrap_or(-1)
}
