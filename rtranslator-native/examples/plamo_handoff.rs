//! A prompt's keys and values handed to another engine (Engine::import_prefix, the TPU prefill's way in) give the
//! same translation as reading the prompt there, and are used (only the last tokens are read again), also with exact
//! reads (setting plamoReadAhead). Usage: plamo_handoff model.gguf [threads]
use rtranslator_native::plamo::engine::Engine;

const SENTENCES: [&str; 5] = [
    "お湯の中に2時間ぐらい入れてから、洗濯機で洗濯していますよ。",
    "食後に薬を飲ませてください。",
    "車いすに移るときは、必ずブレーキをかけてください。",
    "昨日の夜はよく眠れましたか。",
    "水分をこまめにとるようにしてください。",
];

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let nth: usize = a.get(2).map_or(4, |s| s.parse().unwrap());
    rtranslator_native::onnx::par::set_threads(nth);
    let (mut src, mut dst) = (Engine::open(&a[1], nth, 1024).expect("model"), Engine::open(&a[1], nth, 1024).expect("model"));
    let mut same = 0;
    for (exact, text) in [false, true].into_iter().flat_map(|x| SENTENCES.map(|t| (x, t))) {
        src.set_exact_reads(exact);
        dst.set_exact_reads(exact);
        let p = format!("<|plamo:tag|>dataset<|plamo:msg|>translation<|plamo:tag|>input<|plamo:key|>lang<|plamo:val|>ja<|plamo:msg|>{text}<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>ne<|plamo:msg|>");
        let want = src.complete(0, &p, 96, &["<|plamo:tag|>"], None, None).unwrap_or_default();
        let (ids, k, v) = src.export_prefix(0);
        // the prompt but its last token, as the TPU prefill stops
        let n = src.tok.tokenize(&p).len() - 1;
        let (k, v): (Vec<Vec<f32>>, Vec<Vec<f32>>) = (k.iter().map(|x| x[..n * x.len() / ids.len()].to_vec()).collect(), v.iter().map(|x| x[..n * x.len() / ids.len()].to_vec()).collect());
        assert!(dst.import_prefix(0, &ids[..n], &k, &v), "import refused");
        let got = dst.complete(0, &p, 96, &["<|plamo:tag|>"], None, None).unwrap_or_default();
        assert!(dst.stats[1] as usize >= n / 4 * 4, "exact reads {exact}: only {} of {n} handed-over tokens used", dst.stats[1]);
        println!("exact reads {exact}: reused {} of {} | {}", dst.stats[1], dst.stats[0], if got == want { "same" } else { "DIFFERENT" });
        same += usize::from(got == want);
    }
    println!("handoff: {same}/{} translations identical", 2 * SENTENCES.len());
}
