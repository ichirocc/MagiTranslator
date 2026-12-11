//! magi.265: Parakeet TDT (dena-ai/parakeet-tdt_ctc-0.6b-ja-dialogue) recognition in one native call:
//! features (ParakeetFeatures.java), the encoder, and the greedy TDT decoding with the hotwords
//! (ParakeetHotwords.java). Java made one JNI round trip per prediction / joint run (hundreds per long part, each
//! with tensor marshalling); here the whole loop stays in Rust and the joint runs over windows of frames.
//! The algorithm is the Java one step for step (examples/parakeet_check.rs compares them on real audio).

use crate::onnx::tensor::{Data, Tensor};
use crate::onnx::Session;
use std::collections::HashMap;

pub const JOINT_WINDOW: usize = 16;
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
    pub encoder: Session,
    pub pred_net: Session,
    pub joint: Session,
    /// false once a window run failed or differed from a one-frame run: one frame per run
    pub window_ok: std::sync::atomic::AtomicBool,
    /** the window check done for this model (per load: a reloaded model is checked again) */
    pub window_checked: std::sync::atomic::AtomicBool,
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
}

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
    pub fn load(dir: &str) -> Result<Parakeet, String> {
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
        let encoder = Session::load_with_level(&path("encoder.int8.onnx"), 1)?;
        let pred_net = Session::load_with_level(&path("decoder.int8.onnx"), 1)?;
        let joint = Session::load_with_level(&path("joint.int8.onnx"), 1)?;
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
            pred_net,
            joint,
            window_ok: std::sync::atomic::AtomicBool::new(true),
            window_checked: std::sync::atomic::AtomicBool::new(false),
        })
    }

    /// log-mel features [features][frames] flat (row = feature), frames = samples / hop + 1. The frames are
    /// independent until the normalisation: computed by the cores in parallel
    pub fn features(&self, pcm: &[f32]) -> (Vec<f32>, usize) {
        let n = pcm.len();
        let mut x = vec![0f32; n];
        if n > 0 { x[0] = pcm[0]; }
        for i in 1..n { x[i] = pcm[i] - self.preemph * pcm[i - 1]; }
        let frames = n / self.hop + 1;
        let nf = self.features;
        // frame-major while computing: each thread writes its own frames
        let mut fm = vec![0f32; frames * nf];
        let threads = std::thread::available_parallelism().map(|v| v.get()).unwrap_or(1).clamp(1, 8);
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
        for m in 0..nf {
            let mut mean = 0f64;
            for f in 0..frames { mean += fm[f * nf + m] as f64; }
            mean /= frames as f64;
            let mut var = 0f64;
            for f in 0..frames { let d = fm[f * nf + m] as f64 - mean; var += d * d; }
            let std = (var / (frames.saturating_sub(1).max(1)) as f64).sqrt() + 1e-5;
            for f in 0..frames { mel[m * frames + f] = ((fm[f * nf + m] as f64 - mean) / std) as f32; }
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

    /// the encoder output transposed to frame-major [t][d] and its valid length
    pub fn encode(&self, mel: Vec<f32>, frames: usize) -> Result<(Vec<f32>, usize, usize), String> {
        let mut inp = HashMap::new();
        let names = self.encoder.input_names();
        let pick = |want: &str, pos: usize| names.iter().find(|n| *n == want).cloned().unwrap_or_else(|| names[pos].clone());
        inp.insert(pick("audio_signal", 0), Tensor::f32(vec![1, self.features, frames], mel));
        inp.insert(pick("length", 1), Tensor::i64(vec![1], vec![frames as i64]));
        // run_all: a run over 300 ms logs its slowest operators (rt_profile), as the sessions did through jni_ort
        let mut all = self.encoder.run_all(inp)?;
        let g = &self.encoder.model.graph;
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
    pub fn decode(&self, enc: &[f32], d: usize, len: usize, hw: Option<&mut Hotwords>, window: bool) -> Result<(String, f64, usize, usize, usize), String> {
        let n_tok = self.vocab_size + 1;
        let mut text = String::new();
        let (mut log_sum, mut tokens) = (0f64, 0usize);
        let st = self.pred_layers * self.pred_hidden;
        let mut last = self.blank;
        let mut hw = hw;
        if let Some(h) = hw.as_deref_mut() { h.reset(); }
        let mut pred = self.predict(last, &vec![0f32; st], &vec![0f32; st])?;
        let (mut pred_runs, mut joint_runs) = (1usize, 0usize);
        let mut win: Option<Vec<f32>> = None;
        let (mut win_start, mut win_len, mut per) = (0usize, 0usize, 0usize);
        // magi.266: windows only once a full window was checked (a first part of 1 frame compared 1 frame with itself)
        let use_window = window && self.window_ok.load(std::sync::atomic::Ordering::Acquire) && self.window_checked.load(std::sync::atomic::Ordering::Acquire);
        let (mut t, mut emitted) = (0usize, 0usize);
        let mut boosted = Vec::new();
        while t < len {
            let one;
            let logits: &[f32] = if use_window {
                if win.is_none() || t < win_start || t >= win_start + win_len {
                    let n = JOINT_WINDOW.min(len - t);
                    let w = self.joint_run(enc[t * d..(t + n) * d].to_vec(), n, d, &pred[0])?;
                    joint_runs += 1;
                    if w.len() % n != 0 { return Err(format!("window output {} for {n}", w.len())); }
                    per = w.len() / n;
                    win = Some(w);
                    win_start = t;
                    win_len = n;
                }
                let w = win.as_ref().unwrap();
                &w[(t - win_start) * per..(t - win_start + 1) * per]
            } else {
                one = self.joint_run(enc[t * d..(t + 1) * d].to_vec(), 1, d, &pred[0])?;
                joint_runs += 1;
                &one
            };
            if logits.len() < n_tok { return Err(format!("joint gave {} values for {n_tok} tokens", logits.len())); }
            let pick: &[f32] = match hw.as_deref() {
                Some(h) if h.active() => { boosted.clear(); boosted.extend_from_slice(logits); h.boost(&mut boosted, n_tok); &boosted }
                _ => logits,
            };
            let mut tok = 0;
            for k in 1..n_tok { if pick[k] > pick[tok] { tok = k; } }
            let mut step = 0;
            if logits.len() > n_tok {
                let mut bd = n_tok;
                for k in n_tok + 1..logits.len() { if logits[k] > logits[bd] { bd = k; } }
                let di = bd - n_tok;
                step = if di < self.durations.len() { self.durations[di].max(0) as usize } else { 1 };
            }
            if tok != self.blank {
                let mx = logits[tok] as f64;
                let mut z = 0f64;
                for k in 0..n_tok { z += (logits[k] as f64 - mx).exp(); }
                log_sum += -z.ln();
                tokens += 1;
                if tok < self.vocab.len() { text.push_str(&self.vocab[tok]); }
                if let Some(h) = hw.as_deref_mut() { h.emitted(tok); }
                last = tok;
                let [_, h1, c1] = std::mem::take(&mut pred);
                pred = self.predict(last, &h1, &c1)?;
                pred_runs += 1;
                win = None;
                emitted += 1;
            }
            if step > 0 { t += step; emitted = 0; } else if tok == self.blank || emitted >= MAX_SYMBOLS { t += 1; emitted = 0; }
        }
        let out = text.replace('\u{2581}', " ").trim().to_string();
        Ok((out, if tokens == 0 { 0.0 } else { log_sum / tokens as f64 }, tokens, pred_runs, joint_runs))
    }

    /// once per model: a window's frames equal one run per frame (else windows are turned off)
    pub fn check_window(&self, enc: &[f32], d: usize, len: usize) -> Result<f32, String> {
        let n = JOINT_WINDOW.min(len);
        if n == 0 { return Ok(0.0); }
        let st = self.pred_layers * self.pred_hidden;
        let pred = self.predict(self.blank, &vec![0f32; st], &vec![0f32; st])?;
        let w = self.joint_run(enc[..n * d].to_vec(), n, d, &pred[0])?;
        let per = w.len() / n;
        let one = self.joint_run(enc[(n - 1) * d..n * d].to_vec(), 1, d, &pred[0])?;
        if one.len() != per { return Err(format!("window {per} vs one {}", one.len())); }
        Ok(one.iter().zip(&w[(n - 1) * per..]).map(|(a, b)| (a - b).abs()).fold(0f32, f32::max))
    }

    pub fn transcribe(&self, pcm: &[f32], hw: Option<&mut Hotwords>) -> Result<Output, String> {
        let t0 = std::time::Instant::now();
        let (mel, frames) = self.features(pcm);
        let t1 = std::time::Instant::now();
        let (enc, d, len) = self.encode(mel, frames)?;
        let t2 = std::time::Instant::now();
        use std::sync::atomic::Ordering::{Acquire, Release};
        if self.window_ok.load(Acquire) && !self.window_checked.load(Acquire) && len >= JOINT_WINDOW {
            let ok = matches!(self.check_window(&enc, d, len), Ok(diff) if diff <= 1e-2);
            if !ok { self.window_ok.store(false, Release); }
            self.window_checked.store(true, Release);
        }
        let (text, log_prob, tokens, pred_runs, joint_runs) = self.decode(&enc, d, len, hw, true)?;
        let t3 = std::time::Instant::now();
        let ms = |a: std::time::Instant, b: std::time::Instant| (b - a).as_millis() as u64;
        Ok(Output { text, log_prob, feat_ms: ms(t0, t1), enc_ms: ms(t1, t2), dec_ms: ms(t2, t3), frames: len, tokens, pred_runs, joint_runs })
    }
}

/// in-place radix-2 complex FFT, as ParakeetFeatures.fft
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

/// ParakeetHotwords.java: names (START on the first piece, CONTINUE on the next) and care terms (CONTINUE only,
/// once the model began one)
pub struct Hotwords {
    seqs: Vec<Vec<usize>>,
    alt_first: Vec<isize>,
    progress: Vec<usize>,
    terms_by_first: HashMap<usize, Vec<std::sync::Arc<Vec<usize>>>>,
    active: Vec<(std::sync::Arc<Vec<usize>>, usize)>,
    pub term_count: usize,
}

pub const START: f32 = 1.0;
pub const CONTINUE: f32 = 2.5;
pub const MIN_CHARS: usize = 2;
pub const MAX_TERMS: usize = 800;
pub const MAX_ACTIVE: usize = 64;

impl Hotwords {
    pub fn new(names: &[String], terms: &[String], vocab: &[String]) -> Hotwords {
        let mut ids: HashMap<&str, usize> = HashMap::new();
        let mut longest = 1;
        for (i, v) in vocab.iter().enumerate() {
            if v.is_empty() || v.starts_with('<') { continue; }
            ids.entry(v.as_str()).or_insert(i);
            longest = longest.max(v.encode_utf16().count());
        }
        let mut h = Hotwords { seqs: vec![], alt_first: vec![], progress: vec![], terms_by_first: HashMap::new(), active: vec![], term_count: 0 };
        let alt = |ids: &HashMap<&str, usize>, first: usize| ids.get(format!("\u{2581}{}", vocab[first]).as_str()).copied();
        for n in names {
            let n = n.trim();
            if n.chars().count() < MIN_CHARS { continue; }
            let Some(s) = cut(n, &ids, longest) else { continue };
            h.alt_first.push(alt(&ids, s[0]).map_or(-1, |a| a as isize));
            h.seqs.push(s);
        }
        h.progress = vec![0; h.seqs.len()];
        let mut seen: std::collections::HashSet<String> = names.iter().cloned().collect();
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
        // magi.266: one bonus per piece, the largest (ParakeetHotwords.boosted): names sharing a first piece or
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

/// longest match on vocabulary pieces, measured in UTF-16 units as Java's substring
fn cut(text: &str, ids: &HashMap<&str, usize>, longest: usize) -> Option<Vec<usize>> {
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
