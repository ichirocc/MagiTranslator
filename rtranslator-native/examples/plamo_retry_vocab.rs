//! What Engine::vocab_by_target changes in the retry slot (slot 2, both directions, no conversation): each sentence
//! of a file (`dir<TAB>text` per line, dir like ja-ne) translated there with the whole vocabulary and with the app's
//! setting (restrict_outputs: Nepali alone when the prompt asks for Nepali), the directions taken in turn so that
//! every call follows one of another direction. Prints the sentences that differ and ms per token by direction.
//! Usage: plamo_retry_vocab model.gguf sentences.tsv [threads] [max tokens]
use rtranslator_native::plamo::engine::Engine;

const TAG: &str = "<|plamo:tag|>";

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let text = std::fs::read_to_string(&a[2]).expect("sentences");
    let nth: usize = a.get(3).map_or(4, |s| s.parse().unwrap());
    let max: usize = a.get(4).map_or(160, |s| s.parse().unwrap());
    rtranslator_native::onnx::par::set_threads(nth);
    let mut whole = Engine::open(&a[1], nth, 1024).expect("model");
    let mut app = Engine::open(&a[1], nth, 1024).expect("model");
    app.restrict_outputs();
    let n_vocab = whole.last_vocab();
    // round robin over the directions
    let mut by_dir: Vec<(String, Vec<(usize, String)>)> = vec![];
    for (n, line) in text.lines().filter(|l| l.contains('\t')).enumerate() {
        let (dir, t) = line.split_once('\t').unwrap();
        match by_dir.iter_mut().find(|(d, _)| d == dir) { Some((_, v)) => v.push((n, t.to_string())), None => by_dir.push((dir.to_string(), vec![(n, t.to_string())])) }
    }
    let longest = by_dir.iter().map(|(_, v)| v.len()).max().unwrap_or(0);
    let mut stat: std::collections::BTreeMap<String, [f64; 6]> = Default::default();   // n, different, tokens/us whole, tokens/us app
    let mut wrong_vocab = 0;
    for i in 0..longest {
        for (dir, v) in &by_dir {
            let Some((n, t)) = v.get(i) else { continue };
            let (src, dst) = dir.split_once('-').unwrap();
            let p = format!("{TAG}dataset<|plamo:msg|>translation{TAG}input<|plamo:key|>lang<|plamo:val|>{src}<|plamo:msg|>{t}{TAG}output<|plamo:key|>lang<|plamo:val|>{dst}<|plamo:msg|>");
            let ow = whole.complete(2, &p, max, &[TAG, "<|plamo:bos|>"], None, None).unwrap_or_default();
            let oa = app.complete(2, &p, max, &[TAG, "<|plamo:bos|>"], None, None).unwrap_or_default();
            let restricted = app.last_vocab() < n_vocab;
            if restricted != (dst == "ne") { wrong_vocab += 1; println!("{n}\t{dir}\tWRONG VOCABULARY: {} of {n_vocab}", app.last_vocab()); }
            let s = stat.entry(dir.clone()).or_insert([0.0; 6]);
            s[0] += 1.0;
            s[2] += whole.stats[2] as f64; s[3] += whole.stats[4] as f64;
            s[4] += app.stats[2] as f64; s[5] += app.stats[4] as f64;
            if ow != oa {
                s[1] += 1.0;
                println!("{n}\t{dir}\tdifferent\n  whole: {}\n  app:   {}", String::from_utf8_lossy(&ow).trim(), String::from_utf8_lossy(&oa).trim());
            }
        }
    }
    for (dir, s) in &stat {
        println!("{dir}: different {} of {}, ms per token whole {:.1}, app {:.1}", s[1], s[0], s[3] / 1000.0 / s[2].max(1.0), s[5] / 1000.0 / s[4].max(1.0));
    }
    // an answer begun already (the first sentences as the phrase book has them): the same vocabulary, and the time it saves
    let (mut begun, mut n) = ([0.0f64; 2], 0.0f64);
    for (_, t) in by_dir.iter().filter(|(d, _)| d == "ja-ne").flat_map(|(_, v)| v).take(20) {
        let p = format!("{TAG}dataset<|plamo:msg|>translation{TAG}input<|plamo:key|>lang<|plamo:val|>ja<|plamo:msg|>おはようございます。{t}{TAG}output<|plamo:key|>lang<|plamo:val|>ne<|plamo:msg|>शुभ प्रभात। ");
        let ow = whole.complete(2, &p, max, &[TAG, "<|plamo:bos|>"], None, None).unwrap_or_default();
        let oa = app.complete(2, &p, max, &[TAG, "<|plamo:bos|>"], None, None).unwrap_or_default();
        if app.last_vocab() == n_vocab { wrong_vocab += 1; println!("begun answer\tWRONG VOCABULARY: the whole one"); }
        if ow != oa { println!("begun answer\tdifferent\n  whole: {}\n  app:   {}", String::from_utf8_lossy(&ow).trim(), String::from_utf8_lossy(&oa).trim()); }
        for (i, e) in [&whole, &app].iter().enumerate() { begun[i] += e.stats[4] as f64 / 1000.0 / (e.stats[2] as f64).max(1.0); }
        n += 1.0;
    }
    println!("begun answers: {n}, ms per token whole {:.1}, app {:.1}", begun[0] / n.max(1.0), begun[1] / n.max(1.0));
    println!("wrong vocabulary: {wrong_vocab}");
    if wrong_vocab > 0 { std::process::exit(1); }
}
