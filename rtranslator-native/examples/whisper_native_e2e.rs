//! The native Whisper decoder (src/whisper_native.rs) in the whole decode loop against the interpreter
//! (RTRANSLATOR_NO_NATIVE_WHISPER): tokens, scores, no-speech probabilities must be identical. Real encoder + cache
//! initializer on synthetic log-mel input; prefixes ja/en, a prompted prefix, token by token; with times.
//! Usage: whisper_native_e2e <dir with Whisper_encoder/cache_initializer/decoder.onnx> [mel frames] [max tokens]
use rtranslator_native::onnx::tensor::Tensor;
use rtranslator_native::onnx::Session;
use rtranslator_native::whisper_decode::*;
use std::collections::HashMap;
use std::sync::Arc;

fn main() {
    // bit-identical to the interpreter: the exact attention (the app uses int8 attention, whisper_native::int8_attention)
    std::env::set_var("RTRANSLATOR_WHISPER_INT8_ATTN", "0");
    let a: Vec<String> = std::env::args().collect();
    let dir = &a[1];
    let frames: usize = a.get(2).map_or(600, |s| s.parse().unwrap());
    let max_tokens: usize = a.get(3).map_or(60, |s| s.parse().unwrap());
    let enc_s = Session::load(&format!("{dir}/Whisper_encoder.onnx")).unwrap();
    let init_s = Session::load(&format!("{dir}/Whisper_cache_initializer.onnx")).unwrap();
    let dec = Session::load(&format!("{dir}/Whisper_decoder.onnx")).unwrap();
    let init_names = init_s.output_names().to_vec();
    let layers = init_names.len() / 2;
    let mut fails = 0;
    for seed in 1..=3u64 {
        // log-mel like input: a few "formant" bands that move, plus noise
        let mut s = seed.wrapping_mul(0x9E3779B97F4A7C15);
        let mut rnd = || { s = s.wrapping_mul(6364136223846793005).wrapping_add(1442695040888963407); (s >> 33) as f32 / (1u64 << 31) as f32 };
        let mut mel = vec![0f32; 80 * frames];
        for t in 0..frames {
            for b in 0..80 {
                let f1 = 10.0 + 6.0 * ((t as f32) * 0.02 * seed as f32).sin();
                let f2 = 30.0 + 10.0 * ((t as f32) * 0.013).cos();
                let e = (-((b as f32 - f1).powi(2)) / 8.0).exp() + 0.7 * (-((b as f32 - f2).powi(2)) / 12.0).exp();
                mel[b * frames + t] = -0.6 + 1.2 * e * if (t / 40) % 3 == 2 { 0.1 } else { 1.0 } + 0.1 * rnd();
            }
        }
        let mut m = HashMap::new();
        m.insert("input_features".to_string(), Tensor::f32(vec![1, 80, frames], mel));
        let hidden = enc_s.run(m).unwrap().remove(0);
        let mut m = HashMap::new();
        m.insert("encoder_hidden_states".to_string(), hidden);
        let kv1 = init_s.run(m).unwrap();
        let rep2 = |t: &Tensor| { let v = t.as_f32().unwrap(); let mut sh = t.shape.clone(); sh[0] = 2; Tensor::f32(sh, v.iter().chain(v.iter()).copied().collect()) };
        let enc1: Vec<(Arc<Tensor>, Arc<Tensor>)> = (0..layers).map(|i| (Arc::new(kv1[2 * i].clone()), Arc::new(kv1[2 * i + 1].clone()))).collect();
        let enc2: Vec<(Arc<Tensor>, Arc<Tensor>)> = (0..layers).map(|i| (Arc::new(rep2(&kv1[2 * i])), Arc::new(rep2(&kv1[2 * i + 1])))).collect();
        let base = |lang: i64| vec![50258, lang, 50359, 50363];
        let prompted = |lang: i64| { let mut v = vec![50361i64, 48449, 8485, 101, 21981, 3941, 103, 17937]; v.extend(base(lang)); v };
        let mask = Arc::new(NeMask::from_allowed(vec![true; 51865]));
        let cases: Vec<(&str, Vec<RowSpec>, bool)> = vec![
            ("ja+en", vec![RowSpec { prefix: base(50266), constraint: Constraint::NoTimestamps }, RowSpec { prefix: base(50259), constraint: Constraint::NoTimestamps }], true),
            ("ja+ne prompted", vec![RowSpec { prefix: prompted(50266), constraint: Constraint::NoTimestamps }, RowSpec { prefix: prompted(50300), constraint: Constraint::Nepali(mask.clone()) }], true),
            ("ja token-by-token", vec![RowSpec { prefix: base(50266), constraint: Constraint::NoTimestamps }], false),
            ("en+ja token-by-token", vec![RowSpec { prefix: base(50259), constraint: Constraint::NoTimestamps }, RowSpec { prefix: base(50266), constraint: Constraint::Raw }], false),
        ];
        for (name, rows, at_once) in cases {
            let enc = if rows.len() == 2 { enc2.clone() } else { enc1.clone() };
            let opts = Options { max_tokens, prefix_at_once: at_once, keep_finished: false, parallel_rows: true };
            std::env::set_var("RTRANSLATOR_NO_NATIVE_WHISPER", "1");
            let java = decode(&dec, enc.clone(), &rows, &opts, None).unwrap();
            std::env::remove_var("RTRANSLATOR_NO_NATIVE_WHISPER");
            let fast = decode(&dec, enc, &rows, &opts, None).unwrap();
            let same = java.rows == fast.rows;
            if !same { fails += 1; }
            println!("seed {seed} {name:22} {} steps interpreter {} ({:.0} ms) native {} ({:.0} ms) lens {:?} scores {:?} hitMax {:?}",
                if same { "SAME" } else { "DIFF" }, java.steps, java.ms_total, fast.steps, fast.ms_total,
                fast.rows.iter().map(|r| r.tokens.len()).collect::<Vec<_>>(),
                fast.rows.iter().map(|r| r.logprob_sum / r.scored.max(1) as f64).collect::<Vec<_>>(),
                fast.rows.iter().map(|r| r.hit_max).collect::<Vec<_>>());
            if !same { println!("  java {:?}\n  fast {:?}", java.rows, fast.rows); }
        }
    }
    println!("{}", if fails == 0 { "ALL SAME" } else { "MISMATCH" });
    std::process::exit(if fails == 0 { 0 } else { 1 });
}
