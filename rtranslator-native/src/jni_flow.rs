//! JNI of the shadow of the conversation flow (src/flow/shadow.rs) for FlowShadow.java: numbers and outcome codes only.

use crate::flow::gate::Gate;
use crate::flow::shadow::{line, with_book, Answer};
use crate::flow::sound::{goes_on, high_pass, louder, periodicity};
use jni::objects::{JClass, JDoubleArray, JFloatArray, JShortArray, JString};
use jni::sys::{jboolean, jdouble, jfloat, jint, jlong, jstring};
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
    env: JNIEnv, _: JClass, part: JFloatArray, sample_rate: jint,
) -> jint {
    let Some(a) = floats(&env, &part) else { return -1 };
    catch_unwind(|| crate::flow::cut::quietest_cut(&a, sample_rate.max(0) as usize) as jint).unwrap_or(-1)
}

fn with_gate<R>(gate: jlong, f: impl FnOnce(&mut Gate) -> R) -> Option<R> {
    let g = crate::handles::get::<Gate>(gate).ok()?;
    catch_unwind(AssertUnwindSafe(|| f(&mut crate::handles::lock(&g)))).ok()
}

/// setting rustFlow: the gate of one recorder (flow::gate); 0 after a panic
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustGate_nativeNew(_: JNIEnv, _: JClass, ratio: jdouble) -> jlong {
    catch_unwind(|| crate::handles::insert(Gate::new(ratio))).unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustGate_nativeFree(_: JNIEnv, _: JClass, gate: jlong) {
    let _ = catch_unwind(|| crate::handles::remove(gate));
}

/// 1: near, 0: not, -1: not known
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustGate_nativeNear(_: JNIEnv, _: JClass, gate: jlong, level: jdouble, relief: jboolean) -> jint {
    with_gate(gate, |g| g.near(level, relief != 0) as jint).unwrap_or(-1)
}

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustGate_nativeObserve(
    _: JNIEnv, _: JClass, gate: jlong, level: jdouble, voice: jboolean, near: jboolean, relief: jboolean,
) {
    with_gate(gate, |g| {
        g.observe(level, voice != 0);
        if relief != 0 { g.relieve(level, voice != 0, near != 0); }
    });
}

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustGate_nativeSetCap(_: JNIEnv, _: JClass, gate: jlong, cap: jdouble) {
    with_gate(gate, |g| g.set_cap(cap));
}

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustGate_nativeReset(_: JNIEnv, _: JClass, gate: jlong) {
    with_gate(gate, Gate::reset);
}

fn shorts(env: &JNIEnv, a: &JShortArray, from: usize, to: usize) -> Option<Vec<i16>> {
    let mut v = vec![0i16; to.checked_sub(from)?];
    env.get_short_array_region(a, from as i32, &mut v).ok()?;
    Some(v)
}

fn floats(env: &JNIEnv, a: &JFloatArray) -> Option<Vec<f32>> {
    let mut v = vec![0f32; env.get_array_length(a).ok()? as usize];
    env.get_float_array_region(a, 0, &mut v).ok()?;
    Some(v)
}

/// setting rustFlow: the most periodic 32 ms (flow::sound::periodicity); below 0: the sound could not be read
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustSound_nativePeriodicity(
    env: JNIEnv, _: JClass, audio: JFloatArray, sample_rate: jint,
) -> jdouble {
    let Some(a) = floats(&env, &audio) else { return -1.0 };
    catch_unwind(|| periodicity(&a, sample_rate.max(0) as usize, 1e-8_f64.next_down())).unwrap_or(-1.0)
}

/// as nativePeriodicity, for buffer[begin, end)
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustSound_nativePeriodicityShort(
    env: JNIEnv, _: JClass, buffer: JShortArray, begin: jint, end: jint, sample_rate: jint,
) -> jdouble {
    let Some(a) = shorts(&env, &buffer, begin.max(0) as usize, end.max(0) as usize) else { return -1.0 };
    catch_unwind(|| periodicity(&a, sample_rate.max(0) as usize, 0.0)).unwrap_or(-1.0)
}

/// setting rustFlow: whether the end of the part is still a voice (flow::sound::goes_on): 1, 0, or -1 when not known
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustSound_nativeGoesOn(
    env: JNIEnv, _: JClass, part: JFloatArray, voices: JFloatArray, sample_rate: jint,
) -> jint {
    let (Some(p), Some(v)) = (floats(&env, &part), floats(&env, &voices)) else { return -1 };
    catch_unwind(|| goes_on(&p, &v, sample_rate.max(0) as usize) as jint).unwrap_or(-1)
}

/// setting rustFlow: makes the window louder where it is (flow::sound::louder); false: left as it was
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustSound_nativeLouder(
    env: JNIEnv, _: JClass, window: JShortArray,
) -> jboolean {
    let Ok(n) = env.get_array_length(&window) else { return 0 };
    let Some(w) = shorts(&env, &window, 0, n as usize) else { return 0 };
    let Ok(l) = catch_unwind(|| louder(&w)) else { return 0 };
    env.set_short_array_region(&window, 0, &l).is_ok() as jboolean
}

/// setting rustFlow: buffer[offset, offset + n) through the high-pass filter and its 16-bit copy (flow::sound::high_pass);
/// false: nothing was written
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustSound_nativeHighPass(
    env: JNIEnv, _: JClass, filter: JDoubleArray, buffer: JFloatArray, copy: JShortArray, offset: jint, n: jint, gain: jfloat,
) -> jboolean {
    let mut f = [0f64; 9];
    let mut x = vec![0f32; n.max(0) as usize];
    if env.get_double_array_region(&filter, 0, &mut f).is_err() || env.get_float_array_region(&buffer, offset, &mut x).is_err() { return 0; }
    let Ok(s) = catch_unwind(AssertUnwindSafe(|| high_pass(&mut f, &mut x, gain))) else { return 0 };
    (env.set_short_array_region(&copy, offset, &s).is_ok() && env.set_float_array_region(&buffer, offset, &x).is_ok()
        && env.set_double_array_region(&filter, 0, &f).is_ok()) as jboolean
}
