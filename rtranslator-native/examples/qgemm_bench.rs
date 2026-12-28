//! Parakeet encoder's DynamicQuantizeMatMul shapes on arm64: the whole operator (quantize, dots, scale) on the
//! worker threads, and the dot kernel alone on one thread with its MAC rate, to see what part of the product is the
//! kernel. Usage: RTRANSLATOR_THREADS=4 qgemm_bench [rows]
#[cfg(target_arch = "aarch64")]
fn main() {
    use rtranslator_native::onnx::{model::Node, qgemm_neon as q, quant, tensor::{Data, Tensor}};
    use std::time::Instant;
    let m: usize = std::env::args().nth(1).and_then(|v| v.parse().ok()).unwrap_or(126);
    let mut seed = 7u32;
    let mut rnd = move || { seed = seed.wrapping_mul(1103515245).wrapping_add(12345); seed >> 8 };
    let node = Node { name: "q".into(), op_type: "DynamicQuantizeMatMul".into(), domain: "com.microsoft".into(), inputs: vec![], outputs: vec![], attrs: Default::default(), const_inputs: vec![] };
    for &(k, n) in &[(1024usize, 4096usize), (4096, 1024), (1024, 1024), (1024, 2048)] {
        let a = Tensor::f32(vec![1, m, k], (0..m * k).map(|_| (rnd() % 2000) as f32 / 100.0 - 10.0).collect());
        let mut b = Tensor { shape: vec![k, n], data: Data::I8((0..k * n).map(|_| rnd() as i8).collect()) };
        quant::pack_only(&mut b);
        let bs = Tensor::f32(vec![n], (0..n).map(|j| 0.001 + j as f32 * 1e-6).collect());
        let ins = [Some(&a), Some(&b), Some(&bs)];
        let reps = 20;
        let _ = quant::dynamic_quantize_matmul(&node, &ins, 0).unwrap();
        let t = Instant::now();
        for _ in 0..reps { std::hint::black_box(quant::dynamic_quantize_matmul(&node, &ins, 0).unwrap()); }
        let whole = t.elapsed().as_secs_f64() / reps as f64 * 1e3;
        let Data::Packed(pb, _) = &b.data else { panic!("not packed") };
        let a8: Vec<i8> = (0..m * pb.kp).map(|_| rnd() as i8).collect();
        let ai = q::interleave(&a8, m, pb.kp);
        let mut d = vec![0i32; m * n];
        let t = Instant::now();
        for _ in 0..reps { unsafe { q::dots_pre(&a8, &ai, m, pb, 0, n, &mut d) }; }
        let kern = t.elapsed().as_secs_f64() / reps as f64 * 1e3;
        let gmac = (m * k * n) as f64 / (kern * 1e-3) / 1e9;
        println!("m {m} k {k} n {n}: operator {whole:.2} ms ({} threads) | kernel 1 thread {kern:.2} ms = {gmac:.1} GMAC/s", rtranslator_native::onnx::par::threads());
    }
    // the attention's float products (8 heads): scores against positions, against keys, weights times values
    let mm = Node { name: "f".into(), op_type: "MatMul".into(), domain: String::new(), inputs: vec![], outputs: vec![], attrs: Default::default(), const_inputs: vec![] };
    for &(k, n) in &[(128usize, 251usize), (128, 126), (126, 128)] {
        let a = Tensor::f32(vec![1, 8, m, k], (0..8 * m * k).map(|_| (rnd() % 2000) as f32 / 1000.0 - 1.0).collect());
        let b = Tensor::f32(vec![1, 8, k, n], (0..8 * k * n).map(|_| (rnd() % 2000) as f32 / 1000.0 - 1.0).collect());
        let ins = [Some(&a), Some(&b)];
        let reps = 50;
        let _ = rtranslator_native::onnx::ops::run_node(&mm, &ins, &[]).unwrap();
        let t = Instant::now();
        for _ in 0..reps { std::hint::black_box(rtranslator_native::onnx::ops::run_node(&mm, &ins, &[]).unwrap()); }
        let ms = t.elapsed().as_secs_f64() / reps as f64 * 1e3;
        println!("float MatMul 8 x {m}x{k} . {k}x{n}: {ms:.3} ms ({} threads) = {:.1} GFLOP/s", rtranslator_native::onnx::par::threads(), (2 * 8 * m * k * n) as f64 / (ms * 1e-3) / 1e9);
    }
}
#[cfg(not(target_arch = "aarch64"))]
fn main() { eprintln!("arm64 only"); }
