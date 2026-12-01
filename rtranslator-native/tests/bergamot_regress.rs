//! Bergamot input handling (RT_BERGAMOT_YML: a model config, e.g. jaen.yml; skipped without it):
//! a mini-batch-words smaller than a sentence still translates every sentence (same output as the default
//! batch size), invalid UTF-8 is an error instead of an empty translation, mini-batch-words 0 is refused.
use rtranslator_native::bergamot::{translate_multiple, TranslationModel};

fn config() -> Option<String> {
    std::env::var("RT_BERGAMOT_YML").ok().map(|p| std::fs::read_to_string(p).unwrap())
}

fn with_batch(cfg: &str, words: &str) -> String {
    let mut c: String = cfg.lines().filter(|l| !l.starts_with("mini-batch-words")).map(|l| format!("{l}\n")).collect();
    c.push_str(&format!("mini-batch-words: {words}\n"));
    c
}

#[test]
fn small_batches_translate_everything() {
    let Some(cfg) = config() else { return };
    let inputs = vec!["今日はとても暑いので水をたくさん飲んでください。".as_bytes().to_vec(), "薬は食後に飲みますか？".as_bytes().to_vec()];
    let normal = translate_multiple(&TranslationModel::from_config(&cfg).unwrap(), inputs.clone()).unwrap();
    let tiny = translate_multiple(&TranslationModel::from_config(&with_batch(&cfg, "1")).unwrap(), inputs).unwrap();
    assert!(normal.iter().all(|t| !t.is_empty()));
    assert_eq!(normal, tiny);
}

#[test]
fn invalid_utf8_and_zero_batch_are_errors() {
    let Some(cfg) = config() else { return };
    let m = TranslationModel::from_config(&cfg).unwrap();
    assert!(translate_multiple(&m, vec![b"abc\xff\xfe def".to_vec()]).is_err());
    assert!(TranslationModel::from_config(&with_batch(&cfg, "0")).is_err());
}
