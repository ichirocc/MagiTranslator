// Greedy generation with the Rust PLaMo forward pass: prompt token ids in, generated ids out.
use rtranslator_native::plamo::model::*;
fn main() {
    let a: Vec<String> = std::env::args().collect();
    let mut m = Model::load(&a[1]).unwrap();
    if let Ok(lp) = std::env::var("PLAMO_LORA") { m.lora = Some(Lora::load(&lp, 1.0).unwrap()); }
    let ids: Vec<i32> = a[2].split(' ').map(|s| s.parse().unwrap()).collect();
    let ngen: usize = a.get(3).map_or(6, |s| s.parse().unwrap());
    let nth: usize = a.get(4).map_or(4, |s| s.parse().unwrap());
    let mut kv = KvCache::new(2048, m.n_layer());
    let mut toks: Vec<Tok> = ids.iter().enumerate().map(|(i, &id)| Tok { id, pos: i as i32, seq: 0, cell: i }).collect();
    let mut out = vec![];
    let mut lg = None;
    for ub in toks.chunks(512) { lg = m.forward(ub, &mut kv, nth, true); }
    let dump_logits = |path: &str, l: &[f32]| { if let Ok(p) = std::env::var(path) { std::fs::write(p, l.iter().flat_map(|v| v.to_le_bytes()).collect::<Vec<u8>>()).unwrap(); } };
    dump_logits("PLAMO_LOGITS0", lg.as_ref().unwrap());
    let mut pos = ids.len();
    for _ in 0..ngen {
        let t = argmax(lg.as_ref().unwrap()) as i32;
        out.push(t);
        toks = vec![Tok { id: t, pos: pos as i32, seq: 0, cell: pos }];
        lg = m.forward(&toks, &mut kv, nth, true);
        if out.len() == 1 { dump_logits("PLAMO_LOGITS1", lg.as_ref().unwrap()); }
        pos += 1;
    }
    println!("gen: {}", out.iter().map(|x| x.to_string()).collect::<Vec<_>>().join(" "));
}
