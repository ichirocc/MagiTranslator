//! Setting rustMic (trial, off by default): the microphone read by AAudio in Rust instead of Java's AudioRecord.
//!
//! The first step of moving the phone's sound path into Rust (plan of 2026-12-28): AAudio calls [`data_callback`] on its
//! own real-time thread with each block it recorded; the block goes into a lock-free ring of one writer and one reader
//! ([`Ring`]), and the recorder's thread takes the sound out in the sizes it asks for ([`Shared::read_blocking`]), as it
//! did with `AudioRecord.read(..., READ_BLOCKING)`. Nothing in the callback takes a lock, allocates or logs, so a slow
//! reader can only lose the oldest sound it did not take (counted in `dropped`), never make the recording skip.
//!
//! Mono, 32-bit float, 16 kHz (AAudio converts when the device records at another rate). The input preset is the
//! caller's: GENERIC is Java's MIC, VOICE_RECOGNITION the same as before, UNPROCESSED without any processing by the
//! device (to be measured for soft voices before it is used, 2026-12-28).

use std::cell::UnsafeCell;
use std::sync::atomic::{AtomicBool, AtomicI32, AtomicU64, AtomicUsize, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant};

/// AAudio's input presets (aaudio/AAudio.h).
pub const PRESET_GENERIC: i32 = 1;
pub const PRESET_VOICE_RECOGNITION: i32 = 6;
pub const PRESET_UNPROCESSED: i32 = 9;

/// About 4 s at 16 kHz: the reader takes 0.1 s at a time, so only a reader stopped for seconds loses sound.
const RING_SIZE: usize = 1 << 16;
/// How long the reader sleeps when the ring has less than it asked for (AAudio delivers every few ms).
const WAIT: Duration = Duration::from_millis(2);
/// What `read_blocking` gives when no sound came within its timeout (AAUDIO_ERROR_TIMEOUT).
pub const TIMED_OUT: i32 = -885;

/// A ring of samples for exactly one writer and one reader, without locks. `head` is moved only by the writer, `tail`
/// only by the reader; each publishes its move with Release and reads the other's with Acquire.
pub struct Ring {
    buf: Box<[UnsafeCell<f32>]>,
    mask: usize,
    head: AtomicUsize,
    tail: AtomicUsize,
    dropped: AtomicU64,
}

// SAFETY: one writer and one reader at a time (the AAudio callback and the recorder's thread): a slot is written only while it
// is free and read only after its write was published, so no slot is touched by both at once.
unsafe impl Sync for Ring {}

impl Ring {
    /// A ring of `size` samples (a power of two).
    pub fn new(size: usize) -> Ring {
        assert!(size.is_power_of_two());
        Ring { buf: (0..size).map(|_| UnsafeCell::new(0.0)).collect(), mask: size - 1, head: AtomicUsize::new(0), tail: AtomicUsize::new(0), dropped: AtomicU64::new(0) }
    }

    /// Writer only. Adds what fits and counts the rest as dropped; returns how many went in.
    pub fn push(&self, x: &[f32]) -> usize {
        let h = self.head.load(Ordering::Relaxed);
        let t = self.tail.load(Ordering::Acquire);
        let n = x.len().min(self.buf.len() - h.wrapping_sub(t));
        for (i, &v) in x[..n].iter().enumerate() {
            // SAFETY: this slot is free (h - t < size) and only this one writer writes; the store of `head` below publishes it
            unsafe { *self.buf[h.wrapping_add(i) & self.mask].get() = v; }
        }
        self.head.store(h.wrapping_add(n), Ordering::Release);
        if n < x.len() { self.dropped.fetch_add((x.len() - n) as u64, Ordering::Relaxed); }
        n
    }

    /// Reader only. Takes up to `out.len()` samples in order; returns how many.
    pub fn pop(&self, out: &mut [f32]) -> usize {
        let t = self.tail.load(Ordering::Relaxed);
        let h = self.head.load(Ordering::Acquire);
        let n = out.len().min(h.wrapping_sub(t));
        for (i, o) in out[..n].iter_mut().enumerate() {
            // SAFETY: this slot was published (t < h, loaded with Acquire) and is not written again before `tail` moves past it
            *o = unsafe { *self.buf[t.wrapping_add(i) & self.mask].get() };
        }
        self.tail.store(t.wrapping_add(n), Ordering::Release);
        n
    }

    pub fn dropped(&self) -> u64 { self.dropped.load(Ordering::Relaxed) }
}

/// What the AAudio callback and the reader share.
pub struct Shared {
    pub ring: Ring,
    /// set by `stop`: the reader returns what it has
    pub stopped: AtomicBool,
    /// AAudio's error code from its error callback (0: none), e.g. the device was disconnected
    pub error: AtomicI32,
    pub frames: AtomicU64,
}

impl Shared {
    pub fn new() -> Shared {
        Shared { ring: Ring::new(RING_SIZE), stopped: AtomicBool::new(false), error: AtomicI32::new(0), frames: AtomicU64::new(0) }
    }

    /// Fills `out` like `AudioRecord.read(..., READ_BLOCKING)`: returns `out.len()`, or fewer once stopped (0 when
    /// nothing was left), a negative AAudio error when the stream failed, or what came within `timeout`; nothing at all
    /// within `timeout` is [`TIMED_OUT`] (AAudio delivers every few ms: such a stream is dead, and the recorder opens a
    /// new one at its next start instead of waiting for ever).
    pub fn read_blocking(&self, out: &mut [f32], timeout: Duration) -> i32 {
        let start = Instant::now();
        let mut got = 0;
        loop {
            got += self.ring.pop(&mut out[got..]);
            if got == out.len() { return got as i32; }
            let e = self.error.load(Ordering::Acquire);
            if e != 0 { return if got > 0 { got as i32 } else { e.min(-1) }; }
            if self.stopped.load(Ordering::Acquire) { return got as i32; }
            if start.elapsed() >= timeout { return if got > 0 { got as i32 } else { TIMED_OUT }; }
            std::thread::sleep(WAIT);
        }
    }
}

impl Default for Shared {
    fn default() -> Self { Shared::new() }
}

#[cfg(any(target_os = "android", aaudio_check))]
mod aaudio {
    use std::ffi::c_void;

    pub type Builder = c_void;
    pub type Stream = c_void;
    pub type DataCallback = extern "C" fn(*mut Stream, *mut c_void, *mut c_void, i32) -> i32;
    pub type ErrorCallback = extern "C" fn(*mut Stream, *mut c_void, i32);

    pub const DIRECTION_INPUT: i32 = 1;
    pub const FORMAT_PCM_FLOAT: i32 = 2;
    pub const SHARING_SHARED: i32 = 1;
    pub const PERFORMANCE_LOW_LATENCY: i32 = 12;
    pub const CALLBACK_CONTINUE: i32 = 0;

    #[cfg_attr(target_os = "android", link(name = "aaudio"))]
    extern "C" {
        pub fn AAudio_createStreamBuilder(builder: *mut *mut Builder) -> i32;
        pub fn AAudioStreamBuilder_setDirection(b: *mut Builder, direction: i32);
        pub fn AAudioStreamBuilder_setSampleRate(b: *mut Builder, rate: i32);
        pub fn AAudioStreamBuilder_setChannelCount(b: *mut Builder, channels: i32);
        pub fn AAudioStreamBuilder_setFormat(b: *mut Builder, format: i32);
        pub fn AAudioStreamBuilder_setSharingMode(b: *mut Builder, mode: i32);
        pub fn AAudioStreamBuilder_setPerformanceMode(b: *mut Builder, mode: i32);
        pub fn AAudioStreamBuilder_setInputPreset(b: *mut Builder, preset: i32);
        pub fn AAudioStreamBuilder_setDataCallback(b: *mut Builder, cb: DataCallback, user: *mut c_void);
        pub fn AAudioStreamBuilder_setErrorCallback(b: *mut Builder, cb: ErrorCallback, user: *mut c_void);
        pub fn AAudioStreamBuilder_openStream(b: *mut Builder, stream: *mut *mut Stream) -> i32;
        pub fn AAudioStreamBuilder_delete(b: *mut Builder) -> i32;
        pub fn AAudioStream_requestStart(s: *mut Stream) -> i32;
        pub fn AAudioStream_requestStop(s: *mut Stream) -> i32;
        pub fn AAudioStream_close(s: *mut Stream) -> i32;
        pub fn AAudioStream_getSampleRate(s: *mut Stream) -> i32;
        pub fn AAudioStream_getChannelCount(s: *mut Stream) -> i32;
        pub fn AAudioStream_getFormat(s: *mut Stream) -> i32;
        pub fn AAudioStream_getInputPreset(s: *mut Stream) -> i32;
        pub fn AAudioStream_getPerformanceMode(s: *mut Stream) -> i32;
        pub fn AAudioStream_getXRunCount(s: *mut Stream) -> i32;
    }
}

#[cfg(any(target_os = "android", aaudio_check))]
extern "C" fn data_callback(_: *mut std::ffi::c_void, user: *mut std::ffi::c_void, data: *mut std::ffi::c_void, frames: i32) -> i32 {
    // SAFETY: user is the Shared kept alive by the Mic that owns the stream, which closes it before letting it go
    let shared = unsafe { &*(user as *const Shared) };
    // SAFETY: data holds `frames` mono floats for the length of this call
    let x = unsafe { std::slice::from_raw_parts(data as *const f32, frames.max(0) as usize) };
    shared.ring.push(x);
    shared.frames.fetch_add(x.len() as u64, Ordering::Relaxed);
    aaudio::CALLBACK_CONTINUE
}

#[cfg(any(target_os = "android", aaudio_check))]
extern "C" fn error_callback(_: *mut std::ffi::c_void, user: *mut std::ffi::c_void, error: i32) {
    // AAudio forbids stopping or closing the stream here: the reader sees the error and the recorder opens a new one
    // SAFETY: as in data_callback
    let shared = unsafe { &*(user as *const Shared) };
    shared.error.store(error.min(-1), Ordering::Release);
}

/// An open AAudio input stream and the ring it writes into.
pub struct Mic {
    pub shared: Arc<Shared>,
    #[cfg(any(target_os = "android", aaudio_check))]
    stream: *mut std::ffi::c_void,
    pub describe: String,
}

// SAFETY: the stream pointer is used only by open, stop and drop, which the handle registry serialises with the reader's Arc;
// AAudio's stream calls are thread-safe apart from the callbacks, which do not touch it.
unsafe impl Send for Mic {}
// SAFETY: as above
unsafe impl Sync for Mic {}

impl Mic {
    /// Opens and starts a mono float stream of `rate` Hz with the input `preset`.
    #[cfg(any(target_os = "android", aaudio_check))]
    pub fn open(rate: i32, preset: i32) -> Result<Mic, String> {
        use aaudio::*;
        let shared = Arc::new(Shared::new());
        let user = Arc::as_ptr(&shared) as *mut std::ffi::c_void;
        // SAFETY: the builder and the stream are used only after their calls gave them without an error; `user` stays valid, as
        // `shared` goes into the Mic, which closes the stream first
        unsafe {
            let mut b = std::ptr::null_mut();
            let r = AAudio_createStreamBuilder(&mut b);
            if r != 0 || b.is_null() { return Err(format!("createStreamBuilder {r}")); }
            AAudioStreamBuilder_setDirection(b, DIRECTION_INPUT);
            AAudioStreamBuilder_setSampleRate(b, rate);
            AAudioStreamBuilder_setChannelCount(b, 1);
            AAudioStreamBuilder_setFormat(b, FORMAT_PCM_FLOAT);
            AAudioStreamBuilder_setSharingMode(b, SHARING_SHARED);
            AAudioStreamBuilder_setPerformanceMode(b, PERFORMANCE_LOW_LATENCY);
            AAudioStreamBuilder_setInputPreset(b, preset);
            AAudioStreamBuilder_setDataCallback(b, data_callback, user);
            AAudioStreamBuilder_setErrorCallback(b, error_callback, user);
            let mut s = std::ptr::null_mut();
            let r = AAudioStreamBuilder_openStream(b, &mut s);
            AAudioStreamBuilder_delete(b);
            if r != 0 || s.is_null() { return Err(format!("openStream {r}")); }
            let (got_rate, ch, fmt) = (AAudioStream_getSampleRate(s), AAudioStream_getChannelCount(s), AAudioStream_getFormat(s));
            if got_rate != rate || ch != 1 || fmt != FORMAT_PCM_FLOAT {
                AAudioStream_close(s);
                return Err(format!("stream is {got_rate} Hz, {ch} channels, format {fmt}"));
            }
            let describe = format!("AAudio {got_rate} Hz, preset {} (asked {preset}), performance mode {}", AAudioStream_getInputPreset(s), AAudioStream_getPerformanceMode(s));
            let r = AAudioStream_requestStart(s);
            if r != 0 { AAudioStream_close(s); return Err(format!("requestStart {r}")); }
            Ok(Mic { shared, stream: s, describe })
        }
    }

    #[cfg(not(any(target_os = "android", aaudio_check)))]
    pub fn open(_rate: i32, _preset: i32) -> Result<Mic, String> { Err("AAudio is only on Android".into()) }

    /// Stops the recording; the reader then returns what is left.
    pub fn stop(&self) {
        self.shared.stopped.store(true, Ordering::Release);
        #[cfg(any(target_os = "android", aaudio_check))]
        // SAFETY: the stream is open until drop
        unsafe { aaudio::AAudioStream_requestStop(self.stream); }
    }

    /// Frames recorded, lost by a slow reader, and AAudio's own over-runs.
    pub fn stats(&self) -> String {
        #[cfg(any(target_os = "android", aaudio_check))]
        // SAFETY: the stream is open until drop
        let xruns = unsafe { aaudio::AAudioStream_getXRunCount(self.stream) };
        #[cfg(not(any(target_os = "android", aaudio_check)))]
        let xruns = 0;
        format!("{}; {} frames, {} dropped, {} xruns", self.describe, self.shared.frames.load(Ordering::Relaxed), self.shared.ring.dropped(), xruns)
    }
}

impl Drop for Mic {
    fn drop(&mut self) {
        // SAFETY: nobody else holds the Mic now; close waits for a running callback to end, so `shared` (still held here) outlives every callback
        #[cfg(any(target_os = "android", aaudio_check))]
        unsafe {
            aaudio::AAudioStream_requestStop(self.stream);
            aaudio::AAudioStream_close(self.stream);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn samples_come_out_in_order_across_the_end_of_the_ring() {
        let r = Ring::new(8);
        let mut out = [0f32; 5];
        for round in 0..10 {
            let x: Vec<f32> = (0..5).map(|i| (round * 5 + i) as f32).collect();
            assert_eq!(r.push(&x), 5);
            assert_eq!(r.pop(&mut out), 5);
            assert_eq!(out.to_vec(), x);
        }
        assert_eq!(r.dropped(), 0);
    }

    #[test]
    fn a_full_ring_keeps_the_older_sound_and_counts_what_it_lost() {
        let r = Ring::new(8);
        assert_eq!(r.push(&[1.0; 6]), 6);
        assert_eq!(r.push(&[2.0; 6]), 2);
        assert_eq!(r.dropped(), 4);
        let mut out = [0f32; 16];
        assert_eq!(r.pop(&mut out), 8);
        assert_eq!(&out[..8], &[1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 2.0, 2.0]);
        assert_eq!(r.pop(&mut out), 0);
    }

    #[test]
    fn a_writer_and_a_reader_on_two_threads_lose_nothing() {
        let s = Arc::new(Shared::new());
        let w = s.clone();
        let total = 1_000_000usize;
        let writer = std::thread::spawn(move || {
            let mut next = 0usize;
            while next < total {
                let block: Vec<f32> = (next..(next + 192).min(total)).map(|v| (v % 1_000_003) as f32).collect();
                let mut done = 0;
                while done < block.len() { done += w.ring.push(&block[done..]); }
                next += block.len();
            }
            w.stopped.store(true, Ordering::Release);
        });
        let mut seen = 0usize;
        let mut buf = vec![0f32; 1600];
        loop {
            let n = s.read_blocking(&mut buf, Duration::from_secs(5));
            for &v in &buf[..n as usize] { assert_eq!(v, (seen % 1_000_003) as f32); seen += 1; }
            if n == 0 { break; }
        }
        writer.join().unwrap();
        // the writer here tries again with what did not fit (AAudio's callback does not), so only the order is checked
        assert_eq!(seen, total);
    }

    #[test]
    fn a_failed_stream_ends_the_read_with_its_error() {
        let s = Shared::new();
        s.ring.push(&[0.5; 10]);
        s.error.store(-899, Ordering::Release);
        let mut buf = [0f32; 100];
        assert_eq!(s.read_blocking(&mut buf, Duration::from_secs(1)), 10);
        assert_eq!(s.read_blocking(&mut buf, Duration::from_secs(1)), -899);
    }

    #[test]
    fn a_silent_stream_does_not_hold_the_reader() {
        let s = Shared::new();
        let mut buf = [0f32; 100];
        let t = Instant::now();
        assert_eq!(s.read_blocking(&mut buf, Duration::from_millis(30)), TIMED_OUT);
        s.ring.push(&[0.1; 40]);
        assert_eq!(s.read_blocking(&mut buf, Duration::from_millis(30)), 40);
        s.stopped.store(true, Ordering::Release);
        assert_eq!(s.read_blocking(&mut buf, Duration::from_millis(30)), 0);
        assert!(t.elapsed() < Duration::from_millis(500));
    }

    #[test]
    fn without_android_the_mic_does_not_open() {
        #[cfg(not(any(target_os = "android", aaudio_check)))]
        assert!(Mic::open(16000, PRESET_GENERIC).is_err());
    }
}
