// Compares Rust PLaMo computations with an arm64 llama.cpp dump (tools/plamo/dump.cpp).
use rtranslator_native::plamo::{act::*, attn::*, gguf::Gguf, matmul::*, quant::*, rope::*};
use std::collections::HashMap;

struct T { ty: u32, ne: [i64; 4], data: Vec<u8> }

fn read_dump(p: &str) -> Vec<(String, T)> {
    let b = std::fs::read(p).unwrap();
    let mut o = 0;
    let mut out = vec![];
    let u32a = |o: usize| u32::from_le_bytes(b[o..o + 4].try_into().unwrap());
    let u64a = |o: usize| u64::from_le_bytes(b[o..o + 8].try_into().unwrap());
    while o < b.len() {
        let nl = u32a(o) as usize; o += 4;
        let name = String::from_utf8_lossy(&b[o..o + nl]).into_owned(); o += nl;
        let ty = u32a(o); o += 4;
        let mut ne = [0i64; 4];
        for k in 0..4 { ne[k] = u64a(o) as i64; o += 8; }
        o += 32;
        let sz = u64a(o) as usize; o += 8;
        out.push((name, T { ty, ne, data: b[o..o + sz].to_vec() }));
        o += sz;
    }
    out
}

fn f32s(t: &T) -> Vec<f32> { t.data.chunks_exact(4).map(|c| f32::from_le_bytes(c.try_into().unwrap())).collect() }

fn cmp(name: &str, ours: &[f32], refv: &[f32]) {
    let n = ours.len().min(refv.len());
    let diff = (0..n).filter(|&i| ours[i].to_bits() != refv[i].to_bits()).count();
    let maxd = (0..n).map(|i| (ours[i] - refv[i]).abs()).fold(0.0f32, f32::max);
    println!("{name:24} {} / {n} differ, max abs diff {maxd:e}{}", diff, if ours.len() != refv.len() { format!(" (len {} vs {})", ours.len(), refv.len()) } else { String::new() });
}

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let g = Gguf::load(&a[1]).unwrap();
    let dump = read_dump(&a[2]);
    let ids: Vec<i32> = a[3].split(' ').map(|s| s.parse().unwrap()).collect();
    let first: HashMap<&str, &T> = { let mut m = HashMap::new(); for (n, t) in &dump { m.entry(n.as_str()).or_insert(t); } m };
    let tensor = |name: &str| -> (&[u8], u32, Vec<u64>) {
        let t = g.tensor(name).unwrap_or_else(|| panic!("{name}"));
        let start = g.data_start + t.offset as usize;
        (&g.bytes[start..], t.ggml_type, t.dims.clone())
    };
    let f32t = |name: &str| -> Vec<f32> { let (b, ty, d) = tensor(name); assert_eq!(ty, GGML_F32); let n: u64 = d.iter().product(); b[..n as usize * 4].chunks_exact(4).map(|c| f32::from_le_bytes(c.try_into().unwrap())).collect() };
    let eps = g.get("plamo3.attention.layer_norm_rms_epsilon").unwrap().as_f64().unwrap() as f32;
    let d = 1536usize;
    // embedding rows
    let (eb, ety, _) = tensor("token_embd.weight");
    assert_eq!(ety, GGML_Q4_K);
    let row_bytes = d / QK_K * Q4_K_BYTES;
    let mut embd = vec![0f32; ids.len() * d];
    for (k, &id) in ids.iter().enumerate() {
        dequant_q4_k(&eb[id as usize * row_bytes..(id as usize + 1) * row_bytes], &mut embd[k * d..(k + 1) * d]);
    }
    cmp("embd", &embd, &f32s(first["embd"]));
    // first attention norm
    let refe = f32s(first["embd"]);
    let mut norm = vec![0f32; refe.len()];
    for k in 0..ids.len() { rms_norm(&refe[k * d..(k + 1) * d], eps, &mut norm[k * d..(k + 1) * d]); }
    cmp("norm-0 (from ref embd)", &norm, &f32s(first["norm-0"]));
    let w = f32t("blk.0.attn_norm.weight");
    let refn = f32s(first["norm-0"]);
    let an: Vec<f32> = refn.iter().enumerate().map(|(i, &v)| v * w[i % d]).collect();
    cmp("attn_norm-0 (named wqkv-0)", &an, &f32s(first["wqkv-0"]));
    // QKV projection from the reference attn_norm output
    let (qb, qty, qd) = tensor("blk.0.attn_qkv.weight");
    let nq = qd[1] as usize;
    let wq = match qty { GGML_Q4_K => Weights::Q4K(qb), GGML_Q6_K => Weights::Q6K(qb), t => panic!("type {t}") };
    let qkv = matmul(&wq, nq, d, &f32s(first["wqkv-0"]), ids.len());
    cmp("qkv-0 (node_6)", &qkv, &f32s(first["node_6"]));
    for (wname, inp, outp) in [("blk.0.attn_output.weight", "kqv_out-0", "attn_out-0"), ("blk.0.ffn_up.weight", "ffn_norm-0", "ffn_up-0"), ("blk.0.ffn_down.weight", "ffn_swiglu-0", "ffn_out-0")] {
        let (b, ty, dims) = tensor(wname);
        let w = match ty { GGML_Q4_K => Weights::Q4K(b), GGML_Q6_K => Weights::Q6K(b), t => panic!("type {t}") };
        let y = matmul(&w, dims[1] as usize, dims[0] as usize, &f32s(first[inp]), ids.len());
        cmp(&format!("{outp} ({})", if ty == GGML_Q4_K { "Q4_K" } else { "Q6_K" }), &y, &f32s(first[outp]));
    }
    // q/k norm + rope, layers 0 (SWA, base 1e4) and 7 (dense, YaRN)
    let pos: Vec<i32> = (0..ids.len() as i32).collect();
    for il in [0usize, 7] {
        let idx = dump.iter().position(|(n, _)| n == &format!("Qcur-{il}")).unwrap();
        let dense = il % 8 == 7;
        let rp = Rope { n_dims: 128, n_ctx_orig: 4096, freq_base: if dense { 1e6 } else { 1e4 }, freq_scale: if dense { 1.0 / 256.0 } else { 1.0 }, ext_factor: 1.0, attn_factor: 1.0, beta_fast: 32.0, beta_slow: 1.0 };
        let qkv = f32s(&dump[idx - 1].1);
        for (cur, nrm, nh, off) in [("Qcur", "attn_q_norm", 16usize, 0usize), ("Kcur", "attn_k_norm", 1, 2048)] {
            let x: Vec<f32> = (0..ids.len()).flat_map(|t| qkv[t * 2304 + off..t * 2304 + off + nh * 128].to_vec()).collect();
            let w = f32t(&format!("blk.{il}.{}.weight", nrm));
            let mut y = vec![0f32; x.len()];
            for r in 0..x.len() / 128 { rms_norm(&x[r * 128..(r + 1) * 128], eps, &mut y[r * 128..(r + 1) * 128]); }
            for (i, v) in y.iter_mut().enumerate() { *v *= w[i % 128]; }
            let ni = dump[idx..].iter().position(|(n, _)| n == &format!("{nrm}-{il}")).unwrap() + idx;
            cmp(&format!("{nrm}-{il}"), &y, &f32s(&dump[ni].1));
            for t in 0..ids.len() { let c = rp.cache(pos[t]); rp.apply(&c, &mut y[t * nh * 128..(t + 1) * nh * 128]); }
            cmp(&format!("rope {cur}-{il} ({})", dump[ni + 1].0), &y, &f32s(&dump[ni + 1].1));
        }
    }
    // flash attention, layer 0, from the reference rope outputs and Vcur (causal, all within the SWA window)
    {
        let qi = dump.iter().position(|(n, _)| n == "attn_q_norm-0").unwrap() + 1;
        let ki = dump.iter().position(|(n, _)| n == "attn_k_norm-0").unwrap() + 1;
        let (qr, kr) = (f32s(&dump[qi].1), f32s(&dump[ki].1));
        let qkv = f32s(first["node_6"]);
        let nt = ids.len();
        let vr: Vec<f32> = (0..nt).flat_map(|t| qkv[t * 2304 + 2176..t * 2304 + 2304].to_vec()).collect();
        let (kc, vc) = (to_f16(&kr), to_f16(&vr));
        let scale = 1.0f32 / (128f32).sqrt();
        let mut out = vec![0f32; nt * 16 * 128];
        for t in 0..nt {
            for h in 0..16 {
                let o = attend_one_chunk(&qr[(t * 16 + h) * 128..(t * 16 + h + 1) * 128], &kc, &vc, t + 1, 128, scale);
                out[(t * 16 + h) * 128..(t * 16 + h + 1) * 128].copy_from_slice(&o);
            }
        }
        cmp("flash attn-0 (node_26)", &out, &f32s(first["node_26"]));
        cmp("kqv_out-0", &out, &f32s(first["kqv_out-0"]));
    }
    // swiglu, post norms, residuals (layer 0, from reference inputs)
    {
        cmp("ffn_swiglu-0", &swiglu(&f32s(first["ffn_up-0"]), 6144), &f32s(first["ffn_swiglu-0"]));
        let nt = ids.len();
        let post = |x: &[f32], w: &[f32]| -> Vec<f32> {
            let mut y = vec![0f32; x.len()];
            for t in 0..nt { rms_norm(&x[t * d..(t + 1) * d], eps, &mut y[t * d..(t + 1) * d]); }
            for (i, v) in y.iter_mut().enumerate() { *v *= w[i % d]; }
            y
        };
        let apn = post(&f32s(first["attn_out-0"]), &f32t("blk.0.post_attention_norm"));
        cmp("attn_post_norm-0", &apn, &f32s(first["attn_post_norm-0"]));
        let res: Vec<f32> = apn.iter().zip(f32s(first["embd"]).iter()).map(|(a, b)| a + b).collect();
        cmp("attn_residual-0", &res, &f32s(first["attn_residual-0"]));
        let fnm = post(&res, &f32t("blk.0.ffn_norm.weight"));
        cmp("ffn_norm-0", &fnm, &f32s(first["ffn_norm-0"]));
        let fpn = post(&f32s(first["ffn_out-0"]), &f32t("blk.0.post_ffw_norm"));
        cmp("ffn_post_norm-0", &fpn, &f32s(first["ffn_post_norm-0"]));
        let lo: Vec<f32> = fpn.iter().zip(res.iter()).map(|(a, b)| a + b).collect();
        cmp("l_out-0", &lo, &f32s(first["l_out-0"]));
    }
    // one-token decode pass (GEMV kernels)
    if let Some(dp) = a.get(4) {
        let dd = read_dump(dp);
        let df: HashMap<&str, &T> = { let mut m = HashMap::new(); for (n, t) in &dd { m.entry(n.as_str()).or_insert(t); } m };
        let qi = dd.iter().position(|(n, _)| n == "Qcur-0").unwrap();
        for (wname, inp, out) in [("blk.0.attn_qkv.weight", "wqkv-0", dd[qi - 1].0.as_str()), ("blk.0.attn_output.weight", "kqv_out-0", "attn_out-0"), ("blk.0.ffn_up.weight", "ffn_norm-0", "ffn_up-0"), ("blk.0.ffn_down.weight", "ffn_swiglu-0", "ffn_out-0")] {
            let (b, ty, dims) = tensor(wname);
            let w = match ty { GGML_Q4_K => Weights::Q4K(b), GGML_Q6_K => Weights::Q6K(b), t => panic!("type {t}") };
            let y = matmul(&w, dims[1] as usize, dims[0] as usize, &f32s(df[inp]), 1);
            cmp(&format!("decode {wname}"), &y, &f32s(df[out]));
        }
    }
    let _ = first["embd"].ty; let _ = first["embd"].ne;
}
