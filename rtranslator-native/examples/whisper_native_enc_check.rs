//! The native Whisper encoder and cache initializers (src/whisper_native.rs, run through Session::run) against the
//! interpreter (RTRANSLATOR_NO_NATIVE_WHISPER): outputs compared bit for bit, with times. Synthetic log-mel input.
//! Also the app's way (jni_ort): Session::run_all, the cache initializer's input passed as a shared input.
//! Usage: whisper_native_enc_check <dir with Whisper_encoder / Whisper_cache_initializer(_batch).onnx> [mel frames]
use rtranslator_native::onnx::tensor::Tensor;
use rtranslator_native::onnx::Session;
use std::collections::HashMap;

fn run(s: &Session, name: &str, t: Tensor, native: bool) -> (Vec<Tensor>, f64) {
    if native { std::env::remove_var("RTRANSLATOR_NO_NATIVE_WHISPER"); } else { std::env::set_var("RTRANSLATOR_NO_NATIVE_WHISPER", "1"); }
    let mut m = HashMap::new();
    m.insert(name.to_string(), t);
    let t0 = std::time::Instant::now();
    let out = s.run(m).unwrap();
    let ms = t0.elapsed().as_secs_f64() * 1000.0;
    std::env::remove_var("RTRANSLATOR_NO_NATIVE_WHISPER");
    (out, ms)
}

fn diff(a: &[Tensor], b: &[Tensor]) -> f32 {
    a.iter().zip(b).map(|(x, y)| { assert_eq!(x.shape, y.shape); x.as_f32().unwrap().iter().zip(y.as_f32().unwrap()).fold(0f32, |m, (p, q)| m.max((p - q).abs())) }).fold(0f32, f32::max)
}

fn main() {
    // bit-identical to the interpreter: the exact attention (the app uses int8 attention, whisper_native::int8_attention)
    std::env::set_var("RTRANSLATOR_WHISPER_INT8_ATTN", "0");
    let a: Vec<String> = std::env::args().collect();
    let dir = &a[1];
    let frames: usize = a.get(2).map_or(1000, |s| s.parse().unwrap());
    let enc = Session::load(&format!("{dir}/Whisper_encoder.onnx")).unwrap();
    let ci = Session::load(&format!("{dir}/Whisper_cache_initializer.onnx")).unwrap();
    let cib = Session::load(&format!("{dir}/Whisper_cache_initializer_batch.onnx")).unwrap();
    // the app builds the native forms at load (jni_ort: whisper_native::prepare on a background thread)
    let dec_path = format!("{dir}/Whisper_decoder.onnx");
    let dec = std::path::Path::new(&dec_path).exists().then(|| Session::load(&dec_path).unwrap());
    let mut prep: Vec<(&str, &Session)> = vec![("encoder", &enc), ("cache initializer", &ci)];
    if let Some(d) = dec.as_ref() { prep.push(("decoder", d)); }
    for (n, x) in prep {
        assert!(rtranslator_native::whisper_native::is_candidate(x), "{n} is a Whisper graph");
        let t = std::time::Instant::now();
        rtranslator_native::whisper_native::prepare(x);
        println!("{n}: native form built in {:.0} ms", t.elapsed().as_secs_f64() * 1000.0);
    }
    let mut s = 7u64;
    let mut rnd = || { s = s.wrapping_mul(6364136223846793005).wrapping_add(1442695040888963407); (s >> 33) as f32 / (1u64 << 31) as f32 };
    let mut mel = vec![0f32; 80 * frames];
    for t in 0..frames { for b in 0..80 {
        let f1 = 10.0 + 6.0 * ((t as f32) * 0.02).sin();
        let e = (-((b as f32 - f1).powi(2)) / 8.0).exp();
        mel[b * frames + t] = -0.6 + 1.2 * e * if (t / 40) % 3 == 2 { 0.1 } else { 1.0 } + 0.1 * rnd();
    } }
    let feat = Tensor::f32(vec![1, 80, frames], mel);
    let (ei, ti) = run(&enc, "input_features", feat.clone(), false);
    let feat2 = feat.clone();
    let (en, tn) = run(&enc, "input_features", feat, true);
    println!("encoder ({frames} frames): max |diff| {:e}; interpreter {ti:.0} ms, native {tn:.0} ms ({:.2}x)", diff(&ei, &en), ti / tn);
    let hidden = ei.into_iter().next().unwrap();
    let (ci_i, t1) = run(&ci, "encoder_hidden_states", hidden.clone(), false);
    let (ci_n, t2) = run(&ci, "encoder_hidden_states", hidden.clone(), true);
    println!("cache initializer: max |diff| {:e}; interpreter {t1:.0} ms, native {t2:.0} ms ({:.2}x)", diff(&ci_i, &ci_n), t1 / t2);
    let v = hidden.as_f32().unwrap();
    let mut sh = hidden.shape.clone();
    sh[0] = 2;
    let h2 = Tensor::f32(sh, v.iter().chain(v.iter()).copied().collect());
    let in_name = cib.input_names()[0].clone();
    let (b_i, t3) = run(&cib, &in_name, h2.clone(), false);
    let (b_n, t4) = run(&cib, &in_name, h2, true);
    println!("cache initializer batch 2: max |diff| {:e}; interpreter {t3:.0} ms, native {t4:.0} ms ({:.2}x)", diff(&b_i, &b_n), t3 / t4);
    // the app's path: run_all (outputs by name), the encoder output given to the cache initializer as a shared input
    let pick = |s: &Session, m: &HashMap<String, Tensor>| -> Vec<Tensor> { s.output_names().iter().map(|n| m[n].clone()).collect() };
    let t5 = std::time::Instant::now();
    let ea = enc.run_all(HashMap::from([("input_features".to_string(), feat2.clone())])).unwrap();
    let t5 = t5.elapsed().as_secs_f64() * 1000.0;
    let shared = HashMap::from([("encoder_hidden_states".to_string(), std::sync::Arc::new(hidden.clone()))]);
    let t6 = std::time::Instant::now();
    let ca = rtranslator_native::onnx::with_shared_inputs(&shared, || ci.run_all(HashMap::new())).unwrap();
    let t6 = t6.elapsed().as_secs_f64() * 1000.0;
    let (de, dc) = (diff(&en, &pick(&enc, &ea)), diff(&ci_i, &pick(&ci, &ca)));
    println!("app path (run_all, shared input): encoder max |diff| {de:e} in {t5:.0} ms, cache initializer {dc:e} in {t6:.0} ms");
    assert!(de == 0.0 && dc == 0.0, "run_all differs");
    let total_i = ti + t1;
    let total_n = tn + t2;
    println!("encoder + cache initializer: interpreter {total_i:.0} ms, native {total_n:.0} ms ({:.2}x)", total_i / total_n);
}
