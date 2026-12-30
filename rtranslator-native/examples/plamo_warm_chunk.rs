//! Engine::warm with different chunk sizes: the time to read the same conversation ahead, and the longest wait before
//! it can give way (one chunk). Two prefixes in turn, so each read reuses only the heading.
//! Usage: plamo_warm_chunk model.gguf [threads] [rounds]
use rtranslator_native::plamo::engine::Engine;
use std::time::Instant;

const TAG: &str = "<|plamo:tag|>";

fn prefix(k: usize) -> String {
    let turns = [("今日は朝から少し頭が痛いです。", "आज बिहानदेखि अलि टाउको दुखेको छ।"), ("薬は食後に飲んでください。", "औषधि खाना खाएपछि खानुहोस्।"),
        ("昨日はよく眠れましたか。", "हिजो राम्ररी निदाउनुभयो?"), ("お風呂は午後三時からです。", "नुहाउने समय दिउँसो तीन बजेदेखि हो।")];
    let mut p = format!("{TAG}dataset<|plamo:msg|>translation");
    for i in 0..4 {
        let (s, t) = turns[(i + k) % 4];
        p.push_str(&format!("{TAG}input<|plamo:key|>lang<|plamo:val|>ja<|plamo:msg|>{s}{TAG}output<|plamo:key|>lang<|plamo:val|>ne<|plamo:msg|>{t}"));
    }
    p
}

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let nth: usize = a.get(2).map_or(4, |s| s.parse().unwrap());
    let rounds: usize = a.get(3).map_or(6, |s| s.parse().unwrap());
    rtranslator_native::onnx::par::set_threads(nth);
    let mut e = Engine::open(&a[1], nth, 1024).expect("model");
    e.set_exact_reads(true);
    e.warm(0, &prefix(1), 32, &|| false);
    println!("threads {nth}\nchunk\tread_ms\tchunks\tlongest_chunk_ms");
    let mut k = 0;
    for chunk in [32usize, 16, 8, 4, 32, 16, 8, 4] {
        let (mut total, mut longest, mut n) = (0f64, 0f64, 0usize);
        for _ in 0..rounds {
            k += 1;
            let last = std::cell::Cell::new(Instant::now());
            let (worst, count) = (std::cell::Cell::new(0f64), std::cell::Cell::new(0usize));
            let t = Instant::now();
            e.warm(0, &prefix(k), chunk, &|| {
                if count.get() > 0 { worst.set(worst.get().max(last.get().elapsed().as_secs_f64() * 1e3)); }
                count.set(count.get() + 1);
                last.set(Instant::now());
                false
            });
            total += t.elapsed().as_secs_f64() * 1e3;
            longest = longest.max(worst.get());
            n = count.get();
        }
        println!("{chunk}\t{:.0}\t{n}\t{:.0}", total / rounds as f64, longest);
    }
    // a translation arrives `after` ms into the read-ahead: from then to its first token, when the read-ahead gives way
    // between two chunks (the stop is asked once a chunk, then before each further layer: only the first counts) or
    // between two layers (the chunk begun is read again by the translation), in the read-ahead's slot and in another
    let layers = e.export_prefix(0).1.len();
    println!("after_ms\tslot\tchunk_end_ms\tlayer_ms\t(arrival to first token, mean)");
    let ask = format!("{TAG}input<|plamo:key|>lang<|plamo:val|>ja<|plamo:msg|>窓を閉めてもいいですか。{TAG}output<|plamo:key|>lang<|plamo:val|>ne<|plamo:msg|>");
    for after in [40u64, 90, 140, 250, 400] {
        for own in [true, false] {
            let mut ms = [0f64; 2];
            for _ in 0..rounds {
                for (w, m) in ms.iter_mut().enumerate() {
                    k += 1;
                    let head = prefix(k);
                    let p = if own { format!("{head}{ask}") } else { e.forget(2); format!("{TAG}dataset<|plamo:msg|>translation{ask}") };
                    let t = Instant::now();
                    let calls = std::cell::Cell::new(0usize);
                    e.warm(0, &head, 32, &|| {
                        let c = calls.replace(calls.get() + 1);
                        t.elapsed().as_millis() as u64 >= after && (w == 1 || c % layers == 0)
                    });
                    e.complete(if own { 0 } else { 2 }, &p, 1, &[TAG], None, None);
                    *m += t.elapsed().as_secs_f64() * 1e3 - after as f64;
                }
            }
            println!("{after}\t{}\t{:.0}\t{:.0}", if own { "same" } else { "other" }, ms[0] / rounds as f64, ms[1] / rounds as f64);
        }
    }
}
