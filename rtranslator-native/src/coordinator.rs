//! The app's coordinator: one place that decides on which device (CPU, GPU, TPU) a piece of work runs and in which
//! order. The GPU and the TPU take one job at a time from a queue, the most urgent first (a job that has waited long
//! moves up); the CPU is shared between jobs by onnx::pool. Of the ways a job can run, the one expected to end first
//! (the queue's wait plus the measured time) is taken, and a way that fails hands the job to the next one, so a
//! device that cannot run a model costs time but never a result.
//!
//! Every way of a job must give an acceptable result: the coordinator compares times, not results.

use crate::onnx::pool::{working_on, Work};
use std::collections::HashMap;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Condvar, Mutex, MutexGuard};
use std::time::{Duration, Instant};

#[derive(Clone, Copy, PartialEq, Eq, Hash, Debug)]
pub enum Device { Cpu = 0, Gpu = 1, Tpu = 2 }

/// One way to run a job. `run` returns None when the device could not do it (the job then goes to the next way).
pub struct Way<'a, T> { pub device: Device, pub run: Box<dyn FnMut() -> Option<T> + 'a> }

#[derive(Debug, PartialEq)]
pub enum Outcome<T> {
    Done(T, Device),
    /// not started: the phone is hot and this work can wait
    Deferred,
    /// every way failed
    Failed,
}

/// a waiting job moves up one kind of work for each AGE waited, so nothing waits for ever
const AGE: Duration = Duration::from_secs(2);
/// weight of the newest time in the moving average
const NEW: f64 = 0.3;
/// failures in a row after which a device is no longer tried for a job
const MAX_FAILS: u32 = 2;
/// a way not taken for this many runs of its job is measured again (the other device may be slower now)
const RETRY_AFTER: u64 = 50;

#[derive(Clone, Copy, Default)]
struct Speed { sec_per_unit: Option<f64>, fails: u32, last_run: u64 }

/// a turn lent to code outside this library (`enter`) and not given back within this time, or ten times what it was
/// expected to take, counts as lost: the device goes to the next job
const LOST: Duration = Duration::from_secs(20);

#[derive(Clone, Copy)]
struct Running { ticket: u64, since: Instant, expect: f64, lent: bool }

impl Running {
    fn lost(&self, now: Instant) -> bool {
        self.lent && now.saturating_duration_since(self.since).as_secs_f64() > LOST.as_secs_f64().max(10.0 * self.expect)
    }
}

/// A turn lent by `enter`, open until `leave`.
struct Lent { job: &'static str, device: Device, units: f64, since: Instant, run_no: u64 }

struct Waiting { ticket: u64, work: Work, since: Instant, expect: f64 }

#[derive(Default)]
struct Line { running: Option<Running>, waiting: Vec<Waiting> }

impl Line {
    /// the ticket that goes next: urgency less the time waited, then the order of arrival
    fn next(&self, now: Instant) -> Option<u64> {
        let rank = |w: &Waiting| w.work as usize as f64 - now.saturating_duration_since(w.since).as_secs_f64() / AGE.as_secs_f64();
        self.waiting.iter().min_by(|a, b| rank(a).total_cmp(&rank(b)).then(a.ticket.cmp(&b.ticket))).map(|w| w.ticket)
    }
    /// seconds until a new job of kind `work` would start
    fn wait_for(&self, work: Work, now: Instant) -> f64 {
        let left = self.running.map_or(0.0, |r| (r.expect - now.saturating_duration_since(r.since).as_secs_f64()).max(0.0));
        left + self.waiting.iter().filter(|w| w.work as usize <= work as usize).map(|w| w.expect).sum::<f64>()
    }
}

#[derive(Default)]
struct State { lines: [Line; 3], speeds: HashMap<(&'static str, Device), Speed>, runs: HashMap<&'static str, u64>, tickets: u64, lent: HashMap<u64, Lent> }

#[derive(Default)]
pub struct Coordinator { st: Mutex<State>, turn: Condvar, heat: AtomicUsize }

/// Holds a device's turn; gives it back when dropped, also after a panic.
struct Turn<'a> { c: &'a Coordinator, d: Device, ticket: u64 }
impl Drop for Turn<'_> {
    fn drop(&mut self) {
        self.c.give_back(self.d, self.ticket);
    }
}

impl Coordinator {
    pub fn new() -> Coordinator { Self::default() }

    fn lock(&self) -> MutexGuard<'_, State> { self.st.lock().unwrap_or_else(|e| e.into_inner()) }

    /// Heat of the phone: 0 normal, 1 or more hot (work that can wait is put off).
    pub fn set_heat(&self, level: usize) { self.heat.store(level, Ordering::Release); }

    /// The measured seconds per unit of `job` on `device`, None before its first run.
    pub fn speed(&self, job: &'static str, device: Device) -> Option<f64> { self.lock().speeds.get(&(job, device)).and_then(|s| s.sec_per_unit) }

    /// Runs `job` (its name for the measured times; `units`: its size, such as seconds of sound or tokens) one way.
    pub fn run<T>(&self, job: &'static str, work: Work, units: f64, mut ways: Vec<Way<'_, T>>) -> Outcome<T> {
        if work == Work::Rehearing && self.heat.load(Ordering::Acquire) > 0 { return Outcome::Deferred; }
        let units = units.max(1e-6);
        let run_no = self.count(job);
        while !ways.is_empty() {
            let devices: Vec<Device> = ways.iter().map(|w| w.device).collect();
            let i = self.choose(job, work, units, run_no, &devices);
            let mut way = ways.swap_remove(i);
            let turn = self.take_turn(job, work, units, way.device, false);
            let t = Instant::now();
            let r = working_on(work, || (way.run)());
            let sec = t.elapsed().as_secs_f64();
            drop(turn);
            self.record(job, way.device, run_no, r.is_some().then_some(sec / units));
            if let Some(v) = r { return Outcome::Done(v, way.device); }
        }
        Outcome::Failed
    }

    /// The turn for work done outside this library (a model that Java runs on the GPU or the TPU): waits until one of
    /// `devices` is free for it and returns its number and the device to use. `leave` must follow; after a failure
    /// the caller enters again without that device. None: put off (hot phone) or no device given.
    pub fn enter(&self, job: &str, work: Work, units: f64, devices: &[Device]) -> Option<(u64, Device)> {
        if devices.is_empty() || (work == Work::Rehearing && self.heat.load(Ordering::Acquire) > 0) { return None; }
        let (job, units) = (name(job), units.max(1e-6));
        let run_no = self.count(job);
        let device = devices[self.choose(job, work, units, run_no, devices)];
        let turn = self.take_turn(job, work, units, device, true);
        let ticket = turn.ticket;
        std::mem::forget(turn);   // given back by `leave`
        self.lock().lent.insert(ticket, Lent { job, device, units, since: Instant::now(), run_no });
        Some((ticket, device))
    }

    /// The end of the work of `enter`; `ok`: it gave a result. A number already given back is ignored.
    pub fn leave(&self, ticket: u64, ok: bool) {
        let Some(l) = self.lock().lent.remove(&ticket) else { return };
        let sec = l.since.elapsed().as_secs_f64();
        self.give_back(l.device, ticket);
        self.record(l.job, l.device, l.run_no, ok.then_some(sec / l.units));
    }

    fn count(&self, job: &'static str) -> u64 { let mut s = self.lock(); let n = s.runs.entry(job).or_insert(0); *n += 1; *n }

    fn give_back(&self, d: Device, ticket: u64) {
        if d == Device::Cpu { return; }
        let mut s = self.lock();
        let l = &mut s.lines[d as usize];
        // a turn counted as lost may already be another job's
        if l.running.is_some_and(|r| r.ticket == ticket) { l.running = None; }
        drop(s);
        self.turn.notify_all();
    }

    /// `sec_per_unit`: None when the device could not do the job
    fn record(&self, job: &'static str, d: Device, run_no: u64, sec_per_unit: Option<f64>) {
        let mut s = self.lock();
        let sp = s.speeds.entry((job, d)).or_default();
        sp.last_run = run_no;
        match sec_per_unit {
            Some(new) => {
                sp.sec_per_unit = Some(sp.sec_per_unit.map_or(new, |old| old + NEW * (new - old)));
                sp.fails = 0;
            }
            None => sp.fails += 1,
        }
    }

    /// The way expected to end first. A way never measured is tried first; one that keeps failing comes last.
    fn choose(&self, job: &'static str, work: Work, units: f64, run_no: u64, ways: &[Device]) -> usize {
        let s = self.lock();
        let now = Instant::now();
        let cost = |d: Device| {
            let sp = s.speeds.get(&(job, d)).copied().unwrap_or_default();
            if sp.fails >= MAX_FAILS { return f64::MAX; }
            let due = run_no.saturating_sub(sp.last_run) > RETRY_AFTER;
            let own = match sp.sec_per_unit { Some(v) if !due => v * units, _ => 0.0 };
            own + s.lines[d as usize].wait_for(work, now)
        };
        (0..ways.len()).min_by(|&a, &b| cost(ways[a]).total_cmp(&cost(ways[b]))).unwrap_or(0)
    }

    fn take_turn(&self, job: &'static str, work: Work, units: f64, d: Device, lent: bool) -> Turn<'_> {
        let mut s = self.lock();
        s.tickets += 1;
        let ticket = s.tickets;
        if d != Device::Cpu {
            let expect = s.speeds.get(&(job, d)).and_then(|p| p.sec_per_unit).unwrap_or(0.0) * units;
            s.lines[d as usize].waiting.push(Waiting { ticket, work, since: Instant::now(), expect });
            loop {
                let l = &mut s.lines[d as usize];
                if l.running.is_some_and(|r| r.lost(Instant::now())) { l.running = None; }
                if l.running.is_none() && l.next(Instant::now()) == Some(ticket) {
                    l.waiting.retain(|w| w.ticket != ticket);
                    l.running = Some(Running { ticket, since: Instant::now(), expect, lent });
                    break;
                }
                // the timeout: which job is next can change with the time waited, without a wake-up
                s = self.turn.wait_timeout(s, Duration::from_millis(50)).unwrap_or_else(|e| e.into_inner()).0;
            }
        }
        Turn { c: self, d, ticket }
    }
}

/// A job name that came from outside, kept for the life of the app (the names are few and fixed).
fn name(job: &str) -> &'static str {
    static NAMES: Mutex<Vec<&'static str>> = Mutex::new(Vec::new());
    let mut n = NAMES.lock().unwrap_or_else(|e| e.into_inner());
    if let Some(k) = n.iter().find(|k| **k == job) { return k; }
    let k: &'static str = Box::leak(job.to_owned().into_boxed_str());
    n.push(k);
    k
}

/// The app's one coordinator.
pub fn global() -> &'static Coordinator {
    static C: std::sync::OnceLock<Coordinator> = std::sync::OnceLock::new();
    C.get_or_init(Coordinator::new)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn way<'a, T>(device: Device, run: impl FnMut() -> Option<T> + 'a) -> Way<'a, T> { Way { device, run: Box::new(run) } }
    fn ms(n: u64) { std::thread::sleep(Duration::from_millis(n)); }

    #[test]
    fn takes_the_faster_device_once_both_are_measured() {
        let c = Coordinator::new();
        let go = || match c.run("enc", Work::Hearing, 1.0, vec![way(Device::Cpu, || { ms(20); Some(()) }), way(Device::Gpu, || { ms(3); Some(()) })]) { Outcome::Done(_, d) => d, _ => panic!() };
        let first = [go(), go()];
        assert!(first.contains(&Device::Cpu) && first.contains(&Device::Gpu), "both measured first");
        for _ in 0..5 { assert_eq!(go(), Device::Gpu); }
    }

    #[test]
    fn a_busy_device_is_passed_over_when_waiting_takes_longer() {
        let c = Coordinator::new();
        {
            let mut s = c.lock();
            s.speeds.insert(("read", Device::Cpu), Speed { sec_per_unit: Some(0.1), fails: 0, last_run: 0 });
            s.speeds.insert(("read", Device::Tpu), Speed { sec_per_unit: Some(0.02), fails: 0, last_run: 0 });
            s.lines[Device::Tpu as usize].running = Some(Running { ticket: 0, since: Instant::now(), expect: 5.0, lent: false });
        }
        let ways = || vec![way(Device::Tpu, || Some(())), way(Device::Cpu, || Some(()))];
        assert_eq!(c.run("read", Work::Translation, 1.0, ways()), Outcome::Done((), Device::Cpu));
        c.lock().lines[Device::Tpu as usize].running = None;
        assert_eq!(c.run("read", Work::Translation, 1.0, ways()), Outcome::Done((), Device::Tpu));
    }

    #[test]
    fn a_failing_device_falls_back_and_is_then_left_alone() {
        let c = Coordinator::new();
        let tries = AtomicUsize::new(0);
        for _ in 0..5 {
            let r = c.run("enc", Work::Hearing, 1.0, vec![way(Device::Tpu, || { tries.fetch_add(1, Ordering::Relaxed); None }), way(Device::Cpu, || { ms(1); Some(7) })]);
            assert_eq!(r, Outcome::Done(7, Device::Cpu));
        }
        assert!(tries.load(Ordering::Relaxed) <= MAX_FAILS as usize);
        assert_eq!(c.run("x", Work::Hearing, 1.0, vec![way(Device::Gpu, || None::<()>)]), Outcome::Failed);
    }

    #[test]
    fn one_job_at_a_time_and_hearing_before_translation() {
        let c = Coordinator::new();
        let (order, inside) = (Mutex::new(vec![]), AtomicUsize::new(0));
        let job = |name: &'static str, w: Work, t: u64| {
            c.run(name, w, 1.0, vec![way(Device::Tpu, || {
                assert_eq!(inside.fetch_add(1, Ordering::SeqCst), 0, "two jobs on the TPU");
                order.lock().unwrap().push(name);
                ms(t);
                inside.fetch_sub(1, Ordering::SeqCst);
                Some(())
            })]);
        };
        let job = &job;
        let waiting = |n: usize| while c.lock().lines[Device::Tpu as usize].waiting.len() < n { ms(1); };
        std::thread::scope(|s| {
            s.spawn(move || job("first", Work::Translation, 150));
            while c.lock().lines[Device::Tpu as usize].running.is_none() { ms(1); }
            s.spawn(move || job("translate", Work::Translation, 5));
            waiting(1);
            s.spawn(move || job("hear", Work::Hearing, 5));
            waiting(2);
        });
        assert_eq!(*order.lock().unwrap(), ["first", "hear", "translate"]);
    }

    #[test]
    fn a_job_that_waited_long_moves_up() {
        let now = Instant::now() + Duration::from_secs(60);
        let w = |ticket, work, ago: u64| Waiting { ticket, work, since: now - Duration::from_secs(ago), expect: 0.0 };
        let l = Line { running: None, waiting: vec![w(1, Work::Rehearing, 1), w(2, Work::Hearing, 0)] };
        assert_eq!(l.next(now), Some(2));
        let l = Line { running: None, waiting: vec![w(1, Work::Rehearing, 5), w(2, Work::Hearing, 0)] };
        assert_eq!(l.next(now), Some(1));
    }

    #[test]
    fn heat_puts_off_only_what_can_wait() {
        let c = Coordinator::new();
        c.set_heat(1);
        let ways = || vec![way(Device::Cpu, || Some(()))];
        assert_eq!(c.run("again", Work::Rehearing, 1.0, ways()), Outcome::Deferred);
        assert_eq!(c.run("enc", Work::Hearing, 1.0, ways()), Outcome::Done((), Device::Cpu));
    }

    #[test]
    fn a_panic_gives_the_device_back() {
        let c = Coordinator::new();
        let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| c.run("bad", Work::Hearing, 1.0, vec![way(Device::Gpu, || -> Option<()> { panic!("x") })])));
        assert_eq!(c.run("good", Work::Hearing, 1.0, vec![way(Device::Gpu, || Some(1))]), Outcome::Done(1, Device::Gpu));
    }

    #[test]
    fn a_lent_turn_is_exclusive_measured_and_given_back() {
        let c = Coordinator::new();
        let (t, d) = c.enter("read", Work::Translation, 1.0, &[Device::Tpu]).unwrap();
        assert_eq!(d, Device::Tpu);
        let t0 = Instant::now();
        std::thread::scope(|s| {
            let h = s.spawn(|| { let r = c.run("enc", Work::Hearing, 1.0, vec![way(Device::Tpu, || Some(()))]); (r, t0.elapsed()) });
            ms(40);
            c.leave(t, true);
            let (r, waited) = h.join().unwrap();
            assert_eq!(r, Outcome::Done((), Device::Tpu));
            assert!(waited >= Duration::from_millis(40), "two jobs on the TPU");
        });
        assert!(c.speed("read", Device::Tpu).unwrap() >= 0.04);
        c.leave(t, false);   // a second time: nothing happens
        assert!(c.lock().speeds[&("read", Device::Tpu)].fails == 0 && c.lock().lent.is_empty());
    }

    #[test]
    fn a_lent_device_that_fails_twice_is_left_alone() {
        let c = Coordinator::new();
        for _ in 0..MAX_FAILS { let (t, _) = c.enter("read", Work::Translation, 1.0, &[Device::Tpu]).unwrap(); c.leave(t, false); }
        let (t, d) = c.enter("read", Work::Translation, 1.0, &[Device::Tpu, Device::Cpu]).unwrap();
        assert_eq!(d, Device::Cpu);
        c.leave(t, true);
        assert!(c.enter("read", Work::Translation, 1.0, &[]).is_none());
    }

    #[test]
    fn a_lost_turn_goes_to_the_next_job_and_cannot_take_it_back() {
        let c = Coordinator::new();
        let (lost, _) = c.enter("read", Work::Translation, 1.0, &[Device::Tpu]).unwrap();
        c.lock().lines[Device::Tpu as usize].running.as_mut().unwrap().since = Instant::now() - LOST - Duration::from_secs(1);
        let (next, _) = c.enter("enc", Work::Hearing, 1.0, &[Device::Tpu]).unwrap();
        c.leave(lost, true);
        assert_eq!(c.lock().lines[Device::Tpu as usize].running.unwrap().ticket, next, "still the next job's");
        c.leave(next, true);
        assert!(c.lock().lines[Device::Tpu as usize].running.is_none());
    }
}
