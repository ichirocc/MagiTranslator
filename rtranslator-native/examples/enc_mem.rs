//! Memory and time of the Parakeet encoder's weights: the whole model loaded, the encoder let go, loaded again.
use rtranslator_native::parakeet::Parakeet;
fn rss() -> u64 {
    std::fs::read_to_string("/proc/self/status").ok().and_then(|s| s.lines().find(|l| l.starts_with("VmRSS:")).and_then(|l| l.split_whitespace().nth(1)?.parse().ok())).unwrap_or(0) / 1024
}
fn main() {
    let dir = std::env::args().nth(1).expect("model dir");
    println!("start: RSS {} MB", rss());
    let t = std::time::Instant::now();
    let light = Parakeet::load_with(&dir, false).unwrap();
    println!("without the encoder in {} ms: RSS {} MB, encoder there: {}", t.elapsed().as_millis(), rss(), light.has_encoder());
    drop(light);
    let t = std::time::Instant::now();
    let p = Parakeet::load(&dir).unwrap();
    println!("loaded in {} ms: RSS {} MB", t.elapsed().as_millis(), rss());
    for _ in 0..2 {
        p.release_encoder();
        println!("encoder let go: RSS {} MB", rss());
        let t = std::time::Instant::now();
        p.need_encoder().unwrap();
        println!("encoder back in {} ms: RSS {} MB", t.elapsed().as_millis(), rss());
    }
}
