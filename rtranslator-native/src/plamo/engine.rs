//! The app's PLaMo engine (plamo_core.cpp) on the Rust forward pass: two slots (one per translation
//! direction) sharing one unified KV cache, the previous prompt of a slot reused up to its first differing
//! token, greedy decoding, stop strings. Cells are placed as llama_kv_cache does (find_slot from the head,
//! head after the last placed cell, seq_rm moving the head back), so the attended cell order and the padded
//! KV length (which decide the flash-attention arithmetic) match the C++ engine.

use super::model::{argmax, HeadSubset, KvCache, Lora, Model, Tok};
use super::tokenizer::Tokenizer;

/// 0: ja -> ne, 1: ne -> ja, 2: retries without the conversation (they no longer evict a direction's cached history)
pub const SLOTS: usize = 3;
const N_UBATCH: usize = 512;

/// magi.401 (setting cpuThreadBudget): a cap on the worker threads read before every forward pass (0 = none), so a
/// call already generating gives cores up the moment recognition starts beside it and takes them back when it ends
pub static THREAD_CAP: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(0);

pub struct Engine {
    pub model: Model,
    pub tok: Tokenizer,
    kv: KvCache,
    head: usize,
    cached: [Vec<i32>; SLOTS],
    slot_ctx: usize,
    n_batch: usize,
    nth: usize,
    eog: Vec<i32>,
    /// last call: prompt tokens, reused tokens, generated tokens, prompt us, generation us
    pub stats: [i64; 5],
    /// magi.224: last call: tokens of the reused ones that were moved back (K-shift), 0: none
    pub shifted: i64,
    /// drafts (prompt lookup, REST): at most this many drafted tokens checked with each generated one (0: off)
    pub draft: usize,
    /// last call: decoder calls in generation, drafted tokens, drafted tokens accepted, 1 when drafts were used
    pub draft_stats: [i64; 4],
    /// per slot: the most frequent continuation (up to `draft` tokens) of each 2- and 3-token n-gram of the
    /// target-language texts given by set_datastore (REST's datastore, He et al. NAACL 2024)
    stores: [std::collections::HashMap<Vec<i32>, Vec<i32>>; SLOTS],
    /// per slot, generation ms per token without drafts [0] and with them [1] (moving averages; NaN: not measured)
    speed: [[f64; 2]; SLOTS],
    calls: [u64; SLOTS],
    /// per slot: the output vocabulary of its target language (set_vocab), None: the whole vocabulary
    heads: [Option<std::sync::Arc<HeadSubset>>; SLOTS],
    /// for a slot without its own (the retry slot, both directions): the output vocabulary of the language a prompt
    /// asks for in its last output tag (vocab_by_target): the prompt's tail tokens and the vocabulary
    by_target: Vec<(Vec<i32>, std::sync::Arc<HeadSubset>)>,
    /// this call's output vocabulary: the slot's own, else by_target's for this prompt (set at the start of each
    /// complete, so nothing of the previous direction stays)
    call_head: Option<std::sync::Arc<HeadSubset>>,
    /// set_sampling: other wordings of a translation. None: greedy, as every ordinary translation is
    draw: Option<Draw>,
    /// per slot: how many cached tokens have the keys and values a whole read of the prompt gives (a multiple of 4)
    exact: [usize; SLOTS],
    /// set_exact_reads: a prompt reuses only those, so its translation does not depend on what was read before
    exact_reads: bool,
}

/// Whether the last tag of a prompt is `tail` (it begins with the tag token). An answer begun already may follow it: the
/// first sentences as the phrase book has them.
fn asks_for(toks: &[i32], tail: &[i32]) -> bool {
    toks.iter().rposition(|t| Some(t) == tail.first()).is_some_and(|at| toks[at..].starts_with(tail))
}

/// The state of a sampled generation: softmax temperature and a random number generator (xorshift64*).
struct Draw { temperature: f32, state: u64 }

impl Draw {
    fn unit(&mut self) -> f64 {
        self.state ^= self.state >> 12;
        self.state ^= self.state << 25;
        self.state ^= self.state >> 27;
        (self.state.wrapping_mul(0x2545F4914F6CDD1D) >> 11) as f64 / (1u64 << 53) as f64
    }

    /// A token drawn from the softmax of `l` at the temperature, among the most likely ones that hold 95% of it (top-p),
    /// so that a rare token cannot break a word.
    fn pick(&mut self, l: &[f32]) -> usize {
        const TOP_P: f64 = 0.95;
        let max = l[argmax(l)];
        if !max.is_finite() { return argmax(l); }
        // tokens more than e^-14 less likely than the best one can never be drawn
        let mut c: Vec<(usize, f64)> = l.iter().enumerate().filter_map(|(i, &v)| {
            let d = (v - max) / self.temperature;
            (d > -14.0).then(|| (i, (d as f64).exp()))
        }).collect();
        c.sort_by(|a, b| b.1.total_cmp(&a.1).then(a.0.cmp(&b.0)));
        let whole: f64 = c.iter().map(|x| x.1).sum();
        let mut held = 0.0;
        let mut n = 0;
        while n < c.len() && held < TOP_P * whole { held += c[n].1; n += 1; }
        let mut at = self.unit() * held;
        for x in &c[..n] { at -= x.1; if at < 0.0 { return x.0; } }
        c[0].0
    }
}

/// every this many calls of a slot, generation runs the way not chosen, so its speed stays measured
const PROBE_EVERY: u64 = 8;

/// llama_vocab's end-of-generation set: the eos / eot / eom ids and tokens with these texts.
const EOG_TEXTS: &[&str] = &["<|eot_id|>", "<|eot|>", "<|im_end|>", "<|end|>", "<|return|>", "<|call|>", "<|flush|>", "<|calls|>", "<end_of_turn>",
    "<|endoftext|>", "</s>", "<|eom_id|>", "<EOT>", "_<EOT>", "[EOT]", "[EOS]", "<|end_of_text|>", "<end_of_utterance>", "<eos>", "<turn|>",
    "<|tool_response>", "<｜end▁of▁sentence｜>", "[e~[", "<|ifm|im_end|>"];

impl Engine {
    /// threads: the C++ engine's thread count (no effect on the result: with kv_rows there is no split-KV path).
    /// magi.212: worker threads of the next calls (fewer while speech recognition runs beside; the result does not
    /// depend on it)
    pub fn set_threads(&mut self, n: usize) { self.nth = n.max(1); }
    fn nth_now(nth: usize) -> usize {
        let c = THREAD_CAP.load(std::sync::atomic::Ordering::Relaxed);
        if c > 0 { nth.min(c) } else { nth }
    }

    pub fn open(path: &str, threads: usize, slot_ctx: usize) -> Result<Engine, String> {
        let model = Model::load(path)?;
        let tok = Tokenizer::from_gguf(model.gguf())?;
        let g = model.gguf();
        let mut eog: Vec<i32> = tok.tokens.iter().enumerate().filter(|(_, t)| EOG_TEXTS.contains(&t.as_str())).map(|(i, _)| i as i32).collect();
        for k in ["tokenizer.ggml.eos_token_id", "tokenizer.ggml.eot_token_id", "tokenizer.ggml.eom_token_id"] {
            if let Some(v) = g.get(k).and_then(|v| v.as_u64()) { if !eog.contains(&(v as i32)) { eog.push(v as i32); } }
        }
        let kv = model.new_kv(slot_ctx * SLOTS);
        Ok(Engine { model, tok, kv, head: 0, cached: std::array::from_fn(|_| vec![]), slot_ctx, n_batch: slot_ctx, nth: threads.max(1), eog, stats: [0; 5], shifted: 0, draft: 0, draft_stats: [0; 4],
            stores: std::array::from_fn(|_| Default::default()), speed: [[f64::NAN; 2]; SLOTS], calls: [0; SLOTS],
            heads: std::array::from_fn(|_| None), by_target: vec![], call_head: None, draw: None, exact: [0; SLOTS], exact_reads: false })
    }

    pub fn is_eog(&self, t: i32) -> bool { self.eog.contains(&t) }

    /// llama_kv_cache::seq_rm(seq, p0, -1)
    fn seq_rm(&mut self, seq: i32, p0: i32) {
        let mut first = None;
        for (i, c) in self.kv.cells.iter_mut().enumerate() {
            if let Some(cc) = c {
                if cc.seq == seq && cc.pos >= p0 {
                    *c = None;
                    if first.is_none() { first = Some(i); }
                }
            }
        }
        if let Some(f) = first { if f < self.head { self.head = f; } }
    }

    /// seq_rm for positions [p0, p1) only (the head moves back as there)
    fn seq_rm_range(&mut self, seq: i32, p0: i32, p1: i32) {
        let mut first = None;
        for (i, c) in self.kv.cells.iter_mut().enumerate() {
            if let Some(cc) = c {
                if cc.seq == seq && cc.pos >= p0 && cc.pos < p1 {
                    *c = None;
                    if first.is_none() { first = Some(i); }
                }
            }
        }
        if let Some(f) = first { if f < self.head { self.head = f; } }
    }

    /// Exact reads (off by default): a prompt reuses only the cached tokens whose keys and values are those of a
    /// whole read (no generated tokens, no moved run), so a translation is the same whatever was read before it.
    pub fn set_exact_reads(&mut self, on: bool) {
        self.exact_reads = on;
        self.model.tiled_short = on;
    }

    /// whether set_exact_reads is on
    pub fn exact_reads_on(&self) -> bool { self.exact_reads }

    /// Empties the slot's cache (the next prompt there is read whole).
    pub fn forget(&mut self, slot: usize) { if slot < SLOTS { self.drop_slot(slot); } }

    fn drop_slot(&mut self, slot: usize) {
        self.seq_rm(slot as i32, 0);
        self.cached[slot].clear();
        self.exact[slot] = 0;
    }

    /// llama_kv_cache::find_slot (not contiguous) + apply_ubatch's head update.
    fn find_slot(&mut self, n: usize) -> Option<Vec<usize>> {
        let size = self.kv.cells.len();
        let used = self.kv.cells.iter().filter(|c| c.is_some()).count();
        if std::env::var_os("PLAMO_KV_DEBUG").is_some() {
            let p1 = self.kv.cells.iter().rposition(|c| c.is_some()).map_or(0, |i| i + 1);
            eprintln!("find_slot: n = {p1:5}, used = {used:5}, head = {:5}", self.head);
        }
        let mut h = self.head;
        if h > used + 2 * n { h = 0; }
        if n > size { return None; }
        let mut idx = vec![];
        let mut tested = 0;
        while idx.len() < n {
            if tested >= size { return None; }
            if h + 1 > size { h = 0; }
            if self.kv.cells[h].is_none() && !idx.contains(&h) { idx.push(h); }
            h += 1;
            tested += 1;
        }
        self.head = idx[n - 1] + 1;
        Some(idx)
    }

    /// One llama_decode call: micro-batches of 512, logits of the last token when `logits`.
    fn decode(&mut self, slot: usize, toks: &[i32], pos0: usize, logits: bool) -> Option<Vec<f32>> {
        self.decode_cells(slot, toks, pos0, logits).flatten()
    }

    /// decode; None when the cache has no room (Some(None): read, no logits wanted)
    fn decode_cells(&mut self, slot: usize, toks: &[i32], pos0: usize, logits: bool) -> Option<Option<Vec<f32>>> {
        let mut out = None;
        let n = toks.len();
        let mut s = 0;
        while s < n {
            let e = (s + N_UBATCH).min(n);
            let cells = self.find_slot(e - s)?;
            let ub: Vec<Tok> = (s..e).map(|i| Tok { id: toks[i], pos: (pos0 + i) as i32, seq: slot as i32, cell: cells[i - s] }).collect();
            out = self.model.forward_head(&ub, &mut self.kv, Self::nth_now(self.nth), usize::from(logits && e == n), false, self.call_head.as_deref());
            s = e;
        }
        Some(out)
    }

    /// A prompt read elsewhere (the TPU's prefill) handed over: `ids` are its tokens but the last (that one is decoded
    /// here, at position ids.len()), `k[layer]` / `v[layer]` their keys and values, ids.len() rows of the cache width
    /// each (position-major). The key is after the norm and RoPE (YaRN on the full-attention layers), as this engine
    /// stores it. A following `complete` with a prompt that starts with `ids` reads only the rest (with set_exact_reads
    /// from the multiple of 4 below, and its translation is then the hand-over's, not a whole read's). False when the
    /// sizes do not fit (the cache is left empty for the slot).
    pub fn import_prefix(&mut self, slot: usize, ids: &[i32], k: &[Vec<f32>], v: &[Vec<f32>]) -> bool {
        if slot >= SLOTS { return false; }
        let (p, w, nl) = (ids.len(), self.kv.width(), self.kv.n_layer());
        self.seq_rm(slot as i32, 0);
        self.cached[slot].clear();
        self.exact[slot] = 0;
        if p == 0 || p >= self.slot_ctx || k.len() != nl || v.len() != nl || k.iter().chain(v).any(|x| x.len() != p * w) { return false; }
        let Some(cells) = self.find_slot(p) else { return false };
        for (i, &c) in cells.iter().enumerate() {
            self.kv.cells[c] = Some(super::model::Cell { seq: slot as i32, pos: i as i32 });
            for l in 0..nl { self.kv.put(l, c, &k[l][i * w..(i + 1) * w], &v[l][i * w..(i + 1) * w]); }
        }
        self.cached[slot] = ids.to_vec();
        // handed over to be used: with exact reads too (0 here made the next `complete` read the whole prompt again)
        self.exact[slot] = p / 4 * 4;
        true
    }

    /// The keys and values of `slot`'s cached prompt, in import_prefix's form (for checking a hand-over)
    pub fn export_prefix(&self, slot: usize) -> (Vec<i32>, Vec<Vec<f32>>, Vec<Vec<f32>>) {
        let (w, nl) = (self.kv.width(), self.kv.n_layer());
        let ids = self.cached.get(slot).cloned().unwrap_or_default();
        let (mut k, mut v) = (vec![vec![0f32; ids.len() * w]; nl], vec![vec![0f32; ids.len() * w]; nl]);
        for (c, cell) in self.kv.cells.iter().enumerate() {
            let Some(cell) = cell else { continue };
            if cell.seq != slot as i32 || cell.pos < 0 || cell.pos as usize >= ids.len() { continue; }
            let i = cell.pos as usize;
            for l in 0..nl {
                let (kk, vv) = self.kv.get(l, c);
                k[l][i * w..(i + 1) * w].copy_from_slice(&kk);
                v[l][i * w..(i + 1) * w].copy_from_slice(&vv);
            }
        }
        (ids, k, v)
    }

    /// The datastore of `slot` (the language it translates into): drafts may continue n-grams of these texts (a
    /// user's phrase book and terms). Replaces the previous one; empty texts clear it.
    pub fn set_datastore(&mut self, slot: usize, texts: &[String]) {
        if slot >= SLOTS { return; }
        let k = self.draft.max(1);
        let mut counts: std::collections::HashMap<Vec<i32>, std::collections::HashMap<Vec<i32>, u32>> = Default::default();
        for t in texts {
            let s = self.tok.tokenize(t);
            for n in 2..=3usize {
                for i in 0..s.len().saturating_sub(n) {
                    *counts.entry(s[i..i + n].to_vec()).or_default().entry(s[i + n..(i + n + k).min(s.len())].to_vec()).or_default() += 1;
                }
            }
        }
        let mut ix = std::collections::HashMap::with_capacity(counts.len());
        for (g, c) in counts {
            // token by token, the most frequent next token among the continuations that agree so far
            let mut cands: Vec<(Vec<i32>, u32)> = c.into_iter().collect();
            let mut best: Vec<i32> = vec![];
            for pos in 0..k {
                let mut by: std::collections::HashMap<i32, u32> = Default::default();
                for (seq, n) in &cands { if seq.len() > pos { *by.entry(seq[pos]).or_default() += n; } }
                let Some((&t, _)) = by.iter().max_by_key(|(t, n)| (**n, -**t)) else { break };
                best.push(t);
                cands.retain(|(seq, _)| seq.len() > pos && seq[pos] == t);
            }
            if !best.is_empty() { ix.insert(g, best); }
        }
        self.stores[slot] = ix;
    }

    /// The draft after `t`: the continuation of the last 3 (else 2) tokens where they occurred earlier in this slot's
    /// prompt and output (prompt lookup decoding), else in its datastore (REST); at most `k` tokens.
    fn draft_for(&self, slot: usize, t: i32, k: usize) -> Vec<i32> {
        let ctx = &self.cached[slot];
        let d = lookup(ctx, t, k);
        if !d.is_empty() { return d; }
        let mut tail: Vec<i32> = ctx[ctx.len().saturating_sub(2)..].to_vec();
        tail.push(t);
        for n in (2..=3usize).rev() {
            if tail.len() < n { continue; }
            if let Some(c) = self.stores[slot].get(&tail[tail.len() - n..]) { return c[..c.len().min(k)].to_vec(); }
        }
        vec![]
    }

    /// `toks` at positions pos0.. in one call (one micro-batch), the logits of every row ([rows][n_vocab]), each row
    /// computed as a one-token call would (Model::forward_rows with as_one).
    fn decode_rows(&mut self, slot: usize, toks: &[i32], pos0: usize) -> Option<Vec<f32>> {
        let cells = self.find_slot(toks.len())?;
        let ub: Vec<Tok> = toks.iter().enumerate().map(|(i, &id)| Tok { id, pos: (pos0 + i) as i32, seq: slot as i32, cell: cells[i] }).collect();
        self.model.forward_head(&ub, &mut self.kv, Self::nth_now(self.nth), toks.len(), true, self.call_head.as_deref())
    }

    /// Restricts what `slot` can generate to the tokens of a language ("ne": Devanagari, "ja": kana, kanji and
    /// full-width forms; both with ASCII, punctuation, and every control and byte token), or lifts it (None). The
    /// vocabulary projection, about 28% of the weights read per generated token, then reads only those rows; a
    /// translation is unchanged whenever its tokens are all in the set (Vocabulary Trimming, Ushio et al. 2023).
    pub fn set_vocab(&mut self, slot: usize, lang: Option<&str>) -> usize {
        if slot >= SLOTS { return 0; }
        let ids: Option<Vec<i32>> = lang.map(|l| (0..self.model.n_vocab as i32).filter(|&i| self.tok.is_special_or_byte(i) || piece_in_script(&self.tok.piece(i), l)).collect());
        let n = ids.as_ref().map_or(self.model.n_vocab, |v| v.len());
        self.heads[slot] = ids.map(|v| std::sync::Arc::new(self.model.head_subset(v)));
        n
    }

    /// Slots without their own vocabulary (set_vocab) generate from `lang`'s alone when the last tag of a prompt is the
    /// output tag of `lang` (PlamoPrompt.output: `<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>ne<|plamo:msg|>`), and from
    /// the whole vocabulary otherwise. Shares a slot's vocabulary of the same language when there is one.
    pub fn vocab_by_target(&mut self, lang: &str) {
        // from the tag on: what the tokenizer puts in front of a text (BOS) is not part of the tail
        let all = self.tok.tokenize(&format!("<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>{lang}<|plamo:msg|>"));
        let Some(&tag) = self.tok.tokenize("<|plamo:tag|>").last() else { return };
        let Some(at) = all.iter().rposition(|&t| t == tag) else { return };
        let tail = all[at..].to_vec();
        if tail.len() < 4 || self.by_target.iter().any(|(t, _)| *t == tail) { return; }
        let ids: Vec<i32> = (0..self.model.n_vocab as i32).filter(|&i| self.tok.is_special_or_byte(i) || piece_in_script(&self.tok.piece(i), lang)).collect();
        let head = self.heads.iter().flatten().find(|h| h.ids == ids).cloned().unwrap_or_else(|| std::sync::Arc::new(self.model.head_subset(ids)));
        self.by_target.push((tail, head));
    }

    /// the size of the last call's output vocabulary (the whole one where it was not restricted)
    pub fn last_vocab(&self) -> usize { self.call_head.as_ref().map_or(self.model.n_vocab, |h| h.ids.len()) }

    fn head_for(&self, slot: usize, toks: &[i32]) -> Option<std::sync::Arc<HeadSubset>> {
        self.heads[slot].clone().or_else(|| self.by_target.iter().find(|(t, _)| asks_for(toks, t)).map(|(_, h)| h.clone()))
    }

    /// The next calls draw their tokens (temperature > 0, the same seed gives the same text) instead of taking the most
    /// likely one, for other wordings of a sentence; temperature 0 goes back to greedy.
    pub fn set_sampling(&mut self, temperature: f32, seed: u64) {
        self.draw = (temperature > 0.0 && temperature.is_finite()).then(|| Draw { temperature, state: seed.wrapping_mul(0x9E3779B97F4A7C15) | 1 });
    }

    /// The output vocabularies the app uses (nativeLoad): only Nepali is restricted. Japanese is not: without CT, mg or
    /// SpO2 the model wrote something else in their place (5 mg -> 500グラム), and with half of the vocabulary left it was
    /// no faster.
    pub fn restrict_outputs(&mut self) {
        self.set_vocab(0, Some("ne"));
        // the retry slot serves both directions: Nepali alone when it translates into Nepali (device 12-28: 37 of 48
        // translations of a talk ran there, 30-34 ms a token against slot 0's 26-29)
        self.vocab_by_target("ne");
    }

    /// The start of `toks` already in the slot's cache, kept (with the turns after a cut moved back, magi.224); the
    /// rest is removed. Returns where reading goes on, the tokens kept and the tokens moved. With `logits` the last
    /// token is always read again (its logits are wanted).
    fn reuse_prefix(&mut self, slot: usize, toks: &[i32], logits: bool) -> (usize, usize, usize) {
        let (keep, shift) = self.reusable(slot, toks, logits);
        // magi.224: the prompt dropped turns from the front of the history (the conversation was cut back): the turns
        // after them are in the cache further on; they are moved back (K-shift) instead of read again. Device 12-09:
        // reused 12 of 291 / 374 tokens after a cut, 2.8 / 4.0 s of prompt reading
        let mut s = keep;
        let mut shifted = 0;
        if let Some((b, g, m)) = shift {
            self.seq_rm(slot as i32, (b + m) as i32);
            self.seq_rm_range(slot as i32, keep as i32, b as i32);
            let at = keep + g;
            self.model.kv_shift(&mut self.kv, slot as i32, b as i32, (b + m) as i32, (b - at) as i32);
            if g > 0 { let _ = self.decode(slot, &toks[keep..at], keep, false); }   // its own boundary tokens, before the moved run
            crate::log::info("plamo", &format!("kv shift: slot {slot}, {m} cached tokens moved back by {} (prompt {}, common prefix {keep}, {g} own)", b - at, toks.len()));
            self.cached[slot] = toks[..at + m].to_vec();
            s = at + m;
            shifted = m;
        } else {
            self.seq_rm(slot as i32, keep as i32);
            self.cached[slot].truncate(keep);
        }
        self.exact[slot] = self.exact[slot].min(keep);
        (s, keep, shifted)
    }

    /// What `reuse_prefix` would keep of `toks`, nothing changed: the common start, and the run to move (find_shift)
    fn reusable(&self, slot: usize, toks: &[i32], logits: bool) -> (usize, Option<(usize, usize, usize)>) {
        let cached = &self.cached[slot];
        let mut keep = 0;
        while keep < cached.len() && keep < toks.len() && cached[keep] == toks[keep] { keep += 1; }
        if logits && keep == toks.len() { keep = keep.saturating_sub(1); }
        if self.exact_reads {
            // only what a whole read gives: not the generated tokens, not a part read from a cut or moved
            keep = keep.min(self.exact[slot]) / 4 * 4;
        }
        let shift = if kv_shift_on() && !self.exact_reads { find_shift(cached, toks, keep) } else { None };
        (keep, shift)
    }

    /// The tokens of `prefix` (the conversation a prompt starts with) the next `complete` in the slot would have to
    /// read, the cache as it is now; the cache is not touched.
    pub fn unread(&self, slot: usize, prefix: &str) -> usize {
        let toks = self.tok.tokenize(prefix);
        if slot >= SLOTS { return toks.len(); }
        let (keep, shift) = self.reusable(slot, &toks, false);
        toks.len() - keep - shift.map_or(0, |(_, _, m)| m)
    }

    /// Reads `prompt` into the slot's cache ahead of time (the conversation the next prompt starts with), `chunk`
    /// tokens at a time, so that the next `complete` reads only what follows. Before each chunk it gives way: false
    /// when `stop` said so (a translation waits, a recognition runs); the chunks read stay in the cache. Every call
    /// starts at a multiple of 4 tokens (the prompt matmul takes rows 4 at a time and the last 1-3 rows another
    /// way), and prompt rows attend the tiled way in calls of any length: each token's keys and values are those
    /// of the whole prompt read at once, so the translation does not depend on how far this got.
    pub fn warm(&mut self, slot: usize, prompt: &str, chunk: usize, stop: &dyn Fn() -> bool) -> bool {
        if slot >= SLOTS { return false; }
        let toks = self.tok.tokenize(prompt);
        if toks.is_empty() || toks.len() > self.slot_ctx { return false; }
        crate::onnx::pool::working_on(crate::onnx::pool::Work::Translation, || {
            let (mut s, _, _) = self.reuse_prefix(slot, &toks, false);
            let end = toks.len() / 4 * 4;
            if s % 4 != 0 {
                // a cache from before (a whole prompt read, a moved run) ends between: read again from the multiple below
                s -= s % 4;
                self.seq_rm(slot as i32, s as i32);
                self.cached[slot].truncate(s);
                self.exact[slot] = self.exact[slot].min(s);
            }
            let chunk = chunk.max(4) / 4 * 4;
            while s < end {
                if stop() { return false; }
                let e = (s + chunk).min(end);
                if self.decode_cells(slot, &toks[s..e], s, false).is_none() { self.drop_slot(slot); return false; }
                self.cached[slot] = toks[..e].to_vec();
                if self.exact_reads && self.exact[slot] == s { self.exact[slot] = e; }
                s = e;
            }
            true
        })
    }

    /// Engine::complete: greedy continuation of `prompt` in `slot` (or a drawn one, set_sampling). None on error (the slot is dropped).
    pub fn complete(&mut self, slot: usize, prompt: &str, max_tokens: usize, stops: &[&str], on_text: Option<&mut dyn FnMut(&[u8])>, should_stop: Option<&dyn Fn() -> bool>) -> Option<Vec<u8>> {
        let toks = self.tok.tokenize(prompt);
        self.complete_ids(slot, toks, max_tokens, stops, on_text, should_stop)
    }

    /// complete with the prompt given as token ids (a prompt tokenized elsewhere, as the TPU prefill's)
    pub fn complete_ids(&mut self, slot: usize, toks: Vec<i32>, max_tokens: usize, stops: &[&str], on_text: Option<&mut dyn FnMut(&[u8])>, should_stop: Option<&dyn Fn() -> bool>) -> Option<Vec<u8>> {
        // beside a recognition the translation is the one that gives way (pool::set_hearing_first)
        crate::onnx::pool::working_on(crate::onnx::pool::Work::Translation, || self.complete_ids_inner(slot, toks, max_tokens, stops, on_text, should_stop))
    }

    fn complete_ids_inner(&mut self, slot: usize, toks: Vec<i32>, max_tokens: usize, stops: &[&str], mut on_text: Option<&mut dyn FnMut(&[u8])>, should_stop: Option<&dyn Fn() -> bool>) -> Option<Vec<u8>> {
        if slot >= SLOTS { return None; }
        if toks.is_empty() || toks.len().saturating_add(max_tokens) > self.slot_ctx { return None; }   // a negative count from Java is a huge one here
        self.call_head = self.head_for(slot, &toks);
        let t0 = std::time::Instant::now();
        let (mut s, keep, shifted) = self.reuse_prefix(slot, &toks, true);
        let mut lg = None;
        let mut pauses = crate::onnx::pool::Pauses::default();
        while s < toks.len() {
            pauses.give_way();
            let e = (s + self.n_batch).min(toks.len());
            lg = self.decode(slot, &toks[s..e], s, e == toks.len());
            if lg.is_none() && e == toks.len() { self.drop_slot(slot); return None; }
            s = e;
        }
        self.cached[slot] = toks.clone();
        // a read from a multiple of 4 after an exact part: its rows but the last 1-3 are as a whole read gives them
        if self.exact_reads && self.exact[slot] == keep && keep % 4 == 0 && shifted == 0 { self.exact[slot] = toks.len() / 4 * 4; }
        self.stats = [toks.len() as i64, (keep + shifted) as i64, 0, t0.elapsed().as_micros() as i64, 0];
        self.shifted = shifted as i64;
        let t1 = std::time::Instant::now();
        let mut out: Vec<u8> = vec![];
        let mut shown = 0;
        let mut generated = 0;
        self.draft_stats = [0; 4];
        let nv = self.model.n_vocab;
        // drafts when they have been faster for this slot (or not measured yet); every PROBE_EVERY-th call the other
        // way, so a device where checking a draft costs more than it saves turns them off by itself
        let drawing = self.draw.is_some();   // a drawn text is not drafted, and its speed not counted
        if !drawing { self.calls[slot] += 1; }
        let use_drafts = self.draft > 0 && !drawing && {
            let [plain, drafted] = self.speed[slot];
            let drafts_better = !(plain.is_finite() && drafted.is_finite()) || drafted <= plain;
            if self.calls[slot] % PROBE_EVERY == 0 { !drafts_better } else { drafts_better }
        };
        self.draft_stats[3] = i64::from(use_drafts);
        // one emitted token: false when the text ends here (end of generation or a stop string)
        let mut emit = |e: &Engine, t: i32, out: &mut Vec<u8>, shown: &mut usize| -> bool {
            if e.is_eog(t) { return false; }
            out.extend(e.tok.piece(t));
            if let Some(at) = stops.iter().filter(|s| !s.is_empty()).find_map(|s| find(out, s.as_bytes())) {
                out.truncate(at);
                return false;
            }
            if let Some(f) = on_text.as_mut() {
                let n = shown_length(out, stops);
                if n > *shown { *shown = n; f(&out[..n]); }
            }
            true
        };
        while generated < max_tokens {
            if should_stop.map_or(false, |f| f()) { self.drop_slot(slot); return None; }
            pauses.give_way();
            let t = match self.draw.as_mut() { Some(d) => d.pick(lg.as_ref()?), None => argmax(lg.as_ref()?) } as i32;
            if !emit(self, t, &mut out, &mut shown) { break; }
            let pos = self.cached[slot].len();
            let room = max_tokens - generated - 1;
            let draft = if use_drafts && room > 0 { self.draft_for(slot, t, self.draft.min(room)) } else { vec![] };
            if draft.is_empty() {
                lg = self.decode(slot, &[t], pos, true);
                if lg.is_none() { self.drop_slot(slot); return None; }
                self.cached[slot].push(t);
                generated += 1;
                self.draft_stats[0] += 1;
                continue;
            }
            // prompt lookup decoding: t and its draft in one call; each drafted token the model would have chosen
            // itself is kept, the first other choice is the next token, the cells after the kept ones are dropped
            let mut rows = vec![t];
            rows.extend_from_slice(&draft);
            let Some(lgs) = self.decode_rows(slot, &rows, pos) else { self.drop_slot(slot); return None; };
            self.cached[slot].push(t);
            generated += 1;
            self.draft_stats[0] += 1;
            self.draft_stats[1] += draft.len() as i64;
            let mut i = 0;
            let mut ended = false;
            while i < draft.len() {
                let next = argmax(&lgs[i * nv..(i + 1) * nv]) as i32;
                if next != draft[i] { break; }
                if !emit(self, next, &mut out, &mut shown) { ended = true; break; }
                self.cached[slot].push(next);
                generated += 1;
                i += 1;
            }
            self.draft_stats[2] += i as i64;
            self.seq_rm(slot as i32, self.cached[slot].len() as i32);
            if ended { break; }
            lg = Some(lgs[i * nv..(i + 1) * nv].to_vec());
        }
        self.stats[2] = generated as i64;
        if self.draft > 0 && !drawing && generated >= 8 {
            let ms = t1.elapsed().as_secs_f64() * 1000.0 / generated as f64;
            let e = &mut self.speed[slot][usize::from(use_drafts)];
            *e = if e.is_finite() { 0.7 * *e + 0.3 * ms } else { ms };
        }
        self.stats[4] = t1.elapsed().as_micros() as i64;
        Some(out)
    }

    /// How well `text` follows `prompt`: the mean log probability of its tokens. It tells how
    /// much of the sentence `text` a translation still holds (the prompt asks for the translation back). None on error.
    pub fn score(&mut self, slot: usize, prompt: &str, text: &str) -> Option<f32> {
        if slot >= SLOTS { return None; }
        let mut toks = self.tok.tokenize(prompt);
        let n = toks.len();
        toks.extend(self.tok.tokenize(text));
        if n == 0 || toks.len() == n || toks.len() > self.slot_ctx.min(N_UBATCH) { return None; }
        self.drop_slot(slot);
        let last = toks.len() - 1;
        let cells = self.find_slot(last)?;
        let ub: Vec<Tok> = (0..last).map(|i| Tok { id: toks[i], pos: i as i32, seq: slot as i32, cell: cells[i] }).collect();
        // the whole vocabulary: a restricted slot (set_vocab) could not score a letter outside its set
        let rows = self.model.forward_head(&ub, &mut self.kv, Self::nth_now(self.nth), toks.len() - n, false, None);
        self.drop_slot(slot);
        let mut sum = 0f64;
        for (r, l) in rows?.chunks(self.model.n_vocab).enumerate() {
            let max = l[argmax(l)] as f64;
            let whole: f64 = l.iter().map(|&v| (v as f64 - max).exp()).sum();
            sum += l[toks[n + r] as usize] as f64 - max - whole.ln();
        }
        Some((sum / (toks.len() - n) as f64) as f32)
    }

    /// Engine::performance_cores: the cores outside the slowest cluster (cpufreq max), all when alike,
    /// half of them when cpufreq cannot be read.
    pub fn performance_cores() -> usize {
        let mut f = vec![];
        for i in 0..64 {
            match std::fs::read_to_string(format!("/sys/devices/system/cpu/cpu{i}/cpufreq/cpuinfo_max_freq")) {
                Ok(s) => f.push(s.trim().parse::<i64>().unwrap_or(0)),
                Err(_) => break,
            }
        }
        let hw = crate::onnx::pool::cpu_count();
        if f.is_empty() || f.contains(&0) { return (hw / 2).max(1); }
        let low = *f.iter().min().unwrap();
        let n = f.iter().filter(|&&v| v > low).count();
        if n > 0 { n } else { f.len() }
    }

    /// Engine::set_adapter: applies a LoRA adapter (F16 GGUF for this model) with the given scale, or removes
    /// it with None. Both slots' caches are dropped. On failure the previous adapter stays.
    pub fn set_adapter(&mut self, path: Option<&str>, scale: f32) -> bool {
        let next = match path {
            // an adapter for another model size is refused here (it loaded, then garbled every translation)
            Some(p) => match Lora::load(p, scale) { Ok(l) if self.model.check_lora(&l).is_ok() => Some(l), _ => return false },
            None => None,
        };
        self.model.lora = next;
        for s in 0..SLOTS { self.drop_slot(s); }
        true
    }
}

fn find(h: &[u8], n: &[u8]) -> Option<usize> {
    if n.len() > h.len() { return None; }
    (0..=h.len() - n.len()).find(|&i| &h[i..i + n.len()] == n)
}

/// shown_length: no possible start of a stop string at the end and no incomplete UTF-8 character.
fn shown_length(text: &[u8], stops: &[&str]) -> usize {
    let mut n = text.len();
    for s in stops {
        let s = s.as_bytes();
        let mut k = (s.len() - if s.is_empty() { 0 } else { 1 }).min(text.len());
        while k > 0 {
            if text[text.len() - k..] == s[..k] { n = n.min(text.len() - k); break; }
            k -= 1;
        }
    }
    let mut i = n;
    while i > 0 && (text[i - 1] & 0xC0) == 0x80 { i -= 1; }
    if i > 0 {
        let lead = text[i - 1];
        let need = if lead < 0x80 { 1 } else if lead >> 5 == 0x6 { 2 } else if lead >> 4 == 0xE { 3 } else if lead >> 3 == 0x1E { 4 } else { 1 };
        if n - (i - 1) < need { n = i - 1; }
    }
    n
}

/// Prompt lookup decoding's draft (Saxena 2023): the tokens that followed the latest earlier occurrence of the last
/// 3 (else 2) tokens of `ctx` + `t` in that same sequence, at most `k` (one token matched anything: 5% of such
/// drafts were accepted on the app's translations).
pub fn lookup(ctx: &[i32], t: i32, k: usize) -> Vec<i32> {
    let mut seq = Vec::with_capacity(ctx.len() + 1);
    seq.extend_from_slice(ctx);
    seq.push(t);
    for n in (2..=3usize).rev() {
        if seq.len() < n + 1 { continue; }
        let suf = &seq[seq.len() - n..];
        for s in (0..seq.len() - n).rev() {
            if &seq[s..s + n] == suf {
                let e = (s + n + k).min(seq.len());
                if e > s + n { return seq[s + n..e].to_vec(); }
            }
        }
    }
    vec![]
}

/// Whether a token's text belongs to a target language's output: characters of its scripts, digits,
/// punctuation and spaces; Latin letters only as a token of one letter (an abbreviation spelt out, "४S"), not the
/// English words that make up most of the vocabulary. A piece that is not whole UTF-8 (part of a character) is kept.
pub fn piece_in_script(piece: &[u8], lang: &str) -> bool {
    let Ok(s) = std::str::from_utf8(piece) else { return true };
    // units and abbreviations stay (mg, mL, CT, AED, SpO2): a model that cannot write them writes something else
    let letters = s.chars().filter(|c| c.is_ascii_alphabetic()).count();
    if letters > 2 && s.chars().any(|c| c.is_ascii_lowercase()) { return false; }
    s.chars().all(|c| {
        let u = c as u32;
        u < 0x80 || c == '\u{2581}' || (0x2000..=0x206F).contains(&u) || (0xA0..=0xBF).contains(&u) || match lang {
            "ne" => (0x0900..=0x097F).contains(&u) || (0xA8E0..=0xA8FF).contains(&u),
            "ja" => (0x3000..=0x30FF).contains(&u) || (0x3400..=0x4DBF).contains(&u) || (0x4E00..=0x9FFF).contains(&u)
                || (0xF900..=0xFAFF).contains(&u) || (0xFF00..=0xFFEF).contains(&u) || (0x31F0..=0x31FF).contains(&u)
                || c == '\u{00D7}' || c == '\u{00F7}' || (0x2190..=0x21FF).contains(&u) || (0x2460..=0x24FF).contains(&u) || (0x25A0..=0x25FF).contains(&u),
            _ => true,
        }
    })
}

/// magi.224: RTRANSLATOR_NO_KV_SHIFT turns the K-shift off (A/B; read once)
fn kv_shift_on() -> bool {
    static ON: std::sync::OnceLock<bool> = std::sync::OnceLock::new();
    *ON.get_or_init(|| std::env::var_os("RTRANSLATOR_NO_KV_SHIFT").is_none())
}

/// the shortest run of cached tokens worth moving (fewer are read again as before)
const MIN_SHIFT: usize = 24;

/// magi.224: where the new prompt's tokens after `keep` (the common prefix), possibly after up to 3 tokens of their
/// own (a boundary tokenized differently), continue a run of the cached tokens further on: (b, g, m) = cached[b..b+m]
/// equals toks[keep+g..keep+g+m], b > keep + g, m at least MIN_SHIFT; the longest run. The last prompt token is never
/// in the run (its logits are needed).
fn find_shift(cached: &[i32], toks: &[i32], keep: usize) -> Option<(usize, usize, usize)> {
    let mut best: Option<(usize, usize, usize)> = None;
    for g in 0..=3usize {
        let at = keep + g;
        if at + MIN_SHIFT >= toks.len() { break; }
        let limit = toks.len() - 1 - at;   // the last token is read again
        for b in at + 1..cached.len() {
            if cached[b] != toks[at] { continue; }
            let mut m = 0;
            while m < limit && b + m < cached.len() && cached[b + m] == toks[at + m] { m += 1; }
            if m >= MIN_SHIFT && best.map_or(true, |(_, _, bm)| m > bm) { best = Some((b, g, m)); }
        }
        if best.is_some() { break; }   // the fewest own tokens first
    }
    best
}

#[cfg(test)]
mod shift_tests {
    use super::*;

    #[test]
    fn finds_the_turns_after_the_dropped_ones() {
        let head: Vec<i32> = (0..10).collect();
        let dropped: Vec<i32> = (100..140).collect();
        let kept: Vec<i32> = (200..260).collect();
        let tail_old: Vec<i32> = (300..320).collect();
        let tail_new: Vec<i32> = (400..430).collect();
        let cached: Vec<i32> = [head.clone(), dropped, kept.clone(), tail_old].concat();
        let toks: Vec<i32> = [head.clone(), kept.clone(), tail_new].concat();
        assert_eq!(find_shift(&cached, &toks, 10), Some((50, 0, 60)));
        // one token of its own at the boundary
        let toks2: Vec<i32> = [head.clone(), vec![999], kept.clone(), vec![5, 6]].concat();
        assert_eq!(find_shift(&cached, &toks2, 10), Some((50, 1, 60)));
        // too short a run: nothing
        let toks3: Vec<i32> = [head, kept[..10].to_vec(), vec![1; 40]].concat();
        assert_eq!(find_shift(&cached, &toks3, 10), None);
    }
}

#[cfg(test)]
mod target_tests {
    use super::asks_for;

    #[test]
    fn the_last_tag_says_the_language() {
        // 1 the tag token, 2 output, 3 input, 7 ne, 8 ja
        let (ne, ja) = ([1, 2, 7], [1, 3, 8, 50, 51]);
        assert!(asks_for(&[&ja[..], &ne].concat(), &ne));
        assert!(asks_for(&[&ja[..], &ne, &[60, 61]].concat(), &ne), "an answer begun already");
        assert!(!asks_for(&[&ja[..], &ne, &[60], &ja].concat(), &ne), "an earlier turn");
        assert!(!asks_for(&[&ja[..], &[1, 2, 8]].concat(), &ne) && !asks_for(&[5, 6], &ne) && !asks_for(&[], &ne));
    }
}

#[cfg(test)]
mod draw_tests {
    use super::*;

    fn draws(temperature: f32, seed: u64, l: &[f32], n: usize) -> Vec<usize> {
        let mut d = Draw { temperature, state: seed.wrapping_mul(0x9E3779B97F4A7C15) | 1 };
        (0..n).map(|_| d.pick(l)).collect()
    }

    #[test]
    fn drawn_as_often_as_likely() {
        let l = [0.0f32, 2.0, 1.0, -30.0, f32::NEG_INFINITY];
        let got = draws(1.0, 7, &l, 20000);
        let share = |k: usize| got.iter().filter(|&&x| x == k).count() as f64 / 20000.0;
        // e^0, e^2, e^1 of their sum; all three are needed to hold 95%
        assert!((share(1) - 0.665).abs() < 0.02 && (share(2) - 0.245).abs() < 0.02 && (share(0) - 0.090).abs() < 0.02);
        assert_eq!(share(3) + share(4), 0.0);
    }

    #[test]
    fn the_same_seed_gives_the_same_text_and_rare_tokens_are_left_out() {
        let l = [0.0f32, 5.0, 4.5];
        assert_eq!(draws(0.8, 3, &l, 200), draws(0.8, 3, &l, 200));
        assert_ne!(draws(0.8, 3, &l, 200), draws(0.8, 4, &l, 200));
        assert!(!draws(0.8, 3, &l, 5000).contains(&0));   // outside the 95%
        assert!(draws(0.01, 3, &l, 200).iter().all(|&x| x == 1));   // nearly greedy
    }
}

#[cfg(test)]
mod script_tests {
    use super::piece_in_script;

    /// Units and abbreviations can be written in Nepali; English words, the bulk of the vocabulary, cannot.
    #[test]
    fn units_and_abbreviations_stay() {
        for p in ["mg", "mL", "ml", "kg", "dL", " mg", "mg/", "CT", "PCR", "AED", "BMI", "Sp", "O", "5", "/", "औषधि", "।"] { assert!(piece_in_script(p.as_bytes(), "ne"), "{p}"); }
        for p in ["the", " medicine", "gram", "Pro", "薬", "グラム"] { assert!(!piece_in_script(p.as_bytes(), "ne"), "{p}"); }
        assert!(piece_in_script(&[0xE0, 0xA4], "ne"));   // part of a character
    }
}
