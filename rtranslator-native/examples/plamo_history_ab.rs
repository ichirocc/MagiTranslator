//! Long sentences with and without the conversation: the app translates a sentence of 40 or more characters without
//! it, in the retry slot (PlamoTranslator.busy, LONG_CHARS). Each sentence of a file (`dir<TAB>text` per line) is
//! translated both ways: after the last 3 turns of its direction (slot 0 into Nepali, whose vocabulary is Nepali
//! alone, else slot 1; read ahead as the app does) and alone
//! (slot 2). Prints `n, dir, characters, same, ms with, ms without` and both texts where they differ.
//! Usage: plamo_history_ab model.gguf sentences.tsv [threads] [max tokens]
use rtranslator_native::plamo::engine::Engine;
use std::time::Instant;

const TAG: &str = "<|plamo:tag|>";

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let text = std::fs::read_to_string(&a[2]).expect("sentences");
    let nth: usize = a.get(3).map_or(4, |s| s.parse().unwrap());
    let max: usize = a.get(4).map_or(160, |s| s.parse().unwrap());
    rtranslator_native::onnx::par::set_threads(nth);
    let mut e = Engine::open(&a[1], nth, 1024).expect("model");
    e.restrict_outputs();
    e.set_exact_reads(true);
    let mut hist: std::collections::HashMap<String, Vec<(String, String)>> = Default::default();
    let (mut long, mut long_diff, mut ms_with, mut ms_without) = (0, 0, 0f64, 0f64);
    for (n, line) in text.lines().filter(|l| l.contains('\t')).enumerate() {
        let (dir, t) = line.split_once('\t').unwrap();
        let (src, dst) = dir.split_once('-').unwrap();
        let h = hist.entry(dir.to_string()).or_default();
        let mut head = format!("{TAG}dataset<|plamo:msg|>translation");
        for (s, o) in h.iter() {
            head.push_str(&format!("{TAG}input<|plamo:key|>lang<|plamo:val|>{src}<|plamo:msg|>{s}{TAG}output<|plamo:key|>lang<|plamo:val|>{dst}<|plamo:msg|>{o}"));
        }
        let ask = format!("{TAG}input<|plamo:key|>lang<|plamo:val|>{src}<|plamo:msg|>{t}{TAG}output<|plamo:key|>lang<|plamo:val|>{dst}<|plamo:msg|>");
        let slot = usize::from(dst != "ne");
        e.forget(slot);
        e.warm(slot, &head, 32, &|| false);
        let t0 = Instant::now();
        let with = e.complete(slot, &format!("{head}{ask}"), max, &[TAG, "<|plamo:bos|>"], None, None).unwrap_or_default();
        let w_ms = t0.elapsed().as_secs_f64() * 1e3;
        let t0 = Instant::now();
        let without = e.complete(2, &format!("{TAG}dataset<|plamo:msg|>translation{ask}"), max, &[TAG, "<|plamo:bos|>"], None, None).unwrap_or_default();
        let o_ms = t0.elapsed().as_secs_f64() * 1e3;
        let (with, without) = (String::from_utf8_lossy(&with).trim().to_string(), String::from_utf8_lossy(&without).trim().to_string());
        let chars = t.chars().count();
        println!("{n}\t{dir}\t{chars}\t{}\t{w_ms:.0}\t{o_ms:.0}", with == without);
        if chars >= 40 {
            long += 1;
            ms_with += w_ms;
            ms_without += o_ms;
            if with != without { long_diff += 1; }
        }
        if with != without { println!("  source:  {t}\n  with:    {with}\n  without: {without}"); }
        // the conversation goes on with the translation the app would show today
        h.push((t.to_string(), if chars >= 40 { without } else { with }));
        if h.len() > 3 { h.remove(0); }
    }
    println!("long sentences {long}: different {long_diff}, ms with the conversation {:.0}, without {:.0}", ms_with / long.max(1) as f64, ms_without / long.max(1) as f64);
}
