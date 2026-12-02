//! Desk check for retrieval-based drafts (REST, He et al. NAACL 2024) on the app's translations: a datastore of
//! target-language text (the Nepali or Japanese side of the dictionaries), drafts the continuation of the longest
//! suffix (3, 2, then 1 tokens) of the output so far that occurs in it, and replays the greedy outputs of
//! plamo_pld_sim (tokenized again) to count how many drafted tokens would be accepted. Pairs whose source is in the
//! test set are left out of the datastore (their reference would leak in).
//! Usage: plamo_rest_sim model.gguf sim_outputs.tsv testset.tsv k min_n datastore.tsv:col[:dir] ...
use rtranslator_native::plamo::gguf::Gguf;
use rtranslator_native::plamo::tokenizer::Tokenizer;
use std::collections::{HashMap, HashSet};

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let g = Gguf::load(&a[1]).expect("gguf");
    let tok = Tokenizer::from_gguf(&g).expect("tokenizer");
    let k: usize = a[4].parse().unwrap();
    let min_n: usize = a[5].parse().unwrap();
    let test_sources: HashSet<String> = std::fs::read_to_string(&a[3]).unwrap().lines().filter_map(|l| l.split('\t').nth(3).map(|s| s.to_string())).collect();
    // datastore per target language: token sequences
    let mut store: HashMap<&str, Vec<Vec<i32>>> = HashMap::new();
    for spec in &a[6..] {
        let p: Vec<&str> = spec.split(':').collect();
        let (path, col, lang) = (p[0], p[1].parse::<usize>().unwrap(), p[2]);
        let other = 1 - col.min(1);
        for l in std::fs::read_to_string(path).unwrap().lines() {
            if l.starts_with('#') { continue; }
            let c: Vec<&str> = l.split('\t').collect();
            if c.len() <= col.max(other) || test_sources.contains(c[other]) || test_sources.contains(c[col]) { continue; }
            let lang = if lang == "ne" { "ne" } else { "ja" };
            store.entry(lang).or_default().push(tok.tokenize(c[col]));
        }
    }
    // index: n-gram -> its most frequent continuation of up to k tokens (REST takes the most frequent prefixes of
    // the retrieved continuations)
    let mut index: HashMap<&str, HashMap<Vec<i32>, Vec<i32>>> = HashMap::new();
    for (lang, seqs) in &store {
        let mut counts: HashMap<Vec<i32>, HashMap<Vec<i32>, usize>> = HashMap::new();
        for s in seqs {
            for n in min_n..=3 {
                for i in 0..s.len().saturating_sub(n) {
                    *counts.entry(s[i..i + n].to_vec()).or_default().entry(s[i + n..(i + n + k).min(s.len())].to_vec()).or_default() += 1;
                }
            }
        }
        let ix = index.entry(lang).or_default();
        for (g, c) in counts {
            // the continuation token by token: at each length keep the most frequent next token among the candidates
            let mut cands: Vec<(Vec<i32>, usize)> = c.into_iter().collect();
            let mut best: Vec<i32> = vec![];
            for pos in 0..k {
                let mut by: HashMap<i32, usize> = HashMap::new();
                for (seq, n) in &cands { if seq.len() > pos && seq[..pos] == best[..] { *by.entry(seq[pos]).or_default() += n; } }
                let Some((&t, _)) = by.iter().max_by_key(|(t, n)| (**n, -**t)) else { break };
                best.push(t);
                cands.retain(|(seq, _)| seq.len() > pos && seq[pos] == t);
            }
            ix.insert(g, best);
        }
        println!("datastore {lang}: {} entries, {} tokens", seqs.len(), seqs.iter().map(|s| s.len()).sum::<usize>());
    }
    let mut tot: HashMap<&str, (usize, usize, usize, usize)> = HashMap::new();   // tokens, steps, drafted, accepted
    for l in std::fs::read_to_string(&a[2]).unwrap().lines() {
        let c: Vec<&str> = l.split('\t').collect();
        if c.len() < 3 { continue; }
        let tgt = if c[0] == "ja" { "ne" } else { "ja" };
        let out = tok.tokenize(c[2]);
        let ix = index.get(tgt);
        let mut i = 0;
        let t = tot.entry(tgt).or_default();
        let total = out.len() + 1;   // + the end
        while i < total {
            let mut draft: Vec<i32> = vec![];
            if let Some(ix) = ix {
                // this step produces out[i]; the draft continues out[..=i]
                let e = (i + 1).min(out.len());
                for n in (min_n..=3).rev() {
                    if e < n { continue; }
                    if let Some(d) = ix.get(&out[e - n..e]) { if !d.is_empty() { draft = d.clone(); break; } }
                }
            }
            // the token after position i is produced in any case; drafts after it are checked
            let acc = draft.iter().zip(out.iter().skip(i + 1)).take_while(|(x, y)| x == y).count();
            let take = (acc + 1).min(total - i);
            t.1 += 1; t.2 += draft.len(); t.3 += take - 1;
            i += take;
        }
        t.0 += total;
    }
    for (lang, (n, steps, drafted, acc)) in tot {
        println!("->{lang}: {n} tokens in {steps} calls ({:.2} tokens/call), drafted {drafted}, accepted {acc} ({:.0}%)", n as f64 / steps as f64, 100.0 * acc as f64 / drafted.max(1) as f64);
    }
}
