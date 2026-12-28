//! Desk check: tokens of the app's prompts (total, already read, new) and whether a handed-over prompt is reused.
use rtranslator_native::plamo::engine::Engine;
fn main() {
    let a: Vec<String> = std::env::args().collect();
    rtranslator_native::onnx::par::set_threads(4);
    let mut e = Engine::open(&a[1], 4, 1024).expect("model");
    println!("ROW\tmode\tsrc\tchars\ttotal\treused\tnew");
    for l in std::fs::read_to_string(&a[2]).unwrap().lines() {
        let f: Vec<&str> = l.split('\t').collect();
        if f[4] == "-" { println!("ROW\t{}\t{}\t{}\t0\t0\t0", f[0], f[1], f[2]); continue; }
        let (w, p) = (e.tok.tokenize(&f[3].replace("\\n", "\n")), e.tok.tokenize(&f[4].replace("\\n", "\n")));
        let r = w.iter().zip(&p).take_while(|(x, y)| x == y).count();
        println!("ROW\t{}\t{}\t{}\t{}\t{}\t{}", f[0], f[1], f[2], p.len(), r, p.len() - r);
    }
    let p = "<|plamo:tag|>dataset<|plamo:msg|>translation<|plamo:tag|>input<|plamo:key|>lang<|plamo:val|>ja<|plamo:msg|>車いすに移るときは、必ずブレーキをかけてください。<|plamo:tag|>output<|plamo:key|>lang<|plamo:val|>ne<|plamo:msg|>";
    for exact in [false, true] {
        let mut s = Engine::open(&a[1], 4, 1024).unwrap();
        s.set_exact_reads(exact);
        let want = s.complete(0, p, 64, &["<|plamo:tag|>"], None, None).unwrap();
        let (ids, k, v) = s.export_prefix(0);
        let n = s.tok.tokenize(p).len() - 1;
        let cut = |x: &Vec<Vec<f32>>| -> Vec<Vec<f32>> { x.iter().map(|r| r[..n * r.len() / ids.len()].to_vec()).collect() };
        let ok = s.import_prefix(0, &ids[..n], &cut(&k), &cut(&v));
        let got = s.complete(0, p, 64, &["<|plamo:tag|>"], None, None).unwrap();
        println!("IMPORT exact_reads={exact} accepted={ok} reused={} of {} same={}", s.stats[1], s.stats[0], got == want);
    }
}
