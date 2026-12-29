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
/// quiet before a part heard ahead as a whole sentence is cut
pub const SENTENCE_CUT_QUIET_MS: i64 = 800;
/// the usual cut after the speaker stopped
pub const END_PAUSE_MS: i64 = 1500;
/// a part is heard mid-speech from this length on, and again every [`MID_STEP_MS`]
pub const MID_MIN_PART_MS: i64 = 4000;
pub const MID_STEP_MS: i64 = 3000;
/// tokens that must follow a sentence end before the part is cut there (the end of a part is the least sure text)
pub const MID_TOKENS_AFTER: usize = 3;

fn said_since_cut(last_speech: i64, last_cut: i64) -> bool {
    last_cut == 0 || last_speech > last_cut
}

/// Whether the part so far is heard now, ahead of its cut. `last_loud`: the last read over the room's level;
/// `heard_for`: the quiet it was last heard for.
pub fn hear_ahead(now: i64, last_speech: i64, last_cut: i64, last_loud: i64, heard_for: i64) -> bool {
    let quiet_since = last_speech.max(last_loud);
    last_speech != 0
        && said_since_cut(last_speech, last_cut)
        && heard_for != quiet_since
        && now - quiet_since >= HEAR_AHEAD_QUIET_MS
        && now - last_speech <= END_PAUSE_MS
}

/// The part heard ahead at `ahead_at` is a whole sentence (`sentence_for`), it stayed quiet since, for long enough.
pub fn cut_at_sentence(now: i64, ahead_at: i64, sentence_for: i64, last_speech: i64, last_loud: i64) -> bool {
    ahead_at != 0
        && sentence_for == ahead_at
        && last_speech <= ahead_at
        && last_loud <= ahead_at
        && now - last_speech.max(last_loud) >= SENTENCE_CUT_QUIET_MS
}

/// Whether the part so far is heard mid-speech now: long enough, a step since the last time, and the last hearing
/// has returned (they never queue up).
pub fn hear_mid_speech(now: i64, part_start: i64, last_mid: i64, busy: bool) -> bool {
    !busy && part_start != 0 && now - part_start >= MID_MIN_PART_MS && (last_mid < part_start || now - last_mid >= MID_STEP_MS)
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hear_ahead_as_java() {
        // the cases of PhraseSplitTest
        assert!(!hear_ahead(10_200, 10_000, 5_000, 0, 0) && hear_ahead(10_300, 10_000, 5_000, 0, 0));
        assert!(!hear_ahead(10_400, 10_000, 5_000, 10_200, 0) && hear_ahead(10_500, 10_000, 5_000, 10_200, 0));
        assert!(!hear_ahead(10_400, 10_000, 5_000, 0, 10_000) && hear_ahead(11_400, 11_000, 5_000, 0, 10_000));
        assert!(!hear_ahead(10_400, 0, 0, 0, 0) && !hear_ahead(10_400, 4_000, 5_000, 0, 0) && !hear_ahead(12_000, 10_000, 5_000, 0, 0));
    }

    #[test]
    fn cut_at_sentence_as_java() {
        assert!(cut_at_sentence(10_900, 10_300, 10_300, 10_000, 10_100) && !cut_at_sentence(10_800, 10_300, 10_300, 10_000, 10_100));
        assert!(!cut_at_sentence(11_400, 10_300, 10_300, 10_500, 0) && !cut_at_sentence(11_300, 10_300, 10_300, 10_000, 10_400));
        assert!(!cut_at_sentence(0, 0, 0, 0, 0) && !cut_at_sentence(11_000, 10_300, 9_000, 10_000, 0));
    }

    #[test]
    fn mid_speech_hearing_steps() {
        assert!(!hear_mid_speech(4_900, 1_000, 0, false) && hear_mid_speech(5_000, 1_000, 0, false));
        assert!(!hear_mid_speech(7_900, 1_000, 5_000, false) && hear_mid_speech(8_000, 1_000, 5_000, false));
        assert!(!hear_mid_speech(9_000, 1_000, 5_000, true), "never while the last one has not returned");
        assert!(hear_mid_speech(10_000, 6_000, 5_000, false), "a hearing before this part does not count");
        assert!(!hear_mid_speech(10_000, 0, 0, false));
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
}
