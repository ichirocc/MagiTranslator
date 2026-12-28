//! Asks Android for a high clock while a model runs (off; only examples/parakeet_bench uses it, to measure). On a
//! Pixel 10 the cores rest at 400 MHz between two recognitions and are slow to speed up, more so with the work spread
//! over several cores. Three ways: `clamp`, the lowest utilization the scheduler assumes for our threads
//! (sched_setattr), `hint`, Android's performance hints (libandroid.so, API 33) told that the work is late, and
//! `spike`, one hint session kept for the whole process that announces each run as a one-off burst (API 36).
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};

static THREADS: Mutex<Vec<i32>> = Mutex::new(Vec::new());

/// Called once by every resident worker of the pool; they never end.
pub fn this_thread_works() { THREADS.lock().unwrap_or_else(|e| e.into_inner()).push(own_id()); }

#[cfg(any(target_os = "android", target_os = "linux"))]
extern "C" { fn syscall(n: i64, ...) -> i64; fn gettid() -> i32; }
#[cfg(any(target_os = "android", target_os = "linux"))]
fn own_id() -> i32 { unsafe { gettid() } }
#[cfg(not(any(target_os = "android", target_os = "linux")))]
fn own_id() -> i32 { 0 }

fn threads() -> Vec<i32> {
    let mut t = THREADS.lock().unwrap_or_else(|e| e.into_inner()).clone();
    t.push(own_id());
    t
}

enum How { Clamp(Vec<i32>), Hint(Arc<AtomicBool>, std::thread::JoinHandle<()>), Nothing }
pub struct Boost { how: How, said: String }

/// Starts asking, for the pool's workers and the calling thread.
pub fn start(way: &str) -> Boost {
    let t = threads();
    match way {
        "clamp" => match clamp_allowed() {
            Err(e) => Boost { how: How::Nothing, said: format!("clamp refused: {e}") },
            Ok(()) => {
                let ok = t.iter().filter(|&&i| set_clamp(i, 1024) == 0).count();
                Boost { said: format!("clamp set for {ok} of {} threads", t.len()), how: How::Clamp(t) }
            }
        },
        "hint" => {
            let on = Arc::new(AtomicBool::new(true));
            let (tx, rx) = std::sync::mpsc::channel();
            let go = on.clone();
            // the session belongs to this thread alone: it reports late work every 10 ms until told to stop
            let h = std::thread::spawn(move || {
                match hint::Session::new(&t, 5_000_000) {
                    Err(e) => { let _ = tx.send(format!("hint refused: {e}")); }
                    Ok(s) => {
                        let _ = tx.send(format!("hint session for {} threads", t.len()));
                        while go.load(Ordering::Acquire) { s.report(10_000_000); std::thread::sleep(std::time::Duration::from_millis(10)); }
                    }
                }
            });
            let said = rx.recv().unwrap_or_else(|_| "hint thread ended".into());
            Boost { how: How::Hint(on, h), said }
        }
        "spike" => Boost { how: How::Nothing, said: spike(&t) },
        _ => Boost { how: How::Nothing, said: format!("unknown way {way}") },
    }
}

/// The session of `spike`: made at the first run, its threads widened when a new caller comes.
struct Kept { s: hint::Session, tids: Vec<i32> }
// the session is only used under the mutex
unsafe impl Send for Kept {}
static KEPT: Mutex<Option<Result<Kept, String>>> = Mutex::new(None);

fn spike(t: &[i32]) -> String {
    let mut k = KEPT.lock().unwrap_or_else(|e| e.into_inner());
    let k = k.get_or_insert_with(|| hint::Session::new(t, 5_000_000).map(|s| Kept { s, tids: t.to_vec() }));
    match k {
        Err(e) => format!("spike refused: {e}"),
        Ok(k) => {
            let new: Vec<i32> = t.iter().copied().filter(|i| !k.tids.contains(i)).collect();
            if !new.is_empty() {
                k.tids.extend(new);
                k.s.set_threads(&k.tids);
            }
            match k.s.spike() {
                0 => format!("spike told for {} threads", k.tids.len()),
                e => format!("spike refused: {}", std::io::Error::from_raw_os_error(e)),
            }
        }
    }
}

impl Boost {
    /// Stops asking and tells what the system accepted.
    pub fn stop(self) -> String {
        match self.how {
            How::Clamp(t) => for i in t { set_clamp(i, 0); },
            How::Hint(on, h) => { on.store(false, Ordering::Release); let _ = h.join(); }
            How::Nothing => {}
        }
        self.said
    }
}

#[cfg(any(target_os = "android", target_os = "linux"))]
fn set_clamp(tid: i32, min: u32) -> i32 {
    #[repr(C)]
    struct SchedAttr { size: u32, policy: u32, flags: u64, nice: i32, priority: u32, runtime: u64, deadline: u64, period: u64, util_min: u32, util_max: u32 }
    #[cfg(target_arch = "aarch64")]
    const SCHED_SETATTR: i64 = 274;
    #[cfg(not(target_arch = "aarch64"))]
    const SCHED_SETATTR: i64 = 314;
    // SCHED_FLAG_KEEP_POLICY | SCHED_FLAG_KEEP_PARAMS | SCHED_FLAG_UTIL_CLAMP_MIN
    let a = SchedAttr { size: 56, policy: 0, flags: 0x08 | 0x10 | 0x20, nice: 0, priority: 0, runtime: 0, deadline: 0, period: 0, util_min: min, util_max: 1024 };
    unsafe { syscall(SCHED_SETATTR, tid as i64, &a as *const SchedAttr, 0i64) as i32 }
}
#[cfg(not(any(target_os = "android", target_os = "linux")))]
fn set_clamp(_: i32, _: u32) -> i32 { -1 }

/// Tried in a child process first: where Android's filter forbids the call, it kills the process that makes it.
#[cfg(any(target_os = "android", target_os = "linux"))]
fn clamp_allowed() -> Result<(), String> {
    extern "C" { fn fork() -> i32; fn waitpid(pid: i32, status: *mut i32, options: i32) -> i32; fn _exit(code: i32) -> !; }
    let mut status = 0;
    unsafe {
        let pid = fork();
        if pid == 0 { _exit(if set_clamp(0, 1024) == 0 { 0 } else { std::io::Error::last_os_error().raw_os_error().unwrap_or(1) }); }
        if pid < 0 || waitpid(pid, &mut status, 0) != pid { return Err("no child process".into()); }
    }
    match (status & 0x7f, (status >> 8) & 0xff) {
        (0, 0) => Ok(()),
        (0, e) => Err(std::io::Error::from_raw_os_error(e).to_string()),
        (signal, _) => Err(format!("killed by signal {signal}")),
    }
}
#[cfg(not(any(target_os = "android", target_os = "linux")))]
fn clamp_allowed() -> Result<(), String> { Err("not on this system".into()) }

#[cfg(target_os = "android")]
mod hint {
    use std::os::raw::{c_char, c_void};
    type P = *mut c_void;
    extern "C" { fn dlopen(name: *const c_char, flags: i32) -> P; fn dlsym(handle: P, name: *const c_char) -> P; }
    pub struct Session { s: P, report: unsafe extern "C" fn(P, i64) -> i32, close: unsafe extern "C" fn(P),
        threads: P, spike: P }
    impl Session {
        pub fn new(tids: &[i32], target_ns: i64) -> Result<Session, String> {
            unsafe {
                let lib = dlopen(c"libandroid.so".as_ptr(), 2 /* RTLD_NOW */);
                if lib.is_null() { return Err("no libandroid.so".into()); }
                let find = |n: &std::ffi::CStr| { let f = dlsym(lib, n.as_ptr()); if f.is_null() { Err(format!("no {n:?}")) } else { Ok(f) } };
                let manager: unsafe extern "C" fn() -> P = std::mem::transmute(find(c"APerformanceHint_getManager")?);
                let create: unsafe extern "C" fn(P, *const i32, usize, i64) -> P = std::mem::transmute(find(c"APerformanceHint_createSession")?);
                let report = std::mem::transmute::<P, unsafe extern "C" fn(P, i64) -> i32>(find(c"APerformanceHint_reportActualWorkDuration")?);
                let close = std::mem::transmute::<P, unsafe extern "C" fn(P)>(find(c"APerformanceHint_closeSession")?);
                // newer calls, absent on older Android: looked up without failing
                let (threads, spike) = (dlsym(lib, c"APerformanceHint_setThreads".as_ptr()), dlsym(lib, c"APerformanceHint_notifyWorkloadSpike".as_ptr()));
                let m = manager();
                if m.is_null() { return Err("no manager".into()); }
                let s = create(m, tids.as_ptr(), tids.len(), target_ns);
                if s.is_null() { return Err("no session".into()); }
                Ok(Session { s, report, close, threads, spike })
            }
        }
        pub fn report(&self, ns: i64) { unsafe { (self.report)(self.s, ns); } }
        pub fn set_threads(&self, tids: &[i32]) {
            if self.threads.is_null() { return; }
            unsafe { std::mem::transmute::<P, unsafe extern "C" fn(P, *const i32, usize) -> i32>(self.threads)(self.s, tids.as_ptr(), tids.len()); }
        }
        /// 0 when told; an errno otherwise (EBUSY: rate limited, ENOTSUP: no such hint before API 36)
        pub fn spike(&self) -> i32 {
            if self.spike.is_null() { return 95; }   // EOPNOTSUPP
            unsafe { std::mem::transmute::<P, unsafe extern "C" fn(P, bool, bool, *const c_char) -> i32>(self.spike)(self.s, true, false, c"recognition".as_ptr()) }
        }
    }
    impl Drop for Session { fn drop(&mut self) { unsafe { (self.close)(self.s) } } }
}
#[cfg(not(target_os = "android"))]
mod hint {
    pub struct Session;
    impl Session {
        pub fn new(_: &[i32], _: i64) -> Result<Session, String> { Err("not Android".into()) }
        pub fn report(&self, _: i64) {}
        pub fn set_threads(&self, _: &[i32]) {}
        pub fn spike(&self) -> i32 { 95 }
    }
}
