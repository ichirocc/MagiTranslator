//! JNI of the shadow of the conversation flow (src/flow/shadow.rs) for FlowShadow.java: numbers and outcome codes only.

use crate::flow::gate::Gate;
use crate::flow::shadow::{line, with_book, Answer};
use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jdouble, jint, jlong, jstring};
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

/// setting rustFlow: whether the part so far is heard at this read (flow::cut::hear): bit 1 mid-speech, bit 2 ahead
#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_CutRule_nativeHear(
    _: JNIEnv, _: JClass, flags: jint, samples: jint, sample_rate: jint, now: jlong, last_speech: jlong, last_cut: jlong, part_speech_start: jlong,
    last_mid: jlong, mid_busy: jboolean, last_ahead: jlong, heard_for: jlong,
) -> jint {
    use crate::flow::cut::{hear, HearState};
    if flags & 7 != 7 { return 0; } // conversation mode only
    catch_unwind(|| {
        let h = hear(&HearState {
            mid_sentence: flags & 32 != 0, end_at_sentence: flags & 16 != 0, samples: samples as i64, sample_rate: sample_rate as i64, now, last_speech,
            last_cut, part_speech_start, last_mid, mid_busy: mid_busy != 0, last_ahead, heard_for,
        });
        h.mid as jint | (h.ahead as jint) << 1
    }).unwrap_or(-1)
}

/// setting rustFlow: where a part at the length cap is cut (flow::cut::quietest_cut); -1: the audio could not be read
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_CutRule_nativeQuietest(
    env: JNIEnv, _: JClass, part: jni::objects::JFloatArray, sample_rate: jint,
) -> jint {
    let Ok(n) = env.get_array_length(&part) else { return -1 };
    let mut a = vec![0f32; n as usize];
    if env.get_float_array_region(&part, 0, &mut a).is_err() { return -1; }
    catch_unwind(|| crate::flow::cut::quietest_cut(&a, sample_rate.max(0) as usize) as jint).unwrap_or(-1)
}

/// setting rustFlow: the gate of one recorder (flow::gate); 0 after a panic
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustGate_nativeNew(_: JNIEnv, _: JClass, ratio: jdouble) -> jlong {
    catch_unwind(|| Box::into_raw(Box::new(Gate::new(ratio))) as jlong).unwrap_or(0)
}

/// # Safety
/// `gate` comes from nativeNew; RustGate.java sets its own to 0 before this, under the lock of every other call
#[no_mangle]
pub unsafe extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustGate_nativeFree(_: JNIEnv, _: JClass, gate: jlong) {
    drop(Box::from_raw(gate as *mut Gate));
}

/// # Safety
/// `gate` is a live gate of nativeNew and RustGate.java calls one at a time
#[no_mangle]
pub unsafe extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustGate_nativeNear(
    _: JNIEnv, _: JClass, gate: jlong, level: jdouble, relief: jboolean,
) -> jboolean {
    (*(gate as *const Gate)).near(level, relief != 0) as jboolean
}

/// # Safety
/// as nativeNear
#[no_mangle]
pub unsafe extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustGate_nativeObserve(
    _: JNIEnv, _: JClass, gate: jlong, level: jdouble, voice: jboolean, near: jboolean, relief: jboolean,
) {
    let g = &mut *(gate as *mut Gate);
    let _ = catch_unwind(AssertUnwindSafe(|| {
        g.observe(level, voice != 0);
        if relief != 0 { g.relieve(level, voice != 0, near != 0); }
    }));
}

/// # Safety
/// as nativeNear
#[no_mangle]
pub unsafe extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustGate_nativeSetCap(
    _: JNIEnv, _: JClass, gate: jlong, cap: jdouble,
) {
    (*(gate as *mut Gate)).set_cap(cap);
}

/// # Safety
/// as nativeNear
#[no_mangle]
pub unsafe extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustGate_nativeReset(_: JNIEnv, _: JClass, gate: jlong) {
    (*(gate as *mut Gate)).reset();
}
