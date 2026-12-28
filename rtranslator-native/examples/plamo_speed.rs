//! PLaMo prefill and decode speed of the app's engine at the app's prompt lengths: the CPU baseline a TPU build must
//! beat. Each sentence twice: "cold" (nothing in the cache: the whole prompt read) and "warm" (the same conversation
//! before it in the cache, only the new sentence read, as in a conversation).
//! Usage: plamo_speed model.gguf [threads] [history turns]
use rtranslator_native::plamo::engine::Engine;

const TURNS: [(&str, &str); 6] = [
    ("おはようございます。今日は体調はいかがですか。", "शुभ प्रभात। आज तपाईंको स्वास्थ्य कस्तो छ?"),
    ("朝ごはんは全部食べられましたか。", "बिहानको खाना सबै खान सक्नुभयो?"),
    ("お薬は食後に飲んでください。", "औषधि खाना खाएपछि खानुहोस्।"),
    ("トイレに行きたいときは、このボタンを押してください。", "शौचालय जान मन लाग्दा यो बटन थिच्नुहोस्।"),
    ("お風呂は午後二時からです。", "नुहाउने समय दिउँसो दुई बजेदेखि हो।"),
    ("足が痛いときは、すぐに教えてください。", "खुट्टा दुख्दा तुरुन्तै भन्नुहोस्।"),
];
const SENTENCES: [&str; 5] = [
    "お湯の中に2時間ぐらい入れてから、洗濯機で洗濯していますよ。",
    "食後に薬を飲ませてください。",
    "車いすに移るときは、必ずブレーキをかけてください。",
    "昨日の夜はよく眠れましたか。",
    "水分をこまめにとるようにしてください。",
];

fn turn(src: &str, dst: &str) -> String {
    format!("<|plamo:tag|>input<|plamo:key|>lang<|plamo:val|>ja<|plamo:msg|>{src}<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>ne<|plamo:msg|>{dst}")
}

fn main() {
    if std::env::var_os("NO_KEEP").is_some() { rtranslator_native::MEMORY.set_on(false); }   // memory taken from the system each time
    let a: Vec<String> = std::env::args().collect();
    let nth: usize = a.get(2).map_or(4, |s| s.parse().unwrap());
    let turns: usize = a.get(3).map_or(6, |s| s.parse().unwrap());
    rtranslator_native::onnx::par::set_threads(nth);
    let mut e = Engine::open(&a[1], nth, 1024).expect("model");
    let mut hist = String::new();
    for (s, d) in TURNS.iter().take(turns) { hist.push_str(&turn(s, d)); }
    println!("threads {nth} turns {turns}");
    println!("kind\tprompt_tok\treused\tgen_tok\tprompt_ms\tgen_ms\tprefill_tok_s\tdecode_tok_s");
    e.complete(0, "<|plamo:tag|>dataset<|plamo:msg|>translation", 1, &[], None, None);   // warm up the threads
    if std::env::var_os("PLAMO_PROFILE").is_some() {
        // where a cold prompt's time goes: the whole prompt read, one token written
        let _ = rtranslator_native::plamo::model::profile_take();
        let p = format!("<|plamo:tag|>dataset<|plamo:msg|>translation profile{hist}<|plamo:tag|>input<|plamo:key|>lang<|plamo:val|>ja<|plamo:msg|>{}<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>ne<|plamo:msg|>", SENTENCES[0]);
        e.complete(0, &p, 1, &[], None, None);
        let t = rtranslator_native::plamo::model::profile_take();
        println!("prefill profile ({} tokens, {:.0} ms):", e.stats[0], e.stats[3] as f64 / 1000.0);
        for (name, v) in rtranslator_native::plamo::model::PROFILE_PHASES.iter().zip(t) { println!("  {name:<16} {:7.1} ms", v * 1000.0); }
        return;
    }
    for (i, text) in SENTENCES.iter().enumerate() {
        for kind in ["cold", "warm"] {
            // cold: a different first line, so no common prefix with the cache
            let head = if kind == "cold" { format!("<|plamo:tag|>dataset<|plamo:msg|>translation {i}") } else { "<|plamo:tag|>dataset<|plamo:msg|>translation".to_string() };
            if kind == "warm" { e.complete(0, &format!("{head}{hist}"), 1, &[], None, None); }
            let p = format!("{head}{hist}<|plamo:tag|>input<|plamo:key|>lang<|plamo:val|>ja<|plamo:msg|>{text}<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>ne<|plamo:msg|>");
            e.complete(0, &p, 160, &["<|plamo:tag|>"], None, None);
            let s = e.stats;
            let read = (s[0] - s[1]).max(1) as f64;
            println!("{kind}\t{}\t{}\t{}\t{:.0}\t{:.0}\t{:.0}\t{:.1}", s[0], s[1], s[2], s[3] as f64 / 1000.0, s[4] as f64 / 1000.0,
                read / (s[3] as f64 / 1e6), s[2] as f64 / (s[4] as f64 / 1e6).max(1e-9));
        }
    }
}
