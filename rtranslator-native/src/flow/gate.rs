//! Whether a block of sound is loud enough to be near speech: the same numbers as `NoiseGate` and `GateRelief` (Java),
//! where the reasons and the measurements are written.

pub const WINDOW_BLOCKS: usize = 190;
const MIN_BACKGROUND: f64 = 60.0;
const MAX_BACKGROUND: f64 = 3000.0;
const MIN_BLOCKS: usize = 30;
const MIN_NOT_NEAR: usize = 10;
const STEADY_MARGIN: f64 = 1.2;
const STEADY_MIN_RATIO: f64 = 1.3;
const STEADY_MIN_BACKGROUND: f64 = 300.0;

const RELIEF_READS: usize = 78;
const MIN_FAR_VOICE: usize = 16;
const FAR_TO_NEAR: usize = 3;
const MIN_OTHER: usize = 8;
const OTHER_SHARE: f64 = 0.7;

/// the last `N` values
struct Ring<T, const N: usize> { v: [T; N], count: usize, next: usize }

impl<T: Copy + Default, const N: usize> Ring<T, N> {
    fn new() -> Self { Ring { v: [T::default(); N], count: 0, next: 0 } }

    fn add(&mut self, x: T) {
        self.v[self.next] = x;
        self.next = (self.next + 1) % N;
        self.count = (self.count + 1).min(N);
    }

    fn values(&self) -> &[T] { &self.v[..self.count] }
}

/// the value at `at` of the sorted values
fn nth(values: &mut [f64], at: usize) -> f64 { *values.select_nth_unstable_by(at, f64::total_cmp).1 }

fn percentile(w: &Ring<f64, WINDOW_BLOCKS>, pct: usize) -> f64 {
    let mut v = w.v;
    nth(&mut v[..w.count], (w.count * pct / 100).min(w.count - 1))
}

#[derive(Clone, Copy, Default)]
struct Read { level: f64, voice: bool, near: bool }

pub struct Gate {
    ratio: f64,
    cap: f64,
    all: Ring<f64, WINDOW_BLOCKS>,
    not_near: Ring<f64, WINDOW_BLOCKS>,
    background: f64,
    threshold: f64,
    reads: Ring<Read, RELIEF_READS>,
    relief_left: usize,
}

impl Gate {
    pub fn new(ratio: f64) -> Self {
        let mut g = Gate {
            ratio, cap: f64::INFINITY, all: Ring::new(), not_near: Ring::new(), background: 0.0, threshold: 0.0, reads: Ring::new(), relief_left: 0,
        };
        g.reset();
        g
    }

    /// forgets the room
    pub fn reset(&mut self) {
        self.all = Ring::new();
        self.not_near = Ring::new();
        self.reads = Ring::new();
        self.relief_left = 0;
        self.background = MIN_BACKGROUND * 2.0;
        self.threshold = (self.background * self.ratio).min(self.cap);
    }

    pub fn set_cap(&mut self, cap: f64) {
        self.cap = cap;
        self.threshold = (self.background * self.ratio).min(cap);
    }

    /// The level near speech needs now; with `relief`, the room's own level while a voice stays under the gate over a
    /// sound that is not a voice.
    pub fn line(&self, relief: bool) -> f64 {
        if relief && self.relief_left > 0 { self.threshold.min((MIN_BACKGROUND * self.ratio).max(self.background)) } else { self.threshold }
    }

    pub fn near(&self, level: f64, relief: bool) -> bool { level >= self.line(relief) }

    /// Adds a block (not while the app itself is speaking); `voice` = the detector heard speech in it.
    pub fn observe(&mut self, level: f64, voice: bool) {
        self.all.add(level);
        if level < self.threshold && !voice { self.not_near.add(level); }
        let mut p = if self.all.count >= MIN_BLOCKS { percentile(&self.all, 10) } else { 0.0 };
        if self.not_near.count >= MIN_NOT_NEAR { p = p.max(percentile(&self.not_near, 50)); }
        if p > 0.0 { self.background = p.clamp(MIN_BACKGROUND, MAX_BACKGROUND); }
        self.threshold = self.background * self.ratio;
        if self.not_near.count >= MIN_BLOCKS && self.background >= STEADY_MIN_BACKGROUND {
            let steady = (self.background * STEADY_MIN_RATIO).max(percentile(&self.not_near, 90) * STEADY_MARGIN);
            self.threshold = self.threshold.min(steady);
        }
        self.threshold = self.threshold.min(self.cap);
    }

    /// Listening with a button, after [`Gate::observe`]: whether the relief starts, goes on or ends.
    pub fn relieve(&mut self, level: f64, voice: bool, near: bool) {
        self.reads.add(Read { level, voice, near });
        let (mut far, mut heard, mut other, mut n) = (0, 0, [0f64; RELIEF_READS], 0);
        for r in self.reads.values() {
            match (r.voice, r.near) {
                (true, true) => heard += 1,
                (true, false) => far += 1,
                _ => { other[n] = r.level; n += 1; }
            }
        }
        let no_voice = n >= MIN_OTHER && nth(&mut other[..n], n / 2) >= OTHER_SHARE * self.background;
        let loud = self.background >= STEADY_MIN_BACKGROUND;
        if self.relief_left > 0 {
            self.relief_left = if voice { RELIEF_READS } else { self.relief_left - 1 };
            if !loud || n >= MIN_OTHER && !no_voice { self.relief_left = 0; }
        } else if self.reads.count == RELIEF_READS && far >= MIN_FAR_VOICE && far >= FAR_TO_NEAR * heard && no_voice && loud {
            self.relief_left = RELIEF_READS;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_louder_room_needs_a_louder_voice() {
        let mut g = Gate::new(2.5);
        assert!(g.near(300.0, false) && !g.near(299.0, false), "before the room is known");
        for _ in 0..200 { g.observe(200.0, false); }
        assert_eq!(g.line(false), 500.0);
        g.set_cap(400.0);
        assert_eq!(g.line(false), 400.0);
        g.reset();
        assert_eq!(g.line(false), 300.0);
    }

    #[test]
    fn a_voice_under_the_gate_over_a_steady_sound() {
        let mut g = Gate::new(2.5);
        for i in 0..200 {
            let voice = i % 2 == 0;
            let level = if voice { 720.0 } else { 700.0 };
            let near = g.near(level, true);
            g.observe(level, voice);
            g.relieve(level, voice, near);
        }
        assert!(g.line(true) < g.line(false));
        assert!(g.near(720.0, true));
    }
}
