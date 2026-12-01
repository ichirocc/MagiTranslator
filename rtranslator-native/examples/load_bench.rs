//! Times Session::load (with OPT_LEVEL=2 rewrites) and prints the peak RSS.
fn main() {
    let p = std::env::args().nth(1).unwrap();
    let t = std::time::Instant::now();
    let s = rtranslator_native::onnx::Session::load_with_level(&p, 2).unwrap();
    let dt = t.elapsed().as_secs_f64();
    let hwm = std::fs::read_to_string("/proc/self/status").unwrap().lines().find(|l| l.starts_with("VmHWM")).unwrap_or("").to_string();
    println!("load {:.3}s {} inputs={}", dt, hwm.split_whitespace().nth(1).unwrap_or("?"), s.input_names().len());
}
