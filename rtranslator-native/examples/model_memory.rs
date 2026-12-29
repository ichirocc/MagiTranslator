//! What each model holds in memory (all of it, and the anonymous part) and how long it takes to come back after it was
//! released: with its file still in the page cache, and read from the storage again (Linux as root: drop_caches).
//! `model_memory <plamo.gguf> <parakeet dir> <whisper .onnx>...`, or `model_memory --one <parakeet or VietASR dir>...` for each alone
use rtranslator_native::{onnx::Session, parakeet::Parakeet, plamo::engine::Engine, zipformer::Zipformer};
use std::time::Instant;

fn mb(key: &str) -> usize {
    let s = std::fs::read_to_string("/proc/self/status").unwrap();
    s.lines().find_map(|l| l.strip_prefix(key)).unwrap().trim().trim_end_matches(" kB").parse::<usize>().unwrap() / 1024
}

fn line(what: &str, t: Instant) {
    let ms = t.elapsed().as_millis();
    println!("{what:<34} {ms:>6} ms  RSS {:>5} MB (anonymous {:>5}, files {:>5})", mb("VmRSS:"), mb("RssAnon:"), mb("RssFile:"));
}

fn sound(secs: usize) -> Vec<f32> {
    (0..secs * 16000).map(|i| { let t = i as f32 / 16000.0; 0.2 * (0.5 + 0.5 * (t * 3.7).sin()) * (880.0 * t).sin() }).collect()
}

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let pcm = sound(3);
    if a[1] == "--one" {
        for dir in &a[2..] {
            println!("-- {dir}");
            for round in ["first", "again", "from the storage"] {
                if round == "from the storage" && std::fs::write("/proc/sys/vm/drop_caches", "1").is_err() { break; }
                let t = Instant::now();
                let run: Box<dyn Fn()> = if std::path::Path::new(dir).join("vocab.txt").exists() {
                    let p = Parakeet::load(dir).unwrap();
                    let s = pcm.clone();
                    Box::new(move || { p.transcribe(&s, None).unwrap(); })
                } else {
                    let z = Zipformer::load(dir, "VietASR_", 0.0).unwrap();
                    let s = pcm.clone();
                    Box::new(move || { z.transcribe(&s).unwrap(); })
                };
                line(&format!("loaded, {round}"), t);
                let t = Instant::now();
                run();
                line("  3 s of sound", t);
                let t = Instant::now();
                drop(run);
                rtranslator_native::MEMORY.trim();
                line("released", t);
                let t = Instant::now();
                rtranslator_native::keep_alloc::purge();
                line("asked back from the allocator", t);
            }
        }
        return;
    }
    line("start", Instant::now());
    let t = Instant::now();
    let mut plamo = Engine::open(&a[1], 4, 1024).unwrap();
    line("PLaMo opened", t);
    let t = Instant::now();
    let prompt = "<|plamo:tag|>dataset<|plamo:msg|>translation<|plamo:tag|>input<|plamo:key|>lang<|plamo:val|>ja<|plamo:msg|>血圧を測ります。<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>ne<|plamo:msg|>";
    plamo.complete(0, prompt, 40, &["<|plamo:tag|>"], None, None).unwrap();
    line("PLaMo used once", t);
    let whisper = || a[3..].iter().map(|p| Session::load(p).unwrap()).collect::<Vec<_>>();
    for round in ["first load", "again, files in the page cache", "again, files from the storage"] {
        println!("-- {round}");
        if round.ends_with("storage") && std::fs::write("/proc/sys/vm/drop_caches", "1").is_err() { println!("(drop_caches not allowed: skipped)"); break; }
        let t = Instant::now();
        let w = whisper();
        line("Whisper loaded", t);
        let t = Instant::now();
        let p = Parakeet::load(&a[2]).unwrap();
        line("Parakeet loaded", t);
        for n in 1..=3 {
            let t = Instant::now();
            p.transcribe(&pcm, None).unwrap();
            line(&format!("  3 s of sound, no. {n}"), t);
        }
        let t = Instant::now();
        drop(p);
        rtranslator_native::MEMORY.trim();
        line("Parakeet released", t);
        let t = Instant::now();
        drop(w);
        rtranslator_native::MEMORY.trim();
        line("Whisper released", t);
        let t = Instant::now();
        rtranslator_native::keep_alloc::purge();
        line("asked back from the allocator", t);
    }
}
