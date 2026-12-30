//! The workers around a [`Ledger`]: several hearing workers and one translator, one lock, and the rows sent out in the
//! order they change. A worker that panics answers its job as failed and goes on; one that never answers holds only its
//! own utterance (the ones behind it are translated once its limit has passed).

use super::{Cut, Event, HearJob, Ledger, Limits, TranslateJob, UttId};
use crate::onnx::pool::{working_on, Work};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::mpsc::Sender;
use std::sync::{Arc, Condvar, Mutex, MutexGuard};
use std::time::{Duration, Instant};

/// Hears one utterance. Called from several workers at once.
pub trait Hear: Send + Sync {
    fn hear(&self, job: &HearJob) -> Result<String, String>;
    /// Whether the end of the text heard (from byte `at`) goes on to the next part of the recording, and for how long
    /// at most (a sentence cut in the middle). None: the text is translated as it is. `text` already begins with what
    /// earlier parts passed on. Called under the ledger's lock: a quick rule only.
    fn pass_on(&self, _job: &HearJob, _text: &str) -> Option<(usize, Duration)> { None }
}

/// Translates one utterance at a time (the translator keeps the conversation).
pub trait Translate: Send {
    fn translate(&mut self, job: &TranslateJob) -> Result<String, String>;
}

const TAG: &str = "flow";
/// The longest a waiting worker sleeps without looking at the clock.
const IDLE: Duration = Duration::from_secs(1);

struct Shared {
    ledger: Mutex<Ledger>,
    wake: Condvar,
    stop: AtomicBool,
    rows: Sender<Event>,
}

impl Shared {
    /// the ledger, also after a worker panicked while holding it (every change to it is complete before it can panic)
    fn lock(&self) -> MutexGuard<'_, Ledger> { self.ledger.lock().unwrap_or_else(|e| e.into_inner()) }

    /// sends what changed, under the lock, so the rows of one utterance arrive in the order they changed
    fn send(&self, l: &mut Ledger) {
        for e in l.take_events() { let _ = self.rows.send(e); }
    }

    /// waits until woken or until the ledger's next deadline, then ends the rows past theirs
    fn wait<'a>(&self, mut l: MutexGuard<'a, Ledger>) -> MutexGuard<'a, Ledger> {
        let now = Instant::now();
        let d = l.next_deadline().map_or(IDLE, |t| t.saturating_duration_since(now).clamp(Duration::from_millis(1), IDLE));
        l = self.wake.wait_timeout(l, d).unwrap_or_else(|e| e.into_inner()).0;
        l.tick(Instant::now());
        self.send(&mut l);
        l
    }
}

/// A running conversation flow. Rows come out of the receiver given to [`Flow::start`].
pub struct Flow { shared: Arc<Shared> }

impl Flow {
    /// Starts `hearers` hearing workers (at least 1) and one translator. `rate`: samples per second of the sound.
    pub fn start(limits: Limits, rate: u32, hearers: usize, hear: Arc<dyn Hear>, translate: Box<dyn Translate>, rows: Sender<Event>) -> Flow {
        let shared = Arc::new(Shared { ledger: Mutex::new(Ledger::new(limits, rate)), wake: Condvar::new(), stop: AtomicBool::new(false), rows });
        for n in 0..hearers.max(1) {
            let (s, h) = (shared.clone(), hear.clone());
            std::thread::Builder::new().name(format!("flow-hear-{n}")).spawn(move || hear_loop(&s, &*h)).expect("thread");
        }
        let s = shared.clone();
        std::thread::Builder::new().name("flow-translate".into()).spawn(move || translate_loop(&s, translate)).expect("thread");
        Flow { shared }
    }

    /// An utterance was cut: returns its number (its row is placed at once).
    pub fn cut(&self, cut: Cut) -> UttId {
        let mut l = self.shared.lock();
        let now = Instant::now();
        l.tick(now);
        let id = l.cut(cut, now);
        self.shared.send(&mut l);
        drop(l);
        self.shared.wake.notify_all();
        id
    }

    /// An overlap heard again: the row is translated again and shown as corrected.
    pub fn reheard(&self, id: UttId, text: String) {
        self.shared.lock().reheard(id, text);
        self.shared.wake.notify_all();
    }

    /// The user stopped listening: see [`Ledger::stop_hearing`]. The workers go on.
    pub fn stop_hearing(&self) {
        let mut l = self.shared.lock();
        l.stop_hearing();
        self.shared.send(&mut l);
        drop(l);
        self.shared.wake.notify_all();
    }

    /// Utterances not ended yet.
    pub fn open(&self) -> usize { self.shared.lock().open() }

    /// Lets the workers end once they finish what they hold (a worker that never answers is left behind).
    pub fn stop(&self) {
        self.shared.stop.store(true, Ordering::Release);
        self.shared.wake.notify_all();
    }
}

impl Drop for Flow {
    fn drop(&mut self) { self.stop(); }
}

fn hear_loop(s: &Shared, hear: &dyn Hear) {
    let mut l = s.lock();
    while !s.stop.load(Ordering::Acquire) {
        let Some(job) = l.take_hearing() else { l = s.wait(l); continue };
        drop(l);
        let r = catch_unwind(AssertUnwindSafe(|| working_on(Work::Hearing, || hear.hear(&job)))).unwrap_or_else(|_| Err("panic".into()));
        l = s.lock();
        l.heard(job.id, r);
        if let Some((at, wait)) = l.heard_text(job.id).and_then(|t| hear.pass_on(&job, t)) { l.pass_on(job.id, at, Instant::now() + wait); }
        s.send(&mut l);
        s.wake.notify_all();
    }
}

fn translate_loop(s: &Shared, mut translate: Box<dyn Translate>) {
    let mut l = s.lock();
    while !s.stop.load(Ordering::Acquire) {
        let Some(job) = l.take_translation(Instant::now()) else { l = s.wait(l); continue };
        drop(l);
        if !job.with_history && !job.correction { crate::log::info(TAG, &format!("utterance {} translated without the conversation: the order changed", job.id)); }
        let r = catch_unwind(AssertUnwindSafe(|| working_on(Work::Translation, || translate.translate(&job)))).unwrap_or_else(|_| Err("panic".into()));
        l = s.lock();
        l.translated(&job, r);
        s.send(&mut l);
        s.wake.notify_all();
    }
}
