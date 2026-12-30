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
    // a translation arrives `after` ms into the read-ahead: how long until it has given way
    println!("asked_after_ms\tgave_way_in_ms (chunk 32)");
    for after in [40u64, 90, 140, 250, 400] {
        let mut worst = 0f64;
        for _ in 0..rounds {
            k += 1;
            let t = Instant::now();
            let asked = std::cell::Cell::new(None::<Instant>);
            let whole = e.warm(0, &prefix(k), 32, &|| {
                if t.elapsed().as_millis() as u64 >= after { if asked.get().is_none() { asked.set(Some(Instant::now())); } true } else { false }
            });
            if let (false, Some(a)) = (whole, asked.get()) { worst = worst.max(a.elapsed().as_secs_f64() * 1e3); }
        }
        println!("{after}\t{worst:.1}");
    }
}
