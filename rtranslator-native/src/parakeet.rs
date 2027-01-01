//! magi.265: Parakeet TDT (dena-ai/parakeet-tdt_ctc-0.6b-ja-dialogue) recognition in one native call:
//! features, the encoder, and the greedy TDT decoding with the hotwords. The joint runs one frame at a time: a run over
//! several frames quantizes them together and differed by up to 1.9 (magi.264 windows, removed in magi.266).
//! It was compared step for step with the Java loop it replaced (magi.265 to 662), which is gone.

use crate::onnx::tensor::{Data, Tensor};
use crate::onnx::Session;
use std::collections::HashMap;

pub const MAX_SYMBOLS: usize = 10;

pub struct Parakeet {
    pub n_fft: usize,
    pub hop: usize,
    pub features: usize,
    pub preemph: f32,
    pub log_guard: f32,
    pub blank: usize,
    pub vocab_size: usize,
    pub pred_layers: usize,
    pub pred_hidden: usize,
    pub durations: Vec<i32>,
    pub mel_fb: Vec<f32>,
    pub window: Vec<f32>,
    pub vocab: Vec<String>,
    /// The CPU encoder (about 640 MB of weights). None after release_encoder (the TPU does the encoding): encode()
    /// loads it again from `enc_path` when a part needs it.
    encoder: std::sync::RwLock<Option<std::sync::Arc<Session>>>,
    enc_path: String,
    pub pred_net: Session,
    pub joint: Session,
    /// magi.267: the CTC head (ctc_w.bin [V+1][D] f32, ctc_b.bin), optional: CTC word spotting of the names
    pub ctc: Option<(Vec<f32>, Vec<f32>)>,
    /// care terms put right by their sound after the decoding (sound_repair.rs; needs the CTC head), None: off
    pub sound: std::sync::RwLock<Option<std::sync::Arc<crate::sound_repair::SoundTerms>>>,
    /// the user's own words, put right before the care terms (my_words.rs; needs the CTC head), None: off
    pub mine: std::sync::RwLock<Option<std::sync::Arc<crate::my_words::MyWords>>>,
    /// care terms chosen by the sentence and the sounds heard as well (sentence_repair.rs), None: off
    pub sentence: std::sync::RwLock<Option<std::sync::Arc<crate::sentence_repair::SentenceTerms>>>,
    /// whether sound_language.rs has weights for this model
    tells_vietnamese: bool,
}

#[derive(Debug, Default, Clone)]
pub struct Output {
    pub text: String,
    pub log_prob: f64,
    pub feat_ms: u64,
    pub enc_ms: u64,
    pub dec_ms: u64,
    pub frames: usize,
    pub tokens: usize,
    pub pred_runs: usize,
    pub joint_runs: usize,
    /// names put in by CTC word spotting
    pub spotted: usize,
    /// magi.365 (CTC_CHECK on and a CTC head): the CTC head's greedy text over the whole part, and the part of it
    /// after the transducer's last written frame (the whole CTC text when the transducer wrote nothing)
    pub ctc_text: Option<String>,
    pub ctc_tail: String,
    /// the frames of the transducer's last piece and of the first piece of `ctc_tail`; None without a tail
    pub tail_at: Option<(usize, usize)>,
    /// the terms put right by their sound, and the time it took to look for them
    pub fixes: Vec<crate::sound_repair::Fix>,
    pub fix_ms: f64,
    /// above 0: the part sounds Vietnamese (sound_language.rs); None: no weights for this model
    pub vietnamese: Option<f32>,
    /// how sure the CTC head was of its own best path: its log probability over the whole part for each piece the
    /// transducer wrote (silence adds nothing to it). None: no CTC head, its output not needed, or nothing written
    pub ctc_sure: Option<f64>,
    /// a cut between two sentences of the part (flow::cut::sentence_cut): where the audio is cut in ms, and where the
    /// text of the first of the two parts ends, in UTF-16 units of `text`
    pub sentence_cut: Option<(i64, usize)>,
}

/// magi.365: the CTC head read as a second opinion on every part (setting parakeetCtcCheck, off by default). The
/// transducer decodes with a prediction network that can stop writing after a pause (the habit of models trained on
/// broadcast speech: the second sentence left out, device 12-16 14:35:20); the CTC head of the same encoder decides
/// each frame on its own, so what it wrote after the transducer's last written frame is what the transducer skipped.
/// No threshold to tune: the model's own two heads are compared.
pub static CTC_CHECK: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);
/// only how sure the CTC head was (`Output::ctc_sure`), without its text or tail: the Nepali model, which has no check
pub static CTC_SURE: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);
/// set while a hearing ahead of the cut is no longer wanted (the part itself waits behind it): the encoder on the CPU
/// ends with an error at its next operator, the decoding loop at its next frame. The caller clears it before the next part
pub static STOP: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);

fn floats(path: &std::path::Path) -> Result<Vec<f32>, String> {
    let b = std::fs::read(path).map_err(|e| format!("{}: {e}", path.display()))?;
    Ok(b.chunks_exact(4).map(|c| f32::from_le_bytes([c[0], c[1], c[2], c[3]])).collect())
}

/// the numbers of config.json (flat JSON: no parser needed)
fn json_num(s: &str, key: &str) -> Option<f64> {
    let i = s.find(&format!("\"{key}\""))? + key.len() + 2;
    let rest = s[i..].trim_start().strip_prefix(':')?.trim_start();
    let end = rest.find(|c: char| !(c.is_ascii_digit() || "+-.eE".contains(c))).unwrap_or(rest.len());
    rest[..end].parse().ok()
}

fn json_str<'a>(s: &'a str, key: &str) -> Option<&'a str> {
    let i = s.find(&format!("\"{key}\""))? + key.len() + 2;
    let rest = s[i..].trim_start().strip_prefix(':')?.trim_start().strip_prefix('"')?;
    Some(&rest[..rest.find('"')?])
}

fn json_ints(s: &str, key: &str) -> Option<Vec<i32>> {
    let i = s.find(&format!("\"{key}\""))? + key.len() + 2;
    let rest = s[i..].trim_start().strip_prefix(':')?.trim_start().strip_prefix('[')?;
    let body = &rest[..rest.find(']')?];
    body.split(',').map(|x| x.trim().parse().ok()).collect()
}

impl Parakeet {
    pub fn load(dir: &str) -> Result<Parakeet, String> { Self::load_with(dir, true) }

    /// `with_encoder` false: as after release_encoder, the first part that needs the CPU encoder loads it
    pub fn load_with(dir: &str, with_encoder: bool) -> Result<Parakeet, String> {
        let d = std::path::Path::new(dir);
        let cfg = std::fs::read_to_string(d.join("config.json")).map_err(|e| format!("config.json: {e}"))?;
        let num = |k: &str| json_num(&cfg, k).ok_or_else(|| format!("config.json: {k}"));
        if json_str(&cfg, "normalize").unwrap_or("per_feature") != "per_feature" || json_str(&cfg, "pad_mode").unwrap_or("constant") != "constant" {
            return Err("unexpected preprocessing in config.json".into());
        }
        let n_fft = num("n_fft")? as usize;
        let features = num("features")? as usize;
        let mel_fb = floats(&d.join("mel_fb.bin"))?;
        if mel_fb.len() != features * (n_fft / 2 + 1) { return Err(format!("mel_fb.bin has {} values", mel_fb.len())); }
        let w = floats(&d.join("window.bin"))?;
        let mut window = vec![0f32; n_fft];
        let off = (n_fft - w.len()) / 2;
        window[off..off + w.len()].copy_from_slice(&w);
        let vocab: Vec<String> = std::fs::read_to_string(d.join("vocab.txt")).map_err(|e| format!("vocab.txt: {e}"))?.split('\n').map(|s| s.to_string()).collect();
        let durations = json_ints(&cfg, "durations").filter(|v| !v.is_empty()).unwrap_or(vec![0, 1, 2, 3, 4]);
        let path = |f: &str| d.join(f).to_string_lossy().into_owned();
        let enc_path = path("encoder.int8.onnx");
        let encoder = std::sync::RwLock::new(if with_encoder { Some(std::sync::Arc::new(Session::load_packed(&enc_path, 1)?)) } else { None });
        let pred_net = Session::load_with_level(&path("decoder.int8.onnx"), 1)?;
        let joint = Session::load_with_level(&path("joint.int8.onnx"), 1)?;
        let ctc = match (floats(&d.join("ctc_w.bin")), floats(&d.join("ctc_b.bin"))) {
            (Ok(w), Ok(b)) if !b.is_empty() && w.len() % b.len() == 0 => Some((w, b)),
            _ => None,
        };
        let tells_vietnamese = ctc.as_ref().is_some_and(|(_, b)| crate::sound_language::fits(b));
        Ok(Parakeet {
            n_fft,
            hop: num("hop")? as usize,
            features,
            preemph: json_num(&cfg, "preemph").unwrap_or(0.97) as f32,
            log_guard: json_num(&cfg, "log_zero_guard").unwrap_or(2f64.powi(-24)) as f32,
            blank: num("blank")? as usize,
            vocab_size: num("vocab_size")? as usize,
            pred_layers: num("pred_layers")? as usize,
            pred_hidden: num("pred_hidden")? as usize,
            durations,
            mel_fb,
            window,
            vocab,
            encoder,
            enc_path,
            pred_net,
            joint,
            ctc,
            sound: Default::default(),
            mine: Default::default(), sentence: Default::default(),
            tells_vietnamese,
        })
    }

    /// log-mel features [features][frames] flat (row = feature), frames = samples / hop + 1. The frames are
    /// independent until the normalisation: computed by the cores in parallel
    pub fn features(&self, pcm: &[f32]) -> (Vec<f32>, usize) { self.features_valid(pcm, usize::MAX) }

    /// magi.267: `valid` samples are speech, the rest appended silence (tail padding): the normalisation's mean and
    /// deviation over the speech's frames only, the padding's frames 0 after it (NeMo PR #15562: padded frames
    /// normalised with the valid frames' statistics, then masked). usize::MAX: all frames, as before
    pub fn features_valid(&self, pcm: &[f32], valid: usize) -> (Vec<f32>, usize) {
        let n = pcm.len();
        let mut x = vec![0f32; n];
        if n > 0 { x[0] = pcm[0]; }
        for i in 1..n { x[i] = pcm[i] - self.preemph * pcm[i - 1]; }
        let frames = n / self.hop + 1;
        let nf = self.features;
        // frame-major while computing: each thread writes its own frames
        let mut fm = vec![0f32; frames * nf];
        let threads = crate::onnx::pool::cpu_count().clamp(1, 8); // magi.278: sysfs once, not the cgroup (avc denied at every call);
        let per = frames.div_ceil(threads).max(1);
        std::thread::scope(|s| {
            for (ci, chunk) in fm.chunks_mut(per * nf).enumerate() {
                let x = &x;
                s.spawn(move || {
                    let n_fft = self.n_fft;
                    let bins = n_fft / 2 + 1;
                    let pad = n_fft / 2;
                    let mut re = vec![0f64; n_fft];
                    let mut im = vec![0f64; n_fft];
                    let mut power = vec![0f64; bins];
                    for (li, out) in chunk.chunks_mut(nf).enumerate() {
                        let f = ci * per + li;
                        let start = (f * self.hop) as isize - pad as isize;
                        for k in 0..n_fft {
                            let i = start + k as isize;
                            re[k] = if i >= 0 && (i as usize) < n { x[i as usize] as f64 * self.window[k] as f64 } else { 0.0 };
                            im[k] = 0.0;
                        }
                        fft(&mut re, &mut im);
                        for b in 0..bins { power[b] = re[b] * re[b] + im[b] * im[b]; }
                        for m in 0..nf {
                            let row = &self.mel_fb[m * bins..(m + 1) * bins];
                            let mut acc = 0f64;
                            // Java: s += melFb[...] * power[b] with a float times a double: the float widened
                            for b in 0..bins { acc += row[b] as f64 * power[b]; }
                            out[m] = (acc + self.log_guard as f64).ln() as f32;
                        }
                    }
                });
            }
        });
        let mut mel = vec![0f32; nf * frames];
        let sf = if valid >= n { frames } else { (valid / self.hop + 1).min(frames) };
        for m in 0..nf {
            let mut mean = 0f64;
            for f in 0..sf { mean += fm[f * nf + m] as f64; }
            mean /= sf as f64;
            let mut var = 0f64;
            for f in 0..sf { let d = fm[f * nf + m] as f64 - mean; var += d * d; }
            let std = (var / (sf.saturating_sub(1).max(1)) as f64).sqrt() + 1e-5;
            for f in 0..sf { mel[m * frames + f] = ((fm[f * nf + m] as f64 - mean) / std) as f32; }
        }
        (mel, frames)
    }

    fn predict(&self, last: usize, h: &[f32], c: &[f32]) -> Result<[Vec<f32>; 3], String> {
        let mut inp = HashMap::new();
        let sh = vec![self.pred_layers, 1, self.pred_hidden];
        inp.insert("targets".to_string(), Tensor { shape: vec![1, 1], data: Data::I32(vec![last as i32]) });
        inp.insert("h_in".to_string(), Tensor::f32(sh.clone(), h.to_vec()));
        inp.insert("c_in".to_string(), Tensor::f32(sh, c.to_vec()));
        let mut r = self.pred_net.run(inp)?.into_iter();
        let mut take = || -> Result<Vec<f32>, String> { Ok(r.next().ok_or("prediction output missing")?.as_f32()?.to_vec()) };
        Ok([take()?, take()?, take()?])
    }

    fn joint_run(&self, frames: Vec<f32>, n: usize, d: usize, pred: &[f32]) -> Result<Vec<f32>, String> {
        let mut inp = HashMap::new();
        inp.insert("encoder_frame".to_string(), Tensor::f32(vec![1, n, d], frames));
        inp.insert("pred".to_string(), Tensor::f32(vec![1, 1, pred.len()], pred.to_vec()));
        Ok(self.joint.run(inp)?.into_iter().next().ok_or("joint output missing")?.as_f32()?.to_vec())
    }

    /// The features in the form an encoder of one fixed length takes (the TPU trial): frame-major [t][features], and the
    /// mask, 1 for the frames `encode` is given (all the sound's frames, the appended silence too, as its `length`
    /// says) and 0 for the filling up to `t`. With them the frames. None when the sound has more than `t` frames
    pub fn features_fixed(&self, pcm: &[f32], valid: usize, t: usize) -> Option<(Vec<f32>, Vec<f32>, usize)> {
        if pcm.len() / self.hop + 1 > t { return None; }
        let (mel, frames) = self.features_valid(pcm, valid);
        let nf = self.features;
        let mut x = vec![0f32; t * nf];
        for m in 0..nf { for f in 0..frames { x[f * nf + m] = mel[m * frames + f]; } }
        let mut mask = vec![0f32; t];
        mask[..frames].fill(1.0);
        Some((x, mask, frames))
    }

    /// whether the CPU encoder's weights are in memory
    pub fn has_encoder(&self) -> bool { self.encoder.read().unwrap_or_else(|e| e.into_inner()).is_some() }

    /// The CPU encoder, loaded again if it was let go.
    pub fn need_encoder(&self) -> Result<std::sync::Arc<Session>, String> {
        if let Some(e) = self.encoder.read().unwrap_or_else(|e| e.into_inner()).as_ref() { return Ok(e.clone()); }
        let mut g = self.encoder.write().unwrap_or_else(|e| e.into_inner());
        if let Some(e) = g.as_ref() { return Ok(e.clone()); }
        let t = std::time::Instant::now();
        let e = std::sync::Arc::new(Session::load_packed(&self.enc_path, 1)?);
        crate::log::info("parakeet", &format!("CPU encoder loaded again in {} ms", t.elapsed().as_millis()));
        *g = Some(e.clone());
        Ok(e)
    }

    /// Lets the CPU encoder's weights go (a run under way keeps them until it ends) and gives the memory back to the
    /// system; false when it was not loaded.
    pub fn release_encoder(&self) -> bool {
        let had = self.encoder.write().unwrap_or_else(|e| e.into_inner()).take().is_some();
        if had { crate::MEMORY.trim(); }
        had
    }

    /// the encoder output transposed to frame-major [t][d] and its valid length
    pub fn encode(&self, mel: Vec<f32>, frames: usize) -> Result<(Vec<f32>, usize, usize), String> {
        let mut inp = HashMap::new();
        let encoder = self.need_encoder()?;
        let names = encoder.input_names();
        let pick = |want: &str, pos: usize| names.iter().find(|n| *n == want).cloned().unwrap_or_else(|| names[pos].clone());
        inp.insert(pick("audio_signal", 0), Tensor::f32(vec![1, self.features, frames], mel));
        inp.insert(pick("length", 1), Tensor::i64(vec![1], vec![frames as i64]));
        // run_outputs: a run over 300 ms logs its slowest operators (rt_profile), as the sessions did through jni_ort
        // STOP ends it at its next operator: a hearing nobody waits for used to finish its encoder first
        let mut all = crate::onnx::with_terminate_flag(Some(&STOP), || crate::onnx::pool::while_hearing(|| encoder.run_outputs(inp)))?;
        let g = &encoder.model.graph;
        let out: Vec<Tensor> = g.outputs.iter().map(|o| all.remove(o).or_else(|| g.initializers.get(o).cloned()).ok_or_else(|| format!("output {o} not produced"))).collect::<Result<_, _>>()?;
        drop(all);
        let e = &out[0];
        let (d, t) = (e.shape[1], e.shape[2]);
        let v = e.as_f32()?;
        let mut len = t;
        if let Some(l) = out.get(1) { if let Ok(x) = l.to_i64_vec() { if let Some(&x) = x.first() { len = (x.max(0) as usize).min(t); } } }
        let mut fmj = vec![0f32; t * d];
        for dd in 0..d { for tt in 0..t { fmj[tt * d + dd] = v[dd * t + tt]; } }
        Ok((fmj, d, len))
    }

    /// greedy TDT decoding as ParakeetJa.transcribe (split decoder)
    pub fn decode(&self, enc: &[f32], d: usize, len: usize, hw: Option<&mut Hotwords>) -> Result<(String, f64, usize, usize, usize), String> {
        self.decode_pieces(enc, d, len, hw).map(|(a, b, c, e, f, _)| (a, b, c, e, f))
    }

    /// decode, with the written pieces and the frame each was written at
    pub fn decode_pieces(&self, enc: &[f32], d: usize, len: usize, hw: Option<&mut Hotwords>) -> Result<(String, f64, usize, usize, usize, Vec<(usize, usize)>), String> {
        let n_tok = self.vocab_size + 1;
        let mut text = String::new();
        let (mut log_sum, mut tokens) = (0f64, 0usize);
        let st = self.pred_layers * self.pred_hidden;
        let mut last = self.blank;
        let mut hw = hw;
        if let Some(h) = hw.as_deref_mut() { h.reset(); }
        let mut pred = self.predict(last, &vec![0f32; st], &vec![0f32; st])?;
        let (mut pred_runs, mut joint_runs) = (1usize, 0usize);
        let (mut t, mut emitted) = (0usize, 0usize);
        let mut written: Vec<(usize, usize)> = Vec::new();
        let mut boosted = Vec::new();
        while t < len {
            if STOP.load(std::sync::atomic::Ordering::Relaxed) { return Err("stopped: the part waits".into()); }
            let one = self.joint_run(enc[t * d..(t + 1) * d].to_vec(), 1, d, &pred[0])?;
            joint_runs += 1;
            let logits: &[f32] = &one;
            if logits.len() < n_tok { return Err(format!("joint gave {} values for {n_tok} tokens", logits.len())); }
            let pick: &[f32] = match hw.as_deref() {
                Some(h) if h.active() => { boosted.clear(); boosted.extend_from_slice(logits); h.boost(&mut boosted, n_tok); &boosted }
                _ => logits,
            };
            let mut tok = 0;
            // magi.272: a NaN first value no longer wins every comparison (it emitted piece 0 each frame)
            for k in 1..n_tok { if pick[k] > pick[tok] || pick[tok].is_nan() { tok = k; } }
            // A/B (magi.276 measurement, off by default): the boost turned the model's blank into a piece
            let ab = AB_MODE.load(std::sync::atomic::Ordering::Relaxed);
            let mut flipped = false;
            if ab != 0 && tok != self.blank {
                let mut raw = 0;
                for k in 1..n_tok { if logits[k] > logits[raw] || logits[raw].is_nan() { raw = k; } }
                if raw == self.blank {
                    flipped = true;
                    if ab & 2 != 0 && logits[self.blank] - logits[tok] > AB_MARGIN { tok = self.blank; flipped = false; }
                }
            }
            let mut step = 0;
            if logits.len() > n_tok {
                let mut bd = n_tok;
                for k in n_tok + 1..logits.len() { if logits[k] > logits[bd] { bd = k; } }
                let di = bd - n_tok;
                step = if di < self.durations.len() { self.durations[di].max(0) as usize } else { 1 };
            }
            if flipped && ab & 1 != 0 { step = step.min(1); }
            if tok != self.blank {
                let mx = logits[tok] as f64;
                let mut z = 0f64;
                for k in 0..n_tok { z += (logits[k] as f64 - mx).exp(); }
                log_sum += -z.ln();
                tokens += 1;
                written.push((tok, t));
                if tok < self.vocab.len() { text.push_str(&self.vocab[tok]); }
                if let Some(h) = hw.as_deref_mut() { h.emitted(tok); }
                last = tok;
                let [_, h1, c1] = std::mem::take(&mut pred);
                pred = self.predict(last, &h1, &c1)?;
                pred_runs += 1;
                emitted += 1;
            }
            if step > 0 { t += step; emitted = 0; } else if tok == self.blank || emitted >= MAX_SYMBOLS { t += 1; emitted = 0; }
        }
        let out = text.replace('\u{2581}', " ").trim().to_string();
        Ok((out, if tokens == 0 { 0.0 } else { log_sum / tokens as f64 }, tokens, pred_runs, joint_runs, written))
    }

    pub fn transcribe(&self, pcm: &[f32], hw: Option<&mut Hotwords>) -> Result<Output, String> { self.transcribe_valid(pcm, usize::MAX, hw) }

    /// as transcribe, the samples after `valid` appended silence (features_valid)
    pub fn transcribe_valid(&self, pcm: &[f32], valid: usize, hw: Option<&mut Hotwords>) -> Result<Output, String> {
        let t0 = std::time::Instant::now();
        let (mel, frames) = self.features_valid(pcm, valid);
        let t1 = std::time::Instant::now();
        let (enc, d, len) = self.encode(mel, frames)?;
        let t2 = std::time::Instant::now();
        let mut o = self.transcribe_encoded(&enc, d, len, hw)?;
        (o.feat_ms, o.enc_ms) = ((t1 - t0).as_millis() as u64, (t2 - t1).as_millis() as u64);
        Ok(o)
    }

    /// as transcribe, from the encoder's output (encode)
    pub fn transcribe_encoded(&self, enc: &[f32], d: usize, len: usize, hw: Option<&mut Hotwords>) -> Result<Output, String> {
        let t2 = std::time::Instant::now();
        let vietnamese = if self.tells_vietnamese { crate::sound_language::vietnamese(enc, d, len) } else { None };
        let mut hw = hw;
        let (mut text, log_prob, tokens, pred_runs, joint_runs, written) = self.decode_pieces(enc, d, len, hw.as_deref_mut())?;
        let mut spotted = 0;
        let sound = self.sound.read().unwrap_or_else(|e| e.into_inner()).clone();
        let mine = self.mine.read().unwrap_or_else(|e| e.into_inner()).clone();
        let lp = if self.ctc.is_some() && (CTC_CHECK.load(std::sync::atomic::Ordering::Relaxed)
            || CTC_SURE.load(std::sync::atomic::Ordering::Relaxed) || sound.is_some() || mine.is_some() || hw.as_deref().is_some_and(|h| h.names() > 0)) { self.ctc_logprobs(enc, d, len) } else { None };
        let (mut fixes, mut fix_ms) = (vec![], 0.0);
        if let (true, Some(lp)) = (sound.is_some() || mine.is_some(), lp.as_ref()) {
            let begun = std::time::Instant::now();
            let nv = lp.len() / len;
            let names = || hw.as_deref().map_or(&[][..], |h| &h.words).iter().map(|w| w.as_str());
            let mut written = crate::sound_repair::SoundTerms::characters(&written, &self.vocab);
            if let Some(m) = &mine {
                fixes = m.repair(lp, nv, len, &mut written, names());
                if !fixes.is_empty() { text = written.iter().map(|c| c.0).collect::<String>().trim().to_string(); }
            }
            if let Some(s) = &sound {
                let keep = names().chain(mine.iter().flat_map(|m| m.words()));
                let sentence = self.sentence.read().unwrap_or_else(|e| e.into_inner()).clone();
                let more;
                (text, more) = match sentence {
                    Some(x) => x.repair(s, lp, nv, enc, d, len, &written, keep),
                    None => s.repair(lp, nv, len, &written, keep),
                };
                fixes.extend(more);
            }
            fix_ms = begun.elapsed().as_secs_f64() * 1e3;
        }
        let ctc_sure = lp.as_ref().filter(|_| tokens > 0).map(|lp| ctc_best(lp, len) / tokens as f64);
        if let (Some(h), Some(lp)) = (hw.as_deref(), lp.as_ref()) { if h.names() > 0 { (text, spotted) = self.spot(lp, len, h, text); } }
        let (ctc_text, ctc_tail, tail_at) = match lp.as_ref() {
            Some(lp) if CTC_CHECK.load(std::sync::atomic::Ordering::Relaxed) => {
                let last = written.last().map(|w| w.1);
                let (all, tail, at) = self.ctc_greedy(lp, len, last);
                (Some(all), tail, last.zip(at))
            }
            _ => (None, String::new(), None),
        };
        let sentence_cut = {
            let pieces: Vec<(&str, u32)> = written.iter().map(|&(k, t)| (self.vocab[k].as_str(), t as u32)).collect();
            crate::flow::cut::sentence_cut(&pieces, FRAME_MS).and_then(|c| {
                let names: Vec<&str> = pieces.iter().map(|p| p.0).collect();
                let (ends, all) = crate::flow::cut::sentence_ends(&names, c.tokens);
                crate::flow::cut::text_prefix(&text, ends, all).map(|units| (c.at_ms, units))
            })
        };
        let t3 = std::time::Instant::now();
        let ms = |a: std::time::Instant, b: std::time::Instant| (b - a).as_millis() as u64;
        Ok(Output { text, log_prob, feat_ms: 0, enc_ms: 0, dec_ms: ms(t2, t3), frames: len, tokens, pred_runs, joint_runs, spotted, ctc_text, ctc_tail, tail_at, fixes, fix_ms, vietnamese, ctc_sure, sentence_cut })
    }
}

/// the length of an encoder frame (10 ms hop, subsampled by 8)
pub const FRAME_MS: i64 = 80;

/// magi.267: a name is put in when its best CTC alignment is within SPOT_GAP of the greedy CTC path over the same
/// frames (measured: the spoken name -1.1, the other 33 recordings' best -12.7)
pub const SPOT_GAP: f32 = -5.0;

impl Parakeet {
    /// CTC word spotting (Andrusenko & Laptev, Interspeech 2024): for each name, the frames where the CTC head finds
    /// it almost as likely as what it heard; what the greedy CTC path wrote there is replaced in the text by the name
    /// the CTC head's log probabilities [len][V+1], or None without a head
    fn ctc_logprobs(&self, enc: &[f32], d: usize, len: usize) -> Option<Vec<f32>> {
        let (w, bias) = self.ctc.as_ref()?;
        let nv = bias.len();
        if len == 0 || w.len() != nv * d { return None; }
        let mut lp = vec![0f32; len * nv];
        let threads = crate::onnx::pool::cpu_count().clamp(1, 8);
        let per = len.div_ceil(threads);
        std::thread::scope(|sc| {
            for (ci, chunk) in lp.chunks_mut(per * nv).enumerate() {
                sc.spawn(move || {
                    for (r, row) in chunk.chunks_mut(nv).enumerate() {
                        let t = ci * per + r;
                        let x = &enc[t * d..(t + 1) * d];
                        for v in 0..nv { row[v] = bias[v] + w[v * d..(v + 1) * d].iter().zip(x).map(|(a, b)| a * b).sum::<f32>(); }
                        let m = row.iter().cloned().fold(f32::MIN, f32::max);
                        let z = row.iter().map(|v| (v - m).exp()).sum::<f32>().ln() + m;
                        row.iter_mut().for_each(|v| *v -= z);
                    }
                });
            }
        });
        Some(lp)
    }

    /// magi.365: the greedy CTC text of the whole part and of the frames after `last` (all of it when None), and the
    /// frame that tail begins at
    fn ctc_greedy(&self, lp: &[f32], len: usize, last: Option<usize>) -> (String, String, Option<usize>) {
        let nv = self.ctc.as_ref().map(|c| c.1.len()).unwrap_or(0);
        if nv == 0 || lp.len() < len * nv { return (String::new(), String::new(), None); }
        let mut at = None;
        let blank = nv - 1;
        let (mut all, mut tail) = (String::new(), String::new());
        let mut prev = blank;
        for t in 0..len {
            let r = &lp[t * nv..(t + 1) * nv];
            let b = (0..nv).fold(0, |b, i| if r[i] > r[b] { i } else { b });
            if b != blank && b != prev && b < self.vocab.len() {
                all.push_str(&self.vocab[b]);
                // a piece the CTC head begins two frames or more after the transducer's last one: not a shifted copy
                // of the transducer's last piece (the two heads place a piece up to a frame apart)
                if last.is_none_or(|l| t > l + 1) {
                    tail.push_str(&self.vocab[b]);
                    at = at.or(Some(t));
                }
            }
            prev = b;
        }
        let clean = |s: String| s.replace('\u{2581}', " ").trim().to_string();
        (clean(all), clean(tail), at)
    }

    fn spot(&self, lp: &[f32], len: usize, hw: &Hotwords, text: String) -> (String, usize) {
        let Some((_, bias)) = &self.ctc else { return (text, 0) };
        let nv = bias.len();
        if len == 0 || lp.len() < len * nv { return (text, 0); }
        let blank = nv - 1;
        let best: Vec<usize> = (0..len).map(|t| { let r = &lp[t * nv..(t + 1) * nv]; (0..nv).fold(0, |b, i| if r[i] > r[b] { i } else { b }) }).collect();
        let mut text = text;
        let mut n = 0;
        for (k, seq) in hw.seqs.iter().enumerate() {
            let name = &hw.name_text[k];
            if text.contains(name.as_str()) { continue; }
            let ns = 2 * seq.len() + 1;
            let mut top: Option<(f32, usize, usize)> = None;
            for s in 0..len {
                let mut dp = vec![f32::MIN; ns];
                let mut greedy = 0f32;
                for e in s..len.min(s + 6 * seq.len() + 10) {
                    let row = &lp[e * nv..(e + 1) * nv];
                    greedy += row[best[e]];
                    let mut nd = vec![f32::MIN; ns];
                    for st in 0..ns {
                        let tok = if st % 2 == 0 { blank } else { seq[st / 2] };
                        let mut p = if e == s { if st <= 1 { 0.0 } else { f32::MIN } } else { dp[st] };
                        if e > s && st >= 1 { p = p.max(dp[st - 1]); }
                        if e > s && st >= 3 && st % 2 == 1 && seq[st / 2] != seq[st / 2 - 1] { p = p.max(dp[st - 2]); }
                        if p > -1e30 { nd[st] = p + row[tok]; }
                    }
                    dp = nd;
                    let sc = dp[ns - 1].max(dp[ns - 2]);
                    if sc > -1e30 && top.map_or(true, |t| sc - greedy > t.0) { top = Some((sc - greedy, s, e)); }
                }
            }
            let Some((gap, s, e)) = top else { continue };
            if gap < SPOT_GAP { continue; }
            // what the greedy CTC path wrote over those frames
            let mut heard = String::new();
            let mut prev = if s > 0 { best[s - 1] } else { blank };
            for &b in &best[s..=e] { if b != blank && b != prev { heard.push_str(&self.vocab[b]); } prev = b; }
            let heard = heard.replace('\u{2581}', "");
            let hc = heard.chars().count();
            if hc == 0 || hc > name.chars().count() + 2 || heard == *name { continue; }
            if let Some(i) = text.find(heard.as_str()) {
                text.replace_range(i..i + heard.len(), name);
                n += 1;
            }
        }
        (text, n)
    }
}

/// the log probability of the CTC head's best path: the best value of each of the `len` frames, added up
fn ctc_best(lp: &[f32], len: usize) -> f64 {
    lp.chunks_exact((lp.len() / len.max(1)).max(1)).map(|r| r.iter().cloned().fold(f32::NEG_INFINITY, f32::max) as f64).sum()
}

#[cfg(test)]
mod ctc_sure_tests {
    #[test]
    fn silence_adds_nothing() {
        let said = [-0.1f32, -3.0, -4.0, -2.0, -0.5, -1.5];   // two frames of three pieces
        assert!((super::ctc_best(&said, 2) + 0.6).abs() < 1e-6);
        let mut with_silence = said.to_vec();
        with_silence.extend([-20.0, -20.0, 0.0].repeat(30));
        assert!((super::ctc_best(&with_silence, 32) + 0.6).abs() < 1e-6);
        assert_eq!(super::ctc_best(&[], 0), 0.0);
    }
}

/// in-place radix-2 complex FFT
pub fn fft(re: &mut [f64], im: &mut [f64]) {
    let n = re.len();
    let mut j = 0usize;
    for i in 1..n {
        let mut bit = n >> 1;
        while j & bit != 0 { j ^= bit; bit >>= 1; }
        j ^= bit;
        if i < j { re.swap(i, j); im.swap(i, j); }
    }
    let mut len = 2;
    while len <= n {
        let ang = -2.0 * std::f64::consts::PI / len as f64;
        for i in (0..n).step_by(len) {
            for k in 0..len / 2 {
                let (cr, ci) = ((ang * k as f64).cos(), (ang * k as f64).sin());
                let (a, b) = (i + k, i + k + len / 2);
                let xr = re[b] * cr - im[b] * ci;
                let xi = re[b] * ci + im[b] * cr;
                re[b] = re[a] - xr;
                im[b] = im[a] - xi;
                re[a] += xr;
                im[a] += xi;
            }
        }
        len <<= 1;
    }
}

/// Names (START on the first piece, CONTINUE on the next) and care terms (CONTINUE only,
/// once the model began one)
pub struct Hotwords {
    seqs: Vec<Vec<usize>>,
    name_text: Vec<String>,
    alt_first: Vec<isize>,
    progress: Vec<usize>,
    terms_by_first: HashMap<usize, Vec<std::sync::Arc<Vec<usize>>>>,
    active: Vec<(std::sync::Arc<Vec<usize>>, usize)>,
    pub term_count: usize,
    /// every name and term given (sound_repair.rs leaves them as they are when written)
    pub words: Vec<String>,
}

/// measurement switch (examples/parakeet_ab.rs): 1 = a boosted piece over the model's blank moves one frame at most,
/// 2 = no boost over a blank leading by more than AB_MARGIN. 0 (the app) = off
pub static AB_MODE: std::sync::atomic::AtomicU32 = std::sync::atomic::AtomicU32::new(0);
pub const AB_MARGIN: f32 = 2.0;
pub const START: f32 = 1.0;
pub const CONTINUE: f32 = 2.5;
pub const MIN_CHARS: usize = 2;
pub const MAX_TERMS: usize = 800;
pub const MAX_ACTIVE: usize = 64;

impl Hotwords {
    pub fn new(names: &[String], terms: &[String], vocab: &[String]) -> Hotwords {
        let (ids, longest) = pieces(vocab);
        let mut h = Hotwords { seqs: vec![], name_text: vec![], alt_first: vec![], progress: vec![], terms_by_first: HashMap::new(), active: vec![], term_count: 0, words: names.iter().chain(terms).map(|w| w.trim().to_string()).collect() };
        let alt = |ids: &HashMap<&str, usize>, first: usize| ids.get(format!("\u{2581}{}", vocab[first]).as_str()).copied();
        for n in names {
            let n = n.trim();
            if n.chars().count() < MIN_CHARS { continue; }
            let Some(s) = cut(n, &ids, longest) else { continue };
            h.alt_first.push(alt(&ids, s[0]).map_or(-1, |a| a as isize));
            h.seqs.push(s);
            h.name_text.push(n.to_string());
        }
        h.progress = vec![0; h.seqs.len()];
        let mut seen: std::collections::HashSet<String> = names.iter().map(|s| s.trim().to_string()).collect();
        for t in terms {
            if h.term_count >= MAX_TERMS { break; }
            let t = t.trim();
            if t.chars().count() < MIN_CHARS || !seen.insert(t.to_string()) { continue; }
            let Some(s) = cut(t, &ids, longest) else { continue };
            if s.len() < 2 { continue; }
            let s = std::sync::Arc::new(s);
            h.terms_by_first.entry(s[0]).or_default().push(s.clone());
            if let Some(a) = alt(&ids, s[0]) { h.terms_by_first.entry(a).or_default().push(s.clone()); }
            h.term_count += 1;
        }
        h
    }

    pub fn names(&self) -> usize { self.seqs.len() }
    fn active(&self) -> bool { !self.seqs.is_empty() || !self.active.is_empty() }
    pub fn reset(&mut self) { self.progress.iter_mut().for_each(|p| *p = 0); self.active.clear(); }

    fn boost(&self, b: &mut [f32], n_tok: usize) {
        // magi.266: one bonus per piece, the largest : names sharing a first piece or
        // active terms sharing the next one no longer add theirs on top of one another
        let mut add: Vec<(usize, f32)> = Vec::new();
        let mut put = |id: usize, a: f32| match add.iter_mut().find(|e| e.0 == id) { Some(e) => e.1 = e.1.max(a), None => add.push((id, a)) };
        for (k, s) in self.seqs.iter().enumerate() {
            let p = self.progress[k];
            let a = if p == 0 { START } else { CONTINUE };
            put(s[p], a);
            if p == 0 && self.alt_first[k] >= 0 { put(self.alt_first[k] as usize, a); }
        }
        for (s, p) in &self.active { put(s[*p], CONTINUE); }
        for (id, a) in add { if id < n_tok { b[id] += a; } }
    }

    fn emitted(&mut self, tok: usize) {
        let mut a = self.active.len();
        while a > 0 {
            a -= 1;
            let (s, p) = (&self.active[a].0, self.active[a].1);
            if s[p] == tok && p + 1 < s.len() { self.active[a].1 = p + 1; } else { self.active.remove(a); }
        }
        if let Some(begun) = self.terms_by_first.get(&tok) {
            for s in begun {
                if self.active.len() >= MAX_ACTIVE { break; }
                self.active.push((s.clone(), 1));
            }
        }
        for k in 0..self.seqs.len() {
            let s = &self.seqs[k];
            let p = self.progress[k];
            let alt = self.alt_first[k];
            if s[p] == tok || (p == 0 && alt == tok as isize) {
                let p = p + 1;
                self.progress[k] = if p == s.len() { 0 } else { p };
            } else {
                self.progress[k] = if s[0] == tok || alt == tok as isize { if s.len() == 1 { 0 } else { 1 } } else { 0 };
            }
        }
    }
}

/// the vocabulary's pieces with their numbers, and the length of the longest in UTF-16 units
pub(crate) fn pieces(vocab: &[String]) -> (HashMap<&str, usize>, usize) {
    let mut ids: HashMap<&str, usize> = HashMap::new();
    let mut longest = 1;
    for (i, v) in vocab.iter().enumerate() {
        if v.is_empty() || v.starts_with('<') { continue; }
        ids.entry(v.as_str()).or_insert(i);
        longest = longest.max(v.encode_utf16().count());
    }
    (ids, longest)
}

/// longest match on vocabulary pieces, measured in UTF-16 units as Java's substring
pub(crate) fn cut(text: &str, ids: &HashMap<&str, usize>, longest: usize) -> Option<Vec<usize>> {
    let u: Vec<u16> = text.encode_utf16().collect();
    let mut out = vec![];
    let mut i = 0;
    while i < u.len() {
        let mut found = None;
        for l in (1..=longest.min(u.len() - i)).rev() {
            let Ok(s) = String::from_utf16(&u[i..i + l]) else { continue };
            if let Some(&id) = ids.get(s.as_str()) { found = Some((id, l)); break; }
        }
        let (id, l) = found?;
        out.push(id);
        i += l;
    }
    Some(out)
}

#[cfg(test)]
mod decoding_tests {
    use super::{fft, Hotwords, CONTINUE, MAX_TERMS, START};

    const VOCAB: [&str; 14] = ["<unk>", "\u{2581}", "り", "な", "ちゃん", "\u{2581}り", "は", "い", "古", "田", "古田", "褥", "瘡", "\u{2581}褥"];

    fn table(names: &[&str], terms: &[&str]) -> Hotwords {
        let own = |l: &[&str]| l.iter().map(|s| s.to_string()).collect::<Vec<_>>();
        Hotwords::new(&own(names), &own(terms), &own(&VOCAB))
    }
    fn boosted(h: &Hotwords) -> [f32; 15] {
        let mut b = [0f32; 15];   // the blank last
        h.boost(&mut b, 15);
        b
    }

    #[test]
    fn names_are_favoured_piece_by_piece() {
        let mut h = table(&["りなちゃん", "古田", "は", "Zed"], &[]);
        assert_eq!(h.names(), 2);   // one character and unknown pieces left out
        let b = boosted(&h);
        assert_eq!((b[2], b[5], b[10], b[8]), (START, START, START, 0.0));   // also the word-start form; the longest piece
        h.emitted(5);
        assert_eq!(boosted(&h)[3], CONTINUE);
        h.emitted(6);   // broken off
        assert_eq!((boosted(&h)[3], boosted(&h)[2]), (0.0, START));
        for t in [2, 3, 4] { h.emitted(t); }   // complete
        assert_eq!((boosted(&h)[4], boosted(&h)[2]), (0.0, START));
        assert_eq!(boosted(&table(&["りな", "りい", "りは"], &[]))[2], START);   // once, not once per name
    }

    #[test]
    fn terms_are_only_continued() {
        let mut t = table(&[], &["褥瘡", "は", "古田"]);
        assert_eq!(t.term_count, 1);
        assert_eq!(boosted(&t), [0.0; 15]);
        t.emitted(13);
        assert_eq!(boosted(&t)[12], CONTINUE);
        t.emitted(12);
        assert_eq!(boosted(&t), [0.0; 15]);
        t.emitted(11);
        t.emitted(6);
        assert_eq!(boosted(&t), [0.0; 15]);
        let mut same = table(&[], &["褥瘡い", "褥瘡な", "褥瘡は"]);
        same.emitted(11);
        assert_eq!(boosted(&same)[12], CONTINUE);
        // 1,022 different words of 褥 and 瘡
        let many: Vec<String> = (2..10).flat_map(|n| (0..1u32 << n).map(move |k| (0..n).map(|i| if k >> i & 1 == 0 { "褥" } else { "瘡" }).collect())).collect();
        assert_eq!(table(&[], &many.iter().map(|s| s.as_str()).collect::<Vec<_>>()).term_count, MAX_TERMS);
    }

    #[test]
    fn the_fft_equals_the_dft() {
        let n = 512;
        let x: Vec<f64> = (0..n).map(|i| ((i * i * 7 + 3 * i) % 101) as f64 / 50.0 - 1.0).collect();
        let (mut re, mut im) = (x.clone(), vec![0f64; n]);
        fft(&mut re, &mut im);
        for k in (0..n).step_by(37) {
            let (mut sr, mut si) = (0.0, 0.0);
            for (t, v) in x.iter().enumerate() {
                let a = -2.0 * std::f64::consts::PI * (k * t) as f64 / n as f64;
                sr += v * a.cos();
                si += v * a.sin();
            }
            assert!((sr - re[k]).abs() < 1e-9 && (si - im[k]).abs() < 1e-9);
        }
    }
}
