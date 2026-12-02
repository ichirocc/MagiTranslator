//! Prompt lookup decoding in the app's engine: translates a test set as one conversation (the last 3 turns of a
//! direction as history, built-in glossary terms found in the source) twice, without drafts and with them, and
//! checks that every translation is byte-identical; prints the decoder calls, drafts and times.
//! With datastore files (path:column of the Nepali side), slot 0 (ja->ne) also drafts from them (REST); pairs whose
//! other side is a test source are left out.
//! VOCAB=1 restricts the second run's output vocabulary to the target language (Engine::set_vocab).
//! Usage: plamo_pld_check model.gguf testset.tsv terms.tsv [threads] [sentences per direction] [draft] [store.tsv:col ...]
use rtranslator_native::plamo::engine::Engine;

const TAG: &str = "<|plamo:tag|>";
const MSG: &str = "<|plamo:msg|>";

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let nth: usize = a.get(4).map_or(4, |s| s.parse().unwrap());
    let limit: usize = a.get(5).map_or(10, |s| s.parse().unwrap());
    let draft: usize = a.get(6).map_or(8, |s| s.parse().unwrap());
    rtranslator_native::onnx::par::set_threads(nth);
    let terms: Vec<(String, String)> = std::fs::read_to_string(&a[3]).unwrap().lines()
        .filter(|l| !l.starts_with('#')).filter_map(|l| { let c: Vec<&str> = l.split('\t').collect(); (c.len() >= 2).then(|| (c[0].to_string(), c[1].to_string())) }).collect();
    let mut rows: Vec<(&str, &str, String)> = vec![];
    for l in std::fs::read_to_string(&a[2]).unwrap().lines() {
        let c: Vec<&str> = l.split('\t').collect();
        if c.len() < 4 || c[0] == "id" || l.starts_with('#') { continue; }
        let (src, tgt) = match c[1] { "ja-ne" => ("ja", "ne"), "ne-ja" => ("ne", "ja"), _ => continue };
        if rows.iter().filter(|r| r.0 == src).count() < limit { rows.push((src, tgt, c[3].to_string())); }
    }
    let test_sources: std::collections::HashSet<String> = rows.iter().map(|r| r.2.clone()).collect();
    let mut store: Vec<String> = vec![];
    for spec in a.iter().skip(7) {
        let (path, col) = spec.split_once(':').unwrap();
        let col: usize = col.parse().unwrap();
        for l in std::fs::read_to_string(path).unwrap().lines() {
            if l.starts_with('#') { continue; }
            let c: Vec<&str> = l.split('\t').collect();
            if c.len() < 2 || c.iter().any(|f| test_sources.contains(*f)) { continue; }
            store.push(c[col].to_string());
        }
    }
    #[allow(clippy::type_complexity)]
    let mut results: Vec<Vec<(String, u128, [i64; 4], i64)>> = vec![];
    for d in [0usize, draft] {
        let mut e = Engine::open(&a[1], nth, 2048).expect("model");
        e.draft = d;
        if d > 0 && !store.is_empty() { e.set_datastore(0, &store); }
        // VOCAB=1: the second run also restricts each slot to its target language's tokens
        if !results.is_empty() && std::env::var_os("VOCAB").is_some() {
            println!("vocabulary: ne {} / ja {} of {} tokens", e.set_vocab(0, Some("ne")), e.set_vocab(1, Some("ja")), e.model.n_vocab);
        }
        let mut hist: std::collections::HashMap<&str, Vec<(String, String)>> = Default::default();
        let mut res = vec![];
        for (src, tgt, text) in &rows {
            let h = hist.entry(src).or_default();
            let mut p = format!("{TAG}dataset{MSG}translation");
            for (s, t) in h.iter() { p.push_str(&format!("{TAG}input<|plamo:key|>lang<|plamo:val|>{src}{MSG}{s}{TAG}output<|plamo:key|>lang<|plamo:val|>{tgt}{MSG}{t}")); }
            let g: Vec<&(String, String)> = terms.iter().filter(|(j, n)| if *src == "ja" { text.contains(j.as_str()) } else { text.contains(n.as_str()) }).take(8).collect();
            if !g.is_empty() {
                p.push_str(&format!("{TAG}glossary"));
                for (j, n) in g { let (s, t) = if *src == "ja" { (j, n) } else { (n, j) }; p.push_str(&format!("<|plamo:index|>{s}<|plamo:item|>{t}")); }
            }
            p.push_str(&format!("{TAG}input<|plamo:key|>lang<|plamo:val|>{src}{MSG}{text}{TAG}output<|plamo:key|>lang<|plamo:val|>{tgt}{MSG}"));
            let slot = usize::from(*src == "ne");
            let out = e.complete(slot, &p, 160, &[TAG, "<|plamo:bos|>"], None, None).unwrap_or_default();
            let s = String::from_utf8_lossy(&out).trim().to_string();
            res.push((s.clone(), e.stats[4] as u128 / 1000, e.draft_stats, e.stats[2]));
            h.push((text.clone(), s));
            if h.len() > 3 { h.remove(0); }
        }
        results.push(res);
    }
    let (mut same, mut ms0, mut ms1) = (0, 0u128, 0u128);
    let mut tot = std::collections::BTreeMap::<&str, (i64, i64, i64, i64, u128, u128)>::new();
    for (i, (src, _, text)) in rows.iter().enumerate() {
        let (o0, t0, _, g0) = &results[0][i];
        let (o1, t1, ds, _) = &results[1][i];
        if o0 == o1 { same += 1; } else { println!("DIFFERENT {src} {text}\n  plain: {o0}\n  draft: {o1}"); }
        ms0 += t0; ms1 += t1;
        let e = tot.entry(src).or_default();
        e.0 += g0; e.1 += ds[0]; e.2 += ds[1]; e.3 += ds[2]; e.4 += t0; e.5 += t1;
    }
    println!("{same}/{} identical; generation {ms0} ms plain, {ms1} ms with drafts of up to {draft}", rows.len());
    for (src, (g, calls, drafted, acc, t0, t1)) in tot {
        println!("  {src}->: {g} tokens in {calls} calls ({:.2} tokens/call), drafted {drafted}, accepted {acc}; {t0} ms -> {t1} ms",
            g as f64 / calls.max(1) as f64);
    }
}
