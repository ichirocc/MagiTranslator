//! Checks that Whisper's cached decoder gives the same logits and cache when a prefix of S tokens is read in one
//! call (the causal Softmax, see onnx::CAUSAL_ROWS) as when it is read one token per call, as the app did.
//! The encoder keys/values are pseudo-random (the check is about the self-attention).
//! Usage: whisper_prefix_check Whisper_decoder.onnx [batch] [encoder frames]
use rtranslator_native::onnx::tensor::Tensor;
use rtranslator_native::onnx::Session;
use std::collections::HashMap;

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let batch: usize = a.get(2).map_or(1, |s| s.parse().unwrap());
    let t_enc: usize = a.get(3).map_or(500, |s| s.parse().unwrap());
    let sess = Session::load(&a[1]).unwrap();
    let layers = sess.input_names().iter().filter(|n| n.ends_with("decoder.key")).count();
    let mut seed = 12345u64;
    let mut rnd = || { seed = seed.wrapping_mul(6364136223846793005).wrapping_add(1442695040888963407); ((seed >> 33) as f32 / (1u64 << 31) as f32 - 0.5) * 2.0 };
    let enc: Vec<(Tensor, Tensor)> = (0..layers).map(|_| {
        let n = batch * 12 * t_enc * 64;
        (Tensor::f32(vec![batch, 12, t_enc, 64], (0..n).map(|_| rnd()).collect()), Tensor::f32(vec![batch, 12, t_enc, 64], (0..n).map(|_| rnd()).collect()))
    }).collect();
    // <|startofprev|> + a prompt + <|startoftranscript|><|ja|><|transcribe|><|notimestamps|>, row 2 with <|en|>
    let prefix: Vec<Vec<i64>> = (0..batch).map(|b| vec![50361, 220, 8204, 119, 2930, 245, 1231, 50258, if b == 0 { 50266 } else { 50259 }, 50359, 50363]).collect();
    let s = prefix[0].len();
    let names = sess.output_names().to_vec();
    let last_rows = std::cell::Cell::new(0i64);
    let run = |ids: Vec<i64>, n: usize, past: &[(Tensor, Tensor)]| -> (Tensor, Vec<(Tensor, Tensor)>) {
        let mut m = HashMap::new();
        if last_rows.get() > 0 { m.insert(rtranslator_native::onnx::LAST_ROWS_INPUT.to_string(), Tensor::i64(vec![], vec![last_rows.get()])); }
        m.insert("input_ids".to_string(), Tensor::i64(vec![batch, n], ids));
        for i in 0..layers {
            m.insert(format!("past_key_values.{i}.decoder.key"), past[i].0.clone());
            m.insert(format!("past_key_values.{i}.decoder.value"), past[i].1.clone());
            m.insert(format!("past_key_values.{i}.encoder.key"), enc[i].0.clone());
            m.insert(format!("past_key_values.{i}.encoder.value"), enc[i].1.clone());
        }
        let out = sess.run(m).unwrap();
        let get = |k: &str| out[names.iter().position(|n| n == k).unwrap()].clone();
        (get("logits"), (0..layers).map(|i| (get(&format!("present.{i}.decoder.key")), get(&format!("present.{i}.decoder.value")))).collect())
    };
    let empty: Vec<(Tensor, Tensor)> = (0..layers).map(|_| (Tensor::f32(vec![batch, 12, 0, 64], vec![]), Tensor::f32(vec![batch, 12, 0, 64], vec![]))).collect();
    // one token per call
    let mut past = empty.clone();
    let mut seq_logits: Vec<Vec<f32>> = vec![];   // [step][batch * vocab]
    let t0 = std::time::Instant::now();
    for j in 0..s {
        let (lg, p) = run((0..batch).map(|b| prefix[b][j]).collect(), 1, &past);
        seq_logits.push(lg.as_f32().unwrap().to_vec());
        past = p;
    }
    let t_seq = t0.elapsed().as_secs_f64() * 1000.0;
    // all at once
    let t1 = std::time::Instant::now();
    let (lg, p) = run(prefix.concat(), s, &empty);
    let t_one = t1.elapsed().as_secs_f64() * 1000.0;
    println!("logits shape {:?}; {s} calls {t_seq:.0} ms, one call {t_one:.0} ms", lg.shape);
    let v = *lg.shape.last().unwrap();
    let all = lg.as_f32().unwrap();
    let (mut worst, mut argmax_same) = (0f32, true);
    for j in 0..s {
        for b in 0..batch {
            let x = &seq_logits[j][b * v..(b + 1) * v];
            let y = &all[(b * s + j) * v..(b * s + j + 1) * v];
            for (p, q) in x.iter().zip(y) { worst = worst.max((p - q).abs()); }
            let am = |r: &[f32]| r.iter().enumerate().fold((0, f32::MIN), |m, (i, &z)| if z > m.1 { (i, z) } else { m }).0;
            if am(x) != am(y) { argmax_same = false; }
        }
    }
    let mut kv_worst = 0f32;
    for i in 0..layers {
        for (x, y) in [(&past[i].0, &p[i].0), (&past[i].1, &p[i].1)] {
            assert_eq!(x.shape, y.shape);
            for (p, q) in x.as_f32().unwrap().iter().zip(y.as_f32().unwrap()) { kv_worst = kv_worst.max((p - q).abs()); }
        }
    }
    println!("max |logit diff| {worst:e}, argmax identical on every row: {argmax_same}, max |cache diff| {kv_worst:e}");
    // only the last 4 rows of logits (what the app reads after a prompt)
    last_rows.set(4);
    let t2 = std::time::Instant::now();
    let (lg4, p4) = run(prefix.concat(), s, &empty);
    let t_four = t2.elapsed().as_secs_f64() * 1000.0;
    last_rows.set(0);
    let l4 = lg4.as_f32().unwrap();
    let mut d4 = 0f32;
    for b in 0..batch { for j in s - 4..s { for c in 0..v { d4 = d4.max((l4[(b * s + j) * v + c] - all[(b * s + j) * v + c]).abs()); } } }
    let mut kv4 = 0f32;
    for i in 0..layers { for (x, y) in [(&p[i].0, &p4[i].0), (&p[i].1, &p4[i].1)] { for (q, r) in x.as_f32().unwrap().iter().zip(y.as_f32().unwrap()) { kv4 = kv4.max((q - r).abs()); } } }
    println!("last 4 rows only: {t_four:.0} ms (all rows {t_one:.0} ms); max |logit diff| on those rows {d4:e}, cache {kv4:e}");
    // and the next token after the prefix, from either cache
    let next: Vec<i64> = vec![8204; batch];
    let (l1, _) = run(next.clone(), 1, &past);
    let (l2, _) = run(next, 1, &p);
    let d = l1.as_f32().unwrap().iter().zip(l2.as_f32().unwrap()).fold(0f32, |m, (p, q)| m.max((p - q).abs()));
    println!("next step after the prefix: max |logit diff| {d:e}");
    if std::env::var("TRACE").is_err() { return; }
    // first nodes whose output differs: the batched call's last position vs the last one-token call
    let mk = |ids: Vec<i64>, n: usize, past: &[(Tensor, Tensor)]| {
        let mut m = HashMap::new();
        m.insert("input_ids".to_string(), Tensor::i64(vec![batch, n], ids));
        for i in 0..layers {
            m.insert(format!("past_key_values.{i}.decoder.key"), past[i].0.clone());
            m.insert(format!("past_key_values.{i}.decoder.value"), past[i].1.clone());
            m.insert(format!("past_key_values.{i}.encoder.key"), enc[i].0.clone());
            m.insert(format!("past_key_values.{i}.encoder.value"), enc[i].1.clone());
        }
        m
    };
    let mut past = empty.clone();
    for j in 0..s - 1 { past = run((0..batch).map(|b| prefix[b][j]).collect(), 1, &past).1; }
    let one = sess.run_all(mk((0..batch).map(|b| prefix[b][s - 1]).collect(), 1, &past)).unwrap();
    let many = sess.run_all(mk(prefix.concat(), s, &empty)).unwrap();
    let mut shown = 0;
    for n in &sess.model.graph.nodes {
        for o in &n.outputs {
            let (Some(x), Some(y)) = (one.get(o), many.get(o)) else { continue };
            let (Ok(xv), Ok(yv)) = (x.as_f32(), y.as_f32()) else { continue };
            let r = x.shape.len();
            if r < 2 || y.shape.len() != r || x.shape[r - 2] != 1 || y.shape[r - 2] != s || x.shape[r - 1] != y.shape[r - 1] { continue; }
            let d = x.shape[r - 1];
            let outer = xv.len() / d;
            let mut worst = 0f32;
            for q in 0..outer { for c in 0..d { worst = worst.max((xv[q * d + c] - yv[(q * s + s - 1) * d + c]).abs()); } }
            if worst > 0.0 && shown < 12 { println!("{} {} {:?}: {worst:e}", n.op_type, o, x.shape); shown += 1; }
        }
    }
}
