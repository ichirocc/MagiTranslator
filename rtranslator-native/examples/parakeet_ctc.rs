//! magi.267: the model's CTC head (ctc_w.bin [V+1][D], ctc_b.bin, exported from the .nemo) on the encoder output:
//! greedy CTC text and, for each name, the best CTC alignment score against the greedy path (CTC-based word
//! spotting, Andrusenko & Laptev, Interspeech 2024). `parakeet_ctc <model dir> <f32 file> name,name`
use rtranslator_native::parakeet::Parakeet;
fn floats(p: &str) -> Vec<f32> { std::fs::read(p).unwrap().chunks_exact(4).map(|c| f32::from_le_bytes([c[0], c[1], c[2], c[3]])).collect() }
fn main() {
    let a: Vec<String> = std::env::args().collect();
    let p = Parakeet::load(&a[1]).unwrap();
    for file in a[2].split(';') { let mut a = a.clone(); a[2] = file.to_string();
    let w = floats(&format!("{}/ctc_w.bin", a[1]));
    let bias = floats(&format!("{}/ctc_b.bin", a[1]));
    let nv = bias.len();
    let pcm = floats(&a[2]);
    println!("== {}", a[2].rsplit('/').next().unwrap());
    let (mel, f) = p.features(&pcm);
    let (enc, d, len) = p.encode(mel, f).unwrap();
    // log-softmax per frame
    let mut lp = vec![0f32; len * nv];
    for t in 0..len {
        let x = &enc[t * d..(t + 1) * d];
        let row = &mut lp[t * nv..(t + 1) * nv];
        for v in 0..nv { let wr = &w[v * d..(v + 1) * d]; row[v] = bias[v] + wr.iter().zip(x).map(|(a, b)| a * b).sum::<f32>(); }
        let m = row.iter().cloned().fold(f32::MIN, f32::max);
        let z = row.iter().map(|v| (v - m).exp()).sum::<f32>().ln() + m;
        for v in row.iter_mut() { *v -= z; }
    }
    let blank = nv - 1;
    let best: Vec<usize> = (0..len).map(|t| { let r = &lp[t * nv..(t + 1) * nv]; (0..nv).max_by(|&i, &j| r[i].partial_cmp(&r[j]).unwrap()).unwrap() }).collect();
    let mut text = String::new(); let mut prev = blank;
    for (t, &k) in best.iter().enumerate() { if k != blank && k != prev { text.push_str(&p.vocab[k]); eprint!("[{t}:{}]", p.vocab[k]); } prev = k; }
    eprintln!();
    println!("ctc greedy: {}", text.replace('\u{2581}', " "));
    let names: Vec<String> = a.get(3).map(|s| s.split(',').map(String::from).collect()).unwrap_or_default();
    let ids: std::collections::HashMap<&str, usize> = p.vocab.iter().enumerate().map(|(i, v)| (v.as_str(), i)).collect();
    for n in names {
        // longest-match pieces
        let cs: Vec<char> = n.chars().collect(); let mut seq = vec![]; let mut i = 0;
        while i < cs.len() { let mut l = cs.len() - i; loop { let s: String = cs[i..i + l].iter().collect(); if let Some(&id) = ids.get(s.as_str()) { seq.push(id); i += l; break; } l -= 1; if l == 0 { panic!("no piece for {n}") } } }
        // best segment: Viterbi of blank* t1 (t1|blank)* ... over frames [s, e), score = sum logp; compared with greedy
        let mut best_seg = (f32::MIN, 0, 0, 0f32);
        let win: Option<(usize, usize)> = std::env::var("WIN").ok().map(|v| { let x: Vec<usize> = v.split(',').map(|q| q.parse().unwrap()).collect(); (x[0], x[1]) });
        for s in 0..len {
            if let Some((a, _)) = win { if s != a { continue; } }
            // states: 2k+1 (blank, tok, blank, tok ..., blank)
            let ns = 2 * seq.len() + 1;
            let mut dp = vec![f32::MIN; ns];
            for e in s..len.min(s + 6 * seq.len() + 10) {
                let row = &lp[e * nv..(e + 1) * nv];
                let mut nd = vec![f32::MIN; ns];
                for st in 0..ns {
                    let tok = if st % 2 == 0 { blank } else { seq[st / 2] };
                    let mut prevb = if e == s { if st <= 1 { 0.0 } else { f32::MIN } } else { dp[st] };
                    if e > s && st >= 1 { prevb = prevb.max(dp[st - 1]); }
                    if e > s && st >= 3 && st % 2 == 1 && seq[st / 2] != seq[st / 2 - 1] { prevb = prevb.max(dp[st - 2]); }
                    if prevb > -1e30 { nd[st] = prevb + row[tok]; }
                }
                dp = nd;
                let sc = dp[ns - 1].max(dp[ns - 2]);
                if let Some((_, b)) = win { if e != b { continue; } }
                let greedy: f32 = (s..=e).map(|t| lp[t * nv + best[t]]).sum();
                let gap = sc - greedy;   // 0: the name is as likely as what CTC wrote; negative: less
                if sc > -1e30 && (gap > best_seg.3 || best_seg.0 == f32::MIN) { best_seg = (sc, s, e, gap); }
            }
        }
        println!("{n} pieces {:?}: best frames {}..{} total gap {:.2}", seq.iter().map(|&k| p.vocab[k].clone()).collect::<Vec<_>>(), best_seg.1, best_seg.2, best_seg.3);
    }
}}
