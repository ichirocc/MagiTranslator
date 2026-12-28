//! Where another person begins to speak in a recording. A group's talk comes as one recording when the next person
//! answers before the microphone has heard its end of silence; cut here, each person's words are recognised (and
//! translated, and their language told) on their own.
//!
//! The voice model is CAM++ (3D-Speaker, iic/speech_campplus_sv_zh_en_16k-common_advanced, Apache-2.0): a vector of 192
//! numbers for a stretch of sound, near to each other for the same voice. The vectors live only while one recording is
//! looked at: nothing about a voice is kept, compared with an earlier recording or given a name. (`voice` gives the
//! vector of one sound to the app's VoicePeople, setting speakerColors, which holds it for one conversation.)
//!
//! 1. The speech is parted at its pauses (0.16 s and longer), where a turn is mostly taken. A part that goes on for
//!    long is also parted where its voice changes: the voice of every 1.5 s, twice a second, and a place where the
//!    voice before and the one after differ (a person who starts before the other has ended, or without a pause).
//! 2. The voice of every part of 0.5 s and more. Parts of a like voice are grouped over the whole recording, the most
//!    alike first, so that a person who speaks again joins their earlier words. Shorter parts go with their neighbour.
//! 3. A cut in the middle of each pause where the group changes.
//!
//! Two people at once are not told apart, nor an answer under 0.5 s. The numbers below
//! were chosen on public read speech (LibriSpeech dev-clean, three people taking turns) and checked on other people
//! (test-clean) and on six real meetings (AMI, one far microphone): docs/CONSULT.md 22.
//!
//! Which frames are speech comes from the caller (the app's voice detector): by loudness alone the hiss after the last
//! word counted as a second person, in 17 of 120 recordings of one voice (with the detector in none).

use crate::onnx::par;
use crate::onnx::tensor::Tensor;
use crate::onnx::Session;
use crate::zipformer::Fbank;
use std::collections::HashMap;

/// all lengths are counted in frames of 32 ms
pub const FRAME: usize = 512;
/// a pause of this many frames parts the speech (0.16 s)
const PAUSE: usize = 5;
/// a voice needs this much sound to be told (0.5 s)
const LEAST_VOICE: usize = 16;
/// speech the recording must have before it is looked at (1 s)
const LEAST_SPEECH: usize = 32;
/// from this likeness on, two groups are one voice; for a group under LONG (1.5 s) the lower SAME_SHORT, as a short
/// stretch of one voice is told less surely (on the tuning set 1 one-voice recording in 120 was cut with these)
const SAME: f32 = 0.3;
const SAME_SHORT: f32 = 0.2;
const LONG: usize = 47;
/// a part weighs in its group's voice by its length, up to this (6.4 s)
const MOST_WEIGHT: usize = 200;
/// inside a part: a voice window (1.5 s), the step to the next one (0.5 s), the steps to each side among which the
/// least alike place is taken, under this likeness a place is a change, and the sound a change leaves on each side (0.5 s)
const WINDOW: usize = 47;
const STEP: usize = 16;
const NEAR: usize = 2;
const DIFFERENT: f32 = 0.4;
const INNER_EDGE: usize = 16;
/// the upper end of the features this model was trained with (Kaldi's default: half the sampling rate)
const HIGH: f64 = 8000.0;

pub struct Speaker { model: Session, fbank: Fbank }

type Voice = Vec<f32>;

fn dot(a: &[f32], b: &[f32]) -> f32 { a.iter().zip(b).map(|(x, y)| x * y).sum() }

fn unit(mut v: Voice) -> Voice {
    let n = dot(&v, &v).sqrt().max(1e-9);
    for x in &mut v { *x /= n; }
    v
}

/// the stretches of speech, parted where there is a pause of PAUSE frames or more
fn parts(speech: &[bool]) -> Vec<(usize, usize)> {
    let mut out: Vec<(usize, usize)> = Vec::new();
    let mut i = 0;
    while i < speech.len() {
        if !speech[i] { i += 1; continue; }
        let from = i;
        while i < speech.len() && speech[i] { i += 1; }
        match out.last_mut() {
            Some(last) if from - last.1 < PAUSE => last.1 = i,
            _ => out.push((from, i)),
        }
    }
    out
}

/// the places (frames) where the voice of the windows before differs from the one after, the least alike one near by
fn changes(windows: &[Voice]) -> Vec<usize> {
    let n = windows.len();
    let alike: Vec<f32> = (0..n).map(|k| match k.checked_sub(WINDOW / STEP) {
        None => 1.0,
        Some(l) => dot(&windows[l], &windows[k]),
    }).collect();
    let mut cuts: Vec<usize> = Vec::new();
    for k in 0..n {
        let near = &alike[k.saturating_sub(NEAR)..(k + NEAR + 1).min(n)];
        if alike[k] < DIFFERENT && near.iter().all(|&v| v >= alike[k]) && cuts.last().is_none_or(|&c| k * STEP >= c + NEAR * STEP) { cuts.push(k * STEP); }
    }
    cuts
}

/// `parts` parted again at the changes inside them
fn parted(parts: Vec<(usize, usize)>, changes: &[usize]) -> Vec<(usize, usize)> {
    let mut out = Vec::new();
    for (a, b) in parts {
        let mut from = a;
        for &c in changes.iter().filter(|&&c| a + INNER_EDGE <= c && c + INNER_EDGE <= b) {
            out.push((from, c));
            from = c;
        }
        out.push((from, b));
    }
    out
}

/// a group number for every part; `voices[i]` is None for a part too short to tell, `lengths[i]` its frames
fn groups(voices: &[Option<Voice>], lengths: &[usize]) -> Vec<usize> {
    let mut groups: Vec<Vec<usize>> = (0..voices.len()).filter(|&i| voices[i].is_some()).map(|i| vec![i]).collect();
    let centre = |g: &[usize]| {
        let mut sum = vec![0.0; voices[g[0]].as_ref().map_or(0, |v| v.len())];
        for &i in g {
            let w = lengths[i].min(MOST_WEIGHT) as f32;
            for (s, x) in sum.iter_mut().zip(voices[i].as_ref().unwrap()) { *s += w * x; }
        }
        unit(sum)
    };
    while groups.len() > 1 {
        let centres: Vec<Voice> = groups.iter().map(|g| centre(g)).collect();
        let said: Vec<usize> = groups.iter().map(|g| g.iter().map(|&i| lengths[i]).sum()).collect();
        // the pair most above its likeness for one voice
        let mut best = (f32::MIN, 0, 0);
        for i in 0..groups.len() {
            for j in i + 1..groups.len() {
                let same = if said[i].min(said[j]) >= LONG { SAME } else { SAME_SHORT };
                let over = dot(&centres[i], &centres[j]) - same;
                if over > best.0 { best = (over, i, j); }
            }
        }
        if best.0 < 0.0 { break; }
        let joined = groups.remove(best.2);
        groups[best.1].extend(joined);
    }
    let mut of: Vec<Option<usize>> = vec![None; voices.len()];
    for (g, members) in groups.iter().enumerate() {
        for &i in members { of[i] = Some(g); }
    }
    // a short part goes with the group before it, at the start with the one after it
    (0..of.len()).map(|i| of[i].or_else(|| (0..i).rev().find_map(|k| of[k])).or_else(|| (i..of.len()).find_map(|k| of[k])).unwrap_or(0)).collect()
}

impl Speaker {
    pub fn load(path: &str) -> Result<Speaker, String> { Ok(Speaker { model: Session::load(path)?, fbank: Fbank::new(HIGH) }) }

    /// the voice in the sound, as a vector of length 1
    pub fn voice(&self, pcm: &[f32]) -> Result<Voice, String> {
        let (mut x, frames) = self.fbank.features(pcm);
        if frames == 0 { return Err("no sound".into()); }
        let bins = x.len() / frames;
        for b in 0..bins {
            let m = x[b..].iter().step_by(bins).sum::<f32>() / frames as f32;
            for v in x[b..].iter_mut().step_by(bins) { *v -= m; }
        }
        let input = self.model.input_names().first().ok_or("the model has no input")?.clone();
        let out = self.model.run(HashMap::from([(input, Tensor::f32(vec![1, frames, bins], x))]))?;
        Ok(unit(out.first().ok_or("the model has no output")?.as_f32()?.to_vec()))
    }

    /// the voices of several stretches (frames from..to), each worked out by one thread
    fn voices(&self, pcm: &[f32], stretches: &[(usize, usize)]) -> Result<Vec<Voice>, String> {
        let mut out: Vec<Result<Voice, String>> = vec![Ok(Voice::new()); stretches.len()];
        par::chunks(&mut out, 1, par::threads(), |i, o| {
            let (from, to) = stretches[i];
            o[0] = par::serial(|| self.voice(&pcm[from * FRAME..to * FRAME]));
        });
        out.into_iter().collect()
    }

    /// The places (samples) where another voice begins; empty for one voice, and for sound too short for two.
    /// `speech`: for every whole FRAME of the sound, whether somebody speaks in it. `inside`: a long part is also looked
    /// at for a change without a pause. That is most of the work (a 1.5 s window twice a second, 3 s of sound for each
    /// second); without it only the pauses are, for a device that is already behind.
    pub fn cuts(&self, pcm: &[f32], speech: &[bool], inside: bool) -> Result<Vec<usize>, String> {
        let frames = (pcm.len() / FRAME).min(speech.len());
        let speech = &speech[..frames];
        if speech.iter().filter(|&&s| s).count() < LEAST_SPEECH { return Ok(vec![]); }
        let mut parts = parts(speech);
        if inside && frames >= 2 * WINDOW {
            let windows = self.voices(pcm, &(0..=frames - WINDOW).step_by(STEP).map(|k| (k, k + WINDOW)).collect::<Vec<_>>())?;
            parts = parted(parts, &changes(&windows));
        }
        if parts.len() < 2 { return Ok(vec![]); }
        let told: Vec<(usize, usize)> = parts.iter().copied().filter(|(a, b)| b - a >= LEAST_VOICE).collect();
        let mut found = self.voices(pcm, &told)?.into_iter();
        let voices: Vec<Option<Voice>> = parts.iter().map(|(a, b)| if b - a >= LEAST_VOICE { found.next() } else { None }).collect();
        let lengths: Vec<usize> = parts.iter().map(|(a, b)| b - a).collect();
        let group = groups(&voices, &lengths);
        Ok((1..parts.len()).filter(|&i| group[i] != group[i - 1]).map(|i| (parts[i - 1].1 + parts[i].0) / 2 * FRAME).collect())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn towards(x: f32) -> Option<Voice> { Some(unit(vec![1.0 - x, x, 0.1])) }

    #[test]
    fn speech_is_parted_at_pauses_only() {
        let mut speech = vec![true; 100];
        speech[30..33].fill(false); // shorter than a pause
        speech[60..70].fill(false);
        assert_eq!(parts(&speech), vec![(0, 60), (70, 100)]);
    }

    #[test]
    fn a_long_part_is_parted_where_its_voice_changes() {
        // windows of a recording whose voice turns from one direction to another at frame 200
        let windows: Vec<Voice> = (0..=400 - WINDOW).step_by(STEP).map(|k| {
            let ones = (k..k + WINDOW).filter(|&f| f >= 200).count() as f32 / WINDOW as f32;
            unit(vec![1.0 - ones, ones, 0.1])
        }).collect();
        let found = changes(&windows);
        assert_eq!(found.len(), 1);
        assert!(found[0].abs_diff(200) <= STEP, "{found:?}");
        assert_eq!(parted(vec![(0, 400)], &found), vec![(0, found[0]), (found[0], 400)]);
        // a change too near the end of a part is left
        assert_eq!(parted(vec![(0, found[0] + 5)], &found), vec![(0, found[0] + 5)]);
    }

    #[test]
    fn a_person_who_speaks_again_joins_their_group_and_short_parts_their_neighbour() {
        // A, B, A again, a short part, B
        let voices = [towards(0.0), towards(1.0), towards(0.05), None, towards(0.95)];
        let g = groups(&voices, &[80, 80, 80, 5, 80]);
        assert_eq!(g[0], g[2]);
        assert_eq!(g[1], g[4]);
        assert_ne!(g[0], g[1]);
        assert_eq!(g[3], g[2]);
        let one = [towards(0.0), towards(0.1), towards(0.0)];
        assert!(groups(&one, &[80, 20, 80]).iter().all(|&x| x == 0));
    }
}
