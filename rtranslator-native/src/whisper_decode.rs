//! Whisper's greedy decode loop in Rust: the port of Recognizer.java's decoder loop (one JNI call per
//! recognition instead of one per token, no logits copied to Java).
//!
//! Semantics are the Java loop's, step for step (forced prefix read at once or token by token, no-speech
//! probability at the SOT position, timestamp/Nepali constraints, repetition-loop cut, average log-probability of
//! the generated tokens, length cap). Two changes, both exact:
//! - a row that has finished leaves the batch: Java kept feeding it <|endoftext|> and computing its logits until
//!   the other row ended. Rows are independent in the engine (activations are quantized per position, attention is
//!   per batch row), so the remaining row's logits are bit-identical (examples/whisper_decode_check.rs);
//! - the rows' logits processing (argmax, constraints, softmax score) runs on one thread per row.
//!
//! The softmax score uses f64 `exp` like Java's `Math.exp`; libm and the JVM may round its last bit differently,
//! so a score can differ in the 16th digit (the tokens cannot: they come from comparisons of the f32 logits).

use crate::onnx::tensor::Tensor;
use crate::onnx::Session;
use std::collections::HashMap;
use std::sync::atomic::AtomicBool;
use std::sync::Arc;

pub const EOS: i32 = 50257;
pub const NO_SPEECH: usize = 50362;
pub const TIMESTAMP_BEGIN: usize = 50364;
const NE_REPETITION_PENALTY: f32 = 1.2;
const NE_NO_REPEAT_NGRAM: usize = 3;

/// How a row's logits are constrained before the argmax (Recognizer.constrainedLogits).
#[derive(Clone)]
pub enum Constraint {
    /// timestamps ruled out when one would win (withoutTimestamps)
    NoTimestamps,
    /// Nepali: allowed-token mask, repetition penalty, no repeated 3-gram, whole UTF-8
    Nepali(Arc<NeMask>),
    /// no constraint (Nepali with an unreadable mask)
    Raw,
}

/// The vocabulary's bytes (WhisperDecoder.setTokenBytes, from Java's WhisperDetokenizer): token t is
/// bytes[ends[t - 1]..ends[t]] (ends[-1] = 0); special and added tokens have none.
#[derive(Default)]
pub struct TokenBytes {
    pub bytes: Vec<u8>,
    pub ends: Vec<u32>,
}

impl TokenBytes {
    /// Token `t`'s bytes; None when `t` is outside the table or its ends do not fit the bytes.
    fn piece(&self, t: i32) -> Option<&[u8]> {
        let t = usize::try_from(t).ok()?;
        let end = *self.ends.get(t)? as usize;
        let start = if t == 0 { 0 } else { self.ends[t - 1] as usize };
        self.bytes.get(start..end)
    }
}

/// The Nepali token mask (res/raw/whisper_ne_allowed_tokens.bin) and the vocabulary's bytes.
#[derive(Default)]
pub struct NeMask {
    pub allowed: Vec<bool>,
    /// None until Java gives the bytes (detokenizer not loaded): the transcript is then not checked. A token
    /// without bytes (special, added) is not limited.
    pub pieces: Option<Arc<TokenBytes>>,
}

impl NeMask {
    /// The mask alone (no bytes: UTF-8 not checked).
    pub fn from_allowed(allowed: Vec<bool>) -> NeMask {
        NeMask { allowed, pieces: None }
    }

    fn piece(&self, t: i32) -> Option<&[u8]> {
        self.pieces.as_deref()?.piece(t)
    }
}

/// The script filter of MPtranslation (core-rs/src/script.rs) for the Nepali mask: the transcript's bytes
/// must stay a prefix of ASCII and Devanagari text (U+0900-U+097F, E0 A4|A5 80-BF). The mask lets through pieces of a
/// Devanagari letter (a lone E0, "A4 95" without its lead), each fine alone; two that do not fit together (a
/// continuation byte after a whole letter, a letter left unfinished before a space) made invalid UTF-8, U+FFFD on
/// screen, and nepaliHardScore then rejected the whole row. States: 0 at a character start, 1 after E0, 2 after
/// E0 A4|A5; None: the bytes cannot continue the text. Recognizer's DecodeLoop.neUtf8Advance is the same.
pub fn ne_utf8_advance(mut s: u8, b: &[u8]) -> Option<u8> {
    for &x in b {
        s = match (s, x) {
            (0, 0x00..=0x7F) => 0,
            (0, 0xE0) => 1,
            (1, 0xA4 | 0xA5) => 2,
            (2, 0x80..=0xBF) => 0,
            _ => return None,
        };
    }
    Some(s)
}

/// The state after the transcript so far (`generated` from `start`); None when it is already not whole text
/// (or no bytes are known: nothing to check).
fn ne_utf8_state(m: &NeMask, generated: &[i32], start: usize) -> Option<u8> {
    m.pieces.as_ref()?;
    let mut s = 0u8;
    for &t in &generated[start..] {
        if t == EOS { continue; }
        if let Some(p) = m.piece(t) { s = ne_utf8_advance(s, p)?; }
    }
    Some(s)
}

pub struct RowSpec {
    pub prefix: Vec<i64>,
    pub constraint: Constraint,
}

#[derive(Default, Debug, Clone, PartialEq)]
pub struct RowOut {
    pub tokens: Vec<i32>,
    pub logprob_sum: f64,
    pub scored: i32,
    pub no_speech: f64,
    pub hit_max: bool,
    pub looped: bool,
    /// number of repeated tokens cut (0 = none)
    pub cut: i32,
}

#[derive(Default, Debug)]
pub struct DecodeOut {
    pub rows: Vec<RowOut>,
    pub steps: i32,
    pub ms_total: f64,
    pub ms_max: f64,
}

pub struct Options {
    pub max_tokens: usize,
    pub prefix_at_once: bool,
    /// keep finished rows in the batch (the Java behaviour; for checks only)
    pub keep_finished: bool,
    /// processes the rows' logits on one thread each
    pub parallel_rows: bool,
}

struct RowState {
    spec_idx: usize,
    max: i32,
    finished: bool,
    out: RowOut,
}

/// Utils.softmax: exp(x) / sum exp(v), sequential f64 sum.
pub fn softmax(x: f32, v: &[f32]) -> f64 {
    let mut total = 0f64;
    for &a in v { total += (a as f64).exp(); }
    (x as f64).exp() / total
}

/// Utils.getIndexOfLargest: the first index of the largest value above -f32::MAX, else 0.
pub fn index_of_largest(v: &[f32]) -> i32 {
    let mut idx = 0usize;
    let mut best = -f32::MAX;
    for (i, &a) in v.iter().enumerate() {
        if a > best { idx = i; best = a; }
    }
    idx as i32
}

/// DecodeLoop.repeatedTail.
pub fn repeated_tail(seq: &[i32], from: usize) -> usize {
    let len = seq.len() as isize - from as isize;
    for k in 1..=48usize {
        let reps = if k == 1 { 6 } else if k <= 3 { 4 } else { 3 };
        if len < (k * reps) as isize { continue; }
        let n = seq.len();
        if (n - k * reps..n - k).all(|i| seq[i] == seq[i + k]) { return k * (reps - 1); }
    }
    0
}

/// The argmax of the constrained logits (Recognizer.constrainedLogits + getIndexOfLargest), without copying the
/// logits in the usual case.
fn constrained_argmax(raw: &[f32], c: &Constraint, generated: &[i32]) -> i32 {
    match c {
        Constraint::Raw => index_of_largest(raw),
        Constraint::NoTimestamps => {
            if raw.len() <= TIMESTAMP_BEGIN { return index_of_largest(raw); }
            let mut best = 0usize;
            for t in 1..raw.len() { if raw[t] > raw[best] { best = t; } }
            if best < TIMESTAMP_BEGIN { index_of_largest(raw) } else { index_of_largest(&raw[..TIMESTAMP_BEGIN]) }
        }
        Constraint::Nepali(m) => {
            let allowed = &m.allowed;
            if allowed.is_empty() { return index_of_largest(raw); }
            let mut logits = raw.to_vec();
            for (t, l) in logits.iter_mut().enumerate() {
                let ok = ((t < allowed.len() && allowed[t]) || t == EOS as usize) && t < TIMESTAMP_BEGIN;
                if !ok { *l = f32::NEG_INFINITY; }
            }
            let start = generated.len().min(3);
            let mut seen = std::collections::HashSet::new();
            for &t in &generated[start..] {
                if t >= 0 && (t as usize) < logits.len() && t != EOS && seen.insert(t) {
                    let l = &mut logits[t as usize];
                    *l = if *l > 0.0 { *l / NE_REPETITION_PENALTY } else { *l * NE_REPETITION_PENALTY };
                }
            }
            let n = NE_NO_REPEAT_NGRAM;
            let len = generated.len();
            if len - start >= n - 1 {
                let mut k = start;
                while k + n - 1 < len {
                    if (0..n - 1).all(|m| generated[k + m] == generated[len - (n - 1) + m]) {
                        let b = generated[k + n - 1];
                        if b >= 0 && (b as usize) < logits.len() && b != EOS { logits[b as usize] = f32::NEG_INFINITY; }
                    }
                    k += 1;
                }
            }
            let mut best = index_of_largest(&logits);
            // the best token that keeps the transcript whole UTF-8 (EOS always may end it)
            if let Some(s) = ne_utf8_state(m, generated, start) {
                while best != EOS && logits[best as usize] > -f32::MAX {
                    match m.piece(best) {
                        Some(p) if ne_utf8_advance(s, p).is_none() => {
                            logits[best as usize] = f32::NEG_INFINITY;
                            best = index_of_largest(&logits);
                        }
                        _ => break,
                    }
                }
            }
            best
        }
    }
}

/// One row's share of a step (the body of the Java loop for that row).
fn row_step(st: &mut RowState, spec: &RowSpec, raw: &[f32], j: usize, prefix_len: usize, first_recorded: usize, max_tokens: usize) {
    if j == first_recorded { st.out.no_speech = softmax(raw[NO_SPEECH], raw); }
    if !st.finished {
        let mut max = if j >= prefix_len { constrained_argmax(raw, &spec.constraint, &st.out.tokens) } else { index_of_largest(raw) };
        if j >= first_recorded { st.out.tokens.push(max); }
        if j >= prefix_len && max != EOS {
            let cut = repeated_tail(&st.out.tokens, 3);
            if cut > 0 {
                let n = st.out.tokens.len();
                st.out.tokens.truncate(n - cut);
                st.out.tokens.push(EOS);
                st.out.cut = cut as i32;
                crate::log::info("result", &format!("row {}: repeating tail cut ({cut} tokens), decoding stopped", st.spec_idx + 1));
                max = EOS;
                st.out.looped = true;
            }
        }
        if j >= prefix_len {
            st.out.logprob_sum += softmax(raw[max as usize], raw).ln();
            st.out.scored += 1;
        }
        st.max = max;
    }
    if j >= max_tokens + prefix_len - 4 && !st.finished {
        st.out.hit_max = true;
        st.max = EOS;
    }
    if j < prefix_len && st.max == EOS { st.max = -1; }
    if st.max == EOS { st.finished = true; }
}

/// The batch rows `keep` (positions in the current batch) of a [B, ...] tensor.
fn select_rows(t: &Tensor, keep: &[usize]) -> Result<Tensor, String> {
    let b = t.shape[0];
    let v = t.as_f32()?;
    let per = if b == 0 { 0 } else { v.len() / b };
    let mut out = Vec::with_capacity(per * keep.len());
    for &r in keep { out.extend_from_slice(&v[r * per..(r + 1) * per]); }
    let mut shape = t.shape.clone();
    shape[0] = keep.len();
    Ok(Tensor::f32(shape, out))
}

/// Decodes `rows` (1 or 2, prefixes of one length) over the encoder keys/values `enc` ([B, ...] per layer, the
/// cache initializer's output for B = rows.len()).
pub fn decode(sess: &Session, enc: Vec<(Arc<Tensor>, Arc<Tensor>)>, rows: &[RowSpec], opt: &Options, flag: Option<&AtomicBool>) -> Result<DecodeOut, String> {
    let layers = enc.len();
    let prefix_len = rows[0].prefix.len();
    if rows.is_empty() || rows.iter().any(|r| r.prefix.len() != prefix_len) || prefix_len < 4 {
        return Err("whisper decode: rows need prefixes of one length (>= 4)".into());
    }
    let first_recorded = prefix_len - 3;
    let names = sess.output_names().to_vec();
    let logits_at = names.iter().position(|n| n == "logits").ok_or("no logits output")?;
    let present_at: Vec<(usize, usize)> = (0..layers)
        .map(|i| {
            let f = |s: String| names.iter().position(|n| *n == s).ok_or(format!("no output {s}"));
            Ok((f(format!("present.{i}.decoder.key"))?, f(format!("present.{i}.decoder.value"))?))
        })
        .collect::<Result<_, String>>()?;
    // the base decoder runs natively (src/whisper_native.rs: the same logits and cache, without the interpreter)
    let native = crate::whisper_native::for_session(sess);
    let mut nst = match &native { Some(nd) => Some(nd.new_state(&enc)?), None => None };
    let mut enc = enc;
    let mut past: Vec<(Arc<Tensor>, Arc<Tensor>)> = (0..layers)
        .map(|_| { let t = Arc::new(Tensor::f32(vec![rows.len(), 12, 0, 64], vec![])); (t.clone(), t) })
        .collect();
    let mut st: Vec<RowState> = (0..rows.len()).map(|i| RowState { spec_idx: i, max: -1, finished: false, out: RowOut::default() }).collect();
    // st[active[p]] is batch position p
    let mut active: Vec<usize> = (0..rows.len()).collect();
    let mut logits: Option<Tensor> = None;
    let mut out = DecodeOut::default();
    let mut j = 1usize;
    while !st.iter().all(|s| s.finished) {
        let run_now = !(opt.prefix_at_once && j >= 2 && j <= prefix_len);
        let row_idx = if opt.prefix_at_once && j <= prefix_len { j - 1 } else { 0 };
        if run_now && nst.is_some() {
            let (nd, ns) = (native.as_ref().unwrap(), nst.as_mut().unwrap());
            if flag.is_some_and(|f| f.load(std::sync::atomic::Ordering::Relaxed)) { return Err("Exiting due to terminate flag being set to true.".into()); }   // the interpreter's message
            let ids: Vec<Vec<i64>> = active.iter().map(|&r| {
                let spec = &rows[st[r].spec_idx];
                if j <= prefix_len {
                    if opt.prefix_at_once { spec.prefix.clone() } else { vec![spec.prefix[j - 1]] }
                } else {
                    vec![st[r].max as i64]
                }
            }).collect();
            let last = if opt.prefix_at_once && j == 1 && prefix_len > 4 { 4 } else { 0 };
            let t0 = std::time::Instant::now();
            logits = Some(nd.run(ns, &ids, last)?);
            let ms = t0.elapsed().as_secs_f64() * 1000.0;
            out.steps += 1;
            out.ms_total += ms;
            out.ms_max = out.ms_max.max(ms);
        } else if run_now {
            let b = active.len();
            let ids = if j <= prefix_len {
                if opt.prefix_at_once {
                    Tensor::i64(vec![b, prefix_len], active.iter().flat_map(|&r| rows[st[r].spec_idx].prefix.iter().copied()).collect())
                } else {
                    Tensor::i64(vec![b, 1], active.iter().map(|&r| rows[st[r].spec_idx].prefix[j - 1]).collect())
                }
            } else {
                Tensor::i64(vec![b, 1], active.iter().map(|&r| st[r].max as i64).collect())
            };
            let mut inputs = HashMap::new();
            inputs.insert("input_ids".to_string(), ids);
            if opt.prefix_at_once && j == 1 && prefix_len > 4 {
                inputs.insert(crate::onnx::LAST_ROWS_INPUT.to_string(), Tensor::i64(vec![1], vec![4]));
            }
            let mut shared: HashMap<String, Arc<Tensor>> = HashMap::new();
            for i in 0..layers {
                shared.insert(format!("past_key_values.{i}.decoder.key"), past[i].0.clone());
                shared.insert(format!("past_key_values.{i}.decoder.value"), past[i].1.clone());
                shared.insert(format!("past_key_values.{i}.encoder.key"), enc[i].0.clone());
                shared.insert(format!("past_key_values.{i}.encoder.value"), enc[i].1.clone());
            }
            let t0 = std::time::Instant::now();
            let mut res = crate::onnx::with_shared_inputs(&shared, || crate::onnx::with_terminate_flag(flag, || sess.run(inputs)))?;
            drop(shared);
            let ms = t0.elapsed().as_secs_f64() * 1000.0;
            out.steps += 1;
            out.ms_total += ms;
            out.ms_max = out.ms_max.max(ms);
            past = present_at.iter().map(|&(k, v)| (Arc::new(std::mem::replace(&mut res[k], Tensor::f32(vec![0], vec![]))), Arc::new(std::mem::replace(&mut res[v], Tensor::f32(vec![0], vec![]))))).collect();
            logits = Some(std::mem::replace(&mut res[logits_at], Tensor::f32(vec![0], vec![])));
        }
        let lg = logits.as_ref().ok_or("no logits")?;
        let (pos_len, vocab) = (lg.shape[1], lg.shape[2]);
        let lv = lg.as_f32()?;
        let row_logits = |p: usize| &lv[(p * pos_len + row_idx) * vocab..(p * pos_len + row_idx + 1) * vocab];
        let max_tokens = opt.max_tokens;
        // the rows of this step: (state, logits); a finished row still kept in the batch only feeds EOS
        let mut slots: Vec<Option<&mut RowState>> = st.iter_mut().map(Some).collect();
        let work: Vec<(&mut RowState, &[f32])> = active.iter().enumerate().map(|(p, &r)| (slots[r].take().unwrap(), row_logits(p))).collect();
        if opt.parallel_rows && work.len() > 1 {
            std::thread::scope(|sc| {
                let mut it = work.into_iter();
                let first = it.next().unwrap();
                let hs: Vec<_> = it.map(|(s, l)| { let spec = &rows[s.spec_idx]; sc.spawn(move || row_step(s, spec, l, j, prefix_len, first_recorded, max_tokens)) }).collect();
                let (s, l) = first;
                row_step(s, &rows[s.spec_idx], l, j, prefix_len, first_recorded, max_tokens);
                for h in hs { h.join().unwrap(); }
            });
        } else {
            for (s, l) in work { let spec = &rows[s.spec_idx]; row_step(s, spec, l, j, prefix_len, first_recorded, max_tokens); }
        }
        // a finished row leaves the batch (the next run is after the prefix, from the cache: rows are independent)
        if !opt.keep_finished && active.len() > 1 && active.iter().any(|&r| st[r].finished) && !st.iter().all(|s| s.finished) {
            let keep: Vec<usize> = (0..active.len()).filter(|&p| !st[active[p]].finished).collect();
            if let Some(ns) = nst.as_mut() { ns.select_rows(&keep); }
            if nst.is_none() {
            past = past.iter().map(|(k, v)| Ok((Arc::new(select_rows(k, &keep)?), Arc::new(select_rows(v, &keep)?)))).collect::<Result<_, String>>()?;
            enc = enc.iter().map(|(k, v)| Ok((Arc::new(select_rows(k, &keep)?), Arc::new(select_rows(v, &keep)?)))).collect::<Result<_, String>>()?;
            }
            let lg = logits.take().unwrap();
            logits = Some(select_rows(&lg, &keep)?);
            active = keep.iter().map(|&p| active[p]).collect();
        }
        j += 1;
    }
    out.rows = st.into_iter().map(|s| s.out).collect();
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn repeated_tail_matches_decode_loop() {
        let mut v = vec![1, 2, 3];
        v.extend([7; 6]);
        assert_eq!(repeated_tail(&v, 3), 5);
        let mut v = vec![1, 2, 3];
        v.extend([7; 5]);
        assert_eq!(repeated_tail(&v, 3), 0);
        let mut v = vec![1, 2, 3, 9];
        for _ in 0..3 { v.extend([4, 5, 6, 8]); }
        assert_eq!(repeated_tail(&v, 3), 8);
    }

    #[test]
    fn argmax_and_timestamps() {
        assert_eq!(index_of_largest(&[f32::NEG_INFINITY, f32::NEG_INFINITY]), 0);
        assert_eq!(index_of_largest(&[1.0, 3.0, 3.0]), 1);
        let mut l = vec![0f32; 51865];
        l[50400] = 9.0;
        l[42] = 5.0;
        assert_eq!(constrained_argmax(&l, &Constraint::NoTimestamps, &[]), 42);
        assert_eq!(constrained_argmax(&l, &Constraint::Raw, &[]), 50400);
    }

    /// The same cases as DecodeLoopTest.nepaliUtf8 (Java): both decoders must pick the same tokens.
    pub(crate) fn ne_case() -> NeMask {
        // token: 0 "क" whole, 1 E0, 2 A4, 3 "A4 95", 4 0x95, 5 " ", 6 "95 " (end of a letter, then a space),
        // 7 E0 A4, 8 "E0 AB A7" (Gujarati), 9 "क" again (another id)
        let pieces: [&[u8]; 10] = [&[0xE0, 0xA4, 0x95], &[0xE0], &[0xA4], &[0xA4, 0x95], &[0x95], b" ", &[0x95, b' '],
            &[0xE0, 0xA4], &[0xE0, 0xAB, 0xA7], &[0xE0, 0xA4, 0x95]];
        let mut tb = TokenBytes { bytes: Vec::new(), ends: vec![0; 51865] };
        let mut end = 0u32;
        for t in 0..51865 {
            if let Some(p) = pieces.get(t) { tb.bytes.extend_from_slice(p); end += p.len() as u32; }
            tb.ends[t] = end;
        }
        NeMask { allowed: vec![true; 51865], pieces: Some(Arc::new(tb)) }
    }

    #[test]
    fn ne_utf8_states() {
        assert_eq!(ne_utf8_advance(0, "नमस्ते 12.".as_bytes()), Some(0));
        assert_eq!(ne_utf8_advance(0, &[0xE0]), Some(1));
        assert_eq!(ne_utf8_advance(1, &[0xA5]), Some(2));
        assert_eq!(ne_utf8_advance(2, &[0xBF]), Some(0));
        assert_eq!(ne_utf8_advance(0, &[0x95]), None, "a continuation byte cannot start a character");
        assert_eq!(ne_utf8_advance(1, &[0xAB]), None, "E0 AB is Gujarati");
        assert_eq!(ne_utf8_advance(1, b" "), None);
        assert_eq!(ne_utf8_advance(2, b" "), None);
        assert_eq!(ne_utf8_advance(0, "日".as_bytes()), None);
        assert_eq!(ne_utf8_advance(0, &[]), Some(0));
    }

    #[test]
    fn nepali_picks_the_best_token_that_keeps_utf8_whole() {
        let m = Arc::new(ne_case());
        let c = Constraint::Nepali(m.clone());
        let p = vec![50258, 50313, 50359];   // the 3 recorded prefix outputs (not content)
        let logits = |order: &[usize]| {
            let mut l = vec![-5f32; 51865];
            for (k, &t) in order.iter().enumerate() { l[t] = 10.0 - k as f32; }
            l
        };
        let seq = |content: &[i32]| { let mut v = p.clone(); v.extend_from_slice(content); v };
        // at a character start a lone continuation byte (4) or "95 " (6) cannot come: "क" (0)
        assert_eq!(constrained_argmax(&logits(&[4, 6, 0]), &c, &seq(&[])), 0);
        // after E0: "A4 95" (3) finishes क; A4 alone (2) is fine too; Gujarati AB is not (8 starts with E0: not after E0)
        assert_eq!(constrained_argmax(&logits(&[5, 8, 3]), &c, &seq(&[1])), 3);
        assert_eq!(constrained_argmax(&logits(&[0, 2]), &c, &seq(&[1])), 2);
        // after E0 A4: 0x95 (4) or "95 " (6); not a space (5) nor a whole letter (0)
        assert_eq!(constrained_argmax(&logits(&[5, 0, 6]), &c, &seq(&[7])), 6);
        assert_eq!(constrained_argmax(&logits(&[5, 0, 6]), &c, &seq(&[1, 2])), 6);
        // EOS always may end the transcript, even inside a letter
        assert_eq!(constrained_argmax(&logits(&[EOS as usize, 4]), &c, &seq(&[1])), EOS);
        // the mask and the repetition rules still apply first: 9 is not allowed by the mask
        let mut m2 = ne_case();
        m2.allowed[0] = false;
        let c2 = Constraint::Nepali(Arc::new(m2));
        assert_eq!(constrained_argmax(&logits(&[0, 4, 9]), &c2, &seq(&[])), 9);
        // a transcript already broken (a lone continuation byte): not checked any more
        assert_eq!(constrained_argmax(&logits(&[6, 0]), &c, &seq(&[4])), 6);
        // without bytes: the old behaviour (the best allowed token, whole or not)
        let c3 = Constraint::Nepali(Arc::new(NeMask::from_allowed(vec![true; 51865])));
        assert_eq!(constrained_argmax(&logits(&[4, 0]), &c3, &seq(&[])), 4);
    }
}
