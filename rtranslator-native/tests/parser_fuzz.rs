//! Corrupt ONNX / GGUF model files are errors, never panics. The model files are not in the repository:
//! RT_ONNX_MODEL (a small .onnx, e.g. Whisper_initializer.onnx) and RT_GGUF_MODEL (a PLaMo .gguf, only its
//! first megabytes are used) select them; without them the tests only run the built-in short inputs.
fn rng(seed: u32) -> impl FnMut() -> usize {
    let mut s = seed;
    move || { s ^= s << 13; s ^= s >> 17; s ^= s << 5; s as usize }
}

#[test]
fn short_onnx_inputs_never_panic() {
    for n in 0..256usize {
        let b: Vec<u8> = (0..n).map(|i| (i * 131 + n * 7) as u8).collect();
        let r = std::panic::catch_unwind(|| { let _ = rtranslator_native::onnx::model::Model::from_bytes(&b); });
        assert!(r.is_ok(), "panic on {} bytes", n);
    }
}

#[test]
fn mutated_onnx_models_never_panic() {
    let Ok(p) = std::env::var("RT_ONNX_MODEL") else { return };
    let seed = std::fs::read(p).unwrap();
    let mut rnd = rng(0x5eed_0001);
    for round in 0..2000 {
        let mut b = seed.clone();
        for _ in 0..1 + rnd() % 6 { let at = rnd() % b.len(); b[at] = rnd() as u8; }
        if round % 25 == 0 { b.truncate(rnd() % b.len()); }
        let r = std::panic::catch_unwind(|| { let _ = rtranslator_native::onnx::model::Model::from_bytes(&b); });
        assert!(r.is_ok(), "panic on mutated ONNX model, round {round}");
    }
}

#[test]
fn mutated_gguf_headers_never_panic() {
    let Ok(p) = std::env::var("RT_GGUF_MODEL") else { return };
    use std::io::Read;
    let mut seed = vec![0u8; 4 << 20];
    let n = std::fs::File::open(p).unwrap().read(&mut seed).unwrap();
    seed.truncate(n);
    let dir = std::env::temp_dir().join(format!("rt_gguf_fuzz_{}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let path = dir.join("m.gguf");
    let mut rnd = rng(0x5eed_0002);
    for round in 0..400 {
        let mut b = seed.clone();
        // the header and metadata (sizes, counts, string lengths, tensor offsets) are in the first part
        for _ in 0..1 + rnd() % 6 { let at = rnd() % b.len().min(1 << 20); b[at] = rnd() as u8; }
        if round % 10 == 0 { b.truncate(rnd() % b.len()); }
        std::fs::write(&path, &b).unwrap();
        let ps = path.to_str().unwrap().to_string();
        let r = std::panic::catch_unwind(|| { let _ = rtranslator_native::plamo::gguf::Gguf::load(&ps); });
        assert!(r.is_ok(), "panic on mutated GGUF, round {round}");
    }
    let _ = std::fs::remove_dir_all(&dir);
}
