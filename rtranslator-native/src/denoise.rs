//! Loud noise taken out before the recognition: DPDFNet-4 (Ceva, Apache-2.0, https://huggingface.co/Ceva-IP/DPDFNet), 10 ms
//! at a time, so that most of the work is done while the person speaks.
//!
//! The recognizer hears the raw and the cleaned sound half and half: the cleaned sound alone is recognised worse than the
//! raw one. In quiet places nothing is changed and the network is not run. Measured in ColabMagi (asr/denoise.py).

use crate::onnx::model::Model;
use crate::onnx::tensor::Tensor;
use crate::onnx::Session;
use std::collections::HashMap;

const N: usize = 320;
const HOP: usize = 160;
const BINS: usize = N / 2 + 1;
/// The network gives a frame back four frames after it came in.
const LATE: usize = 4 * HOP;
/// Pieces of 100 ms, one every 50 ms, tell how loud the sound is.
const PIECE: usize = 1600;
/// The voice less than this above the quietest pieces: a noisy place. Quiet rooms gave 33 dB and more, noise to 20.
const NOISY_DB: f64 = 25.0;
/// When the phone is too hot for the reducer ([`Ear::loud_only`]): only a voice less than this above the noise. Public voices
/// in noise (ColabMagi asr/noise_share.py, 1,800 recordings): 93% of what the reducer saves is below it, on 76% of the
/// recordings it works on; leaving out 16 to 25 dB costs at most 0.4 points of kana errors on a set.
const LOUD_DB: f64 = 16.0;
/// The loudest pieces lose more than this when the noise is taken out: there was no voice.
const NO_VOICE_DB: f64 = -20.0;
/// Loudest pieces softer than this (dBFS, noise included): the network hears the sound [`SOFT_GAIN`] louder, and what it
/// gives back is made as much softer. It takes a soft voice in loud noise for noise: public voices at -62 dBFS (the
/// UNPROCESSED microphone, a soft radio) at 10, 0 and -5 dB over noise, 450 recordings: 93 -> 15 called no voice, kana
/// errors 33.3% -> 23.4%, words written for noise alone 3 -> 3 of 120; 100 other voices at -50 dBFS: 18.5% -> 15.8%. Not for louder sound: at -36 dBFS, 10 dB over
/// the noise, 3.4% -> 4.2%.
const SOFT_DB: f64 = -42.0;
/// +24 dB
const SOFT_GAIN: f32 = 15.85;
/// A sample this loud is at the top of the recording: the voice was cut off there. Below 0.99 because the recorder's
/// high-pass filter (HighPass.java, 80 Hz) takes a little off the flat tops before the sound comes here.
const LIMIT: f32 = 0.97;
/// This share of the samples at the top: a voice too loud for the microphone. The network takes such a voice for no
/// voice: it is heard as it came (ColabMagi asr/noise_clip.py, public voices raised 18 dB, cut and high-passed: 47 of
/// 550 lost, kana errors 7.08% -> 3.66%; drawing the cut tops again did not help after the filter; 0 of 1,040 noisy,
/// noise-only or quiet recordings reach the line).
const CLIPPED_SHARE: f64 = 0.01;
/// Start values of the network's running averages, from the file's metadata: (first, last, how many).
const START: [(f32, f32, usize); 2] = [(-60.0, -90.0, 32), (1e-3, 1e-4, 96)];

/// A recording kept as heard so far is cut to its last KEEP samples when it has grown to twice as long.
const KEEP: usize = 30 * 16000;
/// The recognition is not kept waiting longer than this at the end of a recording: it then hears the raw sound.
const LONGEST_WAIT: f64 = 0.7;
/// Slower than this (time for the time of the sound): the work cannot be done while the person speaks.
const TOO_SLOW: f64 = 0.8;

/// The pace is measured over this much sound while a feed catches up (1 s; the recording is handed over every 0.5 s).
const AT_ONCE: usize = 16000;

/// What the recognizer should hear.
pub enum Heard {
    /// The sound as it came.
    Raw,
    /// Half the raw sound, half the cleaned one.
    Mixed(Vec<f32>),
    /// Nobody speaks.
    NoVoice,
    /// The sound as it came, because the rest of the work would keep the recognition waiting.
    Late,
}

pub struct Denoiser {
    model: Session,
    state_len: usize,
    window: Vec<f32>,
    /// cos and sin of 2 pi k / N
    turn: Vec<(f32, f32)>,
}

/// The sound of one recording so far, and where the network stands in it.
#[derive(Default)]
pub struct Stream {
    raw: Vec<f32>,
    state: Vec<f32>,
    /// Overlapped output; ready up to `frames * HOP - LATE` samples of the recording.
    out: Vec<f32>,
    frames: usize,
    /// feeds that worked on it
    feeds: usize,
    /// how much louder the network hears it ([`gain_for`]): one value for the recording, as its state goes on
    gain: f32,
}

impl Stream {
    /// Where `pcm` begins in this recording, if it is the same one.
    fn find(&self, pcm: &[f32]) -> Option<usize> {
        let head = pcm.get(..HOP)?;
        let same = |o: &usize| self.raw[*o..].iter().zip(pcm).all(|(a, b)| a == b);
        self.raw.windows(HOP).enumerate().filter(|(_, w)| *w == head).map(|(o, _)| o).find(same)
    }

    /// Frames that could be worked out from the sound so far.
    fn waiting(&self) -> usize { (self.raw.len() / HOP).saturating_sub(self.frames) }

    /// Drops up to `n` samples from the start, in whole frames; returns how many.
    fn forget(&mut self, n: usize) -> usize {
        let frames = (n / HOP).min(self.frames.saturating_sub(1));
        self.raw.drain(..frames * HOP);
        self.out.drain(..(frames * HOP).min(self.out.len()));
        self.frames -= frames;
        frames * HOP
    }
}

/// Power of the 100 ms pieces, quietest first.
fn pieces(x: &[f32]) -> Vec<f64> {
    let power = |p: &[f32]| p.iter().map(|&v| v as f64 * v as f64).sum::<f64>() / p.len().max(1) as f64 + 1e-10;
    let mut e: Vec<f64> = if x.len() <= PIECE { vec![power(x)] } else { x.windows(PIECE).step_by(PIECE / 2).map(power).collect() };
    e.sort_by(f64::total_cmp);
    e
}

fn mean(v: &[f64]) -> f64 { v.iter().sum::<f64>() / v.len() as f64 }

/// Mean power of the loudest fifth of the pieces.
fn loudest(pieces: &[f64]) -> f64 { mean(&pieces[pieces.len() - (pieces.len() / 5).max(1)..]) }

/// How much louder the network should hear this sound ([`SOFT_DB`]).
fn gain_for(x: &[f32]) -> f32 { if 10.0 * loudest(&pieces(x)).log10() < SOFT_DB { SOFT_GAIN } else { 1.0 } }

/// Whether the voice stands out little from the quietest tenth of the sound.
pub fn noisy(x: &[f32]) -> bool { above_noise_db(x) < NOISY_DB }

/// How far the voice stands out from the quietest tenth of the sound.
fn above_noise_db(x: &[f32]) -> f64 {
    let p = pieces(x);
    10.0 * (loudest(&p) / mean(&p[..(p.len() / 10).max(1)])).log10()
}

/// Whether the voice was too loud for the microphone and was cut off.
pub fn clipped(x: &[f32]) -> bool {
    !x.is_empty() && x.iter().filter(|v| v.abs() >= LIMIT).count() as f64 >= CLIPPED_SHARE * x.len() as f64
}

impl Denoiser {
    pub fn load(file: &[u8]) -> Result<Denoiser, String> {
        let window = (0..N).map(|n| {
            let s = (std::f64::consts::PI * (n as f64 + 0.5) / N as f64).sin();
            (std::f64::consts::FRAC_PI_2 * s * s).sin() as f32
        }).collect();
        let turn = (0..N).map(|k| { let a = std::f64::consts::TAU * k as f64 / N as f64; (a.cos() as f32, a.sin() as f32) }).collect();
        let d = Denoiser { model: Session::new(Model::from_bytes(file)?, "denoiser".into()), state_len: 52592, window, turn };
        d.step(&[0.0; N], &mut d.start())?;   // a file of another shape is found out here
        Ok(d)
    }

    fn start(&self) -> Vec<f32> {
        let mut s: Vec<f32> = START.iter().flat_map(|&(a, b, n)| (0..n).map(move |i| a + (b - a) * i as f32 / (n - 1) as f32)).collect();
        s.resize(self.state_len, 0.0);
        s
    }

    /// One frame of N samples through the network; the state goes on.
    fn step(&self, frame: &[f32], state: &mut Vec<f32>) -> Result<Vec<f32>, String> {
        let x: Vec<f32> = frame.iter().zip(&self.window).map(|(a, w)| a * w).collect();
        // for a real signal, the samples n and N - n share their cos and sin
        let even: Vec<f32> = (1..N / 2).map(|n| x[n] + x[N - n]).collect();
        let odd: Vec<f32> = (1..N / 2).map(|n| x[n] - x[N - n]).collect();
        let mut spec = Vec::with_capacity(2 * BINS);
        for k in 0..BINS {
            let (mut re, mut im) = (x[0] + if k % 2 == 0 { x[N / 2] } else { -x[N / 2] }, 0f32);
            let mut at = 0;
            for (e, o) in even.iter().zip(&odd) {
                at = (at + k) % N;
                re += e * self.turn[at].0;
                im -= o * self.turn[at].1;
            }
            spec.extend([re, im]);
        }
        let inputs = HashMap::from([
            ("spec".to_string(), Tensor::f32(vec![1, 1, BINS, 2], spec)),
            ("state_in".to_string(), Tensor::f32(vec![self.state_len], std::mem::take(state))),
        ]);
        let mut out = crate::onnx::par::serial(|| self.model.run(inputs))?;   // steps of a few ms: threads would cost more than they save
        if out.len() != 2 || out[0].len() != 2 * BINS || out[1].len() != self.state_len { return Err("denoiser: unexpected outputs".into()); }
        *state = out.pop().ok_or("denoiser: no state")?.as_f32()?.to_vec();
        let y = out[0].as_f32()?;
        let mut back = vec![0f32; N];
        for (n, b) in back.iter_mut().enumerate() {
            let mut sum = y[0] + if n % 2 == 0 { y[2 * (BINS - 1)] } else { -y[2 * (BINS - 1)] };
            let mut at = 0;
            for k in 1..BINS - 1 {
                at = (at + n) % N;
                sum += 2.0 * (y[2 * k] * self.turn[at].0 - y[2 * k + 1] * self.turn[at].1);
            }
            *b = sum / N as f32 * self.window[n];
        }
        Ok(back)
    }

    /// Frame number `frames` (its middle at `frames * HOP`), added to the output.
    fn advance(&self, raw: &[f32], gain: f32, state: &mut Vec<f32>, out: &mut Vec<f32>, frames: &mut usize) -> Result<(), String> {
        let first = (*frames * HOP) as isize - HOP as isize;
        let frame: Vec<f32> = (first..first + N as isize).map(|i| if i < 0 { 0.0 } else { raw.get(i as usize).map_or(0.0, |v| v * gain) }).collect();
        let back = self.step(&frame, state)?;
        let at = first - LATE as isize;
        if at + N as isize > 0 { out.resize((at + N as isize) as usize, 0.0); }
        for (i, v) in back.iter().enumerate() {
            if at + i as isize >= 0 { out[(at + i as isize) as usize] += v / gain; }
        }
        *frames += 1;
        Ok(())
    }

    /// The sound so far, from the start of the recording or of a later part of it: the network goes on where it stood.
    /// Returns where `pcm` begins in what is kept of the recording.
    pub fn feed(&self, s: &mut Stream, pcm: &[f32]) -> Result<usize, String> { self.feed_until(s, pcm, || false) }

    /// As [`Denoiser::feed`], but it ends early, between two frames, once `stop` says so; the rest is worked out by the next call.
    fn feed_until(&self, s: &mut Stream, pcm: &[f32], stop: impl Fn() -> bool) -> Result<usize, String> {
        let mut at = s.find(pcm).unwrap_or_else(|| {
            // a new stream of an Ear has its gain already: pcm may be only the silence before the voice
            let gain = if s.raw.is_empty() && s.gain > 0.0 { s.gain } else { gain_for(pcm) };
            *s = Stream { state: self.start(), gain, ..Stream::default() };
            0
        });
        if at + pcm.len() > s.raw.len() { let known = s.raw.len() - at; s.raw.extend_from_slice(&pcm[known..]); }
        while s.waiting() > 0 && !stop() {
            if let Err(e) = self.advance(&s.raw, s.gain, &mut s.state, &mut s.out, &mut s.frames) { *s = Stream::default(); return Err(e); }
        }
        if s.raw.len() > 2 * KEEP { at -= s.forget(at.min(s.raw.len() - KEEP)); }
        Ok(at)
    }

    /// The cleaned sound, as long as `pcm`.
    pub fn clean(&self, s: &mut Stream, pcm: &[f32]) -> Result<Vec<f32>, String> {
        let at = self.feed(s, pcm)?;
        let end = at + pcm.len();
        // the last frames, with silence behind the sound; the stream itself stays where it is
        let (mut state, mut out, mut frames) = (s.state.clone(), s.out.clone(), s.frames);
        while frames * HOP < end + LATE + HOP { self.advance(&s.raw, s.gain, &mut state, &mut out, &mut frames)?; }
        Ok(out[at..end].to_vec())
    }

    pub fn heard(&self, s: &mut Stream, pcm: &[f32]) -> Result<Heard, String> { Ok(self.heard_drop(s, pcm)?.0) }

    /// As [`Denoiser::heard`], with how far the loudest fifth fell by the reduction (dB), when it was reduced.
    pub fn heard_drop(&self, s: &mut Stream, pcm: &[f32]) -> Result<(Heard, Option<f64>), String> {
        if clipped(pcm) { return Ok((Heard::Raw, None)); }
        if pcm.is_empty() || !noisy(pcm) { return Ok((Heard::Raw, None)); }
        let clean = self.clean(s, pcm)?;
        let drop = 10.0 * (loudest(&pieces(&clean)) / loudest(&pieces(pcm))).log10();
        if drop < NO_VOICE_DB { return Ok((Heard::NoVoice, Some(drop))); }
        Ok((Heard::Mixed(pcm.iter().zip(&clean).map(|(a, b)| 0.5 * a + 0.5 * b).collect()), Some(drop)))
    }
}

/// The reducer in the app: the recording that goes on and the one before it, which may still wait to be recognised, and
/// how fast this phone is.
pub struct Ear {
    denoiser: Denoiser,
    /// the one used last at the end
    streams: Vec<Stream>,
    /// Time for the time of the sound, of late.
    pace: f64,
    /// Only loud noise is worked on ([`LOUD_DB`]).
    pub loud_only: bool,
    /// Of the last recording [`Ear::heard`] worked on: feeds before its end, and how much of it they had worked out.
    pub before_end: Option<(usize, usize)>,
    /// Of the last recording [`Ear::heard`] reduced: loudest fifth over the quietest tenth, and how far the reduction
    /// lowered the loudest fifth (dB). Device log magi.653: parts called "no voice" with the cause not in the log.
    pub last_db: Option<(f64, f64)>,
}

/// Recordings that have ended and wait for a feed that is running ([`hurry`]).
static ENDED: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(0);

/// While the returned value lives, a running [`Ear::feed`] stops at its next frame (10 ms of sound). Without it the end of a
/// recording waited for up to a second of sound: on a busy phone (device log magi.602) that was 2.0 s.
pub fn hurry() -> Hurry { ENDED.fetch_add(1, std::sync::atomic::Ordering::AcqRel); Hurry(()) }
pub struct Hurry(());
impl Drop for Hurry { fn drop(&mut self) { ENDED.fetch_sub(1, std::sync::atomic::Ordering::AcqRel); } }
fn hurried() -> bool { ENDED.load(std::sync::atomic::Ordering::Acquire) > 0 }

/// How far the next step of an [`Ear::feed`] goes in the recording so far: AT_ONCE further than the last one.
fn next_end(s: &Stream, pcm: &[f32]) -> usize {
    let done = s.find(pcm).map_or(0, |at| (s.frames * HOP).saturating_sub(at));
    pcm.len().min(done + AT_ONCE)
}

impl Ear {
    pub fn load(file: &[u8]) -> Result<Ear, String> {
        let denoiser = Denoiser::load(file)?;
        let mut ear = Ear { denoiser, streams: Vec::new(), pace: 0.0, loud_only: false, before_end: None, last_db: None };
        ear.timed(&mut Stream::default(), &[0.0; 20 * HOP], || false)?;
        Ok(ear)
    }

    fn timed(&mut self, s: &mut Stream, pcm: &[f32], stop: impl Fn() -> bool) -> Result<(), String> {
        let (t, before) = (std::time::Instant::now(), s.find(pcm).map_or(0, |_| s.frames));
        self.denoiser.feed_until(s, pcm, stop)?;
        let sound = s.frames.saturating_sub(before) as f64 * HOP as f64 / 16000.0;
        if sound >= 0.1 {
            let pace = t.elapsed().as_secs_f64() / sound;
            self.pace = if self.pace == 0.0 { pace } else { 0.7 * self.pace + 0.3 * pace };
        }
        Ok(())
    }

    fn stream(&mut self, pcm: &[f32]) -> Stream {
        if let Some(i) = self.streams.iter().position(|s| s.find(pcm).is_some()) { return self.streams.remove(i); }
        if self.streams.len() > 1 { self.streams.remove(0); }
        Stream { gain: gain_for(pcm), ..Stream::default() }
    }

    /// The recording so far, while the person speaks: worked out to its end, unless the end of a recording comes
    /// ([`hurry`]) or the phone turns out too slow. False: this phone is too slow for it.
    pub fn feed(&mut self, pcm: &[f32]) -> Result<bool, String> {
        if pcm.len() < HOP || clipped(pcm) || !self.worked_on(pcm) { return Ok(true); }
        let mut s = self.stream(pcm);
        let worked = loop {
            let (upto, frames) = (next_end(&s, pcm), s.frames);
            if let Err(e) = self.timed(&mut s, &pcm[..upto], hurried) { break Err(e); }
            if upto == pcm.len() || s.frames == frames || hurried() || self.pace >= TOO_SLOW { break Ok(()); }
        };
        s.feeds += 1;
        self.streams.push(s);
        worked?;
        Ok(self.pace < TOO_SLOW)
    }

    /// What the recognizer should hear of the whole recording; the raw sound when the rest would take too long.
    pub fn heard(&mut self, pcm: &[f32]) -> Result<Heard, String> {
        if clipped(pcm) { return Ok(Heard::Raw); }
        if pcm.len() < HOP || !self.worked_on(pcm) { return Ok(Heard::Raw); }
        let mut s = self.stream(pcm);
        let undone = s.find(pcm).map_or(pcm.len(), |at| (at + pcm.len()).saturating_sub(s.frames * HOP)).min(pcm.len());
        self.before_end = Some((s.feeds, pcm.len() - undone));
        let left = undone + LATE + HOP;
        let heard = if left as f64 / 16000.0 * self.pace > LONGEST_WAIT { Ok(Heard::Late) } else {
            self.denoiser.heard_drop(&mut s, pcm).map(|(h, drop)| { self.last_db = drop.map(|d| (above_noise_db(pcm), d)); h })
        };
        self.streams.push(s);
        heard
    }

    pub fn pace(&self) -> f64 { self.pace }

    fn worked_on(&self, pcm: &[f32]) -> bool { above_noise_db(pcm) < if self.loud_only { LOUD_DB } else { NOISY_DB } }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_later_part_is_found_and_the_past_forgotten() {
        let x: Vec<f32> = (0..HOP * 50).map(|i| (i as f32 * 0.37).sin()).collect();
        let mut s = Stream { raw: x.clone(), out: x.clone(), frames: 50, ..Stream::default() };
        assert_eq!(s.find(&x[1000..]), Some(1000));
        assert_eq!(s.find(&x[..100]), None);
        assert_eq!(s.forget(1000), 960);
        assert_eq!((s.find(&x[1000..]), s.frames, s.out.len()), (Some(40), 44, x.len() - 960));
        assert_eq!(s.waiting(), 0);
    }

    #[test]
    fn a_long_recording_is_caught_up_with_in_steps() {
        let x: Vec<f32> = (0..16000 * 5).map(|i| (i as f32 * 0.37).sin()).collect();
        let mut s = Stream::default();
        let mut ends = Vec::new();
        for _ in 0..6 {
            let end = next_end(&s, &x);
            s = Stream { raw: x[..end].to_vec(), frames: end / HOP, ..Stream::default() };
            ends.push(end / 16000);
        }
        assert_eq!(ends, [1, 2, 3, 4, 5, 5]);
        assert_eq!(next_end(&s, &x[16000..]), 64000);   // a later part of the same recording
        assert_eq!(next_end(&s, &[0.5; 40000]), 16000);   // another recording
    }

    /// a steady hum with a louder tone every second
    fn sound(hum: f32) -> Vec<f32> {
        (0..48000).map(|i| (i as f32 * 0.9).sin() * hum + if i % 16000 < 4800 { (i as f32 * 0.2).sin() * 0.2 } else { 0.0 }).collect()
    }

    #[test]
    fn the_end_of_a_recording_does_not_wait_for_a_feed() {
        let file = std::fs::read("../app/src/main/resources/denoise/dpdfnet4.onnx").expect("the model");
        let x = sound(0.05);
        let mut ear = Ear::load(&file).unwrap();
        let mut s = Stream::default();
        // stopped after five frames: the rest is known to be left, and worked out later with the same result
        let n = std::cell::Cell::new(0);
        ear.denoiser.feed_until(&mut s, &x[..16000], || { n.set(n.get() + 1); n.get() > 5 }).unwrap();
        assert_eq!((s.frames, s.waiting()), (5, 95));
        let whole = ear.denoiser.clean(&mut Stream::default(), &x[..16000]).unwrap();
        assert!(ear.denoiser.clean(&mut s, &x[..16000]).unwrap() == whole);
        ear.streams.push(s);
        ear.pace = 1.1;
        assert!(matches!(ear.heard(&x).unwrap(), Heard::Late));   // 2 s left at 1.1: too long to wait for
        assert!(!hurried());
        { let _h = hurry(); assert!(hurried()); }
        assert!(!hurried());
    }

    #[test]
    fn a_feed_catches_up_and_a_stopped_one_changes_nothing() {
        let file = std::fs::read("../app/src/main/resources/denoise/dpdfnet4.onnx").expect("the model");
        let x = sound(0.05);
        // what was heard: the half and half sound, or none (no voice)
        let mixed = |h: Heard| match h { Heard::Mixed(y) => y, Heard::NoVoice => Vec::new(), _ => panic!("not worked on") };
        // and the cleaned sound of the stream the end left
        let fresh = |ear: &mut Ear| {
            ear.pace = 0.0;
            let h = mixed(ear.heard(&x).unwrap());
            let mut s = ear.streams.pop().unwrap();
            (h, ear.denoiser.clean(&mut s, &x).unwrap())
        };
        let mut ear = Ear::load(&file).unwrap();
        let alone = fresh(&mut ear);
        assert_eq!(ear.before_end, Some((0, 0)));
        assert!(alone.1.iter().any(|v| *v != 0.0));

        // one feed works the whole 3 s out (on a machine fast enough for it), not 1 s
        let mut ear = Ear::load(&file).unwrap();
        assert!(ear.feed(&x).is_ok());
        let fast = ear.pace < TOO_SLOW;
        assert!(fresh(&mut ear) == alone);
        let (feeds, done) = ear.before_end.unwrap();
        assert!(feeds == 1 && (done == x.len() || !fast), "{done}");

        // the end came while a feed was running: it stopped after five frames, as with noiseGuard before
        let mut ear = Ear::load(&file).unwrap();
        let mut s = Stream::default();
        let n = std::cell::Cell::new(0);
        ear.denoiser.feed_until(&mut s, &x, || { n.set(n.get() + 1); n.get() > 5 }).unwrap();
        s.feeds = 1;
        ear.streams.push(s);
        assert!(fresh(&mut ear) == alone);
        assert_eq!(ear.before_end, Some((1, 5 * HOP)));
    }

    #[test]
    fn a_cut_off_voice_is_told() {
        let cut: Vec<f32> = (0..16000).map(|i| ((i as f32 / 7.0).sin() * 1.5).clamp(-1.0, 1.0)).collect();
        assert!(clipped(&cut) && !clipped(&sound(0.05)) && !clipped(&[]));
    }

    #[test]
    fn noise_is_told_from_quiet() {
        assert!(!noisy(&sound(0.001)));
        assert!(noisy(&sound(0.05)));
        assert!(noisy(&[0.1; 100]));
    }

    #[test]
    fn when_too_hot_only_loud_noise_is_worked_on() {
        let file = std::fs::read("../app/src/main/resources/denoise/dpdfnet4.onnx").expect("the model");
        let mut ear = Ear::load(&file).unwrap();
        let (some, loud) = (sound(0.02), sound(0.1));
        let db = (above_noise_db(&some), above_noise_db(&loud));
        assert!(db.0 > LOUD_DB && db.0 < NOISY_DB && db.1 < LOUD_DB, "{db:?}");
        let worked = |h: Heard| !matches!(h, Heard::Raw);
        assert!(worked(ear.heard(&some).unwrap()));
        ear.loud_only = true;
        assert!(!worked(ear.heard(&some).unwrap()) && worked(ear.heard(&loud).unwrap()));
    }

    #[test]
    fn a_soft_sound_is_heard_louder_and_given_back_as_soft() {
        let file = std::fs::read("../app/src/main/resources/denoise/dpdfnet4.onnx").expect("the model");
        let soft: Vec<f32> = sound(0.05).iter().map(|v| v * 0.05).collect();
        let loud: Vec<f32> = soft.iter().map(|v| v * SOFT_GAIN).collect();
        assert!(gain_for(&soft) == SOFT_GAIN && gain_for(&loud) == 1.0);
        let mut ear = Ear::load(&file).unwrap();
        let want = ear.denoiser.clean(&mut Stream::default(), &loud).unwrap();
        // fed while it goes on, and at its end
        assert!(ear.feed(&soft[..32000]).is_ok());
        ear.pace = 0.0;
        assert!(!matches!(ear.heard(&soft).unwrap(), Heard::Raw | Heard::Late));
        let got = ear.denoiser.clean(&mut ear.streams.pop().unwrap(), &soft).unwrap();
        let peak = want.iter().fold(0f32, |m, v| m.max(v.abs()));
        assert!(peak > 0.0 && got.iter().zip(&want).all(|(a, b)| (a * SOFT_GAIN - b).abs() < 0.01 * peak));

        // more than a second of silence before the voice: the first step hears only the silence, the voice decides
        let late: Vec<f32> = [vec![0.005; 24000], sound(0.05).iter().map(|v| v * 0.3).collect()].concat();
        assert!(noisy(&late) && gain_for(&late[..AT_ONCE]) == SOFT_GAIN);
        ear.pace = 0.0;
        assert!(ear.feed(&late).is_ok());
        assert_eq!(ear.streams.last().unwrap().gain, 1.0);
    }
}
