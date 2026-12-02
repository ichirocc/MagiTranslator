//! Resident worker pool for the Pixel 10 Pro XL (Tensor G5: 1x X4, 5x A725, 2x A520).
//! Workers stay alive between operators (a `thread::scope` per operator cost ~80 us) and are pinned to the
//! performance cores (cpufreq max above the slowest cluster), so a parallel loop never waits on an A520.
//! The calling thread runs task 0 itself. Each task index runs exactly once, so results do not depend on
//! which thread runs it. A second caller while the pool is busy falls back to scoped threads.

use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Condvar, Mutex, OnceLock};

type Task = &'static (dyn Fn(usize) + Sync);

struct Job { f: Task, n: usize, gen: u64, st: std::sync::Arc<State> }

/// Per-job counters: a worker that picks a job up late finds every index taken and never calls its task.
struct State { next: AtomicUsize, done: AtomicUsize, panicked: std::sync::atomic::AtomicBool }

struct Shared {
    job: Mutex<Option<Job>>,
    wake: Condvar,
    done_m: Mutex<()>,
    done_cv: Condvar,
}

struct Pool { sh: &'static Shared, workers: Mutex<usize>, busy: Mutex<()>, gen: Mutex<u64> }

fn pool() -> &'static Pool {
    static P: OnceLock<Pool> = OnceLock::new();
    P.get_or_init(|| Pool {
        sh: Box::leak(Box::new(Shared {
            job: Mutex::new(None), wake: Condvar::new(), done_m: Mutex::new(()), done_cv: Condvar::new(),
        })),
        workers: Mutex::new(0), busy: Mutex::new(()), gen: Mutex::new(0),
    })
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
    loop {
        let (f, n, st) = {
            let mut g = sh.job.lock().unwrap_or_else(|e| e.into_inner());
            loop {
                if let Some(j) = g.as_ref() { if j.gen != seen { seen = j.gen; break (j.f, j.n, j.st.clone()); } }
                g = sh.wake.wait(g).unwrap_or_else(|e| e.into_inner());
            }
        };
        drain(sh, &st, f, n);
    }
}

fn drain(sh: &Shared, st: &State, f: Task, n: usize) {
    loop {
        let i = st.next.fetch_add(1, Ordering::AcqRel);
        if i >= n { return; }
        if std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| f(i))).is_err() { st.panicked.store(true, Ordering::Release); }
        if st.done.fetch_add(1, Ordering::AcqRel) + 1 == n {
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
    let p = pool();
    let busy = if off { None } else { p.busy.try_lock().ok() };
    let Some(_busy) = busy else {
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
    let st = std::sync::Arc::new(State { next: AtomicUsize::new(0), done: AtomicUsize::new(0), panicked: std::sync::atomic::AtomicBool::new(false) });
    {
        let mut g = p.gen.lock().unwrap_or_else(|e| e.into_inner());
        *g += 1;
        *sh.job.lock().unwrap_or_else(|e| e.into_inner()) = Some(Job { f: task, n, gen: *g, st: st.clone() });
        sh.wake.notify_all();
    }
    super::par::serial(|| drain(sh, &st, task, n));
    {
        let mut g = sh.done_m.lock().unwrap_or_else(|e| e.into_inner());
        while st.done.load(Ordering::Acquire) < n { g = sh.done_cv.wait(g).unwrap_or_else(|e| e.into_inner()); }
    }
    *sh.job.lock().unwrap_or_else(|e| e.into_inner()) = None;
    if st.panicked.load(Ordering::Acquire) { panic!("a parallel task panicked"); }
}
