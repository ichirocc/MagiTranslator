//! The recording itself: the sound of the last 30 s, where the part being recorded begins, and what happens to it at
//! each read of the microphone. The same steps as `Recorder.ProcessVoice` (Java), without the microphone, the voice
//! detector and the callbacks: those are given to [`Recorder::read`] as a [`Read`], and [`Event`]s say what is to be done.
//! Times are milliseconds on one clock, 0 = never.

use super::cut::{choose, hear, quietest_cut, Choice, HearState, Mode, State, SILENCE_KEEP_MS};

const LEAD_IN_MS: i64 = 500;
/// speech this short before a cut is in the lead-in of the next part too
const LEAD_SPEECH_MS: i64 = LEAD_IN_MS + 240;
const LEAD_SILENCE_MS: i64 = 1500;
const MANUAL_PRE_ROLL_MS: i64 = 500;
const UNVOICED_MAX_READS: u32 = 2;
/// a read counts as voiced from this periodicity on
const VOICED: f64 = 0.5;
/// quiet before an automatic recording is heard ahead
const SPECULATE_QUIET_MS: i64 = 300;
const SENTENCE_QUIET_MS: i64 = 100;
/// setting micSteadyCut (`AutoCut`)
const LONG_MS: i64 = 8000;
const LONG_WAIT_MS: i64 = 600;
const CARRY_MS: i64 = 3000;

/// the settings and the mode, as they are at a read
#[derive(Clone, Copy, Debug)]
pub struct Settings {
    /// the bits of `CutRule`: 1 manual, 2 splitting, 4 keep listening, 8 latency guards, 16 end at a sentence,
    /// 32 mid-sentence; 64 speculate, 128 steady cut
    pub flags: i32,
    pub pre_roll: i64,
    pub speech_timeout: i64,
}

/// What the detectors and the other threads say at one read.
#[derive(Clone, Copy, Debug, Default)]
pub struct Read {
    pub now: i64,
    /// when the read's speech was judged
    pub speech_at: i64,
    /// automatic: the recording starts or goes on; with a button always true
    pub voice: bool,
    /// near speech in this read
    pub speech: bool,
    /// how voiced that speech is
    pub voicing: f64,
    /// with a button: a voice the detector had missed (its start, speech reads, voiced reads)
    pub missed: Option<(i64, u32, u32)>,
    /// quiet, but the end of the part is still a voice
    pub hold: bool,
    /// and so the recording that ends now ends in a voice
    pub in_voice: bool,
    pub sentence_for: i64,
    /// a hearing mid-speech came back: its token, and where the part can be cut
    pub mid_found: Option<(i64, i64)>,
    pub mid_busy: bool,
    /// a pause may cut the part (few parts are waiting)
    pub gate_open: bool,
    /// the app or a screen reader is speaking: the sound is not used
    pub muted: bool,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Reason { Cap, PartCap, Sentence, Stopped, Pause, MidSentence }

#[derive(Clone, Debug, PartialEq)]
pub enum Event {
    Started,
    /// a part, while the recording goes on; `unvoiced`: not to be recognised
    Part { sound: Vec<f32>, reason: Reason, unvoiced: bool },
    /// the end of the recording; no sound when nothing was said since the last cut
    Ended { sound: Vec<f32> },
    /// listening stops too
    Stop,
    HearAhead { sound: Vec<f32>, token: i64 },
    HearMid { sound: Vec<f32>, token: i64 },
}

#[derive(Clone, Copy, Debug, Default, PartialEq)]
struct Counts { speech: u32, voiced: u32, max_voicing: f64 }

impl Counts {
    fn add(&mut self, voicing: f64) {
        self.speech += 1;
        self.voiced += (voicing >= VOICED) as u32;
        self.max_voicing = self.max_voicing.max(voicing);
    }
}

pub struct Recorder {
    rate: i64,
    ring: Vec<f32>,
    /// samples read since the recording thread started: the end of the sound held
    tail: i64,
    /// where the part begins, on the same count
    start: i64,
    recording: bool,
    started_at: i64,
    last_voice: Option<i64>,
    session_start: i64,
    last_speech: i64,
    part_speech_start: i64,
    last_cut: i64,
    last_recognised: i64,
    counts: Counts,
    /// the part begins with speech carried over from a cut, which its counts leave out
    carried: bool,
    /// the part begins with speech the one before it held too
    lead_spoken: bool,
    heard_for: i64,
    ahead_token: i64,
    ahead_at: i64,
    mid_token: i64,
    mid_start: i64,
    mid_lead: i64,
    auto_counting: bool,
    near_run: i64,
    /// samples since the last automatic recording ended
    since_end: Option<i64>,
    ended_early: bool,
    handed: Handed,
}

/// what was handed on last, to compare with the Java recorder
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Handed { pub times: i64, pub samples: i64, pub first: u32, pub last: u32 }

impl Recorder {
    pub fn new(rate: usize, ring: usize, session_start: i64) -> Self {
        Recorder {
            rate: rate as i64, ring: vec![0.0; ring.max(1)], tail: 0, start: 0, recording: false, started_at: 0, last_voice: None, session_start,
            last_speech: 0, part_speech_start: 0, last_cut: 0, last_recognised: 0, counts: Counts::default(), carried: false, lead_spoken: false,
            heard_for: 0, ahead_token: 0, ahead_at: 0, mid_token: 0, mid_start: -1, mid_lead: 0, auto_counting: false, near_run: 0, since_end: None,
            ended_early: false, handed: Handed::default(),
        }
    }

    /// the microphone's sound, before [`Recorder::read`]
    pub fn push(&mut self, sound: &[f32]) {
        let n = self.ring.len() as i64;
        for &x in sound {
            self.ring[(self.tail % n) as usize] = x;
            self.tail += 1;
        }
        if let Some(s) = &mut self.since_end { *s += sound.len() as i64; }
    }

    fn held(&self) -> i64 { self.tail - self.start }

    /// the sound `from` samples after the start of the part, up to its end
    fn sound(&self, from: i64) -> Vec<f32> {
        let n = self.ring.len() as i64;
        (self.start + from.max(0)..self.tail).map(|i| self.ring[(i % n) as usize]).collect()
    }

    fn samples(&self, ms: i64) -> i64 { ms * self.rate / 1000 }

    fn millis(&self, samples: i64) -> i64 { samples * 1000 / self.rate.max(1) }

    /// how much of a part of `len` samples is silence before its speech, which began `from_end` ms before its end
    fn lead(&self, len: i64, from_end: Option<i64>) -> i64 {
        from_end.filter(|&ms| ms >= 0).map_or(0, |ms| (len - self.samples(ms + LEAD_SILENCE_MS)).max(0))
    }

    fn speech_from_end(&self, now: i64) -> Option<i64> { (self.part_speech_start > 0).then_some(now - self.part_speech_start) }

    fn said(&self) -> bool { self.last_cut == 0 || self.last_speech > self.last_cut }

    fn state(&self, set: &Settings, r: &Read) -> State {
        State {
            mode: Mode::from_bits(set.flags), samples: self.held(), sample_rate: self.rate, now: r.now, voice_start: self.started_at,
            pre_roll: set.pre_roll, speech_timeout: set.speech_timeout, last_speech: self.last_speech, last_cut: self.last_cut,
            last_recognised: self.last_recognised, session_start: self.session_start, ahead_at: self.ahead_token, sentence_for: r.sentence_for,
            part_speech_start: self.part_speech_start,
        }
    }

    /// One read: `samples` is the size of the sound just pushed.
    pub fn read(&mut self, samples: usize, set: &Settings, r: &Read) -> Vec<Event> {
        let on = |bit| set.flags & bit != 0;
        let (manual, conversation) = (on(1), set.flags & 7 == 7);
        let mut out = Vec::new();
        self.count_speech(samples as i64, manual, r);
        if r.hold && manual { self.last_speech = r.now; }
        if r.voice || r.hold {
            if self.last_voice.is_none() { self.begin(manual, on(128), set, r.now, &mut out); }
            self.last_voice = Some(r.now);
            self.carry_out(manual, conversation, set, r, &mut out);
        } else if let Some(last) = self.last_voice {
            self.quiet(last, set, r, &mut out);
        }
        if manual && self.recording { self.conversation(set, r, &mut out); }
        else if manual && self.ahead_token != 0 && self.last_speech > self.ahead_token { self.ahead_token = 0; }
        out
    }

    fn count_speech(&mut self, samples: i64, manual: bool, r: &Read) {
        if !manual {
            self.near_run = if r.speech { (self.near_run + samples).min(self.ring.len() as i64) } else { 0 };
            if r.speech {
                if self.last_voice.is_none() && !self.auto_counting { self.counts = Counts::default(); self.auto_counting = true; }
                self.counts.add(r.voicing);
            } else if self.last_voice.is_none() {
                self.auto_counting = false;
            }
            return;
        }
        if let Some((start, speech, voiced)) = r.missed {
            self.part_speech_start = start.max(self.last_cut + 1);
            self.counts = Counts { speech, voiced, max_voicing: 0.0 };
            self.last_speech = r.speech_at;
        }
        if r.speech {
            if self.last_speech <= self.last_cut || self.part_speech_start <= self.last_cut {
                // after a cut while somebody spoke the part begins with the rest of that speech, not with silence
                let goes_on = self.carried && self.last_speech > self.last_cut;
                self.part_speech_start = if goes_on { self.last_cut + 1 } else { r.speech_at };
                self.counts = Counts::default();
            }
            self.last_speech = r.speech_at;
            self.counts.add(r.voicing);
        }
    }

    /// a recording begins, with the sound just before it
    fn begin(&mut self, manual: bool, steady: bool, set: &Settings, now: i64, out: &mut Vec<Event>) {
        self.started_at = now;
        self.recording = true;
        let mut before = self.samples(if manual { MANUAL_PRE_ROLL_MS } else { set.pre_roll });
        if !manual && steady {
            before = match self.since_end {
                Some(s) if self.ended_early && s <= self.samples(CARRY_MS) => s,
                s => (before + self.near_run).min(s.unwrap_or(i64::MAX)),
            };
        }
        self.start = self.tail - before.min(self.tail.min(self.ring.len() as i64 - 1));
        out.push(Event::Started);
    }

    fn carry_out(&mut self, manual: bool, conversation: bool, set: &Settings, r: &Read, out: &mut Vec<Event>) {
        let now = r.now;
        match choose(&self.state(set, r)) {
            Choice::Cap => self.part(now, Reason::Cap, None, out),
            Choice::PartCap => self.part(now, Reason::PartCap, None, out),
            Choice::Sentence => self.part(now, Reason::Sentence, None, out),
            Choice::Stopped => self.part(now, Reason::Stopped, None, out),
            Choice::Pause if r.gate_open => self.part(now, Reason::Pause, None, out),
            Choice::SkipAll => self.skip(now, self.samples(LEAD_IN_MS)),
            Choice::SkipSilence => self.skip(now, self.samples(SILENCE_KEEP_MS)),
            Choice::EndAtCap => {
                if conversation || manual && set.flags & 4 != 0 { self.last_cut = now; }
                self.end(manual, out);
                if manual { out.push(Event::Stop); }
            }
            Choice::AutoCap => self.end(manual, out),
            Choice::IdleEnd => {
                self.last_cut = now;
                self.end(manual, out);
                out.push(Event::Stop);
            }
            Choice::QuietEnd => {
                self.end(manual, out);
                out.push(Event::Stop);
            }
            Choice::Pause | Choice::GoOn => {}
        }
    }

    /// automatic, no voice at this read: the recording ends after the quiet, or is heard ahead
    fn quiet(&mut self, last: i64, set: &Settings, r: &Read, out: &mut Vec<Event>) {
        let on = |bit| set.flags & bit != 0;
        let (manual, sentences, quiet) = (on(1), on(16), r.now - last);
        let whole = !manual && sentences && r.sentence_for == last;
        let wait = if manual || !on(128) || self.millis(self.held()) < LONG_MS { set.speech_timeout } else { set.speech_timeout.min(LONG_WAIT_MS) };
        if whole || quiet > wait || r.muted {
            let early = !whole && wait < set.speech_timeout && quiet <= set.speech_timeout && !r.muted;
            self.end(manual, out);
            self.ended_early = early || r.in_voice;
        } else if !manual && on(64) && self.heard_for != last && quiet >= if sentences { SENTENCE_QUIET_MS } else { SPECULATE_QUIET_MS } {
            self.heard_for = last;
            out.push(Event::HearAhead { sound: self.sound(0), token: last });
        }
    }

    /// with a button: a cut between two sentences found meanwhile, and the hearings of the part so far
    fn conversation(&mut self, set: &Settings, r: &Read, out: &mut Vec<Event>) {
        let now = r.now;
        if let Some((token, at)) = r.mid_found {
            if token == self.mid_token && self.mid_start == self.start && at > 0 && at < self.held() { self.part(now, Reason::MidSentence, Some(at), out); }
        }
        let h = if set.flags & 7 != 7 { Default::default() } else {
            hear(&HearState {
                mid_sentence: set.flags & 32 != 0, end_at_sentence: set.flags & 16 != 0, samples: self.held(), sample_rate: self.rate, now,
                last_speech: self.last_speech, last_cut: self.last_cut, part_speech_start: self.part_speech_start, last_mid: self.mid_token,
                mid_busy: r.mid_busy, last_ahead: self.ahead_at, heard_for: self.heard_for,
            })
        };
        if h.mid {
            self.mid_token = now;
            self.mid_start = self.start;
            self.mid_lead = self.lead(self.held(), Some(now - self.part_speech_start));
            out.push(Event::HearMid { sound: self.sound(self.mid_lead), token: now });
        }
        if self.ahead_token != 0 && self.last_speech > self.ahead_token { self.ahead_token = 0; }
        if h.ahead {
            self.heard_for = self.last_speech;
            self.ahead_token = now;
            self.ahead_at = now;
            out.push(Event::HearAhead { sound: self.sound(self.lead(self.held(), self.speech_from_end(now))), token: now });
        }
    }

    /// where a hearing mid-speech found a cut, `ms` into the sound it was given: samples from the start of the part
    pub fn mid_cut(&self, ms: i64) -> i64 { self.mid_lead + self.samples(ms) }

    /// The part so far is handed on and the recording goes on; the next part begins with a short lead-in. At a cap it is
    /// cut at its quietest place near the end, and between two sentences at `cut_at`.
    fn part(&mut self, now: i64, reason: Reason, cut_at: Option<i64>, out: &mut Vec<Event>) {
        let at_cap = matches!(reason, Reason::Cap | Reason::PartCap);
        let mut sound = self.sound(0);
        let all = sound.len() as i64;
        let cut = match cut_at { Some(at) => at.min(all), None if at_cap => quietest_cut(&sound, self.rate as usize) as i64, None => all };
        sound.truncate(cut as usize);
        let after = self.millis(all - cut);
        let lead = self.lead(cut, self.speech_from_end(now).map(|ms| ms - after));
        sound.drain(..lead as usize);
        let keep = if cut_at.is_some() { all - cut } else { all.min(all - cut + self.samples(LEAD_IN_MS).min(sound.len() as i64)) };
        self.start = self.tail - keep;
        self.last_cut = now - after;
        self.started_at = now;
        let quiet = if self.last_speech > 0 { (now - self.last_speech).max(0) } else { -1 };
        let unvoiced = self.counts.speech <= UNVOICED_MAX_READS && self.counts.voiced == 0;
        self.ahead_token = 0;
        self.counts = Counts::default();
        self.carried = cut < all;
        self.lead_spoken = cut_at.is_none() && (at_cap || (0..LEAD_SPEECH_MS).contains(&quiet));
        if !unvoiced { self.last_recognised = self.last_speech; }
        self.hand(&sound);
        out.push(Event::Part { sound, reason, unvoiced });
    }

    /// The recording ends (also: the user ended it).
    pub fn end(&mut self, manual: bool, out: &mut Vec<Event>) {
        if self.last_voice.is_none() { return; }
        let nothing = self.last_cut != 0 && !self.said() || manual && self.counts.speech == 0 && self.counts.voiced == 0 && !self.carried;
        let sound = if nothing { Vec::new() } else { self.sound(0) };
        if !manual { self.since_end = Some(0); self.ended_early = false; }
        self.hand(&sound);
        self.dismiss();
        out.push(Event::Ended { sound });
    }

    /// The recording is dropped.
    pub fn dismiss(&mut self) {
        self.recording = false;
        self.auto_counting = false;
        self.last_voice = None;
        self.last_speech = 0;
        self.part_speech_start = 0;
        self.last_cut = 0;
        self.counts = Counts::default();
        self.carried = false;
        self.lead_spoken = false;
    }

    /// nobody speaks: the sound before the last `keep` samples is dropped
    fn skip(&mut self, now: i64, keep: i64) {
        let keep = keep.min(self.held());
        if self.held() > keep { self.lead_spoken = false; }
        self.start = self.tail - keep;
        self.started_at = now;
    }

    fn hand(&mut self, sound: &[f32]) {
        let bits = |x: Option<&f32>| x.map_or(0, |v| v.to_bits());
        self.handed = Handed { times: self.handed.times + 1, samples: sound.len() as i64, first: bits(sound.first()), last: bits(sound.last()) };
    }

    /// The state after a read, in the order of `RustRecorder.state` (Java), to compare the two.
    pub fn snapshot(&self) -> [i64; 18] {
        let r = self.recording;
        let h = self.handed;
        [
            r as i64, if r { self.held() } else { 0 }, if r { self.started_at } else { 0 }, self.last_voice.unwrap_or(i64::MAX), self.last_speech,
            self.part_speech_start, self.last_cut, self.last_recognised, if r { self.counts.speech as i64 } else { 0 }, if r { self.counts.voiced as i64 } else { 0 }, self.carried as i64,
            self.lead_spoken as i64, self.mid_token, self.ahead_token, self.since_end.unwrap_or(i64::MAX), h.times, h.samples,
            (h.first as i64) << 32 | h.last as i64,
        ]
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const CONVERSATION: Settings = Settings { flags: 1 | 2 | 4 | 16, pre_roll: 1300, speech_timeout: 1300 };

    /// reads of 0.1 s: `speech` says at which of them somebody speaks
    fn talk(set: &Settings, reads: i64, speech: impl Fn(i64) -> bool) -> (Recorder, Vec<(i64, Event)>) {
        let mut rec = Recorder::new(16_000, 480_000, 1_000_000);
        let mut all = Vec::new();
        for i in 0..reads {
            let now = 1_000_000 + 100 * (i + 1);
            let s = speech(i);
            rec.push(&[if s { 0.2 } else { 0.001 }; 1600]);
            let r = Read { now, speech_at: now, voice: set.flags & 1 != 0 || s, speech: s, voicing: 0.9, gate_open: true, ..Default::default() };
            all.extend(rec.read(1600, set, &r).into_iter().map(|e| (i, e)));
        }
        (rec, all)
    }

    fn parts(events: &[(i64, Event)]) -> Vec<(i64, Reason, usize)> {
        events.iter().filter_map(|(i, e)| if let Event::Part { sound, reason, .. } = e { Some((*i, *reason, sound.len())) } else { None }).collect()
    }

    #[test]
    fn a_conversation_is_cut_when_the_speaker_stops_and_goes_on() {
        let (rec, e) = talk(&CONVERSATION, 100, |i| (10..30).contains(&i) || (60..80).contains(&i));
        let p = parts(&e);
        assert_eq!(p.iter().map(|x| x.1).collect::<Vec<_>>(), [Reason::Stopped, Reason::Stopped]);
        assert_eq!(p[0].0, 45, "1.5 s after the last speech");
        assert!(rec.recording);
        assert_eq!(e.iter().filter(|x| matches!(x.1, Event::HearAhead { .. })).count(), 2, "each heard ahead once");
    }

    /// Sound whose samples count up, so a gap between two parts shows.
    #[test]
    fn a_long_talk_is_cut_at_the_cap_and_nothing_is_lost() {
        let mut rec = Recorder::new(16_000, 480_000, 1_000_000);
        let (mut end, mut parts) = (0.0, 0);
        for i in 0..600i64 {
            let now = 1_000_000 + 100 * (i + 1);
            let sound: Vec<f32> = (0..1600).map(|k| (i * 1600 + k) as f32).collect();
            rec.push(&sound);
            let r = Read { now, speech_at: now, voice: true, speech: i >= 5, voicing: 0.9, gate_open: true, ..Default::default() };
            for e in rec.read(1600, &CONVERSATION, &r) {
                let Event::Part { sound, reason, .. } = e else { continue };
                assert_eq!(reason, Reason::PartCap);
                assert!(sound[0] <= end, "sound {end} to {} is in no part", sound[0]);
                end = sound[sound.len() - 1];
                parts += 1;
            }
        }
        assert!(parts >= 4, "{parts}");
    }

    /// Silence after a cut is not kept for the next voice: not when the cut fell behind the last speech, and not when
    /// the rest of that speech was handed on by itself.
    #[test]
    fn silence_after_a_cut_is_not_kept() {
        let mut caps = 0;
        for stops in 110..170 {
            let (_, e) = talk(&CONVERSATION, 260, |i| (5..stops).contains(&i) || (205..225).contains(&i));
            let p = parts(&e);
            caps += i32::from(p[0].1 == Reason::PartCap);
            let last = p[p.len() - 1];
            assert_eq!(last.1, Reason::Stopped, "{p:?}");
            // at most 1.5 s before the voice, 2 s of it, 1.5 s after it
            assert!(last.0 >= 225 && last.2 <= 16 * 5100, "stops at {stops}: {p:?}");
        }
        assert!(caps > 10, "{caps}");
    }

    #[test]
    fn one_press_one_utterance() {
        let (_, e) = talk(&Settings { flags: 1, ..CONVERSATION }, 46, |i| (10..30).contains(&i));
        let kinds: Vec<_> = e.iter().map(|x| match &x.1 { Event::Started => 's', Event::Ended { sound } if sound.len() > 30_000 => 'e', Event::Stop => 'x', _ => '?' }).collect();
        assert_eq!(kinds, ['s', 'e', 'x']);
    }

    #[test]
    fn automatic_ends_after_the_quiet() {
        let (rec, e) = talk(&Settings { flags: 0, ..CONVERSATION }, 60, |i| (20..40).contains(&i));
        let ended: Vec<_> = e.iter().filter(|x| matches!(x.1, Event::Ended { .. })).collect();
        assert_eq!(ended.len(), 1);
        assert!(!rec.recording && rec.since_end.is_some());
    }

    #[test]
    fn a_dropped_recording_hands_nothing_on() {
        let (mut rec, _) = talk(&CONVERSATION, 20, |i| i > 5);
        rec.dismiss();
        let mut out = Vec::new();
        rec.end(true, &mut out);
        assert!(out.is_empty());
    }
}
