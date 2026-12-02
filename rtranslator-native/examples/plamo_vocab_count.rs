//! Sizes of the per-language output vocabularies (Engine::set_vocab) of a PLaMo GGUF.
use rtranslator_native::plamo::engine::Engine;
fn main() {
    let a: Vec<String> = std::env::args().collect();
    let mut e = Engine::open(&a[1], 1, 64).expect("model");
    println!("ne {} / ja {} of {}", e.set_vocab(0, Some("ne")), e.set_vocab(1, Some("ja")), e.model.n_vocab);
}
