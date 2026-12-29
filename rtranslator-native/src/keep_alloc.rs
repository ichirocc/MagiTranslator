//! The library's allocator: large blocks are kept when freed and handed out again instead of going back to the system.
//!
//! The operators of a model write their outputs into new memory at every step. Android gives a large freed block back to
//! the kernel, and the next one arrives page by page, each page a fault: on a Pixel 10 (12-28, examples/scale_bench)
//! writing 1 MB blocks went 15 times slower into new memory than into kept memory (5 against 77 GB/s on one thread), and
//! more threads did not help, as the faults of one process wait for each other.
//!
//! Blocks of MIN to MAX bytes are rounded up to a size class (at most a quarter more) and kept in one list per class,
//! up to LIMIT bytes in all; everything else goes straight to the system. The kept memory is given back by `trim`.

use std::alloc::{GlobalAlloc, Layout, System};
use std::ptr::null_mut;
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::Mutex;

/// below this the system's allocator keeps blocks itself
const MIN: usize = 32 << 10;
const MAX: usize = 32 << 20;
/// most memory kept while nobody uses it
const LIMIT: usize = 96 << 20;
const ALIGN: usize = 64;
/// four classes per doubling, MIN to MAX
const CLASSES: usize = 4 * (MAX.ilog2() - MIN.ilog2()) as usize + 1;

/// a freed block's first word points to the next free block of its class
struct Free(*mut u8);
// SAFETY: the pointer is a block nobody else holds (it was freed); it is read and written only under its list's lock
unsafe impl Send for Free {}

pub struct KeepAlloc { lists: [Mutex<Free>; CLASSES], kept: AtomicUsize, on: AtomicBool }

/// The class of a size and the bytes of its blocks; None: not kept.
fn class(size: usize, align: usize) -> Option<(usize, usize)> {
    if !(MIN..=MAX).contains(&size) || align > ALIGN { return None; }
    let low = size.ilog2();
    let step = (1usize << low) / 4;
    let above = (size - (1 << low)).div_ceil(step);   // 4: the next power of two, whose own class it is
    Some((4 * (low - MIN.ilog2()) as usize + above, (1 << low) + above * step))
}

// SAFETY: `bytes` is a class size (MIN..=MAX, far below isize::MAX) and ALIGN is a power of two
fn layout(bytes: usize) -> Layout { unsafe { Layout::from_size_align_unchecked(bytes, ALIGN) } }

impl KeepAlloc {
    pub const fn new() -> KeepAlloc {
        KeepAlloc { lists: [const { Mutex::new(Free(null_mut())) }; CLASSES], kept: AtomicUsize::new(0), on: AtomicBool::new(true) }
    }

    fn take(&self, c: usize, bytes: usize) -> *mut u8 {
        let mut l = self.lists[c].lock().unwrap_or_else(|e| e.into_inner());
        let p = l.0;
        if !p.is_null() {
            // SAFETY: a block on the list is at least MIN bytes, aligned to ALIGN, and `dealloc` wrote the next block's
            // address into its first word under this lock
            l.0 = unsafe { *(p as *mut *mut u8) };
            self.kept.fetch_sub(bytes, Ordering::Relaxed);
        }
        p
    }

    /// An allocator that keeps nothing (the system's own behaviour), for the sanitizer builds: a kept block is
    /// still "allocated" to them, so a use after free would go unseen.
    pub const fn off() -> KeepAlloc {
        KeepAlloc { lists: [const { Mutex::new(Free(null_mut())) }; CLASSES], kept: AtomicUsize::new(0), on: AtomicBool::new(false) }
    }

    /// Bytes kept now.
    pub fn kept(&self) -> usize { self.kept.load(Ordering::Relaxed) }

    /// Off: freed blocks go to the system as without this allocator (to compare the two).
    pub fn set_on(&self, on: bool) {
        self.on.store(on, Ordering::Relaxed);
        if !on { self.trim(); }
    }

    /// Gives every kept block back to the system.
    pub fn trim(&self) {
        let mut size = MIN;
        for c in 0..CLASSES {
            let (_, bytes) = class(size, 1).expect("a class");
            loop {
                let p = self.take(c, bytes);
                if p.is_null() { break; }
                // SAFETY: every block of a class came from System with layout(bytes) of that class (alloc, alloc_zeroed)
                unsafe { System.dealloc(p, layout(bytes)); }
            }
            size = bytes + 1;
        }
    }
}

impl Default for KeepAlloc { fn default() -> Self { Self::new() } }

// SAFETY: a block of a kept class is always taken from and given to System with layout(bytes) of its class, whatever
// the caller's layout (same class <=> same block size, align <= ALIGN); other blocks pass through with their own layout.
// A block is on a list only between its dealloc and the alloc that takes it off, so nobody else reads or writes it.
unsafe impl GlobalAlloc for KeepAlloc {
    unsafe fn alloc(&self, l: Layout) -> *mut u8 {
        let Some((c, bytes)) = class(l.size(), l.align()) else { return System.alloc(l) };
        let p = self.take(c, bytes);
        if p.is_null() { System.alloc(layout(bytes)) } else { p }
    }

    unsafe fn alloc_zeroed(&self, l: Layout) -> *mut u8 {
        let Some((c, bytes)) = class(l.size(), l.align()) else { return System.alloc_zeroed(l) };
        let p = self.take(c, bytes);
        if p.is_null() { return System.alloc_zeroed(layout(bytes)); }
        p.write_bytes(0, l.size());
        p
    }

    unsafe fn dealloc(&self, p: *mut u8, l: Layout) {
        let Some((c, bytes)) = class(l.size(), l.align()) else { return System.dealloc(p, l) };
        // `on` read once: read twice, a `set_on` in between left `kept` counted up forever or wrapped it below zero
        let on = self.on.load(Ordering::Relaxed);
        if !on || self.kept.fetch_add(bytes, Ordering::Relaxed) + bytes > LIMIT {
            if on { self.kept.fetch_sub(bytes, Ordering::Relaxed); }
            return System.dealloc(p, layout(bytes));
        }
        let mut list = self.lists[c].lock().unwrap_or_else(|e| e.into_inner());
        *(p as *mut *mut u8) = list.0;
        list.0 = p;
    }

    unsafe fn realloc(&self, p: *mut u8, l: Layout, size: usize) -> *mut u8 {
        let new = Layout::from_size_align_unchecked(size, l.align());
        match (class(l.size(), l.align()), class(size, l.align())) {
            (None, None) => return System.realloc(p, l, size),
            (Some(a), Some(b)) if a == b => return p,
            _ => {}
        }
        let q = self.alloc(new);
        if !q.is_null() {
            std::ptr::copy_nonoverlapping(p, q, l.size().min(size));
            self.dealloc(p, l);
        }
        q
    }
}

/// Asks the system's allocator to give freed memory back now (it keeps some for the next request). false: not known here.
pub fn purge() -> bool {
    #[cfg(target_os = "android")]
    {
        extern "C" { fn mallopt(param: i32, value: i32) -> i32; }
        const M_PURGE: i32 = -101;       // Android 9
        const M_PURGE_ALL: i32 = -104;   // Android 14: also what M_PURGE leaves for speed
        return unsafe { mallopt(M_PURGE_ALL, 0) == 1 || mallopt(M_PURGE, 0) == 1 };
    }
    #[cfg(all(target_os = "linux", target_env = "gnu"))]
    {
        extern "C" { fn malloc_trim(pad: usize) -> i32; }
        return unsafe { malloc_trim(0) == 1 };
    }
    #[allow(unreachable_code)]
    false
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn classes_hold_their_sizes_and_waste_a_quarter_at_most() {
        let mut last = (0, 0);
        for size in (MIN..=MAX).step_by(4093).chain([MIN, MAX, MIN + 1, 1 << 20, (1 << 20) + 1]) {
            let (c, bytes) = class(size, 8).unwrap();
            assert!(c < CLASSES && bytes >= size && bytes <= size + size / 4, "{size}: {c} {bytes}");
            assert_eq!(class(bytes, 8), Some((c, bytes)), "a block's size is of its own class");
            if size > last.0 { assert!(c >= last.1); last = (size, c); }
        }
        assert_eq!(class(MAX, 8).unwrap().0, CLASSES - 1);
        assert_eq!((class(MIN - 1, 8), class(MAX + 1, 8), class(MIN, 4096)), (None, None, None));
    }

    #[test]
    fn a_freed_block_comes_back_zeroed_when_asked_and_trim_empties() {
        let k = KeepAlloc::new();
        let l = Layout::from_size_align(100_000, 8).unwrap();
        unsafe {
            let p = k.alloc(l);
            p.write_bytes(7, 100_000);
            k.dealloc(p, l);
            assert!(k.kept() >= 100_000);
            let q = k.alloc_zeroed(l);
            assert_eq!((q, k.kept()), (p, 0), "the same block");
            assert!(std::slice::from_raw_parts(q, 100_000).iter().all(|&b| b == 0));
            q.write_bytes(9, 100_000);
            let r = k.realloc(q, l, 5_000_000);
            assert!(std::slice::from_raw_parts(r, 100_000).iter().all(|&b| b == 9));
            let small = k.realloc(r, Layout::from_size_align(5_000_000, 8).unwrap(), 50);
            assert!(std::slice::from_raw_parts(small, 50).iter().all(|&b| b == 9));
            k.dealloc(small, Layout::from_size_align(50, 8).unwrap());
        }
        assert!(k.kept() > 5_000_000);
        k.trim();
        assert_eq!(k.kept(), 0);
    }

    #[test]
    fn many_threads_never_share_a_block_and_the_limit_holds() {
        let k = KeepAlloc::new();
        std::thread::scope(|s| {
            for t in 1..=8u8 {
                let k = &k;
                s.spawn(move || {
                    let mut held: Vec<(*mut u8, Layout, u8)> = vec![];
                    let mut x = t as usize * 7919;
                    for i in 0..3000usize {
                        x = x.wrapping_mul(6364136223846793005).wrapping_add(1);
                        if held.len() > 6 || (x >> 40) % 3 == 0 {
                            if let Some((p, l, v)) = held.pop() {
                                unsafe {
                                    for at in [0, l.size() / 2, l.size() - 1] { assert_eq!(*p.add(at), v, "written by another thread"); }
                                    k.dealloc(p, l);
                                }
                            }
                            continue;
                        }
                        let l = Layout::from_size_align(1000 + (x >> 33) % 2_000_000, 8).unwrap();
                        let v = t.wrapping_mul(31).wrapping_add(i as u8);
                        unsafe {
                            let p = k.alloc(l);
                            for at in [0, l.size() / 2, l.size() - 1] { *p.add(at) = v; }
                            held.push((p, l, v));
                        }
                    }
                    for (p, l, _) in held { unsafe { k.dealloc(p, l) } }
                });
            }
        });
        assert!(k.kept() <= LIMIT);
        k.trim();
        assert_eq!(k.kept(), 0);
    }
}
