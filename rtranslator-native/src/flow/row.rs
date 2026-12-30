//! The parts handed to the recogniser and which answer is whose (HandedParts.java), and the one "listening" row on the
//! screen (InstantRow.java): pure state machines, numbers only.

use std::collections::VecDeque;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Part {
    pub utterance: i64,
    /// the recording's id for its last part, minus the id for a part cut off while it goes on
    pub recording: i64,
    pub cap_cut: bool,
    pub lead_spoken: bool,
}

/// The parts not answered yet, in the order they were handed on.
#[derive(Debug, Default)]
pub struct Parts {
    waiting: VecDeque<Part>,
    answered: VecDeque<i64>,
    /// answers that never came, came twice, or belong to no part
    pub lost: i64,
    pub twice: i64,
    pub unknown: i64,
}

impl Parts {
    const REMEMBERED: usize = 64;

    pub fn handed(&mut self, part: Part) { self.waiting.push_back(part); }

    /// The part an answer belongs to, and how many before it were given up: one button's parts are answered in turn. An
    /// answer without a number (0) is the oldest part's.
    pub fn answered(&mut self, utterance: i64) -> Option<(Part, i64)> {
        let at = if utterance == 0 { (!self.waiting.is_empty()).then_some(0) } else { self.waiting.iter().position(|p| p.utterance == utterance) };
        let Some(at) = at else {
            if self.answered.contains(&utterance) { self.twice += 1; } else { self.unknown += 1; }
            return None;
        };
        self.lost += at as i64;
        let part = self.waiting.drain(..=at).next_back()?;
        if part.utterance != 0 { self.answered.push_back(part.utterance); }
        while self.answered.len() > Self::REMEMBERED { self.answered.pop_front(); }
        Some((part, at as i64))
    }

    pub fn waits(&self, recording: i64) -> bool { self.waiting.iter().any(|p| p.recording == recording) }
    pub fn len(&self) -> usize { self.waiting.len() }
    pub fn is_empty(&self) -> bool { self.waiting.is_empty() }
}

/// What the screen must do: `remove` (0: nothing) first, then `show` (0: nothing; `again`: the row is there already).
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Change { pub remove: i64, pub show: i64, pub again: bool }

/// The row shown from the start of a voice until the recognised sentence takes it over or nothing comes of it. It is kept
/// only while something is expected, and everything expected has a time limit, so a lost answer cannot keep it.
#[derive(Debug, Default)]
pub struct Listening {
    id: i64,
    text: bool,
    voice: bool,
    voice_since: i64,
    /// when each recording not answered yet was handed on
    pending: VecDeque<i64>,
    /// answered, not at its translation yet
    resolving: i64,
    grace_until: i64,
}

impl Listening {
    pub const GRACE_MS: i64 = 2_000;
    pub const VOICE_MAX_MS: i64 = 60_000;
    pub const VOICE_SETTLE_MS: i64 = 300;
    pub const PENDING_MAX_MS: i64 = 120_000;
    const PENDING_MAX: usize = 64;

    pub fn id(&self) -> i64 { self.id }
    pub fn shows_text(&self) -> bool { self.text }

    fn new_row(&mut self, id: i64) -> Change {
        self.id = id;
        self.text = false;
        Change { show: id, ..Default::default() }
    }

    /// `new`: the id for a row, if one is made
    pub fn voice_started(&mut self, now: i64, new: i64) -> Change {
        (self.voice, self.voice_since) = (true, now);
        if self.id != 0 { Change::default() } else { self.new_row(new) }
    }

    pub fn voice_ended(&mut self, now: i64) -> Change {
        self.voice = false;
        self.settle(now)
    }

    pub fn handed(&mut self, now: i64) {
        self.expire(now);
        self.pending.push_back(now);
        while self.pending.len() > Self::PENDING_MAX { self.pending.pop_front(); }
    }

    /// the newest goes: a lost answer keeps its own old time and runs out
    pub fn answered(&mut self, now: i64) {
        self.pending.pop_back();
        self.resolving += 1;
        self.grace_until = now + Self::GRACE_MS;
    }

    /// an answer came to nothing
    pub fn dropped(&mut self, now: i64) -> Change {
        self.resolving = (self.resolving - 1).max(0);
        let c = self.settle(now);
        if c != Change::default() || self.id == 0 || !self.text { return c; }
        self.text = false;   //it was the text of the answer just dropped
        Change { show: self.id, again: true, ..c }
    }

    /// a recognised sentence takes the row (0: there is none)
    pub fn take_over(&mut self) -> i64 {
        self.resolving = (self.resolving - 1).max(0);
        self.text = false;
        std::mem::take(&mut self.id)
    }

    /// a new row when more speech is on its way
    pub fn after_take_over(&mut self, now: i64, new: i64) -> Change {
        self.expire(now);
        if self.id != 0 || !self.voice && self.pending.is_empty() { Change::default() } else { self.new_row(new) }
    }

    /// whether the row may show a text heard ahead: only of the voice going on, with nothing else under way
    pub fn provisional_text(&mut self) -> bool {
        let may = self.id != 0 && self.voice && self.pending.is_empty() && self.resolving == 0;
        self.text |= may;
        may
    }

    pub fn reset(&mut self) -> Change {
        self.voice = false;
        self.pending.clear();
        (self.resolving, self.grace_until) = (0, 0);
        self.remove()
    }

    pub fn remove(&mut self) -> Change {
        self.text = false;
        Change { remove: std::mem::take(&mut self.id), ..Default::default() }
    }

    pub fn tick(&mut self, now: i64, hears_voice: bool) -> Change {
        if !hears_voice && now - self.voice_since > Self::VOICE_SETTLE_MS { self.voice = false; }
        self.settle(now)
    }

    pub fn expected(&mut self, now: i64) -> bool {
        self.expire(now);
        self.voice || !self.pending.is_empty() || self.resolving > 0
    }

    fn expire(&mut self, now: i64) {
        if now - self.voice_since > Self::VOICE_MAX_MS { self.voice = false; }
        while self.pending.front().is_some_and(|t| now - t > Self::PENDING_MAX_MS) { self.pending.pop_front(); }
        if now >= self.grace_until { self.resolving = 0; }
    }

    fn settle(&mut self, now: i64) -> Change { if self.expected(now) { Change::default() } else { self.remove() } }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn an_answer_finds_its_own_part() {
        let mut p = Parts::default();
        for u in 1..=3 { p.handed(Part { utterance: u, recording: -7, cap_cut: u == 2, lead_spoken: false }); }
        let (part, lost) = p.answered(2).unwrap();
        assert_eq!((part.utterance, part.cap_cut, lost, p.lost), (2, true, 1, 1));
        assert!(p.answered(2).is_none() && p.answered(9).is_none());
        assert_eq!((p.twice, p.unknown, p.waits(-7), p.waits(7)), (1, 1, true, false));
        assert_eq!(p.answered(0).unwrap().0.utterance, 3);
        assert!(p.is_empty());
    }

    #[test]
    fn a_lost_answer_does_not_keep_the_row() {
        let mut r = Listening::default();
        assert_eq!(r.voice_started(0, -1).show, -1);
        r.handed(1000);
        assert_eq!(r.voice_ended(1000), Change::default());
        assert_eq!(r.tick(121_000, false), Change::default());
        assert_eq!(r.tick(121_001, false).remove, -1);
    }

    #[test]
    fn the_sentence_takes_the_row_and_more_speech_gets_a_new_one() {
        let mut r = Listening::default();
        r.voice_started(0, -1);
        assert!(r.provisional_text());
        r.handed(500);
        assert!(!r.provisional_text());
        r.answered(900);
        assert_eq!((r.take_over(), r.after_take_over(900, -2).show), (-1, -2));
        assert_eq!(r.voice_ended(950).remove, -2);
    }
}
