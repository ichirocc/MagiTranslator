//! Corrupt or truncated model files are errors, never panics: SentencePiece protobufs (truncated nested
//! pieces, random mutations of a real model when one is present).
use rtranslator_native::sentencepiece::SentencePieceProcessor;

#[test]
fn truncated_sentencepiece_protobuf_is_an_error() {
    // a repeated Piece whose nested message is truncated
    assert!(SentencePieceProcessor::from_serialized_proto(&[0x0a, 0x01, 0x12]).is_err());
    for n in 0..64u8 {
        let b: Vec<u8> = (0..n).map(|i| i.wrapping_mul(37).wrapping_add(n)).collect();
        let r = std::panic::catch_unwind(|| { let _ = SentencePieceProcessor::from_serialized_proto(&b); });
        assert!(r.is_ok(), "panic on {b:?}");
    }
}

#[test]
fn mutated_sentencepiece_models_never_panic() {
    let Ok(dir) = std::env::var("RT_SPM_MODEL") else { return };
    let seed = std::fs::read(dir).unwrap();
    let mut state = 0x1234_5678u32;
    let mut rnd = move || { state ^= state << 13; state ^= state >> 17; state ^= state << 5; state as usize };
    for round in 0..500 {
        let mut b = seed.clone();
        for _ in 0..1 + rnd() % 6 { let at = rnd() % b.len(); b[at] = rnd() as u8; }
        if round % 25 == 0 { b.truncate(rnd() % b.len()); }
        let r = std::panic::catch_unwind(|| {
            if let Ok(p) = SentencePieceProcessor::from_serialized_proto(&b) { let _ = p.encode("今日は暑いです。नमस्ते".as_bytes()); }
        });
        assert!(r.is_ok(), "panic on mutated model, round {round}");
    }
}

#[test]
fn mutated_fasttext_models_never_panic() {
    let seed = std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/../app/src/main/assets/fasttext.ftz")).unwrap();
    let mut state = 0x0bad_5eedu32;
    let mut rnd = move || { state ^= state << 13; state ^= state >> 17; state ^= state << 5; state as usize };
    for round in 0..300 {
        let mut b = seed.clone();
        // mostly the header and dictionary (the first 64 KB), where sizes and counts live
        for _ in 0..1 + rnd() % 6 { let at = rnd() % b.len().min(65536); b[at] = rnd() as u8; }
        if round % 20 == 0 { b.truncate(rnd() % b.len()); }
        let r = std::panic::catch_unwind(|| {
            if let Ok(m) = rtranslator_native::fasttext::FastText::from_bytes(&b) {
                let _ = m.predict_line("今日は暑いです。".as_bytes(), 1, 0.0);
            }
        });
        assert!(r.is_ok(), "panic on mutated fastText model, round {round}");
    }
}
