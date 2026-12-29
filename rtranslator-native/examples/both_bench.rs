//! Hearing and translating at once with the app's real models: Parakeet recognises 6 s of (synthetic) sound over and
//! over while PLaMo translates sentence after sentence, with the equal share of the cores, with hearing first
//! (onnx::pool::set_hearing_first) and with the translation pausing (set_pause_for_hearing), in turns. A third caller (the same sound heard again) stands for a second speaker.
//! Every result is compared with the one made alone: only the times may change.
//! Usage: both_bench <parakeet dir> <plamo.gguf> [threads] [recognitions per round]
use rtranslator_native::onnx::pool::{self, working_on, Work};
use rtranslator_native::{parakeet::Parakeet, plamo::engine::Engine};
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Instant;

const SENTENCES: [&str; 4] = [
    "食後に薬を飲ませてください。",
    "車いすに移るときは、必ずブレーキをかけてください。",
    "昨日の夜はよく眠れましたか。",
    "水分をこまめにとるようにしてください。",
];

fn sound(secs: usize) -> Vec<f32> {
    let tau = std::f32::consts::TAU;
    (0..secs * 16000).map(|i| {
        let t = i as f32 / 16000.0;
        let f0 = 140.0 + 30.0 * (t * 2.1).sin();
        (0.5 + 0.5 * (t * 3.7).sin()) * (0.2 * (tau * f0 * t).sin() + 0.1 * (tau * 2.0 * f0 * t).sin() + 0.05 * (tau * 700.0 * t).sin())
    }).collect()
}

fn hash(v: &[f32]) -> u64 { v.iter().fold(0xcbf29ce484222325, |h, x| (h ^ x.to_bits() as u64).wrapping_mul(0x100000001b3)) }

fn hear(p: &Parakeet, pcm: &[f32]) -> (f64, u64) {
    let t = Instant::now();
    let (mel, frames) = p.features(pcm);
    let (enc, _, _) = p.encode(mel, frames).expect("encoder");
    (t.elapsed().as_secs_f64() * 1e3, hash(&enc))
}

/// one sentence: milliseconds, the translation
fn translate(e: &mut Engine, i: usize) -> (f64, Vec<u8>) {
    let p = format!("<|plamo:tag|>dataset<|plamo:msg|>translation<|plamo:tag|>input<|plamo:key|>lang<|plamo:val|>ja<|plamo:msg|>{}<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>ne<|plamo:msg|>", SENTENCES[i % SENTENCES.len()]);
    let t = Instant::now();
    let out = e.complete(0, &p, 60, &["<|plamo:tag|>"], None, None);
    (t.elapsed().as_secs_f64() * 1e3, format!("{out:?}").into_bytes())
}

fn median(mut v: Vec<f64>) -> f64 {
    v.sort_by(f64::total_cmp);
    if v.is_empty() { f64::NAN } else { v[v.len() / 2] }
}

fn main() {
    if std::env::var_os("NO_KEEP").is_some() { rtranslator_native::MEMORY.set_on(false); }   // memory taken from the system each time
    let a: Vec<String> = std::env::args().collect();
    let nth: usize = a.get(3).map_or(4, |s| s.parse().unwrap());
    let reps: usize = a.get(4).map_or(8, |s| s.parse().unwrap());
    rtranslator_native::onnx::par::set_threads(nth);
    let p = Parakeet::load(&a[1]).expect("parakeet");
    let mut e = Engine::open(&a[2], nth, 1024).expect("plamo");
    pool::set_split(true);
    pool::set_adaptive_share(true);
    let pcm = sound(6);
    hear(&p, &pcm);
    let want: Vec<Vec<u8>> = (0..SENTENCES.len()).map(|i| translate(&mut e, i).1).collect();
    let (ms, enc) = { let v: Vec<_> = (0..reps).map(|_| hear(&p, &pcm)).collect(); (median(v.iter().map(|x| x.0).collect()), v[0].1) };
    let tr = (0..reps).map(|i| translate(&mut e, i).0).sum::<f64>() / reps as f64;
    println!("threads {nth}\nalone: hearing {ms:.0} ms, a sentence {tr:.0} ms");
    let mut wrong = 0;
    // a sentence is heard every `every` ms, as in a conversation, while translations follow one another
    // EVERY=6000: only that pace, 6 s of sound every 6 s as when somebody talks without a pause
    let rounds = match std::env::var("EVERY").ok() {
        Some(v) => vec![(v.parse::<u64>().expect("EVERY: milliseconds"), false)],
        None => vec![(0, false), (1000, false), (1000, true)],
    };
    for round in 0..2 {
        for &(every, third) in &rounds {
            // own 4 / own 3: hearing first, and while an encoder runs the recognition on its 4 (3) fastest cores, the
            // rest on the others (pool::set_own_cores). MODES=a,b: only those
            let all = ["equal share", "hearing first", "own 4", "own 3", "pause", "screen off"];
            let only = std::env::var("MODES").ok();
            for mode in all.into_iter().filter(|m| only.as_ref().map_or(true, |o| o.split(',').any(|x| x.trim() == *m))) {
                pool::set_hearing_first(mode == "hearing first" || mode == "pause" || mode.starts_with("own"));
                pool::set_own_cores(match mode { "own 4" => 4, "own 3" => 3, _ => 0 });
                // SCREEN_OFF_THREADS: the cap while the screen is off (0 or unset = none)
                pool::set_screen_off(mode == "screen off", std::env::var("SCREEN_OFF_THREADS").ok().and_then(|v| v.parse().ok()).unwrap_or(0));
                pool::set_pause_for_hearing(mode == "pause");
                let stop = AtomicBool::new(false);
                let paced = |t0: Instant, n: usize| std::thread::sleep(std::time::Duration::from_millis(every * n as u64).saturating_sub(t0.elapsed()));
                let t0 = Instant::now();
                let (h, t, again, sec) = std::thread::scope(|s| {
                    let tr = s.spawn(|| { let mut v = vec![]; while !stop.load(Ordering::Relaxed) { let i = v.len(); let r = translate(&mut e, i); v.push((r.0, r.1 == want[i % want.len()])); } (v, t0.elapsed().as_secs_f64()) });
                    let again = third.then(|| s.spawn(|| { let mut v = vec![]; while !stop.load(Ordering::Relaxed) { paced(t0, v.len()); v.push(working_on(Work::Rehearing, || hear(&p, &pcm))); } v }));
                    let h: Vec<_> = (0..reps).map(|n| { paced(t0, n); hear(&p, &pcm) }).collect();
                    stop.store(true, Ordering::Relaxed);
                    let (t, sec) = tr.join().unwrap();
                    (h, t, again.map_or(vec![], |j| j.join().unwrap()), sec)
                });
                let bad = h.iter().chain(&again).filter(|x| x.1 != enc).count() + t.iter().filter(|x| !x.1).count();
                wrong += bad;
                println!("round {round} heard every {every} ms{} {mode:<13}: hearing {:.0} ms, a sentence {:.0} ms ({:.2} a second){}, different results {bad}",
                    if third { " + again" } else { "" }, median(h.iter().map(|x| x.0).collect()), sec * 1e3 / t.len() as f64, t.len() as f64 / sec,
                    if third { format!(", heard again {:.0} ms", median(again.iter().map(|x| x.0).collect())) } else { String::new() });
            }
        }
    }
    if wrong > 0 { std::process::exit(1); }
}
