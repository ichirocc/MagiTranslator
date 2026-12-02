//! Desk check for prompt lookup decoding (PLD) on the app's PLaMo model and prompt format.
//! Translates a test set in order as one conversation (history: the last 3 turns of the same direction, the
//! model's own translations; glossary: built-in terms found in the source), greedily, token by token. Then
//! replays PLD over the generated tokens: a draft is the continuation of the latest earlier occurrence of the
//! last n generated tokens (n = max..min) in prompt + output, and the greedy output decides how much of it
//! would be accepted. Also times forward passes of w rows after a ~300 token context.
//! Usage: plamo_pld_sim model.gguf testset.tsv terms.tsv [threads] [sentences per direction]
use rtranslator_native::plamo::model::{argmax, KvCache, Model, Tok};
use rtranslator_native::plamo::tokenizer::Tokenizer;
use std::time::Instant;

const TAG: &str = "<|plamo:tag|>";
const MSG: &str = "<|plamo:msg|>";

fn input(p: &mut String, lang: &str, text: &str) { p.push_str(&format!("{TAG}input<|plamo:key|>lang<|plamo:val|>{lang}{MSG}{text}")); }
fn output(p: &mut String, lang: &str) { p.push_str(&format!("{TAG}output<|plamo:key|>lang<|plamo:val|>{lang}{MSG}")); }

/// greedy generation from scratch in a fresh cache; returns (prompt tokens, generated tokens incl. the stop token)
fn generate(m: &Model, tok: &Tokenizer, prompt: &str, nth: usize, max: usize) -> (Vec<i32>, Vec<i32>) {
    let toks = tok.tokenize(prompt);
    let mut kv: KvCache = m.new_kv(toks.len() + max + 4);
    let ub: Vec<Tok> = toks.iter().enumerate().map(|(i, &id)| Tok { id, pos: i as i32, seq: 0, cell: i }).collect();
    let mut lg = m.forward(&ub, &mut kv, nth, true).unwrap();
    let mut gen = vec![];
    let tag = tok.tokenize(TAG);
    let bos = tok.tokenize("<|plamo:bos|>");
    for _ in 0..max {
        let t = argmax(&lg) as i32;
        gen.push(t);
        if tag.contains(&t) || bos.contains(&t) || tok.tokens[t as usize].contains("eos") || tok.tokens[t as usize] == "</s>" { break; }
        let p = toks.len() + gen.len() - 1;
        lg = m.forward(&[Tok { id: t, pos: p as i32, seq: 0, cell: p }], &mut kv, nth, true).unwrap();
    }
    (toks, gen)
}

/// PLD replay: (verification steps, sum of draft lengths verified, drafted tokens accepted)
fn replay(prompt: &[i32], gen: &[i32], nmax: usize, nmin: usize, k: usize) -> (usize, usize, usize) {
    let mut ctx: Vec<i32> = prompt.to_vec();
    let (mut steps, mut drafted, mut accepted) = (0, 0, 0);
    let mut i = 0;
    while i < gen.len() {
        let mut draft: &[i32] = &[];
        'n: for n in (nmin..=nmax).rev() {
            if ctx.len() < n + 1 { continue; }
            let suf = &ctx[ctx.len() - n..];
            for s in (0..ctx.len() - n).rev() {
                if &ctx[s..s + n] == suf {
                    let e = (s + n + k).min(ctx.len());
                    if e > s + n { draft = &ctx[s + n..e]; break 'n; }
                }
            }
        }
        let a = draft.iter().zip(&gen[i..]).take_while(|(x, y)| x == y).count();
        // one forward over [last token] + draft gives the next token after each accepted one
        let take = (a + 1).min(gen.len() - i);
        steps += 1;
        drafted += draft.len();
        accepted += take - 1;
        ctx.extend_from_slice(&gen[i..i + take]);
        i += take;
    }
    (steps, drafted, accepted)
}

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let nth: usize = a.get(4).map_or(4, |s| s.parse().unwrap());
    let limit: usize = a.get(5).map_or(usize::MAX, |s| s.parse().unwrap());
    rtranslator_native::onnx::par::set_threads(nth);
    let m = Model::load(&a[1]).expect("model");
    let tok = Tokenizer::from_gguf(m.gguf()).expect("tokenizer");
    let terms: Vec<(String, String)> = std::fs::read_to_string(&a[3]).unwrap().lines()
        .filter(|l| !l.starts_with('#')).filter_map(|l| { let c: Vec<&str> = l.split('\t').collect(); (c.len() >= 2).then(|| (c[0].to_string(), c[1].to_string())) }).collect();
    let mut rows = vec![];
    for l in std::fs::read_to_string(&a[2]).unwrap().lines() {
        let c: Vec<&str> = l.split('\t').collect();
        if c.len() < 4 || c[0] == "id" || l.starts_with('#') { continue; }
        let (src, tgt) = match c[1] { "ja-ne" => ("ja", "ne"), "ne-ja" => ("ne", "ja"), _ => continue };
        if rows.iter().filter(|r: &&(&str, &str, String)| r.0 == src).count() < limit { rows.push((src, tgt, c[3].to_string())); }
    }
    let mut hist: std::collections::HashMap<&str, Vec<(String, String)>> = Default::default();
    let configs = [(3usize, 1usize, 4usize), (3, 1, 8), (3, 2, 4), (3, 2, 8), (4, 2, 10)];
    let mut tot = vec![(0usize, 0usize, 0usize); configs.len()];
    let (mut ngen, mut nsent) = (0usize, 0usize);
    let mut by_dir: std::collections::HashMap<&str, (usize, usize)> = Default::default();
    for (src, tgt, text) in rows.iter() {
        let h = hist.entry(src).or_default();
        let mut p = format!("{TAG}dataset{MSG}translation");
        for (s, t) in h.iter() { input(&mut p, src, s); output(&mut p, tgt); p.push_str(t); }
        let g: Vec<&(String, String)> = terms.iter().filter(|(j, n)| if *src == "ja" { text.contains(j.as_str()) } else { text.contains(n.as_str()) }).take(8).collect();
        if !g.is_empty() {
            p.push_str(&format!("{TAG}glossary"));
            for (j, n) in g { let (s, t) = if *src == "ja" { (j, n) } else { (n, j) }; p.push_str(&format!("<|plamo:index|>{s}<|plamo:item|>{t}")); }
        }
        input(&mut p, src, text);
        output(&mut p, tgt);
        let (pt, gen) = generate(&m, &tok, &p, nth, 160);
        let out: Vec<u8> = gen[..gen.len().saturating_sub(1)].iter().flat_map(|&t| tok.piece(t)).collect();
        let out = String::from_utf8_lossy(&out).trim().to_string();
        let r = replay(&pt, &gen, 3, 1, 8);
        eprintln!("{src}\t{}\t{}\tgen={} steps={}", text, out, gen.len(), r.0);
        for (c, t) in configs.iter().zip(tot.iter_mut()) { let r = replay(&pt, &gen, c.0, c.1, c.2); t.0 += r.0; t.1 += r.1; t.2 += r.2; }
        let d = by_dir.entry(src).or_default(); d.0 += gen.len(); d.1 += r.0;
        ngen += gen.len(); nsent += 1;
        h.push((text.clone(), out));
        if h.len() > 3 { h.remove(0); }
    }
    println!("sentences {nsent}, generated tokens {ngen}");
    for (src, (g, s)) in &by_dir { println!("  {src}->: tokens {g}, steps (n 3..1, k 8) {s}, tokens/step {:.2}", *g as f64 / *s as f64); }
    for (c, t) in configs.iter().zip(&tot) {
        println!("ngram {}..{} k {}: steps {} ({:.2} tokens/step), drafted {} (avg {:.2}/step), accepted {} ({:.0}% of drafted)",
            c.0, c.1, c.2, t.0, ngen as f64 / t.0 as f64, t.1, t.1 as f64 / t.0 as f64, t.2, 100.0 * t.2 as f64 / t.1.max(1) as f64);
    }
    // forward time of w rows after a 300 token context (logits of the last row only)
    let ctx: Vec<i32> = (0..300).map(|i| 1000 + (i * 37 % 5000) as i32).collect();
    let mut kv = m.new_kv(400);
    let ub: Vec<Tok> = ctx.iter().enumerate().map(|(i, &id)| Tok { id, pos: i as i32, seq: 0, cell: i }).collect();
    m.forward(&ub, &mut kv, nth, true);
    for w in [1usize, 2, 3, 5, 9] {
        let mut best = f64::MAX;
        for _ in 0..5 {
            let ub: Vec<Tok> = (0..w).map(|j| Tok { id: 2000 + j as i32, pos: (300 + j) as i32, seq: 0, cell: 300 + j }).collect();
            let t = Instant::now();
            m.forward(&ub, &mut kv, nth, true);
            best = best.min(t.elapsed().as_secs_f64() * 1000.0);
            for j in 0..w { kv.cells[300 + j] = None; }
        }
        println!("forward {w} rows: {best:.1} ms");
    }
    println!("lm_head: {} x {} per row", m.n_vocab, m.gguf().tensor("token_embd.weight").unwrap().dims[0]);
}
