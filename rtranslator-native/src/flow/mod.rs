//! The conversation flow: every cut utterance from the microphone to its row on the screen (docs/flow_design.md, step
//! F1 of Issue 338's third part; not called by the app yet).
//!
//! Each utterance gets a number when it is cut, and everything after (hearing, translation, its row, the log) is matched
//! by that number, never by the order answers arrive in. The [`Ledger`] is the only owner of the utterances; the
//! workers of [`run`] take jobs from it and give their results back to it.
//!
//! - Hearing runs on several workers at once, lowest number first, and never waits for a translation.
//! - The translator uses the conversation so far, so translations go one at a time in number order. An utterance whose
//!   hearing is past its limit (a worker or AICore that does not answer) is overtaken: the next one is translated
//!   without the conversation (as magi.317 does for a busy translator), and so is the overtaken one when it comes.
//! - Rows are placed by number and filled as soon as their text is ready: a short answer after a long utterance does not
//!   wait for the long one.
//! - Every utterance ends ([`End`]): shown, nothing said, or shown without a translation and why. None is dropped.

pub mod run;

use std::collections::{BTreeMap, VecDeque};
use std::sync::Arc;
use std::time::{Duration, Instant};

pub type UttId = u64;

/// ended utterances kept for a correction
const KEEP_ENDED: UttId = 64;

/// How long hearing may take before the utterances behind it are translated first, and before its row says so.
#[derive(Clone, Copy, Debug)]
pub struct Limits {
    /// the limit of hearing, from the cut: `hear_base` + `hear_per_audio_sec` per second of sound
    pub hear_base: Duration,
    pub hear_per_audio_sec: Duration,
    /// from the cut: the row is ended as not heard ([`Why::TimedOut`]); an answer that still comes fills it then
    pub give_up: Duration,
}

impl Default for Limits {
    /// The Pixel 10 hears 10 s of sound in about 1.5 s with the app not in front (12-28 phone-3); AICore's hearing waits
    /// up to 3 s (AiCoreGate). Ten times that before anything is overtaken.
    fn default() -> Limits {
        Limits { hear_base: Duration::from_secs(5), hear_per_audio_sec: Duration::from_secs(1), give_up: Duration::from_secs(60) }
    }
}

/// Why a row has no translation.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Why { HearingFailed, TimedOut, TranslationFailed }

/// How an utterance ended.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum End {
    Shown,
    /// the text heard was empty (only fillers, a cough): no row, as today
    NoSpeech,
    Untranslated(Why),
}

/// What changes in the row of one utterance.
#[derive(Clone, Debug, PartialEq)]
pub enum Row {
    /// a row is placed for the utterance (the "listening" row)
    Listening,
    Heard(String),
    Translated { text: String, translation: String, with_history: bool },
    /// the row is taken away: nothing was said
    Gone,
    Untranslated { text: Option<String>, why: Why },
    /// heard again later (an overlap) and translated again: shown as corrected
    Corrected { text: String, translation: String },
}

#[derive(Clone, Debug, PartialEq)]
pub struct Event { pub id: UttId, pub row: Row }

/// A piece of sound to hear. `langs` is passed through as the caller gave it at the cut (the languages then).
#[derive(Clone, Debug)]
pub struct HearJob { pub id: UttId, pub audio: Arc<[f32]>, pub langs: Arc<str> }

#[derive(Clone, Debug, PartialEq)]
pub struct TranslateJob {
    pub id: UttId,
    pub text: String,
    pub langs: Arc<str>,
    /// false: translate without the conversation so far (the order changed, or it is a correction)
    pub with_history: bool,
    pub correction: bool,
}

#[derive(Debug)]
enum Stage {
    Cut,
    Hearing,
    Heard(String),
    Translating,
    Done(End),
}

#[derive(Debug)]
struct Utt {
    audio: Option<Arc<[f32]>>,
    langs: Arc<str>,
    cut_at: Instant,
    limit: Instant,
    stage: Stage,
    /// translated after a later one, or later ones were translated before it: no conversation
    out_of_order: bool,
    /// hearing was handed to a worker (a row ended as timed out is still answered by it)
    hearing_started: bool,
}

impl Utt {
    /// translated, or ended: nothing behind it waits for it
    fn settled(&self) -> bool { matches!(self.stage, Stage::Done(_)) }
}

/// Utterances of one conversation by number. Not thread-safe by itself: [`run`] keeps it under one lock.
pub struct Ledger {
    limits: Limits,
    rate: u32,
    next_id: UttId,
    utts: BTreeMap<UttId, Utt>,
    translating: Option<UttId>,
    corrections: VecDeque<(UttId, String)>,
    /// the highest number translated with the conversation: a lower one translated later is out of order
    last_in_order: Option<UttId>,
    out: Vec<Event>,
}

impl Ledger {
    /// `rate`: samples per second of the sound handed in (for the limit of hearing)
    pub fn new(limits: Limits, rate: u32) -> Ledger {
        Ledger { limits, rate: rate.max(1), next_id: 1, utts: BTreeMap::new(), translating: None, corrections: VecDeque::new(), last_in_order: None, out: Vec::new() }
    }

    fn emit(&mut self, id: UttId, row: Row) { self.out.push(Event { id, row }); }

    /// What happened since the last call, in the order it happened.
    pub fn take_events(&mut self) -> Vec<Event> { std::mem::take(&mut self.out) }

    /// An utterance was cut: it gets the next number and a row.
    pub fn cut(&mut self, audio: Arc<[f32]>, langs: Arc<str>, now: Instant) -> UttId {
        let id = self.next_id;
        self.next_id += 1;
        let secs = audio.len() as f64 / self.rate as f64;
        let limit = now + self.limits.hear_base + self.limits.hear_per_audio_sec.mul_f64(secs);
        self.utts.insert(id, Utt { audio: Some(audio), langs, cut_at: now, limit, stage: Stage::Cut, out_of_order: false, hearing_started: false });
        self.emit(id, Row::Listening);
        id
    }

    /// The lowest number not yet handed to a worker (also one whose row timed out before any worker was free).
    pub fn take_hearing(&mut self) -> Option<HearJob> {
        let (&id, u) = self.utts.iter_mut().find(|(_, u)| !u.hearing_started && matches!(u.stage, Stage::Cut | Stage::Done(End::Untranslated(Why::TimedOut))))?;
        u.hearing_started = true;
        if matches!(u.stage, Stage::Cut) { u.stage = Stage::Hearing; }
        Some(HearJob { id, audio: u.audio.clone().unwrap_or_else(|| Arc::from(Vec::new())), langs: u.langs.clone() })
    }

    /// A worker's answer for `id`: its text, or an error. An answer after the row timed out fills it then.
    pub fn heard(&mut self, id: UttId, text: Result<String, String>) {
        let Some(u) = self.utts.get_mut(&id) else { return };
        let late = matches!(u.stage, Stage::Done(End::Untranslated(Why::TimedOut)));
        if !matches!(u.stage, Stage::Hearing) && !late { return; }
        u.audio = None;
        if late { u.out_of_order = true; }
        match text {
            Ok(t) if t.trim().is_empty() => { u.stage = Stage::Done(End::NoSpeech); self.emit(id, Row::Gone); }
            Ok(t) => { u.stage = Stage::Heard(t.clone()); self.emit(id, Row::Heard(t)); }
            Err(_) if late => {}
            Err(_) => { u.stage = Stage::Done(End::Untranslated(Why::HearingFailed)); self.emit(id, Row::Untranslated { text: None, why: Why::HearingFailed }); }
        }
    }

    /// The next translation: the lowest number heard, once every lower one is settled or past its limit of hearing.
    /// One at a time. A correction goes only when no utterance is waiting.
    pub fn take_translation(&mut self, now: Instant) -> Option<TranslateJob> {
        if self.translating.is_some() { return None; }
        let next = self.utts.iter().find(|(_, u)| matches!(u.stage, Stage::Heard(_))).map(|(&id, _)| id);
        if let Some(id) = next {
            let blocking: Vec<UttId> = self.utts.range(..id).filter(|(_, u)| !u.settled()).map(|(&i, _)| i).collect();
            if blocking.iter().any(|i| self.utts[i].limit > now) { return None; }
            // overtaking now changes the order (an utterance overtaken before already lost its place in the conversation)
            let overtakes = blocking.iter().any(|i| !self.utts[i].out_of_order);
            for i in &blocking { self.utts.get_mut(i).unwrap().out_of_order = true; }
            let behind = self.last_in_order.is_some_and(|l| l > id);
            let u = self.utts.get_mut(&id).unwrap();
            let Stage::Heard(text) = std::mem::replace(&mut u.stage, Stage::Translating) else { unreachable!() };
            let with_history = !overtakes && !u.out_of_order && !behind;
            if with_history { self.last_in_order = Some(id); }
            self.translating = Some(id);
            return Some(TranslateJob { id, text, langs: u.langs.clone(), with_history, correction: false });
        }
        let (id, text) = self.corrections.pop_front()?;
        self.translating = Some(id);
        Some(TranslateJob { id, text, langs: self.utts.get(&id).map_or_else(|| Arc::from(""), |u| u.langs.clone()), with_history: false, correction: true })
    }

    /// The translator's answer for the job it took (`text` is the job's text).
    pub fn translated(&mut self, job: &TranslateJob, translation: Result<String, String>) {
        if self.translating == Some(job.id) { self.translating = None; }
        if job.correction {
            if let Ok(t) = translation { self.emit(job.id, Row::Corrected { text: job.text.clone(), translation: t }); }
            return;
        }
        let Some(u) = self.utts.get_mut(&job.id) else { return };
        let (end, row) = match translation {
            Ok(t) => (End::Shown, Row::Translated { text: job.text.clone(), translation: t, with_history: job.with_history }),
            Err(_) => (End::Untranslated(Why::TranslationFailed), Row::Untranslated { text: Some(job.text.clone()), why: Why::TranslationFailed }),
        };
        u.stage = Stage::Done(end);
        self.emit(job.id, row);
        self.prune();
    }

    /// An overlap heard again: the shown row is translated again (without the conversation) and marked as corrected.
    pub fn reheard(&mut self, id: UttId, text: String) {
        if self.utts.get(&id).is_some_and(|u| matches!(u.stage, Stage::Done(End::Shown))) && !text.trim().is_empty() {
            self.corrections.push_back((id, text));
        }
    }

    /// Ends the rows whose hearing has not answered by `give_up`.
    pub fn tick(&mut self, now: Instant) {
        let late: Vec<UttId> = self.utts.iter()
            .filter(|(_, u)| matches!(u.stage, Stage::Cut | Stage::Hearing) && now.saturating_duration_since(u.cut_at) >= self.limits.give_up)
            .map(|(&id, _)| id).collect();
        for id in late {
            let u = self.utts.get_mut(&id).unwrap();
            u.stage = Stage::Done(End::Untranslated(Why::TimedOut));
            u.out_of_order = true;
            self.emit(id, Row::Untranslated { text: None, why: Why::TimedOut });
        }
    }

    /// The next moment `tick` or `take_translation` may change something by time alone.
    pub fn next_deadline(&self) -> Option<Instant> {
        self.utts.values().filter(|u| matches!(u.stage, Stage::Cut | Stage::Hearing))
            .flat_map(|u| [u.limit, u.cut_at + self.limits.give_up]).min()
    }

    /// Utterances not ended yet.
    pub fn open(&self) -> usize { self.utts.values().filter(|u| !u.settled()).count() + usize::from(self.translating.is_some()) }

    /// How an utterance ended so far (None: still on its way, or forgotten long after it ended).
    pub fn end(&self, id: UttId) -> Option<End> {
        self.utts.get(&id).and_then(|u| if let Stage::Done(e) = u.stage { Some(e) } else { None })
    }

    /// Forgets ended utterances below the lowest open one, except the last [`KEEP_ENDED`] (an overlap heard again a few
    /// seconds later corrects one of them) and timed-out rows (their answer may still come).
    fn prune(&mut self) {
        let lowest_open = self.utts.iter().find(|(_, u)| !u.settled()).map_or(self.next_id, |(&id, _)| id);
        let keep_from = lowest_open.min(self.next_id.saturating_sub(KEEP_ENDED));
        self.utts.retain(|&id, u| id >= keep_from || matches!(u.stage, Stage::Done(End::Untranslated(Why::TimedOut))));
    }
}

#[cfg(test)]
mod tests;
