//! Zipformer transducer (icefall export, the file set sherpa-onnx reads: encoder, decoder, joiner, tokens.txt), used
//! for Vietnamese speech. Kaldi's log-mel features, the encoder, and greedy decoding: at every encoder frame the
//! joiner scores the tokens given the last two written ones; token 0 (blank) writes nothing.
//! Same steps as sherpa-onnx's greedy search (examples/zipformer_check.rs compares the texts on real clips).

use crate::onnx::tensor::{Data, Tensor};
use crate::onnx::Session;
use std::collections::HashMap;

const SR: usize = 16000;
const SHIFT: usize = 160; // 10 ms
const WINDOW: usize = 400; // 25 ms
const FFT: usize = 512;
const BINS: usize = 80;
const LOW: f64 = 20.0;
/// the upper end sherpa-onnx uses for its recognition models
const HIGH: f64 = 7600.0;
const PREEMPH: f64 = 0.97;
/// the encoder's first layers need 9 frames for one output frame
const LEAST_FRAMES: usize = 9;
const BLANK: usize = 0;
const UNKNOWN: usize = 2;
/// What the Vietnamese model writes for a door, a fan or an alarm: one of these words alone for 69% of 1,487 sounds
/// without a voice ("ừ" = yes for 61%), with a score as high as for speech. Such a lone word counts only when the
/// sound has a voice in it ([`voice`]); longer texts and other words are never touched.
const SOUND_WORDS: [&str; 7] = ["ừ", "à", "đây", "từ", "tức", "ơ", "ờ"];

pub struct Zipformer {
    pub encoder: Session,
    pub decoder: Session,
    pub joiner: Session,
    pub vocab: Vec<String>,
    /// when nothing was written: decoded once more with this taken off the score of "nothing" (blank); 0: not done
    blank_less: f32,
    fbank: Fbank,
}

/// Kaldi's log-mel features (povey window, snip_edges = false)
pub struct Fbank {
    window: Vec<f64>,
    /// per mel band: the first FFT bin and the weights from there
    mel: Vec<(usize, Vec<f64>)>,
}

#[derive(Debug, Default, Clone)]
pub struct Output {
    pub text: String,
    /// mean log probability of the written tokens (0 when nothing was written)
    pub log_prob: f64,
    pub tokens: usize,
    /// the lone word that was dropped because the sound has no voice in it (`text` is empty then)
    pub sound: Option<String>,
    pub feat_ms: u64,
    pub enc_ms: u64,
    pub dec_ms: u64,
}

/// Kaldi's mel bands: triangles in mel over the bins below the Nyquist one.
fn mel_bands(high: f64) -> Vec<(usize, Vec<f64>)> {
    let mel = |f: f64| 1127.0 * (1.0 + f / 700.0).ln();
    let (lo, step) = (mel(LOW), (mel(high) - mel(LOW)) / (BINS + 1) as f64);
    (0..BINS).map(|b| {
        let (left, center, right) = (lo + b as f64 * step, lo + (b + 1) as f64 * step, lo + (b + 2) as f64 * step);
        let w: Vec<f64> = (0..FFT / 2).map(|i| {
            let m = mel(i as f64 * SR as f64 / FFT as f64);
            if m <= left || m >= right { 0.0 } else if m <= center { (m - left) / (center - left) } else { (right - m) / (right - center) }
        }).collect();
        let first = w.iter().position(|&v| v > 0.0).unwrap_or(0);
        let last = w.iter().rposition(|&v| v > 0.0).unwrap_or(0);
        (first, w[first..=last].to_vec())
    }).collect()
}

/// Is there a spoken syllable in the sound? 0 and above = yes. Looks at the longest stretch of 32 ms frames that repeat
/// with a voice's period (70 to 400 Hz; the peak rule of the app's Voicing.java) and weighs how clearly it repeats, how
/// far it stands above the quiet parts, how close its pitch is to a speaking voice, whether it is one single line (a
/// beep) and whether it goes on for more than 0.8 s (a hum). The weights were fitted on half of 730 real Vietnamese
/// "ừ/ờ/à" (clean and with sounds around them) and 1,000 sounds without a voice, and checked on the other half: 97% of
/// the clean fillers and 5% of the sounds pass.
pub fn voice(pcm: &[f32]) -> f64 {
    const FRAME: usize = 512;
    const LAGS: std::ops::RangeInclusive<usize> = SR / 400..=SR / 70;
    let last = *LAGS.end() + 1;
    let hann: Vec<f64> = (0..FRAME).map(|i| 0.5 - 0.5 * (2.0 * std::f64::consts::PI * i as f64 / (FRAME - 1) as f64).cos()).collect();
    let mut levels = Vec::new();
    let (mut best, mut run): (Vec<[f64; 4]>, Vec<[f64; 4]>) = (Vec::new(), Vec::new()); // [clearness, period, level, share of the strongest line]
    for x in (0..).map(|i| i * FRAME).take_while(|s| s + FRAME + last <= pcm.len()).map(|s| &pcm[s..s + FRAME + last]) {
        let energy = |a: &[f32]| a.iter().map(|&v| v as f64 * v as f64).sum::<f64>();
        let e0 = energy(&x[..FRAME]);
        levels.push(10.0 * (e0 / FRAME as f64 + 1e-12).log10());
        let mut peak = (0.0, 0);
        if e0 >= 1e-8 {
            let r: Vec<f64> = (0..=last).map(|lag| {
                if lag == 0 { return 0.0; }
                let y = &x[lag..lag + FRAME];
                x.iter().zip(y).map(|(&a, &b)| a as f64 * b as f64).sum::<f64>() / (e0 * energy(y)).max(1e-60).sqrt()
            }).collect();
            let mut low = f64::MAX;
            for lag in 1..last {
                if LAGS.contains(&lag) && r[lag] >= r[lag - 1] && r[lag] >= r[lag + 1] && r[lag] - low >= 0.5 && r[lag] > peak.0 { peak = (r[lag], lag); }
                low = low.min(r[lag]);
            }
        }
        if peak.0 < 0.5 { run.clear(); continue; }
        let (mut re, mut im): (Vec<f64>, Vec<f64>) = (x.iter().zip(&hann).map(|(&a, w)| a as f64 * w).collect(), vec![0.0; FRAME]);
        crate::parakeet::fft(&mut re, &mut im);
        let power: Vec<f64> = (0..=FRAME / 2).map(|i| re[i] * re[i] + im[i] * im[i]).collect();
        let top = (3..power.len()).fold(2, |k, i| if power[i] > power[k] { i } else { k });
        let line = power[top - 2..(top + 3).min(power.len())].iter().sum::<f64>() / power.iter().sum::<f64>();
        if run.last().map_or(false, |f| (peak.1 as f64 / f[1] - 1.0).abs() >= 0.2) { run.clear(); }
        run.push([peak.0, peak.1 as f64, *levels.last().unwrap(), line]);
        if run.len() > best.len() { best = run.clone(); }
    }
    if best.is_empty() { return -99.0; }
    levels.sort_by(f64::total_cmp);
    let mean = |f: &dyn Fn(&[f64; 4]) -> f64| best.iter().map(f).sum::<f64>() / best.len() as f64;
    let clear = best.iter().map(|f| f[0]).fold(0.0, f64::max);
    let above = (mean(&|f| f[2]) - levels[(levels.len() - 1) / 10]).clamp(0.0, 20.0);
    let pitch = (mean(&|f| SR as f64 / f[1]) / 150.0).log2().abs();
    13.5 * clear + 0.05 * above - 2.4 * pitch - 5.7 * mean(&|f| f[3]) - if best.len() > 25 { 5.7 } else { 0.0 } - 8.2
}

impl Fbank {
    /// `high`: the upper end of the highest band in Hz, as the model was trained with
    pub fn new(high: f64) -> Fbank {
        Fbank { window: (0..WINDOW).map(|i| (0.5 - 0.5 * (2.0 * std::f64::consts::PI * i as f64 / (WINDOW - 1) as f64).cos()).powf(0.85)).collect(), mel: mel_bands(high) }
    }

    /// log-mel features [frames][80] flat: one frame per 10 ms, the sound mirrored at both ends (Kaldi's snip_edges = false)
    pub fn features(&self, pcm: &[f32]) -> (Vec<f32>, usize) {
        let n = pcm.len();
        let frames = (n + SHIFT / 2) / SHIFT;
        let mut out = vec![0f32; frames * BINS];
        crate::onnx::par::for_rows(&mut out, BINS, |f, row| {
            let start = (f * SHIFT + SHIFT / 2) as isize - (WINDOW / 2) as isize;
            let (mut re, mut im) = (vec![0f64; FFT], vec![0f64; FFT]);
            for (k, r) in re[..WINDOW].iter_mut().enumerate() {
                let mut i = start + k as isize;
                while i < 0 || i >= n as isize { i = if i < 0 { -i - 1 } else { 2 * n as isize - 1 - i }; }
                *r = pcm[i as usize] as f64;
            }
            let mean = re[..WINDOW].iter().sum::<f64>() / WINDOW as f64;
            for r in re[..WINDOW].iter_mut() { *r -= mean; }
            for k in (0..WINDOW).rev() { re[k] = (re[k] - PREEMPH * re[k.saturating_sub(1)]) * self.window[k]; }
            crate::parakeet::fft(&mut re, &mut im);
            for (v, (first, w)) in row.iter_mut().zip(&self.mel) {
                let e: f64 = w.iter().enumerate().map(|(i, &q)| q * (re[first + i] * re[first + i] + im[first + i] * im[first + i])).sum();
                *v = e.max(f32::EPSILON as f64).ln() as f32;
            }
        });
        (out, frames)
    }
}

impl Zipformer {
    /// `prefix`: what the names of the four files in `dir` start with (VietASR_encoder.int8.onnx: "VietASR_")
    pub fn load(dir: &str, prefix: &str, blank_less: f32) -> Result<Zipformer, String> {
        let path = |f: &str| std::path::Path::new(dir).join(format!("{prefix}{f}")).to_string_lossy().into_owned();
        let tokens = std::fs::read_to_string(path("tokens.txt")).map_err(|e| format!("tokens.txt: {e}"))?;
        let mut vocab = Vec::new();
        for (i, line) in tokens.lines().enumerate() {
            let (piece, id) = line.rsplit_once(' ').ok_or_else(|| format!("tokens.txt line {}: no number", i + 1))?;
            if id.trim().parse() != Ok(i) { return Err(format!("tokens.txt line {}: number {id}", i + 1)); }
            vocab.push(piece.to_string());
        }
        Ok(Zipformer {
            encoder: Session::load_packed(&path("encoder.int8.onnx"), 1)?,
            decoder: Session::load_with_level(&path("decoder.int8.onnx"), 1)?,
            joiner: Session::load_with_level(&path("joiner.int8.onnx"), 1)?,
            vocab,
            blank_less,
            fbank: Fbank::new(HIGH),
        })
    }

    pub fn features(&self, pcm: &[f32]) -> (Vec<f32>, usize) { self.fbank.features(pcm) }

    /// the encoder output [frames][d] flat, and d
    pub fn encode(&self, feats: Vec<f32>, frames: usize) -> Result<(Vec<f32>, usize), String> {
        let inp = HashMap::from([("x".to_string(), Tensor::f32(vec![1, frames, BINS], feats)), ("x_lens".to_string(), Tensor::i64(vec![1], vec![frames as i64]))]);
        let e = crate::onnx::pool::while_hearing(|| self.encoder.run_outputs(inp))?.remove("encoder_out").ok_or("encoder_out missing")?;
        let d = *e.shape.last().ok_or("encoder_out has no shape")?;
        match e.data { Data::F32(v) => Ok((v, d)), _ => Err("encoder_out is not float".into()) }
    }

    fn one(s: &Session, inp: HashMap<String, Tensor>) -> Result<Tensor, String> { s.run(inp)?.into_iter().next().ok_or_else(|| "no output".into()) }

    /// Greedy decoding of the encoder output with `less` taken off the score of blank: the text, the sum of the log
    /// probabilities of its tokens and their number.
    fn decode(&self, enc: &[f32], d: usize, less: f32) -> Result<(String, f64, usize), String> {
        let predict = |a: i64, b: i64| Self::one(&self.decoder, HashMap::from([("y".to_string(), Tensor::i64(vec![1, 2], vec![a, b]))]));
        let mut last = [-1, BLANK as i64]; // nothing written yet (the decoder reads -1 as "no token")
        let mut pred = predict(last[0], last[1])?;
        let (mut text, mut sum, mut tokens) = (String::new(), 0f64, 0usize);
        for frame in enc.chunks_exact(d) {
            let y = Self::one(&self.joiner, HashMap::from([("encoder_out".to_string(), Tensor::f32(vec![1, d], frame.to_vec())), ("decoder_out".to_string(), pred.clone())]))?;
            let y = y.as_f32()?;
            let (mut k, mut top) = (BLANK, y[BLANK] - less);
            for i in 1..y.len() { if y[i] > top { (k, top) = (i, y[i]); } }
            if k == BLANK || k == UNKNOWN { continue; }
            sum -= y.iter().map(|&v| ((v - y[k]) as f64).exp()).sum::<f64>().ln();
            tokens += 1;
            text.push_str(self.vocab.get(k).map_or("", |s| s));
            last = [last[1], k as i64];
            pred = predict(last[0], last[1])?;
        }
        Ok((text.replace('\u{2581}', " ").trim().to_string(), sum, tokens))
    }

    pub fn transcribe(&self, pcm: &[f32]) -> Result<Output, String> {
        let t0 = std::time::Instant::now();
        let (feats, frames) = self.features(pcm);
        if frames < LEAST_FRAMES { return Ok(Output::default()); }
        let t1 = std::time::Instant::now();
        let (enc, d) = self.encode(feats, frames)?;
        let t2 = std::time::Instant::now();
        let (mut text, mut sum, mut tokens) = self.decode(&enc, d, 0.0)?;
        if tokens == 0 && self.blank_less > 0.0 { (text, sum, tokens) = self.decode(&enc, d, self.blank_less)?; }
        let sound = (SOUND_WORDS.contains(&text.to_lowercase().as_str()) && voice(pcm) < 0.0).then(|| std::mem::take(&mut text));
        let ms = |a: std::time::Instant, b: std::time::Instant| (b - a).as_millis() as u64;
        Ok(Output { text, sound, log_prob: if tokens == 0 { 0.0 } else { sum / tokens as f64 }, tokens,
                    feat_ms: ms(t0, t1), enc_ms: ms(t1, t2), dec_ms: t2.elapsed().as_millis() as u64 })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::f64::consts::PI;

    /// half a second of `f` between quiet parts, with a trace of noise
    fn clip(f: impl Fn(f64) -> f64) -> Vec<f32> {
        let mut seed = 1u32;
        (0..SR * 3 / 2).map(|i| {
            seed = seed.wrapping_mul(1664525).wrapping_add(1013904223);
            let hiss = (seed >> 16) as f64 / 65536.0 - 0.5;
            (0.002 * hiss + if (SR / 2..SR).contains(&i) { 0.1 * f(i as f64 / SR as f64) } else { 0.0 }) as f32
        }).collect()
    }

    #[test]
    fn a_vowel_is_a_voice_and_a_beep_is_not() {
        // a vocal-fold tone with its overtones, falling from 170 to 130 Hz as in "ừ"
        let vowel = clip(|t| (1..12).map(|k| (2.0 * PI * k as f64 * (210.0 * t - 40.0 * t * t)).sin() / k as f64).sum());
        assert!(voice(&vowel) >= 0.0, "{}", voice(&vowel));
        for (name, x) in [("beep", clip(|t| (2.0 * PI * 1000.0 * t).sin())), ("hiss", clip(|_| 0.0)), ("silence", vec![0.0; SR]), ("nothing", vec![]),
                          ("hum", (0..SR * 3).map(|i| (0.1 * (2.0 * PI * 100.0 * i as f64 / SR as f64).sin()) as f32).collect())] {
            assert!(voice(&x) < 0.0, "{name}: {}", voice(&x));
        }
    }

    #[test]
    fn mel_bands_cover_the_range_once() {
        let m = mel_bands(HIGH);
        assert_eq!(m.len(), BINS);
        // inside the range the falling side of one triangle and the rising side of the next add up to 1
        let mut sum = vec![0.0; FFT / 2];
        for (first, w) in &m { for (i, v) in w.iter().enumerate() { sum[first + i] += v; } }
        let (lo, hi) = (m[1].0 + 1, m[BINS - 1].0);
        assert!(sum[lo..hi].iter().all(|v| (v - 1.0).abs() < 1e-9), "{sum:?}");
    }
}
