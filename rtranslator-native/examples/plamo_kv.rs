// Prints the scalar metadata of a GGUF file.
fn main() {
    let a: Vec<String> = std::env::args().collect();
    let g = rtranslator_native::plamo::gguf::Gguf::load(&a[1]).unwrap();
    let mut keys: Vec<_> = g.kv.iter().filter(|(_, v)| v.as_arr().is_none()).collect();
    keys.sort_by(|x, y| x.0.cmp(y.0));
    for (k, v) in keys { println!("{k} = {v:?}"); }
}
