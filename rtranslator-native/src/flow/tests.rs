use super::run::{Flow, Hear, Translate};
use super::*;
use std::collections::{BTreeMap, BTreeSet};
use std::sync::mpsc::{channel, Receiver};
use std::sync::Mutex;

struct Rng(u64);
impl Rng {
    fn next(&mut self) -> u64 { self.0 ^= self.0 << 13; self.0 ^= self.0 >> 7; self.0 ^= self.0 << 17; self.0 }
    fn below(&mut self, n: u64) -> u64 { self.next() % n }
    fn ms(&mut self, max: u64) -> Duration { Duration::from_millis(self.below(max)) }
}

fn terminal(r: &Row) -> bool { matches!(r, Row::Translated { .. } | Row::Gone | Row::Untranslated { .. } | Row::JoinedInto(_)) }

fn audio(secs: f32) -> Arc<[f32]> { Arc::from(vec![0f32; (secs * 16000.0) as usize]) }

fn part(secs: f32, recording: u64) -> Cut { Cut { audio: audio(secs), langs: Arc::from("ja-ne"), recording, speaker: None } }

/// the words of the texts shown in the rows (a text passed on counts in the row it is shown in)
fn shown_words(rows: &BTreeMap<UttId, Vec<Row>>) -> Vec<String> {
    let mut w = Vec::new();
    for r in rows.values().flatten() {
        let t = match r {
            Row::Translated { text, .. } | Row::Appended { text, .. } => text.as_str(),
            Row::Untranslated { text: Some(text), .. } => text.as_str(),
            _ => continue,
        };
        w.extend(t.split_whitespace().map(String::from));
    }
    w.sort();
    w
}

/// Random timings on a simulated clock: hearing that is fast, slow, failing, empty or never answering, on two workers;
/// one translator that is sometimes slow or failing. Checked for every run: every utterance ends, its row ends once
/// (twice only when a timed-out row is filled late), translations with the conversation go in number order after every
/// lower number ended, nothing is translated before it was heard, and every word heard is shown in exactly one row
/// (parts of a recording pass the end of their text on to the next part at random).
#[test]
fn every_utterance_ends_and_the_conversation_keeps_its_order() {
    const WORKERS: usize = 2;
    for seed in 1..=10_000u64 {
        let mut rng = Rng(seed.wrapping_mul(0x9E37_79B9_7F4A_7C15) | 1);
        let limits = Limits { hear_base: Duration::from_secs(5), hear_per_audio_sec: Duration::from_secs(1), give_up: Duration::from_secs(60), ..Limits::default() };
        let mut l = Ledger::new(limits, 16000);
        let mut now = Instant::now();
        let cuts = 1 + rng.below(25);
        let mut cut = 0;
        // (id, answer time or None for never, answer)
        let mut hearing: Vec<(UttId, Option<Instant>, Result<String, String>)> = Vec::new();
        let mut translating: Option<(TranslateJob, Instant, bool)> = None;
        let mut rows: BTreeMap<UttId, Vec<Row>> = BTreeMap::new();
        let mut ended = BTreeSet::new();
        let mut heard = BTreeSet::new();
        let mut words_heard: Vec<String> = Vec::new();
        let mut last_with_history = 0;
        // lower utterances not ended when a higher one was translated: already out of the conversation's order
        let mut overtaken = BTreeSet::new();
        let mut collect = |l: &mut Ledger, ended: &mut BTreeSet<UttId>, heard: &mut BTreeSet<UttId>| {
            for e in l.take_events() {
                if terminal(&e.row) { ended.insert(e.id); }
                if matches!(e.row, Row::Heard(_)) { heard.insert(e.id); }
                rows.entry(e.id).or_default().push(e.row);
            }
        };
        for _step in 0..100_000 {
            if cut == cuts && l.open() == 0 && hearing.iter().all(|h| h.1.is_none()) { break; }
            if cut < cuts && rng.below(3) == 0 {
                let recording = rng.below(3);
                l.cut(part(rng.below(8) as f32 + 0.5, recording), now);
                cut += 1;
            }
            while hearing.len() < WORKERS {
                let Some(job) = l.take_hearing() else { break };
                let slow = if rng.below(10) == 0 { 30_000 } else { 3_000 };
                let at = if rng.below(40) == 0 { None } else { Some(now + rng.ms(slow)) };
                let n = 1 + rng.below(4);
                let answer = match rng.below(20) { 0 => Err("failed".into()), 1 => Ok(" ".into()), _ => Ok((0..n).map(|k| format!("w{}_{k} ", job.id)).collect()) };
                hearing.push((job.id, at, answer));
            }
            now += rng.ms(1_500);
            l.tick(now);
            let mut answered = Vec::new();
            hearing.retain(|(id, at, answer)| {
                if at.is_some_and(|t| t <= now) { answered.push((*id, answer.clone())); false } else { true }
            });
            for (id, answer) in answered {
                if let Ok(t) = &answer { words_heard.extend(t.split_whitespace().map(String::from)); }
                l.heard(id, answer);
                if rng.below(4) == 0 {
                    if let Some(t) = l.heard_text(id) {
                        // at a word boundary: the whole text, the last words, or nothing
                        let bounds: Vec<usize> = std::iter::once(0).chain(t.match_indices(' ').map(|(i, _)| i + 1)).collect();
                        let at = bounds[rng.below(bounds.len() as u64) as usize];
                        let until = now + rng.ms(4_000);
                        l.pass_on(id, at, until);
                    }
                }
            }
            if let Some((job, at, ok)) = &translating {
                if *at <= now {
                    l.translated(job, if *ok { Ok(format!("x{}", job.id)) } else { Err("failed".into()) });
                    translating = None;
                }
            }
            collect(&mut l, &mut ended, &mut heard);
            if translating.is_none() {
                if let Some(job) = l.take_translation(now) {
                    assert!(heard.contains(&job.id), "seed {seed}: {} translated before it was heard", job.id);
                    let fresh = (1..job.id).filter(|i| !ended.contains(i) && !overtaken.contains(i)).count();
                    if job.with_history {
                        assert!(job.id > last_with_history, "seed {seed}: {} after {last_with_history}", job.id);
                        assert_eq!(fresh, 0, "seed {seed}: {} translated with the conversation while overtaking a lower one", job.id);
                        last_with_history = job.id;
                    }
                    overtaken.extend((1..job.id).filter(|i| !ended.contains(i)));
                    translating = Some((job, now + rng.ms(2_000), rng.below(30) != 0));
                }
            }
        }
        assert_eq!(cut, cuts);
        assert_eq!(l.open(), 0, "seed {seed}: utterances left open");
        words_heard.sort();
        assert_eq!(shown_words(&rows), words_heard, "seed {seed}: a word lost or shown twice");
        for id in 1..=cuts {
            let r = &rows[&id];
            assert_eq!(r[0], Row::Listening, "seed {seed}");
            let ends: Vec<&Row> = r.iter().filter(|x| terminal(x)).collect();
            match ends.len() {
                1 => {}
                2 => assert!(matches!(ends[0], Row::Untranslated { why: Why::TimedOut, .. }), "seed {seed}: {id} ended twice: {r:?}"),
                _ => panic!("seed {seed}: {id} ended {} times: {r:?}", ends.len()),
            }
        }
    }
}

#[test]
fn hearing_does_not_wait_for_a_translation() {
    let now = Instant::now();
    let mut l = Ledger::new(Limits::default(), 16000);
    l.cut(part(1.0, 0), now);
    let j = l.take_hearing().unwrap();
    l.heard(j.id, Ok("a".into()));
    let t = l.take_translation(now).unwrap();
    l.cut(part(1.0, 0), now);
    assert_eq!(l.take_hearing().unwrap().id, 2);
    assert!(l.take_translation(now).is_none(), "one translation at a time");
    l.translated(&t, Ok("A".into()));
}

#[test]
fn a_short_answer_is_shown_before_the_long_utterance_before_it_is_heard() {
    let now = Instant::now();
    let mut l = Ledger::new(Limits::default(), 16000);
    l.cut(part(9.0, 0), now);
    l.cut(part(0.5, 0), now);
    let (a, b) = (l.take_hearing().unwrap(), l.take_hearing().unwrap());
    l.heard(b.id, Ok("はい".into()));
    let rows = l.take_events();
    assert_eq!(rows.last(), Some(&Event { id: 2, row: Row::Heard("はい".into()) }));
    // its translation waits for the first one, within the first one's limit
    assert!(l.take_translation(now + Duration::from_secs(1)).is_none());
    l.heard(a.id, Ok("長い話".into()));
    assert_eq!(l.take_translation(now + Duration::from_secs(2)).unwrap().id, 1);
}

struct Script { stuck: UttId, release: Mutex<Option<Receiver<()>>>, panic_on: UttId, empty_on: UttId }
impl Hear for Script {
    fn hear(&self, job: &HearJob) -> Result<String, String> {
        if job.id == self.stuck {
            let rx = self.release.lock().unwrap().take().unwrap();
            let _ = rx.recv();
        }
        if job.id == self.panic_on { panic!("hearing {}", job.id); }
        if job.id == self.empty_on { return Ok(String::new()); }
        Ok(format!("t{}", job.id))
    }
}

struct Echo;
impl Translate for Echo {
    fn translate(&mut self, job: &TranslateJob) -> Result<String, String> { Ok(job.text.replace('t', "x")) }
}

/// Waits for `id`'s row to end with a translation or without one.
fn wait_end(rx: &Receiver<Event>, seen: &mut Vec<Event>, id: UttId) -> Row {
    let deadline = Instant::now() + Duration::from_secs(10);
    loop {
        if let Some(e) = seen.iter().rev().find(|e| e.id == id && (terminal(&e.row) || matches!(e.row, Row::Corrected { .. }))) { return e.row.clone(); }
        let left = deadline.saturating_duration_since(Instant::now());
        seen.push(rx.recv_timeout(left).unwrap_or_else(|_| panic!("no end for {id}: {seen:?}")));
    }
}

#[test]
fn a_hearing_that_does_not_answer_is_overtaken_and_filled_later() {
    let (tx, rx) = channel();
    let (release, wait) = channel();
    let limits = Limits { hear_base: Duration::from_millis(150), hear_per_audio_sec: Duration::ZERO, give_up: Duration::from_secs(30), ..Limits::default() };
    let hear = Arc::new(Script { stuck: 2, release: Mutex::new(Some(wait)), panic_on: 0, empty_on: 0 });
    let flow = Flow::start(limits, 16000, 2, hear, Box::new(Echo), tx);
    let mut seen = Vec::new();
    for _ in 0..4 { flow.cut(part(1.0, 0)); }
    assert_eq!(wait_end(&rx, &mut seen, 1), Row::Translated { text: "t1".into(), translation: "x1".into(), with_history: true });
    assert_eq!(wait_end(&rx, &mut seen, 3), Row::Translated { text: "t3".into(), translation: "x3".into(), with_history: false });
    assert_eq!(wait_end(&rx, &mut seen, 4), Row::Translated { text: "t4".into(), translation: "x4".into(), with_history: true });
    release.send(()).unwrap();
    assert_eq!(wait_end(&rx, &mut seen, 2), Row::Translated { text: "t2".into(), translation: "x2".into(), with_history: false });
    assert_eq!(flow.open(), 0);
}

#[test]
fn a_worker_that_panics_ends_its_row_and_goes_on() {
    let (tx, rx) = channel();
    let hear = Arc::new(Script { stuck: 0, release: Mutex::new(None), panic_on: 1, empty_on: 2 });
    let flow = Flow::start(Limits::default(), 16000, 1, hear, Box::new(Echo), tx);
    let mut seen = Vec::new();
    for _ in 0..3 { flow.cut(part(1.0, 0)); }
    assert_eq!(wait_end(&rx, &mut seen, 1), Row::Untranslated { text: None, why: Why::HearingFailed });
    assert_eq!(wait_end(&rx, &mut seen, 2), Row::Gone);
    assert_eq!(wait_end(&rx, &mut seen, 3), Row::Translated { text: "t3".into(), translation: "x3".into(), with_history: true });
    flow.reheard(3, "t3b".into());
    assert_eq!(rx.recv_timeout(Duration::from_secs(10)).unwrap(), Event { id: 3, row: Row::Corrected { text: "t3b".into(), translation: "x3b".into() } });
}

#[test]
fn a_hearing_that_never_answers_ends_its_row() {
    let now = Instant::now();
    let limits = Limits { give_up: Duration::from_secs(60), ..Limits::default() };
    let mut l = Ledger::new(limits, 16000);
    l.cut(part(1.0, 0), now);
    l.take_hearing().unwrap();
    l.tick(now + Duration::from_secs(59));
    assert_eq!(l.end(1), None);
    l.tick(now + Duration::from_secs(60));
    assert_eq!(l.end(1), Some(End::Untranslated(Why::TimedOut)));
    assert_eq!(l.open(), 0);
}

/// Heard and translated one at a time, in number order, on a simulated clock.
fn hear_all(l: &mut Ledger, texts: &[(UttId, &str)]) {
    for (id, t) in texts {
        let j = l.take_hearing().unwrap();
        assert_eq!(j.id, *id);
        l.heard(*id, Ok(t.to_string()));
    }
}

fn translate_all(l: &mut Ledger, now: Instant) {
    while let Some(j) = l.take_translation(now) { let x = j.text.to_uppercase(); l.translated(&j, Ok(x)); }
}

#[test]
fn the_end_of_a_sentence_cut_off_goes_on_to_the_next_part() {
    let now = Instant::now();
    let mut l = Ledger::new(Limits::default(), 16000);
    l.cut(part(5.0, 7), now);
    l.cut(part(2.0, 7), now);
    hear_all(&mut l, &[(1, "one. two ")]);
    l.pass_on(1, 5, now + Duration::from_secs(3));   // "two " goes on, "one. " is translated now
    translate_all(&mut l, now);
    hear_all(&mut l, &[(2, "three.")]);
    translate_all(&mut l, now);
    let rows = l.take_events();
    assert!(rows.contains(&Event { id: 1, row: Row::Translated { text: "one. ".into(), translation: "ONE. ".into(), with_history: true } }));
    assert!(rows.contains(&Event { id: 2, row: Row::Translated { text: "two three.".into(), translation: "TWO THREE.".into(), with_history: true } }));
    assert_eq!(l.open(), 0);
}

#[test]
fn a_part_passed_on_whole_is_joined_into_the_next() {
    let now = Instant::now();
    let mut l = Ledger::new(Limits::default(), 16000);
    l.cut(part(1.0, 7), now);
    l.cut(part(1.0, 7), now);
    hear_all(&mut l, &[(1, "飲まないで")]);
    l.pass_on(1, 0, now + Duration::from_secs(3));
    assert!(l.take_translation(now).is_none(), "it waits for the next part");
    hear_all(&mut l, &[(2, "ください")]);
    translate_all(&mut l, now);
    assert_eq!(l.end(1), Some(End::Joined(2)));
    let rows = l.take_events();
    assert!(rows.contains(&Event { id: 1, row: Row::JoinedInto(2) }));
    assert!(rows.iter().any(|e| e.id == 2 && matches!(&e.row, Row::Translated { text, .. } if text == "飲まないでください")));
}

#[test]
fn a_text_passed_on_comes_back_when_no_next_part_takes_it() {
    let now = Instant::now();
    let mut l = Ledger::new(Limits::default(), 16000);
    // the next part has nothing in it
    l.cut(part(1.0, 7), now);
    l.cut(part(1.0, 7), now);
    hear_all(&mut l, &[(1, "a ")]);
    l.pass_on(1, 0, now + Duration::from_secs(3));
    hear_all(&mut l, &[(2, " ")]);
    translate_all(&mut l, now);
    assert_eq!(l.end(1), Some(End::Shown));
    assert!(l.take_events().contains(&Event { id: 1, row: Row::Translated { text: "a ".into(), translation: "A ".into(), with_history: false } }));
    // nothing comes in time, after the rest was shown: added to the row
    let mut l = Ledger::new(Limits::default(), 16000);
    l.cut(part(1.0, 7), now);
    hear_all(&mut l, &[(1, "a. b ")]);
    l.pass_on(1, 3, now + Duration::from_secs(3));
    translate_all(&mut l, now);
    assert_eq!(l.open(), 1, "the text passed on is still on its way");
    translate_all(&mut l, now + Duration::from_secs(3));
    assert!(l.take_events().contains(&Event { id: 1, row: Row::Appended { text: "b ".into(), translation: Some("B ".into()) } }));
    assert_eq!(l.open(), 0);
}

#[test]
fn texts_go_on_only_within_one_recording_language_and_speaker() {
    let now = Instant::now();
    let mut l = Ledger::new(Limits::default(), 16000);
    l.cut(part(1.0, 7), now);
    l.cut(Cut { langs: Arc::from("ne-ja"), ..part(1.0, 7) }, now);
    l.cut(part(1.0, 8), now);
    l.cut(Cut { speaker: Some(2), ..part(1.0, 7) }, now);
    hear_all(&mut l, &[(1, "a ")]);
    l.pass_on(1, 0, now + Duration::from_secs(3));
    hear_all(&mut l, &[(2, "b"), (3, "c"), (4, "d")]);
    translate_all(&mut l, now + Duration::from_secs(3));
    assert_eq!(l.end(1), Some(End::Shown), "nobody took it: translated on its own");
}

/// A phone hours behind: at most the limit waits, the oldest parts say so in their rows, the rest is heard in order.
#[test]
fn far_behind_the_oldest_are_given_up() {
    let mut l = Ledger::new(Limits { max_waiting: 16000 * 60, ..Limits::default() }, 16000);
    let now = Instant::now();
    let first = l.cut(part(10.0, 1), now);
    assert_eq!(l.take_hearing().unwrap().id, first);
    let ids: Vec<UttId> = (0..20).map(|_| l.cut(part(10.0, 1), now)).collect();
    let gone: Vec<UttId> = l.take_events().iter().filter(|e| e.row == Row::Untranslated { text: None, why: Why::TooFarBehind }).map(|e| e.id).collect();
    assert_eq!(gone, ids[..14]);
    let left: Vec<(UttId, usize)> = std::iter::from_fn(|| l.take_hearing()).map(|j| (j.id, j.audio.len())).collect();
    assert_eq!(left, ids[14..].iter().map(|&i| (i, 160_000)).collect::<Vec<_>>());
}

#[test]
fn stop_drops_what_is_not_heard() {
    let mut l = Ledger::new(Limits::default(), 16000);
    let now = Instant::now();
    let ids: Vec<UttId> = (0..4).map(|_| l.cut(part(1.0, 0), now)).collect();
    l.take_hearing();
    l.heard(ids[0], Ok("a".into()));
    l.take_hearing();
    l.stop_hearing();
    l.heard(ids[1], Ok("late".into()));
    assert!(l.take_hearing().is_none());
    assert_eq!(l.take_translation(now).unwrap().text, "a");
    assert!(ids[1..].iter().all(|&i| l.end(i) == Some(End::Stopped)));
    let after = l.cut(part(1.0, 0), now);
    assert_eq!(l.take_hearing().unwrap().id, after);
}
