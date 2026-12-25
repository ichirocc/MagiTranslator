//! What Engine::set_vocab changes: translates prompts (slot<TAB>prompt per line, slot 0 ja->ne, 1 ne->ja) through the
//! app's engine with the output vocabularies the app sets (VOCAB=1) or with the whole one, one answer per line.
//! Usage: [VOCAB=1] plamo_vocab_ab model.gguf adapter.gguf|- prompts.tsv [threads]
use std::io::BufRead;
fn main() {
    let a: Vec<String> = std::env::args().collect();
    let threads: usize = a.get(4).map_or(4, |s| s.parse().unwrap());
    rtranslator_native::onnx::par::set_threads(threads);
    let mut e = rtranslator_native::plamo::engine::Engine::open(&a[1], threads, 1024).expect("model");
    if a[2] != "-" { assert!(e.set_adapter(Some(&a[2]), 1.0), "adapter"); }
    if std::env::var_os("VOCAB").is_some() { e.restrict_outputs(); }
    for line in std::io::BufReader::new(std::fs::File::open(&a[3]).unwrap()).lines() {
        let line = line.unwrap();
        let Some((slot, prompt)) = line.split_once('\t') else { continue };
        let out = e.complete(slot.parse().unwrap(), prompt, 96, &["<|plamo:tag|>", "<|plamo:bos|>"], None, None).unwrap_or_default();
        println!("{}", String::from_utf8_lossy(&out).replace(['\t', '\n'], " ").trim());
    }
}
