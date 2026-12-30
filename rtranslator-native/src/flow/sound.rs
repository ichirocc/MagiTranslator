//! What the recorder asks of a stretch of sound: the same numbers as `Voicing`, `AutoCut.goesOn` and
//! `MissedVoice.louder` (Java), where the reasons and the measurements are written.

/// the voice probability of the end of a part, from which on it is a voice
const TAIL_VOICE: f32 = 0.5;
const TAIL_MS: usize = 300;
const TAIL_LEVEL: f64 = 0.5;
const PEAK: f32 = 16000.0;
const MAX_GAIN: f32 = 8.0;
const DIP: f64 = 0.5;

/// The most periodic 32 ms of the sound, 0 (noise) to 1 (a steady voiced tone). A frame with no more energy than
/// `silent` is passed over.
pub fn periodicity<T: Copy + Into<f64>>(audio: &[T], sample_rate: usize, silent: f64) -> f64 {
    let frame = (sample_rate * 32 / 1000).max(64);
    let (min_lag, max_lag) = (sample_rate / 400, sample_rate / 70);
    let mut r = vec![0f64; max_lag + 2];
    let mut best = 0f64;
    let mut x = vec![0f64; frame + max_lag + 1];
    let mut start = 0;
    while start + x.len() <= audio.len() {
        for (to, &from) in x.iter_mut().zip(&audio[start..]) { *to = from.into(); }
        start += frame;
        let first = &x[..frame];
        let energy: f64 = first.iter().fold(0.0, |s, a| s + a * a);
        if energy <= silent { continue; }
        for lag in 1..=max_lag + 1 {
            let (mut dot, mut late) = (0f64, 0f64);
            for (a, b) in first.iter().zip(&x[lag..]) {
                dot += a * b;
                late += b * b;
            }
            r[lag] = if late <= 0.0 { 0.0 } else { dot / (energy * late).sqrt() };
        }
        best = best.max(pitch_peak(&r, min_lag, max_lag));
    }
    best.clamp(0.0, 1.0)
}

/// the highest local maximum between the lags that rises enough above the lowest value before it
fn pitch_peak(r: &[f64], min_lag: usize, max_lag: usize) -> f64 {
    let (mut lowest, mut best) = (f64::MAX, 0f64);
    for lag in 1..=max_lag {
        if lag >= min_lag && r[lag] >= r[lag - 1] && r[lag] >= r[lag + 1] && r[lag] - lowest >= DIP { best = best.max(r[lag]); }
        lowest = lowest.min(r[lag]);
    }
    best
}

/// Whether somebody still speaks at the end of a part the recorder takes for quiet; `voices` = the voice probability
/// of each 32 ms up to its end.
pub fn goes_on(part: &[f32], voices: &[f32], sample_rate: usize) -> bool {
    let (tail, frame) = (TAIL_MS * sample_rate / 1000, sample_rate / 50);
    if frame == 0 || part.len() < 2 * tail || part.len() < frame { return false; }
    if !voices[voices.len().saturating_sub(10)..].iter().any(|&p| p >= TAIL_VOICE) { return false; }
    let mut level: Vec<f64> = part.chunks_exact(frame).map(power).collect();
    let at = (level.len() * 4 / 5).min(level.len() - 1);
    let loud = *level.select_nth_unstable_by(at, f64::total_cmp).1;
    power(&part[part.len() - tail..]) >= TAIL_LEVEL * TAIL_LEVEL * loud
}

fn power(x: &[f32]) -> f64 { x.iter().fold(0f64, |s, v| s + (v * v) as f64) / x.len() as f64 }

/// The sound with its peak brought to half of the full scale: never softer, never clipped, 8 times at most.
pub fn louder(window: &[i16]) -> Vec<i16> {
    let peak = window.iter().map(|&s| (s as i32).abs()).max().unwrap_or(1).max(1);
    let gain = (PEAK / peak as f32).clamp(1.0, MAX_GAIN);
    window.iter().map(|&s| ((s as f32 * gain) as f64 + 0.5).floor() as i32 as i16).collect()
}

/// The sound through the microphone's high-pass filter where it is, and its 16-bit copy made `gain` times louder.
/// `f` = b0 b1 b2 a1 a2 and the last two samples in and out (`HighPass` in Java).
pub fn high_pass(f: &mut [f64; 9], sound: &mut [f32], gain: f32) -> Vec<i16> {
    let [b0, b1, b2, a1, a2, mut x1, mut x2, mut y1, mut y2] = *f;
    let copy = sound.iter_mut().map(|s| {
        let x = *s as f64;
        let y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
        (x2, x1, y2, y1) = (x1, x, y1, y);
        *s = y as f32;
        ((*s * 32768.0 * gain) as f64 + 0.5).floor().clamp(-32768.0, 32767.0) as i16
    }).collect();
    f[5..].copy_from_slice(&[x1, x2, y1, y2]);
    copy
}

#[cfg(test)]
mod tests {
    use super::*;

    fn tone(hz: f32, n: usize, loud: f32) -> Vec<f32> {
        (0..n).map(|i| {
            let t = i as f32 * hz / 16_000.0 * std::f32::consts::TAU;
            loud * (t.sin() + (2.0 * t).sin() + (3.0 * t).sin()) / 3.0
        }).collect()
    }

    #[test]
    fn a_tone_is_voiced_and_silence_is_not() {
        assert!(periodicity(&tone(150.0, 4096, 0.3), 16_000, 1e-8) > 0.9);
        assert_eq!(periodicity(&[0f32; 4096], 16_000, 1e-8), 0.0);
        assert_eq!(periodicity::<i16>(&[], 16_000, 0.0), 0.0);
    }

    #[test]
    fn the_end_of_a_part() {
        let mut p = tone(150.0, 32_000, 0.3);
        assert!(goes_on(&p, &[0.9; 20], 16_000));
        assert!(!goes_on(&p, &[0.1; 20], 16_000), "no voice");
        for x in &mut p[27_000..] { *x *= 0.1; }
        assert!(!goes_on(&p, &[0.9; 20], 16_000), "far softer than before");
        assert!(!goes_on(&[], &[], 16_000));
    }

    #[test]
    fn a_louder_window() {
        assert_eq!(louder(&[100, -100]), [800, -800]);
        assert_eq!(louder(&[8000, -4000]), [16000, -8000]);
        assert_eq!(louder(&[i16::MIN, 5]), [i16::MIN, 5]);
    }
}
