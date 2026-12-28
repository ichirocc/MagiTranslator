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

fn terminal(r: &Row) -> bool { matches!(r, Row::Translated { .. } | Row::Gone | Row::Untranslated { .. }) }

fn audio(secs: f32) -> Arc<[f32]> { Arc::from(vec![0f32; (secs * 16000.0) as usize]) }

/// Random timings on a simulated clock: hearing that is fast, slow, failing, empty or never answering, on two workers;
/// one translator that is sometimes slow or failing. Checked for every run: every utterance ends, its row ends once
/// (twice only when a timed-out row is filled late), translations with the conversation go in number order after every
/// lower number ended, and nothing is translated before it was heard.
#[test]
fn every_utterance_ends_and_the_conversation_keeps_its_order() {
    const WORKERS: usize = 2;
    for seed in 1..=10_000u64 {
        let mut rng = Rng(seed.wrapping_mul(0x9E37_79B9_7F4A_7C15) | 1);
        let limits = Limits { hear_base: Duration::from_secs(5), hear_per_audio_sec: Duration::from_secs(1), give_up: Duration::from_secs(60) };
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
                l.cut(audio(rng.below(8) as f32 + 0.5), Arc::from("ja-ne"), now);
                cut += 1;
            }
            while hearing.len() < WORKERS {
                let Some(job) = l.take_hearing() else { break };
                let slow = if rng.below(10) == 0 { 30_000 } else { 3_000 };
                let at = if rng.below(40) == 0 { None } else { Some(now + rng.ms(slow)) };
                let answer = match rng.below(20) { 0 => Err("failed".into()), 1 => Ok(" ".into()), _ => Ok(format!("t{}", job.id)) };
                hearing.push((job.id, at, answer));
            }
            now += rng.ms(1_500);
            l.tick(now);
            hearing.retain(|(id, at, answer)| {
                if at.is_some_and(|t| t <= now) { l.heard(*id, answer.clone()); false } else { true }
            });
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
    l.cut(audio(1.0), Arc::from(""), now);
    let j = l.take_hearing().unwrap();
    l.heard(j.id, Ok("a".into()));
    let t = l.take_translation(now).unwrap();
    l.cut(audio(1.0), Arc::from(""), now);
    assert_eq!(l.take_hearing().unwrap().id, 2);
    assert!(l.take_translation(now).is_none(), "one translation at a time");
    l.translated(&t, Ok("A".into()));
}

#[test]
fn a_short_answer_is_shown_before_the_long_utterance_before_it_is_heard() {
    let now = Instant::now();
    let mut l = Ledger::new(Limits::default(), 16000);
    l.cut(audio(9.0), Arc::from(""), now);
    l.cut(audio(0.5), Arc::from(""), now);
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
    let limits = Limits { hear_base: Duration::from_millis(150), hear_per_audio_sec: Duration::ZERO, give_up: Duration::from_secs(30) };
    let hear = Arc::new(Script { stuck: 2, release: Mutex::new(Some(wait)), panic_on: 0, empty_on: 0 });
    let flow = Flow::start(limits, 16000, 2, hear, Box::new(Echo), tx);
    let mut seen = Vec::new();
    for _ in 0..4 { flow.cut(audio(1.0), Arc::from("ja-ne")); }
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
    for _ in 0..3 { flow.cut(audio(1.0), Arc::from("")); }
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
    l.cut(audio(1.0), Arc::from(""), now);
    l.take_hearing().unwrap();
    l.tick(now + Duration::from_secs(59));
    assert_eq!(l.end(1), None);
    l.tick(now + Duration::from_secs(60));
    assert_eq!(l.end(1), Some(End::Untranslated(Why::TimedOut)));
    assert_eq!(l.open(), 0);
}
