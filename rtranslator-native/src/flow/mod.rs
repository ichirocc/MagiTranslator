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
//! - Hearing parts and translated sentences are not one to one: a part cut in the middle of a sentence passes the end of
//!   its text on to the next part of the same recording ([`Ledger::pass_on`]), which is translated with it. A text passed
//!   on comes back to its own row when no next part takes it in time.
//! - Every utterance ends ([`End`]): shown, nothing said, joined into the next, or shown without a translation and why.
//!   Every text heard is shown in exactly one row. None is dropped.

pub mod choose;
pub mod cut;
pub mod gate;
pub mod hearer;
pub mod cut_denial;
pub mod held;
pub mod ne_digits;
pub mod recorder;
pub mod row;
pub mod run;
pub mod shadow;
pub mod sound;
pub mod turn;
pub mod waiting;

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
    /// samples of sound that may wait to be heard: past it the oldest is given up ([`Why::TooFarBehind`]), so a phone that
    /// falls behind for hours does not run out of memory and lose everything
    pub max_waiting: usize,
}

impl Default for Limits {
    /// The Pixel 10 hears 10 s of sound in about 1.5 s with the app not in front (12-28 phone-3); AICore's hearing waits
    /// up to 3 s (AiCoreGate). Ten times that before anything is overtaken.
    fn default() -> Limits {
        Limits { hear_base: Duration::from_secs(5), hear_per_audio_sec: Duration::from_secs(1), give_up: Duration::from_secs(60), max_waiting: waiting::MAX_WAITING_SAMPLES }
    }
}

/// Why a row has no translation.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Why { HearingFailed, TimedOut, TooFarBehind, TranslationFailed }

/// How an utterance ended.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum End {
    Shown,
    /// the text heard was empty (only fillers, a cough): no row, as today
    NoSpeech,
    Untranslated(Why),
    /// its whole text went on to this later utterance of the same recording
    Joined(UttId),
    /// the user stopped listening before it was heard
    Stopped,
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
    /// its whole text went on to the row of this later utterance: the row is taken away
    JoinedInto(UttId),
    /// a text passed on came back (no next part took it): added to the row, translated (None: the translation failed)
    Appended { text: String, translation: Option<String> },
}

/// An utterance as it was cut.
#[derive(Clone, Debug)]
pub struct Cut {
    pub audio: Arc<[f32]>,
    /// passed through as the caller gave them (the languages at the cut); texts are passed on only between equal ones
    pub langs: Arc<str>,
    /// the recording the part belongs to (0: none); texts are passed on only within one recording
    pub recording: u64,
    /// the speaker's mark, when known; texts are passed on only between the same speaker
    pub speaker: Option<u32>,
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
    /// its whole text was passed on and waits in `carry`
    Held,
    Translating,
    Done(End),
}

#[derive(Debug)]
struct Utt {
    audio: Option<waiting::Sound>,
    langs: Arc<str>,
    cut_at: Instant,
    limit: Instant,
    stage: Stage,
    /// translated after a later one, or later ones were translated before it: no conversation
    out_of_order: bool,
    /// hearing was handed to a worker (a row ended as timed out is still answered by it)
    hearing_started: bool,
    recording: u64,
    speaker: Option<u32>,
    /// text passed on to the next part, and until when it may be taken
    carry: Option<(String, Instant)>,
    /// text passed on that came back while the row was being translated: added once that is over
    back: Option<String>,
    /// the text being translated is one that came back to an ended row
    appended: bool,
}

impl Utt {
    /// translated, or ended: nothing behind it waits for it
    fn settled(&self) -> bool { matches!(self.stage, Stage::Done(_)) }
    /// until when the utterances behind it may wait for it before they overtake it
    fn wait_until(&self) -> Instant {
        match (&self.stage, &self.carry) { (Stage::Held, Some((_, until))) => *until, _ => self.limit }
    }
    fn holds_text(&self) -> bool { self.carry.is_some() || self.back.is_some() }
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
    pub fn cut(&mut self, cut: Cut, now: Instant) -> UttId {
        let id = self.next_id;
        self.next_id += 1;
        let secs = cut.audio.len() as f64 / self.rate as f64;
        let limit = now + self.limits.hear_base + self.limits.hear_per_audio_sec.mul_f64(secs);
        self.utts.insert(id, Utt {
            audio: Some(waiting::Sound::Raw(cut.audio)), langs: cut.langs, cut_at: now, limit, stage: Stage::Cut, out_of_order: false, hearing_started: false,
            recording: cut.recording, speaker: cut.speaker, carry: None, back: None, appended: false,
        });
        self.emit(id, Row::Listening);
        self.make_room(id);
        id
    }

    /// The new part `id` is packed when others wait before it, and the oldest waiting are given up past the limit (never `id`).
    fn make_room(&mut self, id: UttId) {
        let waits = |u: &Utt| if u.hearing_started { None } else { u.audio.as_ref().map(waiting::Sound::samples) };
        let waiting: Vec<(UttId, usize)> = self.utts.iter().filter_map(|(&i, u)| Some((i, waits(u)?))).collect();
        if waiting.len() > waiting::UNPACKED {
            if let Some(a) = self.utts.get_mut(&id).and_then(|u| u.audio.as_mut()) { a.pack(); }
        }
        let mut held: usize = waiting.iter().map(|w| w.1).sum();
        for (i, samples) in waiting {
            if held <= self.limits.max_waiting || i == id { break; }
            held -= samples;
            self.drop_unheard(i, End::Untranslated(Why::TooFarBehind));
        }
    }

    fn drop_unheard(&mut self, id: UttId, end: End) {
        let Some(u) = self.utts.get_mut(&id) else { return };
        u.audio = None;
        u.hearing_started = true;
        let shown = matches!(u.stage, Stage::Done(_));   // timed out: its row says so already
        u.stage = Stage::Done(end);
        if shown { return; }
        self.emit(id, match end { End::Untranslated(why) => Row::Untranslated { text: None, why }, _ => Row::Gone });
    }

    /// The user stopped: what is not heard yet is dropped, also what a worker hears now (its answer finds the row ended).
    /// Texts heard already are still translated.
    pub fn stop_hearing(&mut self) {
        let open: Vec<UttId> = self.utts.iter().filter(|(_, u)| matches!(u.stage, Stage::Cut | Stage::Hearing | Stage::Done(End::Untranslated(Why::TimedOut)))).map(|(&i, _)| i).collect();
        for id in open { self.drop_unheard(id, End::Stopped); }
        self.prune();
    }

    /// The lowest number not yet handed to a worker (also one whose row timed out before any worker was free).
    pub fn take_hearing(&mut self) -> Option<HearJob> {
        let (&id, u) = self.utts.iter_mut().find(|(_, u)| !u.hearing_started && matches!(u.stage, Stage::Cut | Stage::Done(End::Untranslated(Why::TimedOut))))?;
        u.hearing_started = true;
        if matches!(u.stage, Stage::Cut) { u.stage = Stage::Hearing; }
        Some(HearJob { id, audio: u.audio.take().map_or_else(|| Arc::from(Vec::new()), waiting::Sound::unpacked), langs: u.langs.clone() })
    }

    /// A worker's answer for `id`: its text, or an error. An answer after the row timed out fills it then. Texts that
    /// earlier parts of the recording passed on go in front of it; when it has no text they go back to their rows.
    pub fn heard(&mut self, id: UttId, text: Result<String, String>) {
        let Some(u) = self.utts.get_mut(&id) else { return };
        let late = matches!(u.stage, Stage::Done(End::Untranslated(Why::TimedOut)));
        if !matches!(u.stage, Stage::Hearing) && !late { return; }
        u.audio = None;
        if late { u.out_of_order = true; }
        let (recording, langs, speaker) = (u.recording, u.langs.clone(), u.speaker);
        let donors: Vec<UttId> = if recording == 0 { Vec::new() } else {
            self.utts.range(..id).filter(|(_, d)| d.carry.is_some() && d.recording == recording && d.langs == langs && d.speaker == speaker).map(|(&i, _)| i).collect()
        };
        let u = self.utts.get_mut(&id).unwrap();
        match text {
            Ok(t) if !t.trim().is_empty() => {
                let mut joined = String::new();
                for d in &donors {
                    let du = self.utts.get_mut(d).unwrap();
                    joined.push_str(&du.carry.take().unwrap().0);
                    if matches!(du.stage, Stage::Held) {
                        du.stage = Stage::Done(End::Joined(id));
                        self.out.push(Event { id: *d, row: Row::JoinedInto(id) });
                    }
                }
                joined.push_str(&t);
                let u = self.utts.get_mut(&id).unwrap();
                u.stage = Stage::Heard(joined.clone());
                self.emit(id, Row::Heard(joined));
                return;
            }
            Ok(_) => { u.stage = Stage::Done(End::NoSpeech); self.emit(id, Row::Gone); }
            Err(_) if late => {}
            Err(_) => { u.stage = Stage::Done(End::Untranslated(Why::HearingFailed)); self.emit(id, Row::Untranslated { text: None, why: Why::HearingFailed }); }
        }
        for d in donors { self.give_back(d); }
    }

    /// The text `id` will be translated with, while it waits for its translation.
    pub fn heard_text(&self, id: UttId) -> Option<&str> {
        match &self.utts.get(&id)?.stage { Stage::Heard(t) => Some(t), _ => None }
    }

    /// The end of `id`'s text, from byte `at` (a char boundary, else the whole text), goes on to the next part of its
    /// recording, until `until` at the latest. Called right after [`Ledger::heard`] gave it its text; the rest is
    /// translated in its own row, and when nothing is left the row waits for the next part.
    pub fn pass_on(&mut self, id: UttId, at: usize, until: Instant) {
        let Some(u) = self.utts.get_mut(&id) else { return };
        if u.recording == 0 || u.carry.is_some() { return; }
        let Stage::Heard(text) = &mut u.stage else { return };
        let at = if text.is_char_boundary(at) { at } else { 0 };
        let tail = text.split_off(at);
        if tail.is_empty() { return; }
        if text.trim().is_empty() {
            let mut whole = std::mem::take(text);
            whole.push_str(&tail);
            u.stage = Stage::Held;
            u.carry = Some((whole, until));
        } else {
            u.carry = Some((tail, until));
        }
    }

    /// A text passed on comes back to its own row: added to what waits there, or translated on its own.
    fn give_back(&mut self, id: UttId) {
        let Some(u) = self.utts.get_mut(&id) else { return };
        let Some((text, _)) = u.carry.take() else { return };
        u.back = Some(match u.back.take() { Some(b) => b + &text, None => text });
        self.settle_back(id);
    }

    fn settle_back(&mut self, id: UttId) {
        let Some(u) = self.utts.get_mut(&id) else { return };
        if matches!(u.stage, Stage::Translating) { return; }
        let Some(text) = u.back.take() else { return };
        u.out_of_order = true;
        match &mut u.stage {
            Stage::Held => u.stage = Stage::Heard(text),
            Stage::Heard(kept) => kept.push_str(&text),
            Stage::Done(_) => { u.stage = Stage::Heard(text); u.appended = true; }
            _ => u.back = Some(text),
        }
    }

    /// The next translation: the lowest number heard, once every lower one is settled or past its limit of hearing.
    /// One at a time. A correction goes only when no utterance is waiting.
    pub fn take_translation(&mut self, now: Instant) -> Option<TranslateJob> {
        if self.translating.is_some() { return None; }
        self.tick(now);
        let next = self.utts.iter().find(|(_, u)| matches!(u.stage, Stage::Heard(_))).map(|(&id, _)| id);
        if let Some(id) = next {
            let blocking: Vec<UttId> = self.utts.range(..id).filter(|(_, u)| !u.settled()).map(|(&i, _)| i).collect();
            if blocking.iter().any(|i| self.utts[i].wait_until() > now) { return None; }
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
        if std::mem::take(&mut u.appended) {
            u.stage = Stage::Done(End::Shown);
            self.emit(job.id, Row::Appended { text: job.text.clone(), translation: translation.ok() });
        } else {
            let (end, row) = match translation {
                Ok(t) => (End::Shown, Row::Translated { text: job.text.clone(), translation: t, with_history: job.with_history }),
                Err(_) => (End::Untranslated(Why::TranslationFailed), Row::Untranslated { text: Some(job.text.clone()), why: Why::TranslationFailed }),
            };
            u.stage = Stage::Done(end);
            self.emit(job.id, row);
        }
        self.settle_back(job.id);
        self.prune();
    }

    /// An overlap heard again: the shown row is translated again (without the conversation) and marked as corrected.
    pub fn reheard(&mut self, id: UttId, text: String) {
        if self.utts.get(&id).is_some_and(|u| matches!(u.stage, Stage::Done(End::Shown))) && !text.trim().is_empty() {
            self.corrections.push_back((id, text));
        }
    }

    /// Ends the rows whose hearing has not answered by `give_up`, and gives texts passed on back to their rows when no
    /// next part took them in time.
    pub fn tick(&mut self, now: Instant) {
        let expired: Vec<UttId> = self.utts.iter().filter(|(_, u)| u.carry.as_ref().is_some_and(|c| c.1 <= now)).map(|(&id, _)| id).collect();
        for id in expired { self.give_back(id); }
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
        let hearing = self.utts.values().filter(|u| matches!(u.stage, Stage::Cut | Stage::Hearing)).flat_map(|u| [u.limit, u.cut_at + self.limits.give_up]);
        hearing.chain(self.utts.values().filter_map(|u| u.carry.as_ref().map(|c| c.1))).min()
    }

    /// Utterances not ended yet.
    pub fn open(&self) -> usize {
        self.utts.values().filter(|u| !u.settled() || u.holds_text()).count() + usize::from(self.translating.is_some())
    }

    /// How an utterance ended so far (None: still on its way, or forgotten long after it ended).
    pub fn end(&self, id: UttId) -> Option<End> {
        self.utts.get(&id).and_then(|u| if let Stage::Done(e) = u.stage { Some(e) } else { None })
    }

    /// Forgets ended utterances below the lowest open one, except the last [`KEEP_ENDED`] (an overlap heard again a few
    /// seconds later corrects one of them) and timed-out rows (their answer may still come).
    fn prune(&mut self) {
        let lowest_open = self.utts.iter().find(|(_, u)| !u.settled() || u.holds_text()).map_or(self.next_id, |(&id, _)| id);
        let keep_from = lowest_open.min(self.next_id.saturating_sub(KEEP_ENDED));
        self.utts.retain(|&id, u| id >= keep_from || u.holds_text() || matches!(u.stage, Stage::Done(End::Untranslated(Why::TimedOut))));
    }
}

#[cfg(test)]
mod tests;
