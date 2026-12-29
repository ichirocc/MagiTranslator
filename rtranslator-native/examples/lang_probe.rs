//! What a model of Parakeet's form writes for clips, with its score (to measure which language a part is taken for).
//! `lang_probe mel <model dir> <clips: id TAB f32le 16 kHz file> <mel dir>` the features, for an encoder run elsewhere
//! `lang_probe text <model dir> <clips> <enc dir> [care terms file]` id TAB text TAB score TAB vietnamese, from <enc dir>/<id>.enc
use rtranslator_native::parakeet::{Hotwords, Parakeet};

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let p = Parakeet::load(&a[2]).unwrap();
    let care: Vec<String> = a.get(5).map(|f| std::fs::read_to_string(f).unwrap().lines().filter_map(|l| l.split('\t').next()).filter(|w| !w.is_empty()).map(String::from).collect()).unwrap_or_default();
    let floats = |b: &[u8]| -> Vec<f32> { b.chunks_exact(4).map(|c| f32::from_le_bytes([c[0], c[1], c[2], c[3]])).collect() };
    for line in std::fs::read_to_string(&a[3]).unwrap().lines() {
        let Some((id, file)) = line.split_once('\t') else { continue };
        if a[1] == "mel" {
            let (mel, _) = p.features(&floats(&std::fs::read(file).unwrap()));
            std::fs::write(format!("{}/{id}.mel", a[4]), mel.iter().flat_map(|v| v.to_le_bytes()).collect::<Vec<u8>>()).unwrap();
            continue;
        }
        let b = std::fs::read(format!("{}/{id}.enc", a[4])).unwrap();
        let n = |i: usize| u32::from_le_bytes([b[i], b[i + 1], b[i + 2], b[i + 3]]) as usize;
        let mut hw = Hotwords::new(&[], &care, &p.vocab);
        let o = p.transcribe_encoded(&floats(&b[8..]), n(0), n(4), Some(&mut hw)).unwrap();
        println!("{id}\t{}\t{:.4}\t{:.3}", o.text, o.log_prob, o.vietnamese.unwrap_or(0.0));
    }
}
