//! Setting rustFlowShadow (trial, off): the Java flow is followed part by part with the numbers of this module, to
//! find what the ledger is meant to prevent (docs/flow_design.md, step F2). Nothing here changes what the app does.
//!
//! The recognizer numbers each part it is handed ([`PartBook::cut`]) and says which part each answer belongs to; the
//! utterance log (UtteranceTimeline, which matches answers to recordings by order) says which of its utterances it
//! gave that answer to, and how each one ended. Counted: parts answered never or twice, answers given to another
//! utterance than the one the part was handed with, parts heard with text that never end, and the ends by kind.
//! Numbers and counts only: no text.

use std::collections::{BTreeMap, HashMap};
use std::time::{Duration, Instant};

/// A part heard with text and not ended after this long is counted as lost (UtteranceTimeline gives up on a
/// recognised text after 30 s and on a translation after 300 s).
pub const NO_END: Duration = Duration::from_secs(360);
/// A part not answered after this long is counted as unanswered (UtteranceTimeline: 180 s).
pub const NO_ANSWER: Duration = Duration::from_secs(240);
/// parts followed at most (the oldest are counted as they are and forgotten)
const MAX_PARTS: usize = 512;

/// What the recognizer answered for a part.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Answer { Text = 0, Empty = 1, Error = 2 }

impl Answer {
    pub fn from_code(c: i32) -> Answer { match c { 0 => Answer::Text, 1 => Answer::Empty, _ => Answer::Error } }
}

#[derive(Debug)]
struct Part {
    at: Instant,
    /// the utterance of the log it was handed with (0: not known)
    utterance: i64,
    answers: u32,
    answer: Option<(Answer, Instant)>,
    ended: bool,
}

#[derive(Default, Debug, Clone, PartialEq, Eq)]
pub struct Counts {
    pub parts: u64,
    pub answered: u64,
    pub twice: u64,
    pub unanswered: u64,
    pub given_up: u64,
    /// the log gave the answer to another utterance than the part was handed with
    pub other_utterance: u64,
    /// an answer or an end for a part not known (0, or long forgotten)
    pub unknown: u64,
    pub ended_twice: u64,
    /// heard with text, never ended
    pub no_end: u64,
    /// ends by the log's outcome code (ok, joined, discarded:bare_ending, ...)
    pub ends: BTreeMap<String, u64>,
    /// ends of an utterance with no part of its own: never handed to the recogniser (speech began, nothing was
    /// cut), or ended before. They are in `ends` and not in `parts` (device magi.629: parts=80, 83 ends)
    pub ends_without_part: u64,
}

impl Counts {
    /// One log line: numbers and outcome codes only.
    pub fn line(&self) -> String {
        let ends: Vec<String> = self.ends.iter().map(|(k, v)| format!("{k}={v}")).collect();
        format!(
            "parts={} answered={} twice={} unanswered={} given_up={} other_utterance={} unknown={} ended_twice={} no_end={} ends_without_part={} ends: {}",
            self.parts, self.answered, self.twice, self.unanswered, self.given_up, self.other_utterance, self.unknown, self.ended_twice, self.no_end, self.ends_without_part,
            if ends.is_empty() { "-".into() } else { ends.join(" ") }
        )
    }

    /// what the ledger would not have let happen
    pub fn faults(&self) -> u64 { self.twice + self.unanswered + self.other_utterance + self.unknown + self.ended_twice + self.no_end }
}

#[derive(Default)]
pub struct PartBook {
    next: i64,
    parts: BTreeMap<i64, Part>,
    /// the part each utterance of the log was given, to send its end to
    by_utterance: HashMap<i64, i64>,
    pub counts: Counts,
}

impl PartBook {
    pub fn new() -> PartBook { PartBook { next: 1, ..Default::default() } }

    /// A part handed to the recognizer, with the log's utterance it belongs to (0: not known). Its number.
    pub fn cut(&mut self, utterance: i64, now: Instant) -> i64 {
        self.sweep(now);
        let id = self.next;
        self.next += 1;
        self.parts.insert(id, Part { at: now, utterance, answers: 0, answer: None, ended: false });
        self.counts.parts += 1;
        id
    }

    /// The part waited too long and was given up before it was heard (an hour of speech waiting).
    pub fn given_up(&mut self, id: i64) {
        if let Some(p) = self.parts.get_mut(&id) {
            if p.answers == 0 && !p.ended { self.counts.given_up += 1; p.ended = true; }
        }
    }

    pub fn answered(&mut self, id: i64, a: Answer, now: Instant) {
        let Some(p) = self.parts.get_mut(&id) else { self.counts.unknown += 1; return };
        p.answers += 1;
        if p.answers == 2 { self.counts.twice += 1; }
        if p.answers > 1 { return; }
        self.counts.answered += 1;
        p.answer = Some((a, now));
        if a != Answer::Text { p.ended = true; }
    }

    /// The log gave part `id`'s answer to its utterance `utterance`.
    pub fn matched(&mut self, id: i64, utterance: i64) {
        let Some(p) = self.parts.get(&id) else { return };
        if p.utterance != 0 && utterance != 0 && p.utterance != utterance { self.counts.other_utterance += 1; }
        if utterance != 0 { self.by_utterance.insert(utterance, id); }
    }

    /// The log ended its utterance `utterance` with `outcome`.
    pub fn ended(&mut self, utterance: i64, outcome: &str) {
        *self.counts.ends.entry(outcome.to_string()).or_default() += 1;
        let Some(id) = self.by_utterance.remove(&utterance) else { self.counts.ends_without_part += 1; return };
        let Some(p) = self.parts.get_mut(&id) else { return };
        if p.ended && p.answer.is_some_and(|a| a.0 == Answer::Text) { self.counts.ended_twice += 1; }
        p.ended = true;
    }

    /// Counts the parts that waited too long for an answer or an end, and forgets ended ones beyond the limit.
    pub fn sweep(&mut self, now: Instant) {
        let mut gone = Vec::new();
        for (&id, p) in &self.parts {
            match p.answer {
                None if p.answers == 0 && !p.ended && now.saturating_duration_since(p.at) >= NO_ANSWER => { self.counts.unanswered += 1; gone.push(id); }
                Some((Answer::Text, at)) if !p.ended && now.saturating_duration_since(at) >= NO_END => { self.counts.no_end += 1; gone.push(id); }
                _ => {}
            }
        }
        for id in gone { self.parts.remove(&id); }
        while self.parts.len() > MAX_PARTS {
            let Some((&id, _)) = self.parts.iter().next() else { break };
            self.parts.remove(&id);
        }
        let parts = &self.parts;
        self.by_utterance.retain(|_, id| parts.contains_key(id));
    }
}

const TAG: &str = "flow_shadow";
/// a line of counts every this many parts
const LINE_EVERY: u64 = 20;

static BOOK: std::sync::Mutex<Option<PartBook>> = std::sync::Mutex::new(None);

/// Runs `f` on the app's one book, and logs the counts when a fault was added or every [`LINE_EVERY`] parts.
pub fn with_book<T>(f: impl FnOnce(&mut PartBook, Instant) -> T) -> T {
    let mut g = BOOK.lock().unwrap_or_else(|e| e.into_inner());
    let b = g.get_or_insert_with(PartBook::new);
    let now = Instant::now();
    let (faults, parts) = (b.counts.faults(), b.counts.parts);
    let r = f(b, now);
    b.sweep(now);
    if b.counts.faults() > faults || (b.counts.parts != parts && b.counts.parts.is_multiple_of(LINE_EVERY)) {
        crate::log::info(TAG, &b.counts.line());
    }
    r
}

/// The counts so far, as one line (the log screen, the end of a conversation).
pub fn line() -> String { with_book(|b, _| b.counts.line()) }

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_conversation_without_faults_counts_none() {
        let t = Instant::now();
        let mut b = PartBook::new();
        let p1 = b.cut(1, t);
        let p2 = b.cut(2, t);
        b.answered(p1, Answer::Text, t);
        b.matched(p1, 1);
        b.answered(p2, Answer::Text, t);
        b.matched(p2, 2);
        b.ended(1, "joined");
        b.ended(2, "ok");
        b.sweep(t + NO_END * 2);
        assert_eq!(b.counts.faults(), 0, "{}", b.counts.line());
        assert_eq!(b.counts.ends.get("ok"), Some(&1));
        b.ended(7, "discarded:no_recognition");     // speech began, nothing was handed on
        assert_eq!((b.counts.parts, b.counts.ends_without_part, b.counts.faults()), (2, 1, 0), "{}", b.counts.line());
    }

    #[test]
    fn faults_are_counted() {
        let t = Instant::now();
        let mut b = PartBook::new();
        let p1 = b.cut(1, t);
        let p2 = b.cut(2, t);
        let p3 = b.cut(3, t);
        let _p4 = b.cut(4, t);
        b.answered(p1, Answer::Text, t);
        b.answered(p1, Answer::Empty, t);          // twice
        b.answered(p2, Answer::Text, t);
        b.matched(p2, 3);                           // given to the next utterance
        b.answered(p3, Answer::Text, t);            // never ends
        b.answered(99, Answer::Text, t);            // unknown
        b.sweep(t + NO_END);                        // p4 never answered
        let c = &b.counts;
        assert_eq!((c.twice, c.other_utterance, c.unknown, c.unanswered, c.no_end), (1, 1, 1, 1, 3), "{}", c.line());
    }

    #[test]
    fn memory_stays_bounded() {
        let t = Instant::now();
        let mut b = PartBook::new();
        for _ in 0..5000 { let p = b.cut(0, t); b.answered(p, Answer::Empty, t); }
        assert!(b.parts.len() <= MAX_PARTS + 1);
    }
}
