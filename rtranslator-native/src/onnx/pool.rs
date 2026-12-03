//! Resident worker pool for the Pixel 10 Pro XL (Tensor G5: 1x X4, 5x A725, 2x A520).
//! Workers stay alive between operators (a `thread::scope` per operator cost ~80 us) and are pinned to the
//! performance cores (cpufreq max above the slowest cluster), so a parallel loop never waits on an A520.
//! The calling thread runs task 0 itself. Each task index runs exactly once, so results do not depend on
//! which thread runs it.
//!
//! Two callers at once (PLaMo generating while Whisper recognizes the next phrase) each get their own lane of
//! resident workers, and the performance cores are shared between the lanes in use: each job runs on at most
//! cores / active lanes threads. Before, the second caller spawned scoped threads for every operator and both
//! ran on all cores: together they took longer than one after the other (examples/pool_contention). A third
//! caller still falls back to scoped threads.

use std::sync::atomic::{AtomicU64, AtomicUsize, Ordering};
use std::sync::{Condvar, Mutex, OnceLock};

type Task = &'static (dyn Fn(usize) + Sync);

struct Job { f: Task, n: usize, gen: u64, st: std::sync::Arc<State> }

/// Per-job counters: a worker that picks a job up late finds every index taken and never calls its task.
struct State { next: AtomicUsize, done: AtomicUsize, panicked: std::sync::atomic::AtomicBool,
    /// workers that may still join this job (the caller is not counted): the lane's share of the cores minus one
    seats: std::sync::atomic::AtomicIsize }

struct Shared {
    job: Mutex<Option<Job>>,
    wake: Condvar,
    done_m: Mutex<()>,
    done_cv: Condvar,
    /// the generation of the job last posted: workers between jobs spin on it before they sleep
    posted: AtomicU64,
    /// workers asleep on `wake` (only then is a wake-up sent)
    sleeping: AtomicUsize,
    /// 1 while the caller sleeps on done_cv (only then do workers notify it)
    caller_sleeping: AtomicUsize,
}

/// How long a worker (and the caller, for completion) spins before it sleeps on a condition variable. A token of
/// PLaMo posts ~80 jobs a few microseconds apart; each futex sleep and wake-up cost a system call and a
/// reschedule on Android (tens of microseconds), so workers keep polling across the gaps between operators (as
/// llama.cpp's thread pool does) and sleep only when no job comes for this long.
const SPIN: std::time::Duration = std::time::Duration::from_micros(200);

fn spin_until(mut ready: impl FnMut() -> bool) -> bool {
    if std::env::var_os("RTRANSLATOR_NO_SPIN").is_some() { return ready(); }
    let t0 = std::time::Instant::now();
    loop {
        for _ in 0..64 {
            if ready() { return true; }
            std::hint::spin_loop();
        }
        if t0.elapsed() >= SPIN { return ready(); }
    }
}

struct Pool { sh: &'static Shared, workers: Mutex<usize>, busy: Mutex<()>, gen: Mutex<u64>,
    /// when this lane's caller last held it (ns since START): a lane counts as in use for ACTIVE_NS after a job,
    /// since a decoder posts its next job within microseconds
    last_ns: AtomicU64 }

const LANES: usize = 2;

/// The second lane and the shared budget are a trial, off unless the app turns them on (Settings, set_split):
/// off, a second caller uses scoped threads on every core as before.
static SPLIT: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);

/// Turns the second lane and the shared core budget on or off (the app's setting).
pub fn set_split(on: bool) { SPLIT.store(on, Ordering::Release); }
/// a lane used this recently still counts as in use (a PLaMo token posts ~80 jobs a few microseconds apart)
const ACTIVE_NS: u64 = 2_000_000;

fn lanes() -> &'static [Pool; LANES] {
    static P: OnceLock<[Pool; LANES]> = OnceLock::new();
    P.get_or_init(|| std::array::from_fn(|_| Pool {
        sh: Box::leak(Box::new(Shared {
            job: Mutex::new(None), wake: Condvar::new(), done_m: Mutex::new(()), done_cv: Condvar::new(),
            posted: AtomicU64::new(0), sleeping: AtomicUsize::new(0), caller_sleeping: AtomicUsize::new(0),
        })),
        workers: Mutex::new(0), busy: Mutex::new(()), gen: Mutex::new(0), last_ns: AtomicU64::new(0),
    }))
}

fn now_ns() -> u64 {
    static START: OnceLock<std::time::Instant> = OnceLock::new();
    START.get_or_init(std::time::Instant::now).elapsed().as_nanos() as u64 + 1
}

/// The threads a job on lane `mine` may use: `want`, or the lane's share of the performance cores while another
/// lane is in use (busy now, or used within ACTIVE_NS); always `want` with the split off.
fn share(mine: usize, want: usize) -> usize {
    if !SPLIT.load(Ordering::Acquire) { return want; }
    let t = now_ns();
    let others = lanes().iter().enumerate().filter(|(i, l)| *i != mine && {
        let last = l.last_ns.load(Ordering::Acquire);
        last != 0 && (last == u64::MAX || t.saturating_sub(last) < ACTIVE_NS)
    }).count();
    if others == 0 { return want; }
    let cores = { let p = performance_cpus().len(); if p > 0 { p } else { cpu_count() } };
    want.min((cores / (others + 1)).max(1))
}

/// The number of CPUs from /sys/devices/system/cpu (cpuN directories), not std's available_parallelism: that
/// reads the cgroup CPU quota, which Android's SELinux denies to apps (avc: denied { search } cgroup2 / cgroup,
/// logged at every call). Falls back to available_parallelism where sysfs has no cpu directories (not Android).
pub fn cpu_count() -> usize {
    static N: OnceLock<usize> = OnceLock::new();
    *N.get_or_init(|| {
        let n = (0..256).take_while(|i| std::path::Path::new(&format!("/sys/devices/system/cpu/cpu{i}")).exists()).count();
        if n > 0 { n } else { std::thread::available_parallelism().map_or(1, |c| c.get()) }
    })
}

/// The performance cores (cpufreq max above the slowest cluster); all cores when they are alike or unknown.
pub fn performance_cpus() -> Vec<usize> {
    static C: OnceLock<Vec<usize>> = OnceLock::new();
    C.get_or_init(|| {
        let mut f = vec![];
        for i in 0..64 {
            match std::fs::read_to_string(format!("/sys/devices/system/cpu/cpu{i}/cpufreq/cpuinfo_max_freq")) {
                Ok(s) => f.push(s.trim().parse::<i64>().unwrap_or(0)),
                Err(_) => break,
            }
        }
        let low = f.iter().copied().min().unwrap_or(0);
        let big: Vec<usize> = f.iter().enumerate().filter(|(_, &v)| v > low).map(|(i, _)| i).collect();
        if big.is_empty() || f.contains(&0) { (0..f.len()).collect() } else { big }
    }).clone()
}

#[cfg(any(target_os = "android", target_os = "linux"))]
fn pin_to(cpus: &[usize]) {
    extern "C" { fn sched_setaffinity(pid: i32, size: usize, mask: *const u64) -> i32; }
    if cpus.is_empty() { return; }
    let mut mask = [0u64; 1];
    for &c in cpus { if c < 64 { mask[0] |= 1 << c; } }
    unsafe { sched_setaffinity(0, 8, mask.as_ptr()); }
}
#[cfg(not(any(target_os = "android", target_os = "linux")))]
fn pin_to(_: &[usize]) {}

fn worker(sh: &'static Shared) {
    if std::env::var_os("RTRANSLATOR_NO_PIN").is_none() { pin_to(&performance_cpus()); }
    super::par::mark_worker();
    let mut seen = 0u64;
    let mut seated = true;
    loop {
        // the next job usually comes within microseconds: poll for it before taking the lock and sleeping (not
        // after a job without a seat: the lane has fewer cores now, and polling would take them from the other)
        if seated { spin_until(|| sh.posted.load(Ordering::Acquire) != seen); }
        let (f, n, st) = {
            let mut g = sh.job.lock().unwrap_or_else(|e| e.into_inner());
            loop {
                if let Some(j) = g.as_ref() { if j.gen != seen { seen = j.gen; break (j.f, j.n, j.st.clone()); } }
                sh.sleeping.fetch_add(1, Ordering::AcqRel);
                g = sh.wake.wait(g).unwrap_or_else(|e| e.into_inner());
                sh.sleeping.fetch_sub(1, Ordering::AcqRel);
            }
        };
        // a seat in this job (the lane's share of the cores): without one the worker leaves it to the others
        seated = st.seats.fetch_sub(1, Ordering::AcqRel) > 0;
        if seated { drain(sh, &st, f, n); }
    }
}

fn drain(sh: &Shared, st: &State, f: Task, n: usize) {
    loop {
        let i = st.next.fetch_add(1, Ordering::AcqRel);
        if i >= n { return; }
        if std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| f(i))).is_err() { st.panicked.store(true, Ordering::Release); }
        // SeqCst with the caller's store of caller_sleeping and load of done: one of the two sees the other
        if st.done.fetch_add(1, Ordering::SeqCst) + 1 == n && sh.caller_sleeping.load(Ordering::SeqCst) != 0 {
            let _g = sh.done_m.lock().unwrap_or_else(|e| e.into_inner());
            sh.done_cv.notify_all();
        }
    }
}

/// Runs f(0..n) over `threads` threads (the caller plus resident workers); returns when every task is done.
pub fn run(n: usize, threads: usize, f: &(dyn Fn(usize) + Sync)) {
    if n == 0 { return; }
    if n == 1 || threads <= 1 { for i in 0..n { f(i); } return; }
    static OFF: OnceLock<bool> = OnceLock::new();
    let off = *OFF.get_or_init(|| std::env::var_os("RTRANSLATOR_NO_POOL").is_some());
    let mut lane = None;
    if !off {
        let n = if SPLIT.load(Ordering::Acquire) { LANES } else { 1 };
        for (i, l) in lanes().iter().take(n).enumerate() {
            if let Ok(g) = l.busy.try_lock() { lane = Some((i, l, g)); break; }
        }
    }
    let Some((li, p, _busy)) = lane else {
        // another thread is using the pool (e.g. VAD while Whisper runs): scoped threads as before
        // at most `threads` threads, indices taken from a shared counter (not one thread per task)
        let workers = threads.min(n).min(64);
        let next = AtomicUsize::new(0);
        let drain_local = || loop {
            let i = next.fetch_add(1, Ordering::Relaxed);
            if i >= n { break; }
            f(i);
        };
        std::thread::scope(|s| { for _ in 1..workers { s.spawn(drain_local); } drain_local(); });
        return;
    };
    // in use while it runs (u64::MAX), then the time it was last used
    struct InUse<'a>(&'a AtomicU64);
    impl Drop for InUse<'_> { fn drop(&mut self) { self.0.store(now_ns(), Ordering::Release); } }
    p.last_ns.store(u64::MAX, Ordering::Release);
    let _in_use = InUse(&p.last_ns);
    let threads = share(li, threads);
    if threads <= 1 { for i in 0..n { f(i); } return; }
    {
        let mut w = p.workers.lock().unwrap_or_else(|e| e.into_inner());
        while *w + 1 < threads.min(64) {
            let sh = p.sh;
            std::thread::Builder::new().name(format!("rt-worker-{}", *w)).spawn(move || worker(sh)).expect("worker thread");
            *w += 1;
        }
    }
    let sh = p.sh;
    // lifetime erased: run() does not return before every task index has finished, and workers only hold
    // the reference while draining indices < n
    let task: Task = unsafe { std::mem::transmute::<&(dyn Fn(usize) + Sync), Task>(f) };
    let st = std::sync::Arc::new(State { next: AtomicUsize::new(0), done: AtomicUsize::new(0), panicked: std::sync::atomic::AtomicBool::new(false),
        seats: std::sync::atomic::AtomicIsize::new(threads.min(64) as isize - 1) });
    {
        let mut g = p.gen.lock().unwrap_or_else(|e| e.into_inner());
        *g += 1;
        {
            let mut j = sh.job.lock().unwrap_or_else(|e| e.into_inner());
            *j = Some(Job { f: task, n, gen: *g, st: st.clone() });
            sh.posted.store(*g, Ordering::Release);
            // a worker that is about to sleep holds the job lock until it waits: it either saw the job or is
            // counted in `sleeping` before this check (both under the lock)
            if sh.sleeping.load(Ordering::Acquire) != 0 { sh.wake.notify_all(); }
        }
    }
    super::par::serial(|| drain(sh, &st, task, n));
    if !spin_until(|| st.done.load(Ordering::Acquire) >= n) {
        let mut g = sh.done_m.lock().unwrap_or_else(|e| e.into_inner());
        sh.caller_sleeping.store(1, Ordering::SeqCst);
        while st.done.load(Ordering::SeqCst) < n { g = sh.done_cv.wait(g).unwrap_or_else(|e| e.into_inner()); }
        sh.caller_sleeping.store(0, Ordering::SeqCst);
    }
    *sh.job.lock().unwrap_or_else(|e| e.into_inner()) = None;
    if st.panicked.load(Ordering::Acquire) { panic!("a parallel task panicked"); }
}

#[cfg(test)]
mod tests {
    use std::sync::atomic::{AtomicUsize, Ordering};

    /// every index runs exactly once and run() returns only after all of them, whether the workers spin or sleep
    /// between jobs and whether the caller spins or sleeps for completion (short and long tasks, short and long gaps)
    #[test]
    fn every_task_once_spinning_or_sleeping() {
        let mut seed = 99u64;
        let mut rnd = move || { seed ^= seed << 13; seed ^= seed >> 7; seed ^= seed << 17; seed };
        for round in 0..400 {
            let n = 1 + (rnd() % 23) as usize;
            let long = rnd() % 4 == 0;
            let counts: Vec<AtomicUsize> = (0..n).map(|_| AtomicUsize::new(0)).collect();
            super::run(n, 4, &|i| {
                if long { std::thread::sleep(std::time::Duration::from_micros(300 + (i as u64 % 3) * 200)); }
                counts[i].fetch_add(1, Ordering::SeqCst);
            });
            for (i, c) in counts.iter().enumerate() { assert_eq!(c.load(Ordering::SeqCst), 1, "round {round} index {i}"); }
            if rnd() % 5 == 0 { std::thread::sleep(std::time::Duration::from_micros(400)); }   // workers go to sleep
        }
    }
}
