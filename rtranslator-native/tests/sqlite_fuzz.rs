//! A corrupt dictionary database is an error, never a panic or a stack overflow: the reader runs over
//! thousands of mutated copies of a small database (interior pages, overflow chains, long records).
use rtranslator_native::sqlite::Database;

#[test]
fn corrupt_databases_never_panic() {
    let seed = std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/tests/data/fuzz_seed.db")).unwrap();
    // the clean file reads
    let dir = std::env::temp_dir().join(format!("rt_sqlite_fuzz_{}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let clean = dir.join("clean.db");
    std::fs::write(&clean, &seed).unwrap();
    let mut db = Database::open(&clean).unwrap();
    let tables = db.tables().unwrap();
    assert!(!tables.is_empty());
    let mut rows = 0;
    db.scan(tables[0].root_page, &mut |_, _| { rows += 1; true }).unwrap();
    assert_eq!(rows, 81);
    let mut state = 0x9e37_79b9u32;
    let mut rnd = move || { state ^= state << 13; state ^= state >> 17; state ^= state << 5; state };
    let path = dir.join("m.db");
    for round in 0..3000 {
        let mut b = seed.clone();
        let edits = 1 + (rnd() % 8) as usize;
        for _ in 0..edits {
            // past the 100-byte header most of the time, so the b-tree pages get exercised
            let at = if rnd() % 8 == 0 { (rnd() as usize) % 100 } else { 100 + (rnd() as usize) % (b.len() - 100) };
            b[at] = match rnd() % 4 { 0 => 0, 1 => 0xff, _ => rnd() as u8 };
        }
        if round % 50 == 0 { b.truncate(100 + (rnd() as usize) % (b.len() - 100)); }
        std::fs::write(&path, &b).unwrap();
        let r = std::panic::catch_unwind(|| {
            if let Ok(mut db) = Database::open(&path) {
                if let Ok(ts) = db.tables() {
                    for t in ts { let _ = db.scan(t.root_page, &mut |_, _| true); }
                }
                for root in 1..8 { let _ = db.scan(root, &mut |_, _| true); }
            }
        });
        assert!(r.is_ok(), "panic on mutated database, round {round}");
    }
    let _ = std::fs::remove_dir_all(&dir);
}
