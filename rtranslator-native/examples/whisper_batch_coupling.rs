//! How much one row of Whisper's two-language batch (ja row + ne row, the same audio) changes the other: the
//! dynamic quantization takes one scale for the whole [2, 1, d] activation, so a row's logits depend on the
//! other row. Decodes the same forced prefixes greedily for a few steps as batch 2 and as two batch-1 runs and
//! compares the logits of each row. Encoder keys/values are pseudo-random, the same for both rows.
//! Usage: whisper_batch_coupling Whisper_decoder.onnx [steps] [encoder frames]
use rtranslator_native::onnx::tensor::Tensor;
use rtranslator_native::onnx::Session;
use std::collections::HashMap;

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let steps: usize = a.get(2).map_or(12, |s| s.parse().unwrap());
    let t_enc: usize = a.get(3).map_or(500, |s| s.parse().unwrap());
    let sess = Session::load(&a[1]).unwrap();
    let layers = sess.input_names().iter().filter(|n| n.ends_with("decoder.key")).count();
    let mut seed = 777u64;
    let mut rnd = || { seed = seed.wrapping_mul(6364136223846793005).wrapping_add(1442695040888963407); ((seed >> 33) as f32 / (1u64 << 31) as f32 - 0.5) * 2.0 };
    let enc1: Vec<(Vec<f32>, Vec<f32>)> = (0..layers).map(|_| { let n = 12 * t_enc * 64; ((0..n).map(|_| rnd()).collect(), (0..n).map(|_| rnd()).collect()) }).collect();
    let names = sess.output_names().to_vec();
    let run = |batch: usize, ids: Vec<i64>, past: &[(Tensor, Tensor)]| -> (Vec<f32>, Vec<(Tensor, Tensor)>) {
        let mut m = HashMap::new();
        m.insert("input_ids".to_string(), Tensor::i64(vec![batch, 1], ids));
        for i in 0..layers {
            m.insert(format!("past_key_values.{i}.decoder.key"), past[i].0.clone());
            m.insert(format!("past_key_values.{i}.decoder.value"), past[i].1.clone());
            let rep = |v: &Vec<f32>| (0..batch).flat_map(|_| v.iter().copied()).collect::<Vec<f32>>();
            m.insert(format!("past_key_values.{i}.encoder.key"), Tensor::f32(vec![batch, 12, t_enc, 64], rep(&enc1[i].0)));
            m.insert(format!("past_key_values.{i}.encoder.value"), Tensor::f32(vec![batch, 12, t_enc, 64], rep(&enc1[i].1)));
        }
        let out = sess.run(m).unwrap();
        let get = |k: &str| out[names.iter().position(|n| n == k).unwrap()].clone();
        (get("logits").as_f32().unwrap().to_vec(), (0..layers).map(|i| (get(&format!("present.{i}.decoder.key")), get(&format!("present.{i}.decoder.value")))).collect())
    };
    let empty = |b: usize| -> Vec<(Tensor, Tensor)> { (0..layers).map(|_| (Tensor::f32(vec![b, 12, 0, 64], vec![]), Tensor::f32(vec![b, 12, 0, 64], vec![]))).collect() };
    let am = |r: &[f32]| r.iter().enumerate().fold((0usize, f32::MIN), |m, (i, &z)| if z > m.1 { (i, z) } else { m }).0;
    // <|startoftranscript|><|ja|> / <|ne|> <|transcribe|><|notimestamps|>, then each row's own greedy choice
    let prefixes = [[50258i64, 50266, 50359, 50363], [50258, 50313, 50359, 50363]];
    let v = 51865;
    let (mut p2, mut p1a, mut p1b) = (empty(2), empty(1), empty(1));
    let (mut next2, mut n1) = ([0i64; 2], [0i64; 2]);
    let mut worst = [0f32; 2];
    let mut flips = [0usize; 2];
    for j in 0..4 + steps {
        let ids2: Vec<i64> = (0..2).map(|b| if j < 4 { prefixes[b][j] } else { next2[b] }).collect();
        let (l2, np2) = run(2, ids2, &p2);
        p2 = np2;
        let ida = if j < 4 { prefixes[0][j] } else { n1[0] };
        let idb = if j < 4 { prefixes[1][j] } else { n1[1] };
        let (la, npa) = run(1, vec![ida], &p1a);
        let (lb, npb) = run(1, vec![idb], &p1b);
        p1a = npa; p1b = npb;
        for (b, l1) in [(0usize, &la), (1, &lb)] {
            let r2 = &l2[b * v..(b + 1) * v];
            let d = r2.iter().zip(l1.iter()).fold(0f32, |m, (x, y)| m.max((x - y).abs()));
            worst[b] = worst[b].max(d);
            if j >= 3 && am(r2) != am(l1) { flips[b] += 1; }
            if j >= 3 { next2[b] = am(r2) as i64; n1[b] = am(l1) as i64; }
        }
    }
    println!("max |logit diff| batch 2 vs alone: ja row {:e}, ne row {:e}; steps where the chosen token differs: ja {} ne {} of {}",
        worst[0], worst[1], flips[0], flips[1], steps + 1);
}
