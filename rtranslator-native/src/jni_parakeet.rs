//! magi.265: JNI of the native Parakeet (src/parakeet.rs) for ParakeetJa: one call per part instead of one per
//! prediction / joint run.

use jni::objects::{JByteArray, JClass, JDoubleArray, JFloatArray, JObjectArray, JString};
use jni::sys::{jlong, jstring};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::Mutex;

use crate::parakeet::{Hotwords, Parakeet};

pub struct Native {
    p: Parakeet,
    hw: Mutex<Option<Hotwords>>,
    fixes: Mutex<String>,
    /// the pieces of asr_sentence_terms.bin so far
    pieces: Mutex<Vec<u8>>,
}

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_ParakeetJa_nativeLoad(env: JNIEnv, _: JClass, dir: JString) -> jlong { load(env, dir, true) }

/// nativeLoad without the CPU encoder: the TPU does the encoding (nativeCpuEncoder)
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_ParakeetJa_nativeLoadNoEncoder(env: JNIEnv, _: JClass, dir: JString) -> jlong { load(env, dir, false) }

fn load(mut env: JNIEnv, dir: JString, with_encoder: bool) -> jlong {
    let Ok(d) = env.get_string(&dir) else { return 0 };
    let d: String = d.into();
    match catch_unwind(|| Parakeet::load_with(&d, with_encoder)) {
        Ok(Ok(p)) => crate::handles::insert_shared(Native { p, hw: Mutex::new(None), fixes: Mutex::default(), pieces: Mutex::default() }),
        Ok(Err(e)) => { crate::log::info("parakeet_ja", &format!("native load: {e}")); 0 }
        Err(_) => 0,
    }
}

fn strings(env: &mut JNIEnv, a: &JObjectArray) -> Vec<String> {
    let mut v = vec![];
    if a.is_null() { return v; }
    let n = env.get_array_length(a).unwrap_or(0);
    for i in 0..n {
        let Ok(o) = env.get_object_array_element(a, i) else { continue };
        let s = JString::from(o);
        if let Ok(x) = env.get_string(&s) { v.push(x.into()); }
        let _ = env.delete_local_ref(s);
    }
    v
}

/// the names and terms favoured (parakeet.rs Hotwords); returns names kept * 100000 + terms kept
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_ParakeetJa_nativeSetNames<'l>(mut env: JNIEnv<'l>, _: JClass, handle: jlong, names: JObjectArray<'l>, terms: JObjectArray<'l>) -> jlong {
    let Ok(n) = crate::handles::get_shared::<Native>(handle) else { return -1 };
    let (names, terms) = (strings(&mut env, &names), strings(&mut env, &terms));
    // magi.382 (desk check): built from the user's names and the term tables; a panic here crossed the JNI boundary
    // (the only Parakeet entry doing work outside catch_unwind) and aborted the app: the table set before is kept
    let hw = if names.is_empty() && terms.is_empty() { None } else {
        match catch_unwind(AssertUnwindSafe(|| Hotwords::new(&names, &terms, &n.p.vocab))) {
            Ok(h) => Some(h),
            Err(_) => { crate::log::info("parakeet_ja", "hotwords not built (panic): the previous table kept"); return -1; }
        }
    };
    let r = hw.as_ref().map_or(0, |h| h.names() as jlong * 100000 + h.term_count as jlong);
    *n.hw.lock().unwrap_or_else(|e| e.into_inner()) = hw;
    r
}

/// care terms put right by their sound after the decoding (src/sound_repair.rs); `terms` null or empty: off. Returns the
/// number of terms kept, -1 on an error
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_ParakeetJa_nativeSetSoundTerms<'l>(mut env: JNIEnv<'l>, _: JClass, handle: jlong, terms: JString<'l>, guard: JString<'l>, cues: JString<'l>) -> jni::sys::jint {
    let Ok(n) = crate::handles::get_shared::<Native>(handle) else { return -1 };
    let mut read = |s: &JString| -> String { if s.is_null() { String::new() } else { env.get_string(s).map(|x| x.into()).unwrap_or_default() } };
    let (terms, guard, cues) = (read(&terms), read(&guard), read(&cues));
    let Ok(t) = catch_unwind(AssertUnwindSafe(|| crate::sound_repair::SoundTerms::new(&terms, &guard, &cues, &n.p.vocab))) else { return -1 };
    let kept = t.len();
    *n.p.sound.write().unwrap_or_else(|e| e.into_inner()) = (kept > 0).then(|| std::sync::Arc::new(t));
    kept as jni::sys::jint
}

/// the user's own words, put right by their readings (src/my_words.rs); `rows` null or empty: off. Returns the number of
/// words kept, -1 on an error
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_ParakeetJa_nativeSetMyWords<'l>(mut env: JNIEnv<'l>, _: JClass, handle: jlong, rows: JString<'l>, guard: JString<'l>) -> jni::sys::jint {
    let Ok(n) = crate::handles::get_shared::<Native>(handle) else { return -1 };
    let mut read = |s: &JString| -> String { if s.is_null() { String::new() } else { env.get_string(s).map(|x| x.into()).unwrap_or_default() } };
    let (rows, guard) = (read(&rows), read(&guard));
    let words = if rows.is_empty() { None } else {
        let Ok(m) = catch_unwind(AssertUnwindSafe(|| crate::my_words::MyWords::new(&rows, &guard, &n.p.vocab))) else { return -1 };
        Some(m).filter(|m| !m.is_empty())
    };
    let kept = words.as_ref().map_or(0, |m| m.len());
    *n.p.mine.write().unwrap_or_else(|e| e.into_inner()) = words.map(std::sync::Arc::new);
    kept as jni::sys::jint
}

/// the terms chosen by the sentence as well (src/sentence_repair.rs): resources/jane/asr_sentence_terms.bin, handed over
/// in pieces so that it is never whole in the Java memory. `piece` null: off; `n` > 0: its first `n` bytes are the next
/// ones; `n` 0: that was all. Returns 1 when the choice is ready to be used, 0 otherwise
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_ParakeetJa_nativeSentenceTerms<'l>(env: JNIEnv<'l>, _: JClass, handle: jlong, piece: JByteArray<'l>, n: jni::sys::jint) -> jni::sys::jint {
    let Ok(p) = crate::handles::get_shared::<Native>(handle) else { return 0 };
    let mut pieces = p.pieces.lock().unwrap_or_else(|e| e.into_inner());
    if !piece.is_null() && n > 0 {
        if pieces.is_empty() { pieces.reserve_exact(crate::sentence_repair::FILE_ROOM); }
        let mut next = vec![0i8; n as usize];
        if env.get_byte_array_region(&piece, 0, &mut next).is_ok() { pieces.extend(next.into_iter().map(|b| b as u8)); }
        return 0;
    }
    let file = std::mem::take(&mut *pieces);
    let ready = if piece.is_null() { None } else { catch_unwind(|| crate::sentence_repair::SentenceTerms::read(&file)).ok().flatten() };
    let on = ready.is_some();
    *p.p.sentence.write().unwrap_or_else(|e| e.into_inner()) = ready.map(std::sync::Arc::new);
    on as jni::sys::jint
}

/// what the last part's repair changed, one per line: written, term, difference in log probability, distance in sound,
/// and "ear" when only the sounds that were said led to the place (src/sentence_repair.rs)
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_ParakeetJa_nativeSoundFixes<'l>(env: JNIEnv<'l>, _: JClass, handle: jlong) -> jstring {
    let Ok(n) = crate::handles::get_shared::<Native>(handle) else { return std::ptr::null_mut() };
    let s = n.fixes.lock().unwrap_or_else(|e| e.into_inner()).clone();
    env.new_string(s).map(|j| j.into_raw()).unwrap_or(std::ptr::null_mut())
}

/// the text, or null on an error; stats: log prob, feature ms, encoder ms, decoding ms, frames, tokens,
/// prediction runs, joint runs, names by CTC spotting, ms of the repair by sound, how Vietnamese it sounds (above 0: it
/// does; NaN: not known for this model), the frames of the last piece and of the CTC tail's first (-1: no tail),
/// how sure the CTC head was for each piece (NaN: not known)
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_ParakeetJa_nativeTranscribe<'l>(env: JNIEnv<'l>, _: JClass, handle: jlong, pcm: JFloatArray<'l>, valid: jni::sys::jint, stats: JDoubleArray<'l>) -> jstring {
    let Ok(n) = crate::handles::get_shared::<Native>(handle) else { return std::ptr::null_mut() };
    let len = env.get_array_length(&pcm).unwrap_or(0) as usize;
    let mut a = vec![0f32; len];
    if env.get_float_array_region(&pcm, 0, &mut a).is_err() { return std::ptr::null_mut(); }
    let r = catch_unwind(AssertUnwindSafe(|| {
        let mut g = n.hw.lock().unwrap_or_else(|e| e.into_inner());
        n.p.transcribe_valid(&a, if valid < 0 { usize::MAX } else { valid as usize }, g.as_mut())
    }));
    written(env, &n, r, stats)
}

/// what nativeTranscribe gives back for a recognition: the text (with the CTC head's after it when asked), the statistics
/// and the repairs kept for nativeSoundFixes
fn written<'l>(env: JNIEnv<'l>, n: &Native, r: std::thread::Result<Result<crate::parakeet::Output, String>>, stats: JDoubleArray<'l>) -> jstring {
    match r {
        Ok(Ok(o)) => {
            *n.fixes.lock().unwrap_or_else(|e| e.into_inner()) = o.fixes.iter().map(|f| format!("{}\t{}\t{:.1}\t{:.2}{}\n", f.from, f.to, f.gap, f.distance, if f.read { "\tear" } else { "" })).collect();
            let s = [o.log_prob, o.feat_ms as f64, o.enc_ms as f64, o.dec_ms as f64, o.frames as f64, o.tokens as f64, o.pred_runs as f64, o.joint_runs as f64, o.spotted as f64, o.fix_ms, o.vietnamese.map_or(f64::NAN, |v| v as f64),
                o.tail_at.map_or(-1.0, |a| a.0 as f64), o.tail_at.map_or(-1.0, |a| a.1 as f64), o.ctc_sure.unwrap_or(f64::NAN),
                o.sentence_cut.map_or(-1.0, |c| c.0 as f64), o.sentence_cut.map_or(-1.0, |c| c.1 as f64)];
            if !stats.is_null() {
                let m = (env.get_array_length(&stats).unwrap_or(0) as usize).min(s.len());
                let _ = env.set_double_array_region(&stats, 0, &s[..m]);
            }
            // magi.365: with the CTC check on, the CTC head's text and its tail after the transducer's last piece follow
            // the text, each after a unit separator (U+001F)
            let out = match o.ctc_text { Some(c) => format!("{}\u{1f}{}\u{1f}{}", o.text, c, o.ctc_tail), None => o.text };
            env.new_string(out).map(|j| j.into_raw()).unwrap_or(std::ptr::null_mut())
        }
        Ok(Err(e)) => { crate::log::info("parakeet_ja", &format!("native transcribe: {e}")); std::ptr::null_mut() }
        Err(_) => std::ptr::null_mut(),
    }
}

/// The TPU trial, first half: the features of `pcm` for an encoder of `t` frames, written into `features` ([t][80]
/// frame-major) and `mask` ([t]). Returns the sound's frames (the encoder's output then holds (frames - 1) / 8 + 1 of
/// its own), or -1 when the sound is longer than `t` frames (or on an error): the caller then recognises as before
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_ParakeetJa_nativeFeaturesFixed<'l>(env: JNIEnv<'l>, _: JClass, handle: jlong, pcm: JFloatArray<'l>, valid: jni::sys::jint, features: JFloatArray<'l>, mask: JFloatArray<'l>) -> jni::sys::jint {
    let Ok(n) = crate::handles::get_shared::<Native>(handle) else { return -1 };
    let len = env.get_array_length(&pcm).unwrap_or(0) as usize;
    let t = env.get_array_length(&mask).unwrap_or(0) as usize;
    let mut a = vec![0f32; len];
    if t == 0 || env.get_float_array_region(&pcm, 0, &mut a).is_err() { return -1; }
    let r = catch_unwind(AssertUnwindSafe(|| n.p.features_fixed(&a, if valid < 0 { usize::MAX } else { valid as usize }, t)));
    match r {
        Ok(Some((x, m, frames))) => {
            if env.get_array_length(&features).unwrap_or(0) as usize != x.len() { return -1; }
            if env.set_float_array_region(&features, 0, &x).is_err() || env.set_float_array_region(&mask, 0, &m).is_err() { return -1; }
            frames as jni::sys::jint
        }
        _ => -1,
    }
}

/// The TPU trial, second half: the text from an encoder output computed elsewhere, `enc` [frames][d] frame-major as
/// `encode` gives it, `len` its valid frames. With `stats` (as nativeTranscribe, feature and encoder ms left 0) the names
/// and the repairs by sound work as in nativeTranscribe; without, the plain decoding. Null on an error
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_ParakeetJa_nativeTranscribeEncoded<'l>(env: JNIEnv<'l>, _: JClass, handle: jlong, enc: JFloatArray<'l>, d: jni::sys::jint, len: jni::sys::jint, stats: JDoubleArray<'l>) -> jstring {
    let Ok(n) = crate::handles::get_shared::<Native>(handle) else { return std::ptr::null_mut() };
    let size = env.get_array_length(&enc).unwrap_or(0) as usize;
    let (d, len) = (d.max(0) as usize, len.max(0) as usize);
    if d == 0 || len == 0 || len * d > size { return std::ptr::null_mut(); }
    let mut a = vec![0f32; size];
    if env.get_float_array_region(&enc, 0, &mut a).is_err() { return std::ptr::null_mut(); }
    if stats.is_null() {
        return match catch_unwind(AssertUnwindSafe(|| n.p.decode(&a, d, len, None))) {
            Ok(Ok(o)) => env.new_string(o.0).map(|j| j.into_raw()).unwrap_or(std::ptr::null_mut()),
            Ok(Err(e)) => { crate::log::info("parakeet_ja", &format!("native transcribe encoded: {e}")); std::ptr::null_mut() }
            Err(_) => std::ptr::null_mut(),
        };
    }
    let r = catch_unwind(AssertUnwindSafe(|| {
        let mut g = n.hw.lock().unwrap_or_else(|e| e.into_inner());
        n.p.transcribe_encoded(&a[..len * d], d, len, g.as_mut())
    }));
    written(env, &n, r, stats)
}

#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_ParakeetJa_nativeFree(_: JNIEnv, _: JClass, handle: jlong) {
    crate::handles::remove(handle);
}

/// The TPU does the encoding: the CPU encoder's weights are let go (about 640 MB); a part for the CPU loads them
/// again by itself. `load` true loads them now (ahead of a part known to be long). Returns whether anything changed.
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_ParakeetJa_nativeCpuEncoder(_: JNIEnv, _: JClass, handle: jlong, load: jni::sys::jboolean) -> jni::sys::jboolean {
    let Ok(n) = crate::handles::get_shared::<Native>(handle) else { return 0 };
    catch_unwind(AssertUnwindSafe(|| if load != 0 { !n.p.has_encoder() && n.p.need_encoder().is_ok() } else { n.p.release_encoder() })).unwrap_or(false) as jni::sys::jboolean
}

/// magi.365: setting parakeetCtcCheck (off by default): the CTC head as a second opinion on every part
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_ParakeetJa_nativeSetCtcCheck(_: JNIEnv, _: JClass, on: jni::sys::jboolean) {
    crate::parakeet::CTC_CHECK.store(on != 0, std::sync::atomic::Ordering::Relaxed);
}

/// the CTC head's sureness alone (parakeet::CTC_SURE)
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_ParakeetJa_nativeSetCtcSure(_: JNIEnv, _: JClass, on: jni::sys::jboolean) {
    crate::parakeet::CTC_SURE.store(on != 0, std::sync::atomic::Ordering::Relaxed);
}

/// a hearing ahead of the cut that nobody waits for any more is stopped (true), the flag cleared when it has returned
#[no_mangle]
pub extern "system" fn Java_nie_translator_rtranslator_voice_1translation_neural_1networks_voice_ParakeetJa_nativeStopHearing(_: JNIEnv, _: JClass, on: jni::sys::jboolean) {
    crate::parakeet::STOP.store(on != 0, std::sync::atomic::Ordering::Relaxed);
}
