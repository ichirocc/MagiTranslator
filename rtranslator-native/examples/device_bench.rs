//! On-device benchmark of the app's own Rust engines (run with adb on the Pixel; see tools/device_bench.sh).
//!
//! Loads every model given (PLaMo GGUF files and ONNX models) and keeps them all resident, then measures:
//! - PLaMo: time to first token (prefill + first token) and decode tokens/s on caregiving sentences, with the
//!   app's prompt format and greedy decoding, the prefix cache cleared per sentence (a new conversation);
//! - ONNX (Whisper / NLLB encoders and decoders): first run and warm runs, from the input dumps onnx_check uses.
//! Prints one JSON object: device cores, CPU features, thread count, pinning, per-model p50 / p95, peak RSS,
//! and the hottest thermal zone before and after.
//!
//! Usage: device_bench [--threads N] [--runs N] [--tokens N] [--plamo file.gguf]... [--onnx model.onnx input.bin|-]...
//! (`-`: synthetic 30 s input for the Whisper encoder; other ONNX models need an onnx_check input dump)
//! RTRANSLATOR_NO_PIN=1 leaves the workers unpinned (the pool otherwise pins them to the performance cores).
use std::time::Instant;

const SENTENCES: &[&str] = &[
    "田中さんをベッドから車椅子へ移乗します。",
    "血圧と体温を測定してから記録してください。",
    "むせ込みに注意してゆっくり食事介助を行います。",
    "夜勤の申し送り事項を確認してインシデントを防ぎます。",
    "お薬は食後に飲みますか？",
];

fn prompt(text: &str) -> String {
    format!("<|plamo:tag|>dataset<|plamo:msg|>translation<|plamo:tag|>input<|plamo:key|>lang<|plamo:val|>ja<|plamo:msg|>{text}<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>ne<|plamo:msg|>")
}

fn pct(v: &mut [f64], p: f64) -> f64 {
    if v.is_empty() { return 0.0; }
    v.sort_by(|a, b| a.partial_cmp(b).unwrap());
    v[((v.len() - 1) as f64 * p).round() as usize]
}

fn status_kb(key: &str) -> i64 {
    std::fs::read_to_string("/proc/self/status").ok()
        .and_then(|s| s.lines().find(|l| l.starts_with(key)).and_then(|l| l.split_whitespace().nth(1)?.parse().ok()))
        .unwrap_or(-1)
}

/// The hottest readable thermal zone in millidegrees (-1 when none is readable).
fn max_temp() -> i64 {
    (0..64).filter_map(|i| std::fs::read_to_string(format!("/sys/class/thermal/thermal_zone{i}/temp")).ok())
        .filter_map(|s| s.trim().parse::<i64>().ok()).max().unwrap_or(-1)
}

fn features() -> String {
    #[cfg(target_arch = "aarch64")]
    {
        let f = |b: bool| if b { "true" } else { "false" };
        format!("{{\"dotprod\":{},\"i8mm\":{},\"sve\":{},\"fp16\":{}}}",
            f(std::arch::is_aarch64_feature_detected!("dotprod")), f(std::arch::is_aarch64_feature_detected!("i8mm")),
            f(std::arch::is_aarch64_feature_detected!("sve")), f(std::arch::is_aarch64_feature_detected!("fp16")))
    }
    #[cfg(not(target_arch = "aarch64"))]
    { "{}".to_string() }
}

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let (mut threads, mut runs, mut tokens) = (0usize, 5usize, 48usize);
    let (mut plamo, mut onnx): (Vec<String>, Vec<(String, String)>) = (vec![], vec![]);
    let mut i = 1;
    while i < a.len() {
        match a[i].as_str() {
            "--threads" => { threads = a[i + 1].parse().unwrap(); i += 2; }
            "--runs" => { runs = a[i + 1].parse().unwrap(); i += 2; }
            "--tokens" => { tokens = a[i + 1].parse().unwrap(); i += 2; }
            "--plamo" => { plamo.push(a[i + 1].clone()); i += 2; }
            "--onnx" => { onnx.push((a[i + 1].clone(), a[i + 2].clone())); i += 3; }
            x => panic!("unknown argument {x}"),
        }
    }
    if threads > 0 { rtranslator_native::onnx::par::set_threads(threads); }
    let nth = rtranslator_native::onnx::par::threads();
    let temp0 = max_temp();
    let mut parts = vec![];

    // load everything first: all models resident at the same time
    let mut engines = vec![];
    for p in &plamo {
        let t = Instant::now();
        let e = rtranslator_native::plamo::engine::Engine::open(p, nth, 1024).expect("PLaMo model");
        engines.push((p.clone(), e, t.elapsed().as_secs_f64() * 1e3));
    }
    let mut sessions = vec![];
    for (m, input) in &onnx {
        let t = Instant::now();
        let s = rtranslator_native::onnx::Session::load_with_level(m, 2).expect("ONNX model");
        sessions.push((m.clone(), input.clone(), s, t.elapsed().as_secs_f64() * 1e3));
    }
    let rss_loaded = status_kb("VmRSS:");

    for (name, e, load_ms) in engines.iter_mut() {
        let (mut ttft, mut tps, mut gen) = (vec![], vec![], 0i64);
        for r in 0..runs {
            for s in SENTENCES {
                e.set_adapter(None, 1.0); // drops both slots' caches: a new conversation
                let out = e.complete(0, &prompt(s), tokens, &["<|plamo:tag|>", "<|plamo:bos|>"], None, None);
                let st = e.stats; // prompt tokens, kept, generated, prefill us, decode us
                if r == 0 || out.is_none() { continue; } // the first round warms the caches
                ttft.push(st[3] as f64 / 1e3);
                if st[2] > 1 && st[4] > 0 { tps.push((st[2] - 1) as f64 / (st[4] as f64 / 1e6)); }
                gen += st[2];
            }
        }
        let n = ttft.len().max(1) as i64;
        parts.push(format!("{{\"model\":\"{}\",\"kind\":\"plamo\",\"load_ms\":{:.0},\"ttft_ms_p50\":{:.1},\"ttft_ms_p95\":{:.1},\"decode_tok_s_p50\":{:.2},\"decode_tok_s_p5\":{:.2},\"tokens_avg\":{}}}",
            file(name), load_ms, pct(&mut ttft.clone(), 0.5), pct(&mut ttft, 0.95), pct(&mut tps.clone(), 0.5), pct(&mut tps, 0.05), gen / n));
    }
    for (name, input, s, load_ms) in &sessions {
        let inputs = if input == "-" {
            // no dump: a single-input model (Whisper encoder) gets 30 s of synthetic log-mel features
            assert_eq!(s.input_names().len(), 1, "{name}: '-' only for single-input models (Whisper encoder)");
            let x: Vec<f32> = (0..80 * 3000).map(|i| ((i * 7919 % 1000) as f32) / 1000.0 - 0.5).collect();
            [(s.input_names()[0].clone(), rtranslator_native::onnx::tensor::Tensor::f32(vec![1, 80, 3000], x))].into_iter().collect()
        } else {
            read_inputs(input)
        };
        let t = Instant::now();
        s.run(inputs.clone()).expect("run");
        let first = t.elapsed().as_secs_f64() * 1e3;
        let mut warm = vec![];
        for _ in 0..runs {
            let t = Instant::now();
            s.run(inputs.clone()).expect("run");
            warm.push(t.elapsed().as_secs_f64() * 1e3);
        }
        parts.push(format!("{{\"model\":\"{}\",\"kind\":\"onnx\",\"load_ms\":{:.0},\"first_ms\":{:.1},\"warm_ms_p50\":{:.1},\"warm_ms_p95\":{:.1}}}",
            file(name), load_ms, first, pct(&mut warm.clone(), 0.5), pct(&mut warm, 0.95)));
    }
    println!("{{\"threads\":{nth},\"pinned\":{},\"performance_cpus\":{:?},\"features\":{},\"rss_loaded_mb\":{:.0},\"peak_rss_mb\":{:.0},\"temp_start_mc\":{temp0},\"temp_end_mc\":{},\"results\":[{}]}}",
        std::env::var_os("RTRANSLATOR_NO_PIN").is_none(), rtranslator_native::onnx::pool::performance_cpus(), features(),
        rss_loaded as f64 / 1024.0, status_kb("VmHWM:") as f64 / 1024.0, max_temp(), parts.join(","));
}

fn file(p: &str) -> String { std::path::Path::new(p).file_name().map_or(p.to_string(), |n| n.to_string_lossy().into_owned()) }

/// The `@in:` tensors of an onnx_check input dump (tools/ort_dump.py format).
fn read_inputs(p: &str) -> std::collections::HashMap<String, rtranslator_native::onnx::tensor::Tensor> {
    use rtranslator_native::onnx::tensor::{Data, Tensor};
    let b = std::fs::read(p).expect("input dump");
    let mut pos = 0;
    let mut out = std::collections::HashMap::new();
    let rd_at = |pos: &mut usize, n: usize| { let s = &b[*pos..*pos + n]; *pos += n; s };
    while pos < b.len() {
        let mut rd = |n: usize| rd_at(&mut pos, n);
        let nl = u32::from_le_bytes(rd(4).try_into().unwrap()) as usize;
        let name = String::from_utf8(rd(nl).to_vec()).unwrap();
        let code = i32::from_le_bytes(rd(4).try_into().unwrap());
        let nd = u32::from_le_bytes(rd(4).try_into().unwrap()) as usize;
        let shape: Vec<usize> = (0..nd).map(|_| u64::from_le_bytes(rd(8).try_into().unwrap()) as usize).collect();
        let n: usize = shape.iter().product();
        let data = match code {
            1 => Data::F32(rd(4 * n).chunks_exact(4).map(|c| f32::from_le_bytes(c.try_into().unwrap())).collect()),
            7 => Data::I64(rd(8 * n).chunks_exact(8).map(|c| i64::from_le_bytes(c.try_into().unwrap())).collect()),
            6 => Data::I32(rd(4 * n).chunks_exact(4).map(|c| i32::from_le_bytes(c.try_into().unwrap())).collect()),
            9 => Data::Bool(rd(n).iter().map(|&x| x != 0).collect()),
            2 => Data::U8(rd(n).to_vec()),
            3 => Data::I8(rd(n).iter().map(|&x| x as i8).collect()),
            _ => panic!("code {code}"),
        };
        if let Some(k) = name.strip_prefix("@in:") { out.insert(k.to_string(), Tensor { shape, data }); }
    }
    out
}
