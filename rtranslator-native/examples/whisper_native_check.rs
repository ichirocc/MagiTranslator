//! The native Whisper decoder (src/whisper_native.rs) against the interpreter on the same decoder export:
//! a prefix of 11 tokens in one call (logits of the last 4 rows), then greedy steps; logits compared bit for bit
//! at every call, batch 1 and 2, with times. Encoder keys / values pseudo-random.
//! Usage: whisper_native_check Whisper_decoder.onnx [batch] [encoder positions] [steps]
use rtranslator_native::onnx::tensor::Tensor;
use rtranslator_native::onnx::Session;
use rtranslator_native::whisper_native::NativeDecoder;
use std::collections::HashMap;
use std::sync::Arc;

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let batch: usize = a.get(2).map_or(1, |s| s.parse().unwrap());
    let t_enc: usize = a.get(3).map_or(500, |s| s.parse().unwrap());
    let steps: usize = a.get(4).map_or(8, |s| s.parse().unwrap());
    let sess = Session::load(&a[1]).unwrap();
    let tl = std::time::Instant::now();
    let nd = NativeDecoder::from_session(&sess).expect("native decoder");
    println!("native decoder built in {:.0} ms", tl.elapsed().as_secs_f64() * 1000.0);
    let layers = sess.input_names().iter().filter(|n| n.ends_with("decoder.key")).count();
    let mut seed = 99u64;
    let mut rnd = || { seed = seed.wrapping_mul(6364136223846793005).wrapping_add(1442695040888963407); ((seed >> 33) as f32 / (1u64 << 31) as f32 - 0.5) * 2.0 };
    let enc: Vec<(Arc<Tensor>, Arc<Tensor>)> = (0..layers).map(|_| {
        let n = batch * 12 * t_enc * 64;
        (Arc::new(Tensor::f32(vec![batch, 12, t_enc, 64], (0..n).map(|_| rnd()).collect())), Arc::new(Tensor::f32(vec![batch, 12, t_enc, 64], (0..n).map(|_| rnd()).collect())))
    }).collect();
    let names = sess.output_names().to_vec();
    let prefix: Vec<Vec<i64>> = (0..batch).map(|b| vec![50361, 220, 8204, 119, 2930, 245, 1231, 50258, if b == 0 { 50266 } else { 50259 }, 50359, 50363]).collect();
    let mut past: Vec<(Tensor, Tensor)> = (0..layers).map(|_| (Tensor::f32(vec![batch, 12, 0, 64], vec![]), Tensor::f32(vec![batch, 12, 0, 64], vec![]))).collect();
    let mut st = nd.new_state(&enc).unwrap();
    let (mut t_int, mut t_nat) = (0f64, 0f64);
    let mut ids = prefix.clone();
    let mut all_same = true;
    for step in 0..=steps {
        let s = ids[0].len();
        let last = if step == 0 { 4 } else { 0 };
        let mut m = HashMap::new();
        m.insert("input_ids".to_string(), Tensor::i64(vec![batch, s], ids.concat()));
        if last > 0 { m.insert(rtranslator_native::onnx::LAST_ROWS_INPUT.to_string(), Tensor::i64(vec![1], vec![last as i64])); }
        for i in 0..layers {
            m.insert(format!("past_key_values.{i}.decoder.key"), past[i].0.clone());
            m.insert(format!("past_key_values.{i}.decoder.value"), past[i].1.clone());
            m.insert(format!("past_key_values.{i}.encoder.key"), (*enc[i].0).clone());
            m.insert(format!("past_key_values.{i}.encoder.value"), (*enc[i].1).clone());
        }
        let t0 = std::time::Instant::now();
        let out = sess.run(m).unwrap();
        t_int += t0.elapsed().as_secs_f64();
        let get = |k: &str| out[names.iter().position(|n| n == k).unwrap()].clone();
        let li = get("logits");
        past = (0..layers).map(|i| (get(&format!("present.{i}.decoder.key")), get(&format!("present.{i}.decoder.value")))).collect();
        let t1 = std::time::Instant::now();
        let ln = nd.run(&mut st, &ids, last).unwrap();
        t_nat += t1.elapsed().as_secs_f64();
        let (x, y) = (li.as_f32().unwrap(), ln.as_f32().unwrap());
        let v = nd.vocab();
        let mut worst = 0f32;
        for b in 0..batch { for p in s - if last > 0 { last } else { s }..s {
            let o = (b * s + p) * v;
            for c in 0..v { worst = worst.max((x[o + c] - y[o + c]).abs()); }
        } }
        if worst != 0.0 { all_same = false; }
        println!("call {step}: {s} tokens, max |logit diff| {worst:e}");
        // next tokens: each row's argmax at its last position
        ids = (0..batch).map(|b| {
            let o = (b * s + s - 1) * v;
            let r = &y[o..o + v];
            vec![r.iter().enumerate().fold((0usize, f32::MIN), |m, (i, &z)| if z > m.1 { (i, z) } else { m }).0 as i64]
        }).collect();
    }
    let prof = rtranslator_native::whisper_native::profile_take();
    let tot: f64 = prof.iter().sum();
    if tot > 0.0 { for (n, t) in rtranslator_native::whisper_native::PROFILE_PARTS.iter().zip(prof) { println!("  native {n:18} {:7.1} ms {:5.1}%", t * 1000.0, 100.0 * t / tot); } }
    println!("all calls identical: {all_same}; interpreter {:.0} ms, native {:.0} ms ({:.2}x)", t_int * 1000.0, t_nat * 1000.0, t_int / t_nat);
}
