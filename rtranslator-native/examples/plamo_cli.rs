// Rust counterpart of tools/llama/plamo_cli.cpp (same input and output columns, without timings):
//   plamo_cli model.gguf threads [lora.gguf] < lang<TAB>text[<TAB>full prompt] lines
use rtranslator_native::plamo::engine::Engine;
use std::io::BufRead;
fn main() {
    let a: Vec<String> = std::env::args().collect();
    let threads: usize = a.get(2).map_or(6, |s| s.parse().unwrap());
    let mut e = Engine::open(&a[1], threads, 1024).unwrap();
    if let Some(l) = a.get(3) { assert!(e.set_adapter(Some(l), 1.0), "cannot apply the adapter {l}"); }
    let stops = ["<|plamo:tag|>", "<|plamo:bos|>"];
    for line in std::io::stdin().lock().lines() {
        let line = line.unwrap();
        let Some((src, rest)) = line.split_once('\t') else { continue };
        let tgt = if src == "ja" { "ne" } else { "ja" };
        let (text, full) = match rest.split_once('\t') { Some((t, f)) => (t.to_string(), Some(f.to_string())), None => (rest.to_string(), None) };
        let p = full.unwrap_or_else(|| format!("<|plamo:tag|>dataset<|plamo:msg|>translation<|plamo:tag|>input<|plamo:key|>lang<|plamo:val|>{src}<|plamo:msg|>{text}<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>{tgt}{}<|plamo:msg|>", if tgt == "ja" { "<|plamo:key|>form<|plamo:val|>polite" } else { "" }));
        match e.complete(if src == "ja" { 0 } else { 1 }, &p, 48 + text.len(), &stops, None, None) {
            Some(out) => println!("{src}\t{text}\t{}\t{}/{} prompt tokens reused\t{} tokens", String::from_utf8_lossy(&out), e.stats[1], e.stats[0], e.stats[2]),
            None => println!("{text}\tERROR"),
        }
    }
}
