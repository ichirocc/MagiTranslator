//! The conversation read ahead (Engine::warm) against the prompt read whole: are the translations the same, and how
//! long does the reader wait for the first token. Sentences from a TSV (direction "ja-ne" etc., sentence), each
//! direction one conversation: the prompt has its last 3 turns (the sentences before it and their whole-read
//! translations), as the app's PlamoPrompt.build. Each sentence five ways:
//!   whole    nothing cached, the prompt read at once (the reference)
//!   turns    as the app's warm-up today: the conversation one turn more per step, each a one-token completion
//!   warmed   exact reads; the conversation read ahead in chunks first
//!   stopped  exact reads; the read-ahead stopped after one chunk (a recognition came)
//!   chained  exact reads; the slot as the previous sentence left it (its prompt and translation), then read ahead
//! Usage: plamo_warm model.gguf sentences.tsv [threads] [chunk] [max tokens]
use rtranslator_native::plamo::engine::Engine;
use std::time::Instant;

const TAG: &str = "<|plamo:tag|>";

fn prefix(src: &str, dst: &str, hist: &[(String, String)]) -> String {
    let mut p = format!("{TAG}dataset<|plamo:msg|>translation");
    for (s, t) in hist {
        p.push_str(&format!("{TAG}input<|plamo:key|>lang<|plamo:val|>{src}<|plamo:msg|>{s}{TAG}output<|plamo:key|>lang<|plamo:val|>{dst}<|plamo:msg|>{t}"));
    }
    p
}

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let text = std::fs::read_to_string(&a[2]).expect("sentences");
    let nth: usize = a.get(3).map_or(4, |s| s.parse().unwrap());
    let chunk: usize = a.get(4).map_or(32, |s| s.parse().unwrap());
    let max: usize = a.get(5).map_or(160, |s| s.parse().unwrap());
    rtranslator_native::onnx::par::set_threads(nth);
    let mut e = Engine::open(&a[1], nth, 1024).expect("model");
    println!("threads {nth} chunk {chunk}");
    println!("n\tdir\tway\tprompt_tok\treused\tahead_ms\tfirst_token_ms\tsame");
    let ways = ["whole", "turns", "warmed", "stopped", "chained"];
    let mut diff = vec![0usize; ways.len()];
    let mut first_sum = vec![0f64; ways.len()];
    let mut hist: std::collections::HashMap<String, Vec<(String, String)>> = Default::default();
    // chained: each direction keeps its own slot, as the app does
    let slots = ["ja-ne", "ne-ja", "ja-vi", "vi-ja"];
    let mut n = 0;
    for line in text.lines() {
        let Some((dir, src_text)) = line.split_once('\t') else { continue };
        let Some((src, dst)) = dir.split_once('-') else { continue };
        let h = hist.entry(dir.to_string()).or_default();
        let head = prefix(src, dst, h);
        let p = format!("{head}{TAG}input<|plamo:key|>lang<|plamo:val|>{src}<|plamo:msg|>{src_text}{TAG}output<|plamo:key|>lang<|plamo:val|>{dst}<|plamo:msg|>");
        let chained_slot = 1 + slots.iter().position(|s| *s == dir).unwrap_or(0) % 2;   // slots 1 and 2
        let mut whole: Option<Vec<u8>> = None;
        for (wi, way) in ways.iter().enumerate() {
            e.set_exact_reads(!matches!(*way, "whole" | "turns"));
            let slot = if *way == "chained" { chained_slot } else { 0 };
            if *way != "chained" { e.forget(0); }
            let t = Instant::now();
            match *way {
                "turns" => for k in 1..=h.len() { e.complete(0, &prefix(src, dst, &h[..k]), 1, &[TAG], None, None); },
                "warmed" | "chained" => { e.warm(slot, &head, chunk, &|| false); }
                "stopped" => { let c = std::cell::Cell::new(0); e.warm(0, &head, chunk, &|| { c.set(c.get() + 1); c.get() > 1 }); }
                _ => {}
            }
            let ahead = t.elapsed().as_secs_f64() * 1000.0;
            let t1 = Instant::now();
            let mut first_ms = None;
            let mut on = |_: &[u8]| { first_ms.get_or_insert(t1.elapsed().as_secs_f64() * 1000.0); };
            let unread = e.unread(slot, &p) as i64;
            let out = e.complete(slot, &p, max, &[TAG, "<|plamo:bos|>"], Some(&mut on), None).unwrap_or_default();
            let s = e.stats;
            // Engine::unread says what the call then reads (the last token is read again even when it is cached)
            assert!((s[0] - s[1]).max(1) == unread.max(1) || e.exact_reads_on() && (s[0] - s[1] - unread).abs() <= 4, "unread {unread}, read {}", s[0] - s[1]);
            let same = match &whole { None => { whole = Some(out.clone()); true } Some(w) => *w == out };
            if !same {
                diff[wi] += 1;
                println!("  whole: {}\n  {way}: {}", String::from_utf8_lossy(whole.as_ref().unwrap()).trim(), String::from_utf8_lossy(&out).trim());
            }
            let f = first_ms.unwrap_or(t1.elapsed().as_secs_f64() * 1000.0);
            first_sum[wi] += f;
            println!("{n}\t{dir}\t{way}\t{}\t{}\t{ahead:.0}\t{f:.0}\t{same}", s[0], s[1]);
        }
        let w = String::from_utf8_lossy(whole.as_ref().unwrap()).trim().to_string();
        h.push((src_text.to_string(), w));
        if h.len() > 3 { h.remove(0); }
        n += 1;
    }
    println!("sentences {n}");
    for (wi, way) in ways.iter().enumerate() {
        println!("{way}: different {} of {n}, first token {:.0} ms on average", diff[wi], first_sum[wi] / n.max(1) as f64);
    }
}
