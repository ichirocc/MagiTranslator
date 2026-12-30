//! Where a part ends: the decisions of the recorder that do not need the audio itself (docs/flow_design.md 3.3c).
//! Times are milliseconds on one clock; 0 means "never".
//!
//! - [`hear_ahead`] and [`cut_at_sentence`]: the same answers as `PhraseSplit.hearAhead` / `cutAtSentence` (Java).
//! - [`sentence_cut`]: while somebody goes on talking, the part so far is heard every [`MID_STEP_MS`]; when a
//!   sentence has ended and the next one has clearly begun, the part is cut between the two and the text already heard
//!   is used. Desk tests 12-29 (40 synthetic streams and 60 of public voices, about 30 s each, no pauses; error against
//!   the script): cut at the 13 s cap 12.1% / 9.9%, this cut 8.1% / 6.5%, heard whole 8.5% / 8.1%; the first word
//!   waits 6.2 / 7.3 s instead of 13.0 s. Not on a device yet.

/// quiet after speech before the part so far is heard ahead
pub const HEAR_AHEAD_QUIET_MS: i64 = 300;
/// the usual cut after the speaker stopped
pub const END_PAUSE_MS: i64 = 1500;
/// a part is heard mid-speech from this length on, and again every [`MID_STEP_MS`]
pub const MID_MIN_PART_MS: i64 = 4000;
pub const MID_STEP_MS: i64 = 3000;
/// nor this soon after the part so far was handed on to be heard ahead
pub const MID_AFTER_AHEAD_MS: i64 = 800;
/// tokens that must follow a sentence end before the part is cut there (the end of a part is the least sure text)
pub const MID_TOKENS_AFTER: usize = 3;

fn said_since_cut(last_speech: i64, last_cut: i64) -> bool {
    last_cut == 0 || last_speech > last_cut
}

/// Whether the part so far is heard now, ahead of its cut. `heard_for`: the speech time it was last heard for.
pub fn hear_ahead(now: i64, last_speech: i64, last_cut: i64, heard_for: i64) -> bool {
    last_speech != 0
        && said_since_cut(last_speech, last_cut)
        && heard_for != last_speech
        && now - last_speech >= HEAR_AHEAD_QUIET_MS
        && now - last_speech <= END_PAUSE_MS
}

/// The part heard ahead at `ahead_at` is a whole sentence (`sentence_for`) and no speech came since.
pub fn cut_at_sentence(ahead_at: i64, sentence_for: i64, last_speech: i64) -> bool {
    ahead_at != 0 && sentence_for == ahead_at && last_speech <= ahead_at
}

/// Whether the part so far is heard mid-speech now: long enough, a step since the last time, and the last hearing
/// has returned (they never queue up).
pub fn hear_mid_speech(now: i64, part_start: i64, last_mid: i64, busy: bool, last_ahead: i64) -> bool {
    !busy && now - last_ahead >= MID_AFTER_AHEAD_MS && part_start != 0 && now - part_start >= MID_MIN_PART_MS && (last_mid < part_start || now - last_mid >= MID_STEP_MS)
}

/// A recording ends at this length; in conversation mode a part is cut there (CutRule.MAX_SPEECH_LENGTH_MILLIS)
pub const MAX_SPEECH_MS: i64 = 29_000;
pub const PART_CAP_MS: i64 = 15_000;
pub const AUTO_PART_CAP_MS: i64 = 10_000;
pub const PAUSE_MS: i64 = 1000;
pub const MIN_PART_MS: i64 = 4000;
pub const SILENCE_KEEP_MS: i64 = 5000;
pub const IDLE_MS: i64 = 10 * 60 * 1000;

/// What the recorder does with the recording at one read of the microphone; the numbers are those of CutRule (Java).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[repr(i32)]
pub enum Choice { GoOn = 0, Cap, SkipAll, EndAtCap, PartCap, AutoCap, Sentence, Stopped, IdleEnd, SkipSilence, QuietEnd, Pause }

/// Which way of recording is on.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Mode {
    Automatic { latency_guards: bool },
    /// a button, one utterance; `splitting`: parts are cut at pauses
    Manual { splitting: bool },
    /// a button, listening goes on after each part
    Conversation { end_at_sentence: bool },
}

impl Mode {
    /// the bits of CutRule: 1 manual, 2 splitting, 4 keep listening, 8 latency guards, 16 end at a sentence
    pub fn from_bits(b: i32) -> Mode {
        let on = |bit| b & bit != 0;
        match (on(1), on(2), on(4)) {
            (false, _, _) => Mode::Automatic { latency_guards: on(8) },
            (true, true, true) => Mode::Conversation { end_at_sentence: on(16) },
            (true, splitting, _) => Mode::Manual { splitting },
        }
    }
}

/// The recording at one read: times in ms on one clock, 0 = never.
#[derive(Clone, Copy, Debug)]
pub struct State {
    pub mode: Mode,
    pub samples: i64,
    pub sample_rate: i64,
    pub now: i64,
    pub voice_start: i64,
    pub pre_roll: i64,
    pub speech_timeout: i64,
    pub last_speech: i64,
    pub last_cut: i64,
    pub last_recognised: i64,
    pub session_start: i64,
    pub ahead_at: i64,
    pub sentence_for: i64,
    pub part_speech_start: i64,
}

/// Cut a part, drop silence, end, or go on: the same answers as `CutRule.choose` (Java).
pub fn choose(s: &State) -> Choice {
    let longer = |ms: i64| s.samples * 1000 > ms * s.sample_rate;
    let spoke = s.last_speech != 0;
    let said = said_since_cut(s.last_speech, s.last_cut);
    let quiet = s.now - s.last_speech;
    let idle = s.now - s.last_recognised.max(s.session_start) > IDLE_MS;
    let splitting = matches!(s.mode, Mode::Conversation { .. } | Mode::Manual { splitting: true });
    let conversation = matches!(s.mode, Mode::Conversation { .. });
    if s.now - (s.voice_start - s.pre_roll) > MAX_SPEECH_MS || longer(MAX_SPEECH_MS) {
        return if splitting && spoke && said { Choice::Cap } else if conversation && !idle { Choice::SkipAll } else { Choice::EndAtCap };
    }
    if splitting && spoke && said && s.sample_rate > 0 && longer(PART_CAP_MS) { return Choice::PartCap; }
    let much_silence = s.samples > SILENCE_KEEP_MS * s.sample_rate.max(0) / 1000;
    let stopped = spoke && quiet > s.speech_timeout.max(END_PAUSE_MS);
    match s.mode {
        Mode::Automatic { latency_guards } => return if latency_guards && longer(AUTO_PART_CAP_MS) { Choice::AutoCap } else { Choice::GoOn },
        Mode::Conversation { end_at_sentence: true } if said && cut_at_sentence(s.ahead_at, s.sentence_for, s.last_speech) => return Choice::Sentence,
        Mode::Conversation { .. } if stopped => {
            return if said { Choice::Stopped } else if idle { Choice::IdleEnd } else if much_silence { Choice::SkipSilence } else { Choice::GoOn };
        }
        Mode::Conversation { .. } if !spoke && much_silence => return Choice::SkipSilence,
        Mode::Manual { .. } if stopped => return Choice::QuietEnd,
        _ => {}
    }
    let pause = spoke && s.last_speech > s.last_cut && s.sample_rate > 0 && quiet > PAUSE_MS && quiet <= END_PAUSE_MS
        && s.samples * 1000 >= MIN_PART_MS * s.sample_rate
        && (s.part_speech_start <= 0 || s.now - s.part_speech_start >= MIN_PART_MS);
    if splitting && pause { Choice::Pause } else { Choice::GoOn }
}

/// no hearing mid-speech starts this close to the length cap
pub const MID_BEFORE_CAP_MS: i64 = 2000;

/// What a conversation hears of the part so far at one read: while somebody speaks, or once it went quiet.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Hear { pub mid: bool, pub ahead: bool }

/// The recording for [`hear`]: times in ms on one clock, 0 = never.
#[derive(Clone, Copy, Debug)]
pub struct HearState {
    pub mid_sentence: bool,
    pub end_at_sentence: bool,
    pub samples: i64,
    pub sample_rate: i64,
    pub now: i64,
    pub last_speech: i64,
    pub last_cut: i64,
    pub part_speech_start: i64,
    pub last_mid: i64,
    pub mid_busy: bool,
    pub last_ahead: i64,
    pub heard_for: i64,
}

/// The same answers as `CutRule.hear` (Java), in conversation mode.
pub fn hear(s: &HearState) -> Hear {
    let too_late = s.sample_rate > 0 && s.samples * 1000 > (PART_CAP_MS - MID_BEFORE_CAP_MS) * s.sample_rate;
    Hear {
        mid: s.mid_sentence && s.part_speech_start > s.last_cut && s.now - s.last_speech < HEAR_AHEAD_QUIET_MS
            && hear_mid_speech(s.now, s.part_speech_start, s.last_mid, s.mid_busy, s.last_ahead) && !too_late,
        ahead: s.end_at_sentence && hear_ahead(s.now, s.last_speech, s.last_cut, s.heard_for),
    }
}

/// Where a part at the length cap is cut: the middle of the quietest 100 ms of its last 3 s, tried every 20 ms, not
/// before its minimum length (`PhraseSplit.quietestCut`). The part's length when there is no such place.
pub fn quietest_cut(part: &[f32], sample_rate: usize) -> usize {
    let (win, step) = (sample_rate / 10, (sample_rate / 50).max(1));
    let from = part.len().saturating_sub(3 * sample_rate).max(4 * sample_rate);
    if win == 0 || part.len() < from + win { return part.len(); }
    let mut best = (f64::MAX, None);
    for s in (from..=part.len() - win).step_by(step) {
        let e: f64 = part[s..s + win].iter().map(|&x| x as f64 * x as f64).sum();
        if e < best.0 { best = (e, Some(s)); }
    }
    best.1.map_or(part.len(), |s| s + win / 2)
}

/// A cut between two sentences of a part heard mid-speech.
#[derive(Debug, PartialEq)]
pub struct SentenceCut {
    /// tokens of the part that end here (the text already heard, used as it is)
    pub tokens: usize,
    /// where the audio is cut, from the start of the part
    pub at_ms: i64,
}

fn ends_sentence(piece: &str) -> bool {
    piece.chars().any(|c| matches!(c, '。' | '！' | '？' | '!' | '?'))
}

/// `tokens`: the pieces written for the part so far, each with the encoder frame it was written at; `frame_ms`: the
/// length of a frame (80 for Parakeet). The last sentence end that [`MID_TOKENS_AFTER`] tokens follow; the audio is
/// cut half way between that token and the next.
pub fn sentence_cut(tokens: &[(&str, u32)], frame_ms: i64) -> Option<SentenceCut> {
    let last = tokens.len().checked_sub(MID_TOKENS_AFTER + 1)?;
    let i = (0..=last).rev().find(|&i| ends_sentence(tokens[i].0))?;
    let (a, b) = (tokens[i].1 as i64, tokens[i + 1].1 as i64);
    Some(SentenceCut { tokens: i + 1, at_ms: (a + b + 1) * frame_ms / 2 })
}

/// Where the first `ends` sentences of `text` stop (in UTF-16 units, as Java counts), when `text` has `all` sentence
/// ends as the pieces had: the text may have been put right after decoding (terms, names), its sentences not.
pub fn text_prefix(text: &str, ends: usize, all: usize) -> Option<usize> {
    let is_end = |c: char| matches!(c, '。' | '！' | '？' | '!' | '?');
    // a run of marks (？！) is one end, as a piece holding two marks is
    let (mut n, mut units, mut at, mut before) = (0, 0, None, false);
    for c in text.chars() {
        units += c.len_utf16();
        let e = is_end(c);
        if e && !before { n += 1; }
        if e && n == ends { at = Some(units); }
        before = e;
    }
    at.filter(|_| ends > 0 && n == all)
}

/// The number of sentence ends in the first `tokens` pieces and in all of them, counted as [`text_prefix`] does.
pub fn sentence_ends(pieces: &[&str], tokens: usize) -> (usize, usize) {
    let (mut n, mut first, mut before) = (0, 0, false);
    for (i, p) in pieces.iter().enumerate() {
        for c in p.chars().filter(|c| *c != '\u{2581}' && !c.is_whitespace()) {
            let e = matches!(c, '。' | '！' | '？' | '!' | '?');
            if e && !before { n += 1; }
            before = e;
        }
        if i + 1 == tokens { first = n; }
    }
    (first, n)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hear_ahead_as_java() {
        // the cases of PhraseSplitTest
        assert!(!hear_ahead(10_200, 10_000, 5_000, 0) && hear_ahead(10_300, 10_000, 5_000, 0));
        assert!(!hear_ahead(10_400, 10_000, 5_000, 10_000) && hear_ahead(11_400, 11_000, 5_000, 10_000));
        assert!(!hear_ahead(10_400, 0, 0, 0) && !hear_ahead(10_400, 4_000, 5_000, 0) && !hear_ahead(12_000, 10_000, 5_000, 0));
    }

    #[test]
    fn cut_at_sentence_as_java() {
        assert!(cut_at_sentence(10_300, 10_300, 10_000) && !cut_at_sentence(10_300, 10_300, 10_500));
        assert!(!cut_at_sentence(0, 0, 0) && !cut_at_sentence(10_300, 9_000, 10_000));
    }

    #[test]
    fn mid_speech_hearing_steps() {
        assert!(!hear_mid_speech(4_900, 1_000, 0, false, 0) && hear_mid_speech(5_000, 1_000, 0, false, 0));
        assert!(!hear_mid_speech(7_900, 1_000, 5_000, false, 0) && hear_mid_speech(8_000, 1_000, 5_000, false, 0));
        assert!(!hear_mid_speech(9_000, 1_000, 5_000, true, 0), "never while the last one has not returned");
        assert!(hear_mid_speech(10_000, 6_000, 5_000, false, 0), "a hearing before this part does not count");
        assert!(!hear_mid_speech(10_000, 0, 0, false, 0));
        assert!(!hear_mid_speech(8_000, 1_000, 0, false, 7_300) && hear_mid_speech(8_000, 1_000, 0, false, 7_200));
    }

    #[test]
    fn what_a_conversation_does() {
        let s = State { mode: Mode::from_bits(1 | 2 | 4 | 16), samples: 6 * 16_000, sample_rate: 16_000, now: 100_000, voice_start: 94_000, pre_roll: 0,
            speech_timeout: 1300, last_speech: 99_900, last_cut: 90_000, last_recognised: 90_000, session_start: 1, ahead_at: 0, sentence_for: 0, part_speech_start: 94_500 };
        assert_eq!(choose(&s), Choice::GoOn);
        assert_eq!(choose(&State { last_speech: 98_900, ..s }), Choice::Pause);
        assert_eq!(choose(&State { last_speech: 98_900, part_speech_start: 97_000, ..s }), Choice::GoOn, "too short a part");
        assert_eq!(choose(&State { last_speech: 98_400, ..s }), Choice::Stopped);
        assert_eq!(choose(&State { last_speech: 99_600, ahead_at: 99_900, sentence_for: 99_900, ..s }), Choice::Sentence);
        assert_eq!(choose(&State { samples: 15 * 16_000 + 1, ..s }), Choice::PartCap);
        assert_eq!(choose(&State { samples: 30 * 16_000, ..s }), Choice::Cap);
        assert_eq!(choose(&State { last_speech: 80_000, ..s }), Choice::SkipSilence, "nothing said since the cut");
        assert_eq!(choose(&State { last_speech: 80_000, now: 90_000 + IDLE_MS + 1, voice_start: 90_000 + IDLE_MS, ..s }), Choice::IdleEnd);
        assert_eq!(choose(&State { mode: Mode::from_bits(1), last_speech: 98_400, ..s }), Choice::QuietEnd);
        assert_eq!(choose(&State { mode: Mode::from_bits(8), samples: 11 * 16_000, ..s }), Choice::AutoCap);
        assert_eq!(choose(&State { mode: Mode::from_bits(0), samples: 11 * 16_000, ..s }), Choice::GoOn);
    }

    #[test]
    fn the_quietest_place() {
        let mut p = vec![0.1f32; 10 * 16_000];
        for x in &mut p[130_000..133_200] { *x = 0.001; }
        let at = quietest_cut(&p, 16_000);
        assert!((130_000..133_200).contains(&at), "{at}");
        assert_eq!(quietest_cut(&p[..3 * 16_000], 16_000), 3 * 16_000, "shorter than the minimum: not cut");
        assert_eq!(quietest_cut(&[f32::NAN; 80_000], 16_000), 80_000);
        assert_eq!(quietest_cut(&[], 0), 0);
    }

    #[test]
    fn cut_between_two_sentences() {
        let t = [("今日", 2), ("は", 5), ("晴れ", 8), ("です", 12), ("。", 14), ("明日", 20), ("は", 23), ("雨", 26)];
        assert_eq!(sentence_cut(&t, 80), Some(SentenceCut { tokens: 5, at_ms: (14 + 20 + 1) * 40 }));
        assert_eq!(sentence_cut(&t[..7], 80), None, "the next sentence has only two tokens yet");
        assert_eq!(sentence_cut(&t[..4], 80), None, "no sentence end");
        assert_eq!(sentence_cut(&[], 80), None);
        let two = [("はい", 1), ("。", 3), ("そう", 6), ("です", 9), ("ね。", 12), ("では", 18), ("次", 21), ("に", 24)];
        assert_eq!(sentence_cut(&two, 80).map(|c| c.tokens), Some(5), "the last sentence end, also inside a piece");
    }

    #[test]
    fn the_text_of_the_cut_part() {
        let pieces = ["今日", "は", "晴れ", "です", "。", "明日", "は", "雨"];
        assert_eq!(sentence_ends(&pieces, 5), (1, 1));
        assert_eq!(text_prefix("今日は晴れです。明日は雨", 1, 1), Some(8));
        assert_eq!(text_prefix("今日は快晴です。明日は雨", 1, 1), Some(8), "a term put right does not move the sentences");
        assert_eq!(text_prefix("今日は晴れです明日は雨", 1, 1), None, "the text lost its sentence end: no cut");
        assert_eq!(text_prefix("今日は。晴れです。明日は雨", 1, 1), None, "another number of sentences: no cut");
        let two = ["はい", "。", "本当", "？", "！", "では", "次", "に", "行く"];
        assert_eq!(sentence_ends(&two, 5), (2, 2));
        assert_eq!(text_prefix("はい。本当？！では次に行く", 2, 2), Some(7));
    }
}
