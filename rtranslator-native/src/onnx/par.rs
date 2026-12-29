//! Work splitting for the interpreter's heavy kernels. Each output element is
//! computed by exactly one thread with the same arithmetic as the serial
//! code, so results do not depend on the thread count.

static OVERRIDE: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(0);

/// Thread cap for products of 1-2 rows (decoder steps: Whisper, HY-MT, Madlad), 0 = no cap. Those steps read
/// every weight once per token and are bound by memory bandwidth: past a few cores more threads only add heat,
/// and (with the adaptive share) leave cores to an encoder running at once. Changeable at run time (settings).
/// The thread count chosen in the settings (0 = auto), changeable at run time; taking precedence over a Java ThreadingOptions count.
static USER_THREADS: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(0);
pub fn set_user_threads(n: usize) {
    let cores = crate::onnx::pool::cpu_count();
    USER_THREADS.store(n.min(2 * cores).min(64), std::sync::atomic::Ordering::Relaxed);
}

static SMALL_M: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(0);
pub fn set_small_m_threads(n: usize) { SMALL_M.store(n.min(64), std::sync::atomic::Ordering::Relaxed); }
pub fn small_m_threads() -> usize { SMALL_M.load(std::sync::atomic::Ordering::Relaxed) }

/// Sets the worker thread count (the Java ThreadingOptions' global intra-op count); 0 = default.
/// Bounded by the cores (at most 2x, and 64): a larger value from Java would only add contending threads.
pub fn set_threads(n: usize) {
    let cores = crate::onnx::pool::cpu_count();
    OVERRIDE.store(n.min(2 * cores).min(64), std::sync::atomic::Ordering::Relaxed);
}

thread_local! { static INNER: std::cell::Cell<bool> = const { std::cell::Cell::new(false) }; }

/// Marks a resident pool worker: kernels nested in a task stay on it.
pub(crate) fn mark_worker() { INNER.with(|c| c.set(true)); }

/// Runs `f` with nested kernels kept on the calling thread (inside an outer parallel loop).
pub fn serial<T>(f: impl FnOnce() -> T) -> T {
    // restored by a guard, also when f panics (a JNI call that catches the panic keeps using this thread)
    struct Restore(bool);
    impl Drop for Restore { fn drop(&mut self) { let p = self.0; INNER.with(|c| c.set(p)); } }
    let _restore = Restore(INNER.with(|c| c.replace(true)));
    f()
}

/// Number of worker threads (set_threads, else RTRANSLATOR_THREADS, else the capable cores minus one); 1 inside
/// `serial`.
pub fn threads() -> usize {
    if INNER.with(|c| c.get()) { return 1; }
    // the settings' count first (the user's choice), then a Java ThreadingOptions count
    let u = USER_THREADS.load(std::sync::atomic::Ordering::Relaxed);
    if u > 0 { return u; }
    let o = OVERRIDE.load(std::sync::atomic::Ordering::Relaxed);
    if o > 0 { return o; }
    // a core preset other than auto: its cores minus one, as the default does for the performance cores
    if crate::onnx::pool::core_preset() != 0 { return crate::onnx::pool::active_cpus().len().saturating_sub(1).max(1); }
    static T: std::sync::OnceLock<usize> = std::sync::OnceLock::new();
    *T.get_or_init(|| {
        std::env::var("RTRANSLATOR_THREADS")
            .ok()
            .and_then(|v| v.parse().ok())
            .unwrap_or_else(default_threads)
            .max(1)
    })
}

/// Splits the columns of a row-major `m x n` output into chunks processed in
/// parallel. `f(j0, j1, buf)` fills `buf` (row-major `m x (j1-j0)`), which is
/// then scattered into `out`.
pub fn for_column_chunks(out: &mut [f32], m: usize, n: usize, f: impl Fn(usize, usize, &mut [f32]) + Sync) {
    for_column_chunks_k(out, m, n, 0, f)
}

/// for_column_chunks with the inner dimension k: threads by work (m * n * k), so a one-row GEMM (decoder
/// step, m = 1) with a large k x n weight is split too. The resident pool makes a split cheap.
pub fn for_column_chunks_k<T: Copy + Default + Send + Sync>(out: &mut [T], m: usize, n: usize, k: usize, f: impl Fn(usize, usize, &mut [T]) + Sync) {
    static OFF: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
    let by_work = if *OFF.get_or_init(|| std::env::var_os("RTRANSLATOR_NO_WORK_SPLIT").is_some()) { 0 } else { m * n * k / (1 << 17) };
    let mut t = threads().min((m * n / 4096).max(by_work).max(1)).min(n.max(1));
    let cap = small_m_threads();
    if cap > 0 && m <= 2 { t = t.min(cap); }
    // about 4 tasks per thread, claimed as threads free up: a thread that is preempted or on a slower core
    // holds back a quarter of a share instead of a whole one (every output is still computed alone)
    let parts = if t > 1 && !*OVERSPLIT_OFF.get_or_init(|| std::env::var_os("RTRANSLATOR_NO_OVERSPLIT").is_some()) { 4 * t } else { t };
    let chunk = (((n + parts - 1) / parts + 15) / 16 * 16).max(16);
    let ranges: Vec<(usize, usize)> = (0..n).step_by(chunk.max(1)).map(|j0| (j0, (j0 + chunk).min(n))).collect();
    if ranges.len() <= 1 {
        if let Some(&(a, b)) = ranges.first() {
            if a == 0 && b == n {
                f(a, b, &mut out[..m * n]);
            } else {
                let mut buf = vec![T::default(); m * (b - a)];
                f(a, b, &mut buf);
                for i in 0..m { out[i * n + a..i * n + b].copy_from_slice(&buf[i * (b - a)..(i + 1) * (b - a)]); }
            }
        }
        return;
    }
    // each task computes its columns into its own buffer and copies them into the output itself (disjoint
    // columns of every row): the copy back no longer runs on one thread after the others finish (an encoder
    // fc1 output is 300 x 3072 values per layer)
    let op = SendPtr(out.as_mut_ptr());
    let op = &op;
    super::pool::run(ranges.len(), threads(), &|i| {
        let (a, b) = ranges[i];
        let w = b - a;
        let mut buf = vec![T::default(); m * w];
        f(a, b, &mut buf);
        for r in 0..m {
            // row r, columns a..b: this task's only
            // SAFETY: `op` points to the m x n output, alive until `run` returns; r < m and a + w = b <= n, so the
            // slice is inside it, and no other task has columns a..b
            let dst = unsafe { std::slice::from_raw_parts_mut(op.0.add(r * n + a), w) };
            dst.copy_from_slice(&buf[r * w..(r + 1) * w]);
        }
    });
}

/// Runs `f` on each `d`-long row of `out` (with the row index), rows spread over the worker threads.
/// For row-independent kernels: the result does not depend on the thread count.
pub fn for_rows(out: &mut [f32], d: usize, f: impl Fn(usize, &mut [f32]) + Sync) {
    let d = d.max(1);
    let rows = out.len() / d;
    let nth = threads().min(rows).max(1);
    if nth == 1 || out.len() < 16384 {
        for (r, row) in out.chunks_mut(d).enumerate() { f(r, row); }
        return;
    }
    let parts = if *OVERSPLIT_OFF.get_or_init(|| std::env::var_os("RTRANSLATOR_NO_OVERSPLIT").is_some()) { nth } else { (4 * nth).min(rows) };
    let per = (rows + parts - 1) / parts;
    chunks(out, per * d, nth, |ci, chunk| { for (j, row) in chunk.chunks_mut(d).enumerate() { f(ci * per + j, row); } });
}

static OVERSPLIT_OFF: std::sync::OnceLock<bool> = std::sync::OnceLock::new();

#[derive(Clone, Copy)]
pub(crate) struct SendPtr<T>(pub *mut T);
// SAFETY: only a way to hand a pointer to the pool's tasks; each use states why its tasks touch disjoint parts of a
// buffer that outlives the call (pool::run returns after every task has ended)
unsafe impl<T> Send for SendPtr<T> {}
unsafe impl<T> Sync for SendPtr<T> {}

/// Runs f(chunk index, chunk) on `len`-long chunks of `out` (the last may be shorter) over `nth` threads of
/// the resident pool. Each chunk is written by one task only.
pub fn chunks<T: Send>(out: &mut [T], len: usize, nth: usize, f: impl Fn(usize, &mut [T]) + Sync) {
    let len = len.max(1);
    let total = out.len();
    let n = (total + len - 1) / len;
    let p = &SendPtr(out.as_mut_ptr());
    super::pool::run(n, nth, &|i| {
        let a = i * len;
        let b = (a + len).min(total);
        // SAFETY: a..b is inside `out` (b <= total), chunk i is this task's only, and `out` is borrowed mutably for
        // the whole call
        let c = unsafe { std::slice::from_raw_parts_mut(p.0.add(a), b - a) };
        f(i, c);
    });
}

/// Element-wise map in parallel (each element computed alone).
pub fn map(x: &[f32], f: impl Fn(f32) -> f32 + Sync) -> Vec<f32> {
    map_from(x, f)
}

/// Element-wise map from one type into another in parallel (each element computed alone): the output is written
/// once, without first copying the input into it.
pub fn map_from<A: Copy + Sync, B: Copy + Default + Send>(x: &[A], f: impl Fn(A) -> B + Sync) -> Vec<B> {
    let mut out = vec![B::default(); x.len()];
    if threads() == 1 || x.len() < 16384 {
        for (o, &v) in out.iter_mut().zip(x) { *o = f(v); }
        return out;
    }
    let nth = threads();
    let per = x.len().div_ceil(4 * nth).max(4096);
    chunks(&mut out, per, nth, |ci, c| { for (o, &v) in c.iter_mut().zip(&x[ci * per..]) { *o = f(v); } });
    out
}


/// Cores whose `cpu_capacity` (Linux EAS, read from /sys) is at least half of the fastest core's. The Pixel 10 Pro XL's
/// Tensor G5 has 1 big + 5 mid + 2 little cores: an operator split in equal parts over all 8 waits for the two little
/// ones, so only the 6 capable cores count. None if the kernel does not publish capacities (e.g. a PC).
fn capable_cores(capacities: &[u32]) -> Option<usize> {
    let max = *capacities.iter().max()?;
    if max == 0 { return None; }
    Some(capacities.iter().filter(|&&c| 2 * c >= max).count())
}

fn read_capacities() -> Vec<u32> {
    (0..64).map_while(|i| std::fs::read_to_string(format!("/sys/devices/system/cpu/cpu{i}/cpu_capacity")).ok())
        .filter_map(|s| s.trim().parse().ok()).collect()
}

/// Default thread count: the capable cores minus one (left for audio capture and the UI), at least 1;
/// without capacities, the available cores (at most 8).
fn default_threads() -> usize {
    match capable_cores(&read_capacities()) {
        Some(n) => n.saturating_sub(1).max(1),
        None => crate::onnx::pool::cpu_count().min(8),
    }
}
#[cfg(test)]
mod tests {
    #[test]
    fn serial_restored_after_panic() {
        let before = super::threads();
        let r = std::panic::catch_unwind(|| super::serial(|| panic!("x")));
        assert!(r.is_err());
        assert_eq!(super::threads(), before, "a panic inside serial() left the thread serial");
    }

    #[test]
    fn capable_cores_skip_little_ones() {
        // Tensor G5 shape: 2 little, 5 mid, 1 big (capacities as EAS publishes them, made up for the test)
        assert_eq!(super::capable_cores(&[260, 260, 870, 870, 870, 870, 870, 1024]), Some(6));
        assert_eq!(super::capable_cores(&[1024; 4]), Some(4));   // symmetric CPU: all count
        assert_eq!(super::capable_cores(&[]), None);
        assert_eq!(super::capable_cores(&[0, 0]), None);
    }

    #[test]
    fn pool_runs_each_index_once() {
        for round in 0..200 {
            let mut v = vec![0u32; 1000 + round];
            super::chunks(&mut v, 37, 6, |ci, c| { for (j, x) in c.iter_mut().enumerate() { *x += (ci * 37 + j) as u32 + 1; } });
            assert!(v.iter().enumerate().all(|(i, &x)| x == i as u32 + 1));
        }
    }

    #[test]
    fn busy_pool_fallback_keeps_the_thread_limit() {
        use std::collections::HashSet;
        use std::sync::{Arc, Mutex, Barrier};
        // thread A holds the pool with slow tasks; thread B then runs 1000 tasks with a limit of 3
        let start = Arc::new(Barrier::new(2));
        let s2 = start.clone();
        let a = std::thread::spawn(move || {
            super::super::pool::run(4, 4, &|i| { if i == 0 { s2.wait(); } std::thread::sleep(std::time::Duration::from_millis(300)); });
        });
        start.wait();
        let ids = Mutex::new(HashSet::new());
        let hits = std::sync::atomic::AtomicUsize::new(0);
        super::super::pool::run(1000, 3, &|_| {
            ids.lock().unwrap().insert(std::thread::current().id());
            hits.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        });
        a.join().unwrap();
        assert_eq!(hits.load(std::sync::atomic::Ordering::Relaxed), 1000);
        assert!(ids.lock().unwrap().len() <= 3, "{} threads for a limit of 3", ids.lock().unwrap().len());
    }

    #[test]
    fn pool_panic_propagates_and_recovers() {
        let r = std::panic::catch_unwind(|| super::super::pool::run(8, 4, &|i| if i == 5 { panic!("t") }));
        assert!(r.is_err());
        let mut v = vec![0u8; 64];
        super::chunks(&mut v, 8, 4, |_, c| c.fill(1));
        assert!(v.iter().all(|&x| x == 1));
    }
}

/// Splits 0..len into ranges of >= `min_chunk` run on the pool: `f(lo, hi)` per range (element-wise work whose
/// result does not depend on the split: quantization, packing).
pub fn for_ranges(len: usize, min_chunk: usize, f: &(dyn Fn(usize, usize) + Sync)) {
    let t = threads().min(len / min_chunk.max(1)).max(1);
    if t <= 1 { f(0, len); return; }
    let parts = 4 * t;
    let chunk = len.div_ceil(parts);
    super::pool::run(len.div_ceil(chunk), t, &|i| serial(|| f(i * chunk, ((i + 1) * chunk).min(len))));
}
