//! Translates a TSV (lang<TAB>text, lang ja or ne) with a PLaMo GGUF through the app's engine and PFML3 prompt
//! (no history, no glossary, greedy), to the other language. Prints lang<TAB>source<TAB>translation<TAB>ms.
//! Usage: plamo_translate model.gguf input.tsv [threads]
use std::io::BufRead;
fn main() {
    let a: Vec<String> = std::env::args().collect();
    let threads: usize = a.get(3).map_or(4, |s| s.parse().unwrap());
    rtranslator_native::onnx::par::set_threads(threads);
    let mut e = rtranslator_native::plamo::engine::Engine::open(&a[1], threads, 1024).expect("model");
    for line in std::io::BufReader::new(std::fs::File::open(&a[2]).unwrap()).lines() {
        let line = line.unwrap();
        let Some((lang, text)) = line.split_once('\t') else { continue };
        let tgt = if lang == "ja" { "ne" } else { "ja" };
        let p = format!("<|plamo:tag|>dataset<|plamo:msg|>translation<|plamo:tag|>input<|plamo:key|>lang<|plamo:val|>{lang}<|plamo:msg|>{text}<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>{tgt}<|plamo:msg|>");
        let t = std::time::Instant::now();
        let out = e.complete(0, &p, 160, &["<|plamo:tag|>", "<|plamo:bos|>"], None, None).unwrap_or_default();
        let s = String::from_utf8_lossy(&out).replace(['\t', '\n'], " ");
        println!("{lang}\t{text}\t{}\t{}", s.trim(), t.elapsed().as_millis());
    }
}
