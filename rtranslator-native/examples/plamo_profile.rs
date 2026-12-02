//! Where one generated token of PLaMo goes (PLAMO_PROFILE phases of Model::forward_head): translates one sentence
//! (ja -> ne) with the app's engine and prints the time per phase per generated token.
//! Usage: PLAMO_PROFILE=1 plamo_profile model.gguf [threads] [text]
use rtranslator_native::plamo::engine::Engine;
use rtranslator_native::plamo::model::{profile_take, PROFILE_PHASES};
fn main() {
    let a: Vec<String> = std::env::args().collect();
    let nth: usize = a.get(2).map_or(4, |s| s.parse().unwrap());
    let text = a.get(3).cloned().unwrap_or_else(|| "お湯の中に2時間ぐらい入れてから、洗濯機で洗濯していますよ。".to_string());
    rtranslator_native::onnx::par::set_threads(nth);
    let mut e = Engine::open(&a[1], nth, 1024).expect("model");
    if std::env::var_os("VOCAB").is_some() { e.set_vocab(0, Some("ne")); }
    let p = format!("<|plamo:tag|>dataset<|plamo:msg|>translation<|plamo:tag|>input<|plamo:key|>lang<|plamo:val|>ja<|plamo:msg|>{text}<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>ne<|plamo:msg|>");
    e.complete(0, &p, 160, &["<|plamo:tag|>"], None, None);   // warm (prompt in the cache)
    profile_take();
    let out = e.complete(0, &p, 160, &["<|plamo:tag|>"], None, None).unwrap_or_default();
    let prof = profile_take();
    let gen = e.stats[2].max(1) as f64;
    println!("{} tokens, generation {:.1} ms/token: {}", e.stats[2], e.stats[4] as f64 / 1000.0 / gen, String::from_utf8_lossy(&out));
    let total: f64 = prof.iter().sum();
    for (name, t) in PROFILE_PHASES.iter().zip(prof) { println!("  {name:16} {:7.2} ms/token {:5.1}%", t * 1000.0 / gen, 100.0 * t / total); }
}
