//! Work splitting for the interpreter's heavy kernels. Each output element is
//! computed by exactly one thread with the same arithmetic as the serial
//! code, so results do not depend on the thread count.

static OVERRIDE: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(0);

/// Sets the worker thread count (the Java ThreadingOptions' global intra-op count); 0 = default.
/// Bounded by the cores (at most 2x, and 64): a larger value from Java would only add contending threads.
pub fn set_threads(n: usize) {
    let cores = std::thread::available_parallelism().map_or(8, |c| c.get());
    OVERRIDE.store(n.min(2 * cores).min(64), std::sync::atomic::Ordering::Relaxed);
}

thread_local! { static INNER: std::cell::Cell<bool> = const { std::cell::Cell::new(false) }; }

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
    let o = OVERRIDE.load(std::sync::atomic::Ordering::Relaxed);
    if o > 0 { return o; }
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
    let t = threads().min((m * n / 4096).max(1)).min(n.max(1));
    let chunk = ((n + t - 1) / t + 15) / 16 * 16;
    let ranges: Vec<(usize, usize)> = (0..n).step_by(chunk.max(1)).map(|j0| (j0, (j0 + chunk).min(n))).collect();
    let mut bufs: Vec<Vec<f32>> = ranges.iter().map(|&(a, b)| vec![0.0; m * (b - a)]).collect();
    if ranges.len() <= 1 {
        if let Some(&(a, b)) = ranges.first() {
            f(a, b, &mut bufs[0]);
        }
    } else {
        std::thread::scope(|s| {
            for (&(a, b), buf) in ranges.iter().zip(bufs.iter_mut()) {
                let f = &f;
                s.spawn(move || f(a, b, buf));
            }
        });
    }
    for (&(a, b), buf) in ranges.iter().zip(&bufs) {
        let w = b - a;
        for i in 0..m {
            out[i * n + a..i * n + b].copy_from_slice(&buf[i * w..(i + 1) * w]);
        }
    }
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
    let per = (rows + nth - 1) / nth;
    std::thread::scope(|s| {
        for (ci, chunk) in out.chunks_mut(per * d).enumerate() {
            let f = &f;
            s.spawn(move || { for (j, row) in chunk.chunks_mut(d).enumerate() { f(ci * per + j, row); } });
        }
    });
}

/// Element-wise map in parallel (each element computed alone).
pub fn map(x: &[f32], f: impl Fn(f32) -> f32 + Sync) -> Vec<f32> {
    let mut out = x.to_vec();
    for_rows(&mut out, 4096, |_, row| { for v in row.iter_mut() { *v = f(*v); } });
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
        None => std::thread::available_parallelism().map_or(1, |n| n.get()).min(8),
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
}
