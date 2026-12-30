//! The user's words put right by their readings (src/my_words.rs), measured on a host:
//! `my_words_bench <model dir> <rows: word TAB reading> <clips: id TAB f32le 16 kHz file> <cache dir>`
//! prints a line per clip: id, the text without the user's words, the text with them, what they changed. As in the
//! app: care terms by sound and by the sentence on, the user's words and the care terms favoured while decoding.
//! The encoder's output is kept in the cache dir, so a change of the repair is measured again in a short time.
use rtranslator_native::parakeet::{Hotwords, Parakeet};
use std::sync::Arc;

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let res = std::env::var("RES").unwrap_or_else(|_| "../app/src/main/resources/jane".into());
    let read = |f: &str| std::fs::read_to_string(format!("{res}/{f}")).unwrap_or_default();
    let p = Parakeet::load(&a[1]).unwrap();
    let rows = std::fs::read_to_string(&a[2]).unwrap();
    let guard = read("asr_sound_guard.txt") + "\n" + &read("asr_katakana_guard.txt");
    let sound = rtranslator_native::sound_repair::SoundTerms::new(&read("asr_sound_terms.tsv"), &read("asr_sound_guard.txt"), &read("asr_sound_context.tsv"), &p.vocab);
    let care: Vec<String> = read("asr_sound_terms.tsv").lines().filter_map(|l| l.split('\t').next()).filter(|w| !w.is_empty()).map(String::from).collect();
    // the family names of the tables (third column `title`) are not words the app hands the recognizer first
    let mine: Vec<String> = rows.lines().filter(|l| !l.ends_with("\ttitle") && !l.ends_with("\tplace")).filter_map(|l| l.split('\t').next()).filter(|w| !w.is_empty() && !w.starts_with('#')).map(String::from).collect();
    let terms: Vec<String> = mine.iter().chain(&care).cloned().collect();
    *p.sound.write().unwrap() = Some(Arc::new(sound));
    if std::env::var("NO_SENTENCE").is_err() {
        let b = std::fs::read(format!("{res}/asr_sentence_terms.bin")).unwrap();
        *p.sentence.write().unwrap() = rtranslator_native::sentence_repair::SentenceTerms::read(&b).map(Arc::new);
    }
    let words = Arc::new(rtranslator_native::my_words::MyWords::new(&rows, &guard, &p.vocab));
    eprintln!("words {} terms {}", words.len(), terms.len());
    let boost = std::env::var("NO_BOOST").is_err();
    // MEL_DIR: only the features (80 x frames, f32), for an encoder run elsewhere that writes the cache
    if let Ok(dir) = std::env::var("MEL_DIR") {
        for line in std::fs::read_to_string(&a[3]).unwrap().lines() {
            let Some((id, file)) = line.split_once('\t') else { continue };
            if std::path::Path::new(&format!("{}/{id}.enc", a[4])).exists() { continue; }
            let b = std::fs::read(file).unwrap();
            let pcm: Vec<f32> = b.chunks_exact(4).map(|c| f32::from_le_bytes([c[0], c[1], c[2], c[3]])).collect();
            let (mel, _) = p.features(&pcm);
            std::fs::write(format!("{dir}/{id}.mel"), mel.iter().flat_map(|v| v.to_le_bytes()).collect::<Vec<u8>>()).unwrap();
        }
        return;
    }
    for line in std::fs::read_to_string(&a[3]).unwrap().lines() {
        let Some((id, file)) = line.split_once('\t') else { continue };
        let cache = format!("{}/{id}.enc", a[4]);
        let (enc, d, len) = match std::fs::read(&cache) {
            Ok(b) if b.len() >= 8 => {
                let d = u32::from_le_bytes([b[0], b[1], b[2], b[3]]) as usize;
                let len = u32::from_le_bytes([b[4], b[5], b[6], b[7]]) as usize;
                (b[8..].chunks_exact(4).map(|c| f32::from_le_bytes([c[0], c[1], c[2], c[3]])).collect::<Vec<f32>>(), d, len)
            }
            _ => {
                let b = std::fs::read(file).unwrap();
                let pcm: Vec<f32> = b.chunks_exact(4).map(|c| f32::from_le_bytes([c[0], c[1], c[2], c[3]])).collect();
                let (mel, f) = p.features(&pcm);
                let (enc, d, len) = p.encode(mel, f).unwrap();
                let mut out = Vec::with_capacity(8 + enc.len() * 4);
                out.extend((d as u32).to_le_bytes());
                out.extend((len as u32).to_le_bytes());
                for v in &enc { out.extend(v.to_le_bytes()); }
                std::fs::write(&cache, out).unwrap();
                (enc, d, len)
            }
        };
        if std::env::var("MW_DEBUG").is_ok() { eprintln!("clip\t{id}"); }
        let mut texts = vec![];
        let (mut fixed, mut ms) = (String::new(), 0.0);
        for on in [false, true] {
            *p.mine.write().unwrap() = on.then(|| words.clone());
            let mut hw = Hotwords::new(&[], if boost { &terms } else { &care }, &p.vocab);
            let o = p.transcribe_encoded(&enc, d, len, Some(&mut hw)).unwrap();
            if on { ms = o.fix_ms; fixed = o.fixes.iter().map(|f| format!("{}>{} {:.1}/{:.2}", f.from, f.to, f.gap, f.distance)).collect::<Vec<_>>().join(" "); }
            texts.push(o.text);
        }
        let ctc = if std::env::var("CTC_TEXT").is_ok() {
            rtranslator_native::parakeet::CTC_CHECK.store(true, std::sync::atomic::Ordering::Relaxed);
            let mut hw = Hotwords::new(&[], if boost { &terms } else { &care }, &p.vocab);
            p.transcribe_encoded(&enc, d, len, Some(&mut hw)).unwrap().ctc_text.unwrap_or_default()
        } else { String::new() };
        println!("{id}\t{}\t{}\t{fixed}\t{ctc}\t{ms:.1}", texts[0], texts[1]);
    }
}
