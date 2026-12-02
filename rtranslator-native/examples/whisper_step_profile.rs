//! Where a Whisper decoder step spends its time: `steps` one-token calls after a 4-token prefix, encoder
//! keys/values of `frames` frames (pseudo-random), per operator type (RT_PROFILE).
//! Usage: RT_PROFILE=1 whisper_step_profile Whisper_decoder.onnx [steps] [encoder positions]
use rtranslator_native::onnx::tensor::Tensor;
use rtranslator_native::onnx::Session;
use std::collections::HashMap;

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let steps: usize = a.get(2).map_or(20, |s| s.parse().unwrap());
    let t_enc: usize = a.get(3).map_or(500, |s| s.parse().unwrap());
    let sess = Session::load(&a[1]).unwrap();
    let layers = sess.input_names().iter().filter(|n| n.ends_with("decoder.key")).count();
    let mut seed = 5u64;
    let mut rnd = || { seed = seed.wrapping_mul(6364136223846793005).wrapping_add(1442695040888963407); ((seed >> 33) as f32 / (1u64 << 31) as f32 - 0.5) * 2.0 };
    let enc: Vec<(Tensor, Tensor)> = (0..layers).map(|_| { let n = 12 * t_enc * 64; (Tensor::f32(vec![1, 12, t_enc, 64], (0..n).map(|_| rnd()).collect()), Tensor::f32(vec![1, 12, t_enc, 64], (0..n).map(|_| rnd()).collect())) }).collect();
    let names = sess.output_names().to_vec();
    let mut past: Vec<(Tensor, Tensor)> = (0..layers).map(|_| (Tensor::f32(vec![1, 12, 0, 64], vec![]), Tensor::f32(vec![1, 12, 0, 64], vec![]))).collect();
    let ids = [50258i64, 50266, 50359, 50363];
    let mut total = 0.0;
    let mut digest = 0u64;   // FNV-1a over the bits of every step's logits: equal digests = bit-identical outputs
    for j in 0..4 + steps {
        let mut m = HashMap::new();
        m.insert("input_ids".to_string(), Tensor::i64(vec![1, 1], vec![if j < 4 { ids[j] } else { 220 + j as i64 }]));
        for i in 0..layers {
            m.insert(format!("past_key_values.{i}.decoder.key"), past[i].0.clone());
            m.insert(format!("past_key_values.{i}.decoder.value"), past[i].1.clone());
            m.insert(format!("past_key_values.{i}.encoder.key"), enc[i].0.clone());
            m.insert(format!("past_key_values.{i}.encoder.value"), enc[i].1.clone());
        }
        let t = std::time::Instant::now();
        let out = sess.run(m).unwrap();
        if j >= 4 { total += t.elapsed().as_secs_f64(); }
        if let Ok(l) = out[names.iter().position(|n| n == "logits").unwrap()].as_f32() {
            for v in l { digest = (digest ^ v.to_bits() as u64).wrapping_mul(0x100000001b3); }
        }
        past = (0..layers).map(|i| (out[names.iter().position(|n| *n == format!("present.{i}.decoder.key")).unwrap()].clone(), out[names.iter().position(|n| *n == format!("present.{i}.decoder.value")).unwrap()].clone())).collect();
    }
    println!("{steps} steps: {:.1} ms per step, logits digest {digest:016x}", total * 1000.0 / steps as f64);
    let rep = rtranslator_native::onnx::profile_report();
    let sum: f64 = rep.iter().map(|r| r.1).sum();
    for (k, v) in rep.iter().take(12) { println!("  {k:28} {:6.1} ms/step  {:4.1}%", v * 1000.0 / (4 + steps) as f64, 100.0 * v / sum); }
}
