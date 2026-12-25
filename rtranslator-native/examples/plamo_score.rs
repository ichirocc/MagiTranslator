// Engine::score from a file: lines "prompt<TAB>text" (\\n for a line break); prints the mean log probability of each text.
use rtranslator_native::plamo::engine::Engine;
fn main() {
    let a: Vec<String> = std::env::args().collect();
    let mut e = Engine::open(&a[1], a.get(4).map_or(4, |s| s.parse().unwrap()), 512).unwrap();
    assert!(a[2] == "-" || e.set_adapter(Some(&a[2]), 1.0));
    for l in std::fs::read_to_string(&a[3]).unwrap().lines() {
        let (p, t) = l.split_once('\t').unwrap();
        println!("{}", e.score(2, &p.replace("\\n", "\n"), t).map_or("none".to_string(), |v| format!("{v:.4}")));
    }
}
