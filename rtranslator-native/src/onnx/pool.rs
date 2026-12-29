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
    seats: std::sync::atomic::AtomicIsize,
    /// Work of the caller (side_cpus)
    work: usize }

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
    last_ns: AtomicU64,
    /// threads of this lane's latest job, kept between its jobs: a decoder posts the next one within microseconds,
    /// and reading 0 in that gap let the other lane take every core (the adaptive share counts it while in use)
    seats_now: AtomicUsize,
    /// the kind of work of this lane's latest job (a Work as usize)
    work: AtomicUsize }

/// Lanes made; without set_hearing_first only the first LANES_EQUAL are used, as before it.
const LANES: usize = 4;
const LANES_EQUAL: usize = 2;

/// The second lane and the shared budget are a trial, off unless the app turns them on (Settings, set_split):
/// off, a second caller uses scoped threads on every core as before.
static SPLIT: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);

/// Turns the second lane and the shared core budget on or off (the app's setting).
pub fn set_split(on: bool) { SPLIT.store(on, Ordering::Release); }

/// Adaptive share (settings, changeable at run time): a lane may take the performance cores the other lane's
/// running job does not use (a bandwidth-bound decoder step capped by par::set_small_m_threads leaves cores to an
/// encoder), never less than the equal share. Off: the equal share as before.
static ADAPTIVE: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);
pub fn set_adaptive_share(on: bool) { ADAPTIVE.store(on, Ordering::Release); }
pub fn adaptive_share() -> bool { ADAPTIVE.load(Ordering::Acquire) }

/// Hearing first (off by default, changeable at run time; needs the split on): up to LANES callers at once, each with
/// a part of the cores by its kind of work, instead of two lanes with at least an equal share each and scoped threads
/// on every core for a third caller (several people talking: a recognition, a translation and a second hearing).
static HEARING_FIRST: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);
pub fn set_hearing_first(on: bool) { HEARING_FIRST.store(on, Ordering::Release); }
pub fn hearing_first() -> bool { HEARING_FIRST.load(Ordering::Acquire) || screen_off() }

/// Nobody reads while the screen is off: hearing goes first whatever the switches say, and a translation stands still
/// for as long as an encoder runs. `threads` caps every job meanwhile (0 = no cap).
static SCREEN_OFF: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);
static SCREEN_OFF_THREADS: AtomicUsize = AtomicUsize::new(0);
pub fn set_screen_off(off: bool, threads: usize) {
    SCREEN_OFF_THREADS.store(threads, Ordering::Release);
    SCREEN_OFF.store(off, Ordering::Release);
}
pub fn screen_off() -> bool { SCREEN_OFF.load(Ordering::Acquire) }

/// Cores of their own (off by default: 0): while an encoder of a waited-for recognition runs (while_hearing), the
/// jobs of that recognition run on the `n` fastest of the cores in use and every other job on the rest, each pinned
/// there, instead of both on all of them. Pixel 10 Pro XL in front, 12-29: with the cores shared, hearing beside a
/// translation took 1.4-1.6 times its time alone, whatever the shares. Not with the screen off.
static OWN_CORES: AtomicUsize = AtomicUsize::new(0);
pub fn set_own_cores(hearing: usize) { OWN_CORES.store(hearing, Ordering::Release); }
pub fn own_cores() -> usize { OWN_CORES.load(Ordering::Acquire) }

/// When a thread could not be put on its side (out of front the system does not allow the fastest core): no split
/// for anybody for REFUSED_NS, thread counts as without it, then it is tried again.
static REFUSED_AT: AtomicU64 = AtomicU64::new(0);
const REFUSED_NS: u64 = 2_000_000_000;
fn split_refused() -> bool { let t = REFUSED_AT.load(Ordering::Acquire); t != 0 && now_ns().saturating_sub(t) < REFUSED_NS }

/// The cores of work `w` now: (which side, its cores). Side 0: no split now, the cores in use.
fn side_cpus(w: usize) -> (u8, Vec<usize>) {
    let all = active_cpus();
    // the other side keeps two cores at least (fewer cores in use when the phone is hot): 3 of 6, 2 of 4, none of 3
    let h = own_cores().min(all.len().saturating_sub(2));
    if h == 0 || screen_off() || HEARING_NOW.load(Ordering::Acquire) == 0 || split_refused() { return (0, all); }
    // the fastest first (cpufreq max; the same order as the core numbers where they are alike)
    let f = max_freqs();
    let mut by_speed = all.clone();
    by_speed.sort_by_key(|&c| (std::cmp::Reverse(f.get(c).copied().unwrap_or(0)), std::cmp::Reverse(c)));
    if w == Work::Hearing as usize { (1, by_speed[..h].to_vec()) } else { (2, by_speed[h..].to_vec()) }
}

/// How many of the cores in use the system lets this process run on now. Not in front (screen off) the Pixel takes
/// the fastest core away (cpus 0-6 allowed): 6 threads pinned to cores 2-7 then ran on 5 cores, one of them always
/// waiting for a core while the others spun for it (device log 12-30: a translation 43-75 ms a token with the
/// screen off, 27-33 with it on). Read from the main thread, which this pool never pins; again every 0.5 s.
fn usable_cores() -> usize {
    static AT: AtomicU64 = AtomicU64::new(0);
    static N: AtomicUsize = AtomicUsize::new(0);
    let t = now_ns();
    let n = N.load(Ordering::Acquire);
    if n != 0 && t.saturating_sub(AT.load(Ordering::Acquire)) < 500_000_000 { return n; }
    let all = mask_of(&active_cpus());
    // RTRANSLATOR_NO_CORE_CAP: as before (to compare)
    let n = if std::env::var_os("RTRANSLATOR_NO_CORE_CAP").is_some() { usize::MAX } else { match process_mask() { Some(m) if m & all != 0 => (m & all).count_ones() as usize, _ => usize::MAX } };
    N.store(n, Ordering::Release);
    AT.store(t, Ordering::Release);
    n
}

/// The cores the process's main thread may run on (one word of mask), None where unknown.
#[cfg(any(target_os = "android", target_os = "linux"))]
fn process_mask() -> Option<u64> {
    extern "C" { fn sched_getaffinity(pid: i32, size: usize, mask: *mut u64) -> i32; }
    let mut mask = [0u64; 1];
    // SAFETY: the kernel writes at most 8 bytes into `mask`, a live local of that size; the pid is this process's own
    (unsafe { sched_getaffinity(std::process::id() as i32, 8, mask.as_mut_ptr()) } >= 0 && mask[0] != 0).then_some(mask[0])
}
#[cfg(not(any(target_os = "android", target_os = "linux")))]
fn process_mask() -> Option<u64> { None }

/// What the jobs of a thread are for, the most urgent first.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Work {
    /// recognition whose text is waited for (what a thread does unless marked)
    Hearing = 0,
    /// a translation being written
    Translation = 1,
    /// hearing an overlap again, corrected a few seconds later
    Rehearing = 2,
}
const WEIGHT: [usize; 3] = [4, 2, 1];

thread_local! { static WORK: std::cell::Cell<Work> = const { std::cell::Cell::new(Work::Hearing) }; }

/// Runs `f` with the jobs this thread posts marked as `w`.
pub fn working_on<T>(w: Work, f: impl FnOnce() -> T) -> T {
    struct Restore(Work);
    impl Drop for Restore { fn drop(&mut self) { let p = self.0; WORK.with(|c| c.set(p)); } }
    let _restore = Restore(WORK.with(|c| c.replace(w)));
    f()
}

/// Encoders of a recognition whose text is waited for, running now (while_hearing).
static HEARING_NOW: AtomicUsize = AtomicUsize::new(0);
/// Give way by pausing (off by default): a translation stops between two tokens while an encoder runs, instead of
/// both running on a part of the cores.
static PAUSE: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);
pub fn set_pause_for_hearing(on: bool) { PAUSE.store(on, Ordering::Release); }

/// How long the last such encoder took: where that is long, waiting for it costs the translation more than hearing gains.
static LAST_HEARING_MS: AtomicU64 = AtomicU64::new(0);

/// Runs an encoder; a translation gives way meanwhile (Pauses). An overlap heard again does not count.
pub fn while_hearing<T>(f: impl FnOnce() -> T) -> T {
    struct Count(Option<std::time::Instant>);
    impl Drop for Count {
        fn drop(&mut self) {
            if let Some(t) = self.0 {
                LAST_HEARING_MS.store(t.elapsed().as_millis() as u64, Ordering::Release);
                HEARING_NOW.fetch_sub(1, Ordering::AcqRel);
            }
        }
    }
    let count = WORK.with(|c| c.get()) == Work::Hearing;
    if count { HEARING_NOW.fetch_add(1, Ordering::AcqRel); }
    let _c = Count(count.then(std::time::Instant::now));
    f()
}

/// The pauses of one translation, PAUSE_TOTAL together at most, and none where the last encoder took longer than that.
/// Measured on a Pixel 10 (an encoder of about 1 s, heard once a second): pauses of 0.8 s with as long a run between
/// them made a sentence 2.5 times slower and hearing 0.3 s faster.
#[derive(Default)]
pub struct Pauses { stood: std::time::Duration }
const PAUSE_TOTAL: std::time::Duration = std::time::Duration::from_millis(500);
/// A single pause with the screen off: longer than any encoder should run, so a translation never hangs on one that does.
const SCREEN_OFF_PAUSE: std::time::Duration = std::time::Duration::from_secs(10);

impl Pauses {
    /// Between two steps of a translation: waits while an encoder runs, as far as the pauses allow.
    pub fn give_way(&mut self) {
        let t = std::time::Instant::now();
        while screen_off() && HEARING_NOW.load(Ordering::Acquire) != 0 && t.elapsed() < SCREEN_OFF_PAUSE { std::thread::sleep(std::time::Duration::from_millis(2)); }
        if !PAUSE.load(Ordering::Acquire) || HEARING_NOW.load(Ordering::Acquire) == 0 { return; }
        if self.stood >= PAUSE_TOTAL || LAST_HEARING_MS.load(Ordering::Acquire) > PAUSE_TOTAL.as_millis() as u64 { return; }
        let t = std::time::Instant::now();
        while HEARING_NOW.load(Ordering::Acquire) != 0 && self.stood + t.elapsed() < PAUSE_TOTAL { std::thread::sleep(std::time::Duration::from_micros(500)); }
        self.stood += t.elapsed();
    }
}

/// The cores of a lane doing `mine` beside lanes doing `others` (Work as usize): by weight, at least 1; the only lane
/// of the most urgent kind also takes what the rounding leaves.
fn weighted_share(cores: usize, mine: usize, others: &[usize]) -> usize {
    let sum = WEIGHT[mine] + others.iter().map(|&o| WEIGHT[o]).sum::<usize>();
    let part = |w: usize| (cores * WEIGHT[w] / sum).max(1);
    if others.iter().all(|&o| o > mine) { cores.saturating_sub(others.iter().map(|&o| part(o)).sum()).max(1) } else { part(mine) }
}

/// Which cores the workers run on (settings, changeable at run time; workers re-pin at their next job):
/// 0 auto (the performance cores: cpufreq max above the slowest cluster), 1 every core, 2 the fastest cluster
/// only, 3 the performance cores but the fastest cluster (the mid cores of a 1+5+2 Tensor G5).
static CORE_PRESET: AtomicUsize = AtomicUsize::new(0);
static CORE_GEN: AtomicU64 = AtomicU64::new(0);
pub fn set_core_preset(p: usize) {
    if CORE_PRESET.swap(p.min(3), Ordering::AcqRel) != p.min(3) { CORE_GEN.fetch_add(1, Ordering::AcqRel); }
}
pub fn core_preset() -> usize { CORE_PRESET.load(Ordering::Acquire) }

fn max_freqs() -> &'static [i64] {
    static F: OnceLock<Vec<i64>> = OnceLock::new();
    F.get_or_init(|| (0..64).map_while(|i| std::fs::read_to_string(format!("/sys/devices/system/cpu/cpu{i}/cpufreq/cpuinfo_max_freq")).ok())
        .map(|s| s.trim().parse::<i64>().unwrap_or(0)).collect())
}

/// The cores of a preset from the clusters' max frequencies; the performance cores when a preset would leave none.
fn cpus_for(preset: usize, f: &[i64], perf: &[usize]) -> Vec<usize> {
    let (lo, hi) = (f.iter().copied().min().unwrap_or(0), f.iter().copied().max().unwrap_or(0));
    let v: Vec<usize> = match preset {
        1 => (0..f.len()).collect(),
        2 => f.iter().enumerate().filter(|(_, &x)| x == hi).map(|(i, _)| i).collect(),
        3 => f.iter().enumerate().filter(|(_, &x)| x > lo && x < hi).map(|(i, _)| i).collect(),
        _ => perf.to_vec(),
    };
    if v.is_empty() || f.contains(&0) { perf.to_vec() } else { v }
}

/// The cores the workers use now (the core preset).
pub fn active_cpus() -> Vec<usize> {
    let perf = performance_cpus();
    let p = core_preset();
    if p == 0 { perf } else { cpus_for(p, max_freqs(), &perf) }
}
/// a lane used this recently still counts as in use (a PLaMo token posts ~80 jobs a few microseconds apart)
const ACTIVE_NS: u64 = 2_000_000;

fn lanes() -> &'static [Pool; LANES] {
    static P: OnceLock<[Pool; LANES]> = OnceLock::new();
    P.get_or_init(|| std::array::from_fn(|_| Pool {
        sh: Box::leak(Box::new(Shared {
            job: Mutex::new(None), wake: Condvar::new(), done_m: Mutex::new(()), done_cv: Condvar::new(),
            posted: AtomicU64::new(0), sleeping: AtomicUsize::new(0), caller_sleeping: AtomicUsize::new(0),
        })),
        workers: Mutex::new(0), busy: Mutex::new(()), gen: Mutex::new(0), last_ns: AtomicU64::new(0), seats_now: AtomicUsize::new(0),
        work: AtomicUsize::new(0),
    }))
}

fn now_ns() -> u64 {
    static START: OnceLock<std::time::Instant> = OnceLock::new();
    START.get_or_init(std::time::Instant::now).elapsed().as_nanos() as u64 + 1
}

/// The threads a job on lane `mine` may use: `want`, or the lane's share of the performance cores while another
/// lane is in use (busy now, or used within ACTIVE_NS); always `want` with the split off.
fn share(mine: usize, want: usize) -> usize {
    let want = match SCREEN_OFF_THREADS.load(Ordering::Acquire) { n if n > 0 && screen_off() => want.min(n), _ => want };
    let want = want.min(usable_cores());
    if !SPLIT.load(Ordering::Acquire) { return want; }
    // cores of their own: each side as many threads as it has cores
    let (side, mine_cpus) = side_cpus(WORK.with(|c| c.get()) as usize);
    if side != 0 { return want.min(mine_cpus.len().max(1)); }
    let t = now_ns();
    let active: Vec<&Pool> = lanes().iter().enumerate().filter(|(i, l)| *i != mine && {
        let last = l.last_ns.load(Ordering::Acquire);
        last != 0 && (last == u64::MAX || t.saturating_sub(last) < ACTIVE_NS)
    }).map(|(_, l)| l).collect();
    let others = active.len();
    if others == 0 { return want; }
    let cores = { let p = active_cpus().len(); if p > 0 { p } else { cpu_count() } }.min(usable_cores());
    let used: usize = active.iter().map(|l| l.seats_now.load(Ordering::Acquire)).sum();
    if hearing_first() {
        let kinds: Vec<usize> = active.iter().map(|l| l.work.load(Ordering::Acquire)).collect();
        let n = weighted_share(cores, WORK.with(|c| c.get()) as usize, &kinds);
        return want.min(if adaptive_share() { n.max(cores.saturating_sub(used)) } else { n });
    }
    let equal = (cores / (others + 1)).max(1);
    if !adaptive_share() { return want.min(equal); }
    // the cores the other lanes in use (running, or between two jobs of a decoder) do not hold, never less than the
    // equal share
    want.min(cores.saturating_sub(used).max(equal))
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
fn pin_to(cpus: &[usize]) -> bool {
    extern "C" { fn sched_setaffinity(pid: i32, size: usize, mask: *const u64) -> i32; }
    if cpus.is_empty() { return false; }
    let mut mask = [0u64; 1];
    for &c in cpus { if c < 64 { mask[0] |= 1 << c; } }
    // SAFETY: the kernel reads 8 bytes from `mask`, a live local of that size; pid 0 is this thread only
    unsafe { sched_setaffinity(0, 8, mask.as_ptr()) == 0 }
}
#[cfg(not(any(target_os = "android", target_os = "linux")))]
fn pin_to(_: &[usize]) -> bool { false }

/// The cores this thread may run on now (one word of mask), None where unknown.
#[cfg(any(target_os = "android", target_os = "linux"))]
fn allowed_mask() -> Option<u64> {
    extern "C" { fn sched_getaffinity(pid: i32, size: usize, mask: *mut u64) -> i32; }
    let mut mask = [0u64; 1];
    // SAFETY: the kernel writes at most 8 bytes into `mask`, a live local of that size owned by this thread
    (unsafe { sched_getaffinity(0, 8, mask.as_mut_ptr()) } >= 0 && mask[0] != 0).then_some(mask[0])
}
#[cfg(not(any(target_os = "android", target_os = "linux")))]
fn allowed_mask() -> Option<u64> { None }

fn mask_of(cpus: &[usize]) -> u64 { cpus.iter().filter(|&&c| c < 64).fold(0, |m, &c| m | 1 << c) }

/// Puts this thread on exactly `cpus`. The system narrows a mask to the cores it allows without an error, so the
/// mask is read back: false (and no split for a while) unless it is the one asked for.
fn pin_side(cpus: &[usize]) -> bool {
    let ok = pin_to(cpus) && allowed_mask() == Some(mask_of(cpus));
    if !ok { REFUSED_AT.store(now_ns(), Ordering::Release); }
    ok
}

/// The caller works in its job too: on the job's side of the cores while run() lasts, then where it was allowed
/// before (its other work is not a part of the split).
struct CallerSide(u64);
impl CallerSide {
    fn enter(work: usize) -> Option<CallerSide> {
        if own_cores() == 0 { return None; }
        let (side, cpus) = side_cpus(work);
        if side == 0 { return None; }
        let before = CallerSide(allowed_mask()?);
        // refused: `before` is dropped here and puts the thread back
        pin_side(&cpus).then_some(before)
    }
}
impl Drop for CallerSide {
    fn drop(&mut self) { pin_to(&(0..64).filter(|c| self.0 >> c & 1 == 1).collect::<Vec<_>>()); }
}

fn worker(sh: &'static Shared) {
    let pin = std::env::var_os("RTRANSLATOR_NO_PIN").is_none();
    let mut pinned = CORE_GEN.load(Ordering::Acquire);
    if pin { pin_to(&active_cpus()); }
    let mut side = 0u8;
    super::par::mark_worker();
    crate::boost::this_thread_works();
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
        // the core preset changed since this worker pinned itself: follow it before working
        let g = CORE_GEN.load(Ordering::Acquire);
        if pin && g != pinned { pinned = g; side = 0; pin_to(&active_cpus()); }
        // cores of their own: this job's side of the cores (or all of them again). A core the system refuses (out of
        // front the fastest one is not allowed): all the cores in use for this job, the thread count stays
        if pin {
            let (want, cpus) = side_cpus(st.work);
            if want != side {
                side = want;
                if want == 0 { pin_to(&cpus); } else if !pin_side(&cpus) { side = 0; pin_to(&active_cpus()); }
            }
        }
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
        let n = if !SPLIT.load(Ordering::Acquire) { 1 } else if hearing_first() { LANES } else { LANES_EQUAL };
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
    p.work.store(WORK.with(|c| c.get()) as usize, Ordering::Release);
    p.last_ns.store(u64::MAX, Ordering::Release);
    let _in_use = InUse(&p.last_ns);
    // before the share: a refused split counts threads as without it
    let _side = CallerSide::enter(WORK.with(|c| c.get()) as usize);
    let threads = share(li, threads);
    p.seats_now.store(threads, Ordering::Release);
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
    // SAFETY: only the lifetime is erased: run() does not return before every task index has finished, and workers
    // only hold the reference while draining indices < n
    let task: Task = unsafe { std::mem::transmute::<&(dyn Fn(usize) + Sync), Task>(f) };
    let st = std::sync::Arc::new(State { next: AtomicUsize::new(0), done: AtomicUsize::new(0), panicked: std::sync::atomic::AtomicBool::new(false),
        seats: std::sync::atomic::AtomicIsize::new(threads.min(64) as isize - 1), work: WORK.with(|c| c.get()) as usize });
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

    /// own cores off: every kind of work has all the cores in use, also while an encoder runs, and run() leaves
    /// the caller where it was; on: a caller is back where it was when run() returns
    #[test]
    fn own_cores_off_pins_nothing_and_callers_come_back() {
        let all = super::active_cpus();
        let before = super::allowed_mask();
        super::while_hearing(|| {
            assert_eq!(super::own_cores(), 0);
            for w in 0..3 { assert_eq!(super::side_cpus(w), (0, all.clone())); }
            assert!(super::CallerSide::enter(0).is_none());
            super::run(64, 4, &|_| {});
            assert_eq!(super::allowed_mask(), before);
            super::set_own_cores(1);
            for w in [super::Work::Hearing, super::Work::Translation] {
                super::working_on(w, || super::run(64, 4, &|_| {}));
                assert_eq!(super::allowed_mask(), before);
            }
            super::set_own_cores(0);
        });
    }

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

#[cfg(test)]
mod pause_tests {
    use super::*;

    /// one test, as the switch and the count are shared by the process
    #[test]
    fn a_translation_waits_for_hearing_but_is_never_stopped_for_good() {
        use std::time::{Duration, Instant};
        let timed = |p: &mut Pauses| { let t = Instant::now(); p.give_way(); t.elapsed() };
        let hear = || std::thread::spawn(|| while_hearing(|| std::thread::sleep(Duration::from_millis(1500))));
        let started = || while HEARING_NOW.load(Ordering::Acquire) == 0 { std::thread::yield_now(); };
        let h = hear();
        started();
        assert!(timed(&mut Pauses::default()) < Duration::from_millis(100), "off: no pause");
        set_pause_for_hearing(true);
        let mut p = Pauses::default();
        assert!(timed(&mut p) >= PAUSE_TOTAL, "waits, up to the longest pause");
        assert!(timed(&mut p) < Duration::from_millis(100), "then runs to its end");
        h.join().unwrap();
        assert!(timed(&mut Pauses::default()) < Duration::from_millis(100), "nothing heard: no pause");
        let h = hear();
        started();
        assert!(timed(&mut Pauses::default()) < Duration::from_millis(100), "the last encoder was a long one: no pause");
        h.join().unwrap();
        working_on(Work::Rehearing, || while_hearing(|| assert_eq!(HEARING_NOW.load(Ordering::Acquire), 0)));
        set_pause_for_hearing(false);
        let h = hear();
        started();
        set_screen_off(true, 0);
        assert!(hearing_first(), "the screen is off: hearing first without the switch");
        assert!(timed(&mut Pauses::default()) > Duration::from_millis(1000), "and the translation waits to the end of the encoder");
        assert_eq!(HEARING_NOW.load(Ordering::Acquire), 0);
        h.join().unwrap();
        let h = hear();
        started();
        let light = std::thread::spawn(|| { std::thread::sleep(Duration::from_millis(200)); set_screen_off(false, 0); });
        assert!(timed(&mut Pauses::default()) < Duration::from_millis(600), "the screen is on again: goes on at once");
        light.join().unwrap();
        h.join().unwrap();
        assert!(!hearing_first());
    }
}

#[cfg(test)]
mod core_tests {
    /// Tensor G5 shape (2 little, 5 mid, 1 big): the presets pick the right clusters; one cluster falls back
    #[test]
    fn presets_pick_clusters() {
        let f = [1800, 1800, 3050, 3050, 3050, 3050, 3050, 3780];
        let perf: Vec<usize> = (2..8).collect();
        assert_eq!(super::cpus_for(0, &f, &perf), perf);
        assert_eq!(super::cpus_for(1, &f, &perf), (0..8).collect::<Vec<_>>());
        assert_eq!(super::cpus_for(2, &f, &perf), vec![7]);
        assert_eq!(super::cpus_for(3, &f, &perf), (2..7).collect::<Vec<_>>());
        let same = [2000; 4];
        let all: Vec<usize> = (0..4).collect();
        assert_eq!(super::cpus_for(3, &same, &all), all);   // no mid cluster: the performance cores
    }
}

#[cfg(test)]
mod work_tests {
    use super::{weighted_share as share, working_on, Work, WORK};

    #[test]
    fn cores_by_kind_of_work() {
        let (h, t, r) = (Work::Hearing as usize, Work::Translation as usize, Work::Rehearing as usize);
        // Tensor G5: 6 performance cores
        assert_eq!((share(6, h, &[t]), share(6, t, &[h])), (4, 2));
        assert_eq!((share(6, h, &[t, r]), share(6, t, &[h, r]), share(6, r, &[h, t])), (4, 1, 1));
        assert_eq!((share(6, h, &[h]), share(6, t, &[r]), share(6, r, &[t])), (3, 4, 2));
        for cores in 3..=8 {
            assert!(share(cores, h, &[t, r]) + share(cores, t, &[h, r]) + share(cores, r, &[h, t]) <= cores);
        }
        assert_eq!(share(1, r, &[h, t]), 1);
    }

    #[test]
    fn mark_ends_with_the_call_and_after_a_panic() {
        let now = || WORK.with(|c| c.get());
        assert_eq!(working_on(Work::Translation, now), Work::Translation);
        assert_eq!(now(), Work::Hearing);
        let _ = std::panic::catch_unwind(|| working_on(Work::Rehearing, || panic!("x")));
        assert_eq!(now(), Work::Hearing);
    }
}

#[cfg(test)]
mod share_tests {
    use std::sync::atomic::Ordering;

    /// adaptive share: a lane between two jobs of a decoder (used within ACTIVE_NS, not running) still holds its
    /// cores; the other lane gets the rest, never less than the equal share. Reading 0 in that gap gave it all.
    #[test]
    fn lane_between_jobs_keeps_its_cores() {
        let cores = { let p = super::active_cpus().len(); if p > 0 { p } else { super::cpu_count() } };
        let l = &super::lanes()[0];
        super::set_split(true);
        super::set_adaptive_share(true);
        l.seats_now.store(cores, Ordering::Release);
        l.last_ns.store(super::now_ns(), Ordering::Release);   // just finished a job: in use, between two jobs
        let equal = (cores / 2).max(1);
        assert_eq!(super::share(1, 64), equal, "the gap must not hand lane 1 every core");
        l.seats_now.store(1, Ordering::Release);
        assert_eq!(super::share(1, 64), (cores - 1).max(equal), "the cores lane 0 does not hold");
        l.last_ns.store(0, Ordering::Release);   // lane 0 idle: no share, only the cores the system allows
        assert_eq!(super::share(1, 64), 64.min(super::usable_cores()));
        super::set_adaptive_share(false);
        super::set_split(false);
    }
}
