//! JNI of the shadow of the conversation flow (src/flow/shadow.rs) for FlowShadow.java: numbers and outcome codes only.

use crate::flow::gate::Gate;
use crate::flow::recorder::{Read, Recorder, Settings};
use crate::flow::shadow::{line, with_book, Answer};
use crate::flow::sound::{goes_on, high_pass, louder, periodicity};
use jni::objects::{JCharArray, JClass, JDoubleArray, JFloatArray, JLongArray, JObjectArray, JShortArray, JString};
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

fn with_recorder<R>(recorder: jlong, f: impl FnOnce(&mut Recorder) -> R) -> Option<R> {
    let r = crate::handles::get::<Recorder>(recorder).ok()?;
    catch_unwind(AssertUnwindSafe(|| f(&mut crate::handles::lock(&r)))).ok()
}

/// setting rustFlow: the recording of one run of the audio thread (flow::recorder); 0 after a panic
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustRecorder_nativeNew(
    _: JNIEnv, _: JClass, sample_rate: jint, ring: jint, session_start: jlong,
) -> jlong {
    catch_unwind(|| crate::handles::insert(Recorder::new(sample_rate.max(0) as usize, ring.max(0) as usize, session_start))).unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustRecorder_nativeFree(_: JNIEnv, _: JClass, recorder: jlong) {
    let _ = catch_unwind(|| crate::handles::remove(recorder));
}

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustRecorder_nativePush(
    env: JNIEnv, _: JClass, recorder: jlong, ring: JFloatArray, from: jint, to: jint,
) {
    let mut x = vec![0f32; (to - from).max(0) as usize];
    if env.get_float_array_region(&ring, from, &mut x).is_ok() { with_recorder(recorder, |r| r.push(&x)); }
}

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustRecorder_nativeEnd(
    _: JNIEnv, _: JClass, recorder: jlong, manual: jboolean,
) {
    with_recorder(recorder, |r| r.end(manual != 0, &mut Vec::new()));
}

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustRecorder_nativeDismiss(_: JNIEnv, _: JClass, recorder: jlong) {
    with_recorder(recorder, Recorder::dismiss);
}

/// one read (`input`: see RustRecorder.compare) and the state after it; false: `state` is not written
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustRecorder_nativeRead(
    env: JNIEnv, _: JClass, recorder: jlong, input: JLongArray, state: JLongArray,
) -> jboolean {
    let mut i = [0i64; 14];
    if env.get_long_array_region(&input, 0, &mut i).is_err() { return 0; }
    let on = |bit: i64| i[6] & bit != 0;
    let settings = Settings { flags: i[1] as i32, pre_roll: i[2], speech_timeout: i[3] };
    let read = Read {
        now: i[4], speech_at: i[5], voice: on(1), speech: on(2), voicing: f64::from_bits(i[7] as u64), missed: on(128).then_some((i[8], i[9] as u32, i[10] as u32)),
        hold: on(4), in_voice: on(8), sentence_for: i[11], mid_found: on(256).then_some((i[12], i[13])), mid_busy: on(16), gate_open: on(32), muted: on(64),
    };
    let after = with_recorder(recorder, |r| { r.read(i[0].max(0) as usize, &settings, &read); r.snapshot() });
    after.is_some_and(|s| env.set_long_array_region(&state, 0, &s).is_ok()) as jboolean
}

/// setting rustFlow: the answer for a two-language part (flow::choose::two) from what Recognizer.java found out (RustChoice.java):
/// the answer in the low 4 bits (15: a fact is missing), the facts read (13 bits), the missing fact (4 bits), bit 21: only the
/// first 3 s of the part are wanted; -1 after a panic
#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_RustChoice_nativeTwo(
    mut env: JNIEnv, _: JClass, flags: jint, audio_ms: jlong, speech_reads: jint, facts: jint, loud: jdouble,
    ja: JString, ja_score: jdouble, ne: JString, ne_score: jdouble, vi: JString, vi_score: jdouble,
) -> jint {
    use crate::flow::choose::{two, Answer, Heard, Lang, Need, Part};
    let on = |bit: i32| flags >> bit & 1 != 0;
    let lang = |bits: i32| match bits & 3 { 0 => Lang::Ja, 1 => Lang::Ne, _ => Lang::Vi };
    let fact = |n: i32| match facts >> (2 * n) & 3 { 0 => None, f => Some(f == 2) };
    let mut heard = |s: &JString, score: f64| {
        if s.is_null() { return None; }
        let text: String = env.get_string(s).ok()?.into();
        Some(Some(Heard { text, score, ..Default::default() }))
    };
    let mut heard = [heard(&ja, ja_score), heard(&ne, ne_score), heard(&vi, vi_score)];
    for (l, h) in heard.iter_mut().enumerate() { if h.is_none() && on(14 + l as i32) { *h = Some(None); } }
    if let Some(Some(h)) = &mut heard[0] { (h.no_voice, h.sounds_vietnamese) = (on(12), on(13)); }
    let p = Part {
        langs: [lang(flags), lang(flags >> 2)], audio_ms, speech_reads, usable: [on(4), on(5), on(6)], first: [on(7), on(8), on(9)], guard: on(10), ahead: on(11),
        heard, only: [fact(0), fact(1), fact(2)], made_up: [fact(3), fact(4), fact(5)], voiced: fact(6), any_voice: fact(7), nepali_start: fact(8),
        loud: (loud >= 0.0).then_some(loud),
    };
    catch_unwind(|| {
        let (answer, used) = two(&p);
        used as jint * 16 | match answer {
            Ok(Answer::Take(l)) => l as jint,
            Ok(Answer::Unheard) => 3,
            Ok(Answer::Nothing) => 4,
            Ok(Answer::NoModel) => 5,
            Err(n) => 15 | (n.bit().trailing_zeros() as jint) << 17 | (matches!(n, Need::NepaliStart(ms) if ms < 8000) as jint) << 21,
        }
    }).unwrap_or(-1)
}

/// setting rustFlow: the held part of a conversation in Rust (flow::held) beside HeldPart.java
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_HeldPart_nativeNew(_: JNIEnv, _: JClass) -> jlong {
    catch_unwind(|| crate::handles::insert(crate::flow::held::Holder::default())).unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_HeldPart_nativeFree(_: JNIEnv, _: JClass, holder: jlong) {
    let _ = catch_unwind(|| crate::handles::remove(holder));
}

/// One event (`what`: 0 heard, 1 voice, 2 due, 3 flush, 4 only the state; `input`: see HeldPart.ask); `out`: see HeldPart.Out; the texts
/// {alone, text, held, wrong}; null after a panic.
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_HeldPart_nativeAsk<'a>(
    mut env: JNIEnv<'a>, _: JClass<'a>, holder: jlong, what: jint, text: JCharArray<'a>, input: JLongArray<'a>, out: JLongArray<'a>,
) -> JObjectArray<'a> {
    use crate::flow::held::{End, Heard, Holder, Lang};
    let null = || JObjectArray::from(jni::objects::JObject::null());
    let mut i = [0i64; 6];
    if env.get_long_array_region(&input, 0, &mut i).is_err() { return null(); }
    let mut units = vec![0u16; if text.is_null() { 0 } else { env.get_array_length(&text).unwrap_or(0) as usize }];
    if !units.is_empty() && env.get_char_array_region(&text, 0, &mut units).is_err() { return null(); }
    let (now, selected, on) = (i[0], [i[1] as i32, i[2] as i32], |bit: i64| i[5] >> bit & 1 != 0);
    let done = catch_unwind(AssertUnwindSafe(|| {
        let h = crate::handles::get::<Holder>(holder).ok()?;
        let mut h = crate::handles::lock(&h);
        let split = |end: End| match end {
            End::Translate(t) => (1, Some(t)),
            End::Nothing(t) => (2, Some(t)),
            End::OtherLanguage(t) => (3, Some(t)),
            End::Wait => (4, None),
        };
        let mut o = [0i64; 9];
        let mut texts = [None, None, None, None];
        let before = match what {
            0 => {
                let lang = Lang { id: i[3] as i32, ja: on(0) };
                let r = h.heard(Heard { text: units, lang, recording: i[4] as i32, cap_cut: on(1), lead_spoken: on(2), goes_on: on(3), cap_join: on(4), whole_now: on(5) }, selected, now);
                (o[2], texts[1]) = split(r.end);
                (o[3], o[4]) = (r.held as i64, r.dropped as i64);
                texts[3] = r.wrong;
                r.before
            }
            1 => { h.voice(on(0), now); None }
            2 => h.due(on(0), on(1), selected, now).unwrap_or_else(|look| { o[5] = look; None }),
            3 => h.flush(selected),
            _ => None,
        };
        if let Some((end, lang)) = before { (o[0], texts[0]) = split(end); o[1] = lang.id as i64; }
        if let Some(held) = h.held() {
            o[6] = h.at(now).unwrap_or(0);
            (o[7], o[8]) = (held.since, held.lang.id as i64);
            texts[2] = Some(held.text.clone());
        }
        Some((o, texts))
    }));
    let Ok(Some((o, texts))) = done else { return null() };
    let made = (|| -> jni::errors::Result<JObjectArray<'a>> {
        env.set_long_array_region(&out, 0, &o)?;
        let all = env.new_object_array(4, "java/lang/String", jni::objects::JObject::null())?;
        for (n, t) in texts.iter().enumerate() {
            if let Some(t) = t { let s = env.new_string(crate::flow::held::string(t))?; env.set_object_array_element(&all, n as i32, s)?; }
        }
        Ok(all)
    })();
    made.unwrap_or_else(|_| null())
}

enum Twin { Parts(crate::flow::row::Parts), Row(crate::flow::row::Listening), Turn }

/// setting rustFlow: `kind` 0 HandedParts, 1 InstantRow, 2 TurnRule beside the Java object (RustTwin.java); 0 after a panic
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_tools_RustTwin_nativeNew(_: JNIEnv, _: JClass, kind: jint) -> jlong {
    catch_unwind(|| crate::handles::insert(match kind { 0 => Twin::Parts(Default::default()), 1 => Twin::Row(Default::default()), _ => Twin::Turn })).unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_tools_RustTwin_nativeFree(_: JNIEnv, _: JClass, twin: jlong) {
    let _ = catch_unwind(|| crate::handles::remove(twin));
}

/// one call of the Java object: its number and arguments (see HandedParts.java and InstantRow.java), and what Rust answers and
/// holds after it in `out`; false: failed
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_tools_RustTwin_nativeAsk(env: JNIEnv, _: JClass, twin: jlong, what: jint, input: JLongArray, out: JLongArray) -> jboolean {
    use crate::flow::row::{Change, Part};
    let mut i = [0i64; 4];
    if env.get_long_array_region(&input, 0, &mut i).is_err() { return 0; }
    let done = catch_unwind(AssertUnwindSafe(|| -> Option<[i64; 8]> {
        let t = crate::handles::get::<Twin>(twin).ok()?;
        let mut t = crate::handles::lock(&t);
        Some(match &mut *t {
            Twin::Parts(p) => {
                let mut o = [0; 8];
                match what {
                    0 => p.handed(Part { utterance: i[0], recording: i[1], cap_cut: i[2] != 0, lead_spoken: i[3] != 0 }),
                    1 => if let Some((a, lost)) = p.answered(i[0]) { o[..4].copy_from_slice(&[1 + a.utterance, a.recording, a.cap_cut as i64 | (a.lead_spoken as i64) << 1, lost]); },
                    _ => o[0] = p.waits(i[0]) as i64,
                }
                o[4..].copy_from_slice(&[p.len() as i64, p.lost, p.twice, p.unknown]);
                o
            }
            Twin::Turn => {
                use crate::flow::turn::{turn, History, Sentence, Settings, Turn};
                let on = |bit: i64| i[3] & bit != 0;
                let sentence = Sentence { waited_ms: i[0], behind: i[1], chars: (i[2] >> 32) as usize, trimmed: i[2] as u32 as usize, voice: on(16), planned: on(32), keep: on(64) };
                let bits = match turn(&sentence, &Settings { drop_stale: on(1), long_keeps_history: on(2), last_turn: on(4), no_examples: on(8) }) {
                    Turn::Stale => 1,
                    Turn::Translate { history, examples } => (match history { History::All => 0, History::LastTurn => 6, History::None => 2 }) | if examples { 0 } else { 8 },
                };
                [bits, 0, 0, 0, 0, 0, 0, 0]
            }
            Twin::Row(r) => {
                let (now, arg) = (i[0], i[1]);
                let mut answer = 0;
                let c = match what {
                    0 => r.voice_started(now, arg),
                    1 => r.voice_ended(now),
                    2 => { r.handed(now); Change::default() }
                    3 => { r.answered(now); Change::default() }
                    4 => r.dropped(now),
                    5 => { answer = r.take_over(); Change::default() }
                    6 => r.after_take_over(now, arg),
                    7 => { answer = r.provisional_text() as i64; Change::default() }
                    8 => r.reset(),
                    9 => r.remove(),
                    10 => r.tick(now, arg != 0),
                    _ => { answer = r.expected(now) as i64; Change::default() }
                };
                [c.remove, c.show, c.again as i64, answer, r.id(), r.shows_text() as i64, 0, 0]
            }
        })
    }));
    matches!(done, Ok(Some(o)) if env.set_long_array_region(&out, 0, &o).is_ok()) as jboolean
}

/// `base` null: whether the base model hears the part too (flow::ne_digits::ask); else whether its text is taken
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_ParakeetNeBase_nativeDigits(
    mut env: JNIEnv, _: JClass, text: JString, base: JString,
) -> jboolean {
    let mut read = |s: &JString| env.get_string(s).ok().map(String::from);
    let Some(t) = read(&text) else { return 0 };
    let b = if base.is_null() { None } else { let Some(b) = read(&base) else { return 0 }; Some(b) };
    catch_unwind(|| match &b { None => crate::flow::ne_digits::ask(&t), Some(b) => crate::flow::ne_digits::take(&t, b) }).unwrap_or(false) as jboolean
}
