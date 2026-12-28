//! Compares this engine's keys and values of a prompt with ones computed elsewhere (the TPU prefill and its fp32
//! reference), and decodes from each. Usage: plamo_kv_compare model.gguf lora.gguf|- dir [threads]
//! dir: ids.npy (int32, the prompt), k_LL_<tag>.npy / v_LL_<tag>.npy ([p,128] f32, position-major, p = ids - 1)
//! for tag fp32 and int8.
use rtranslator_native::plamo::engine::Engine;

fn npy(path: &str) -> (Vec<u8>, Vec<usize>) {
    let b = std::fs::read(path).unwrap_or_else(|e| panic!("{path}: {e}"));
    let hl = if b[6] == 1 { u16::from_le_bytes([b[8], b[9]]) as usize + 10 } else { u32::from_le_bytes([b[8], b[9], b[10], b[11]]) as usize + 12 };
    let h = String::from_utf8_lossy(&b[..hl]).to_string();
    let sh = h.split("'shape': (").nth(1).unwrap().split(')').next().unwrap();
    (b[hl..].to_vec(), sh.split(',').filter_map(|x| x.trim().parse().ok()).collect())
}
fn f32s(path: &str) -> Vec<f32> { npy(path).0.chunks_exact(4).map(|c| f32::from_le_bytes([c[0], c[1], c[2], c[3]])).collect() }

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let nth: usize = a.get(4).map_or(4, |s| s.parse().unwrap());
    rtranslator_native::onnx::par::set_threads(nth);
    let dir = &a[3];
    let ids: Vec<i32> = npy(&format!("{dir}/ids.npy")).0.chunks_exact(4).map(|c| i32::from_le_bytes([c[0], c[1], c[2], c[3]])).collect();
    let p = ids.len() - 1;
    let open = || {
        let mut e = Engine::open(&a[1], nth, 1024).expect("model");
        if a[2] != "-" { assert!(e.set_adapter(Some(&a[2]), 1.0), "adapter"); }
        e
    };
    let mut own = open();
    let stops = ["<|plamo:tag|>"];
    let want = own.complete_ids(0, ids.clone(), 96, &stops, None, None).unwrap_or_default();
    println!("own prefill: {}", String::from_utf8_lossy(&want));
    let (_, ok, ov) = own.export_prefix(0);
    let nl = ok.len();
    let cut = |x: &Vec<Vec<f32>>| -> Vec<Vec<f32>> { x.iter().map(|l| l[..p * 128].to_vec()).collect() };
    let (ok, ov) = (cut(&ok), cut(&ov));
    for tag in ["fp32", "int8"] {
        let k: Vec<Vec<f32>> = (0..nl).map(|l| f32s(&format!("{dir}/k_{l:02}_{tag}.npy"))).collect();
        let v: Vec<Vec<f32>> = (0..nl).map(|l| f32s(&format!("{dir}/v_{l:02}_{tag}.npy"))).collect();
        println!("== {tag}: layer  k max|d|  k cos  v max|d|  v cos   (against this engine's Q4 prefill)");
        for l in 0..nl {
            let st = |x: &[f32], y: &[f32]| {
                let (mut m, mut xy, mut xx, mut yy) = (0f32, 0f64, 0f64, 0f64);
                for (a, b) in x.iter().zip(y) { m = m.max((a - b).abs()); xy += (*a as f64) * (*b as f64); xx += (*a as f64).powi(2); yy += (*b as f64).powi(2); }
                (m, xy / (xx * yy).sqrt())
            };
            let (km, kc) = st(&k[l], &ok[l]);
            let (vm, vc) = st(&v[l], &ov[l]);
            println!("   {l:2}  {km:8.3}  {kc:.5}  {vm:8.3}  {vc:.5}");
        }
        let mut e = open();
        assert!(e.import_prefix(0, &ids[..p], &k, &v), "import");
        let got = e.complete_ids(0, ids.clone(), 96, &stops, None, None).unwrap_or_default();
        println!("{tag} KV + Q4 decode (reused {} of {}): {} | {}", e.stats[1], e.stats[0], if got == want { "same" } else { "DIFFERENT" }, String::from_utf8_lossy(&got));
    }
}
