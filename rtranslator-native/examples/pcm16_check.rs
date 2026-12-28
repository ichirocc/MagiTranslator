//! Whether speech waiting for recognition may be kept as 16 bit (PackedAudio.java: scaled to its own loudest sample).
//! `pcm16_check <parakeet dir> <f32le 16k files...>`: each file at three loudnesses, recognised as it is and after
//! packing; prints the lines whose text differs and the counts.
use rtranslator_native::parakeet::Parakeet;

fn packed(x: &[f32]) -> Vec<f32> {
    let peak = x.iter().fold(0f32, |m, v| m.max(v.abs()));
    if peak == 0.0 { return x.to_vec(); }
    let scale = peak / 32767.0;
    x.iter().map(|v| (v / scale).round() as i16 as f32 * scale).collect()
}

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let p = Parakeet::load(&a[1]).unwrap();
    let text = |x: &[f32]| { let (mel, f) = p.features(x); let (e, d, n) = p.encode(mel, f).unwrap(); p.decode(&e, d, n, None).unwrap().0 };
    for gain in [0.937f32, 0.0237, 0.00237] {   // not powers of two: the samples are no longer 16-bit steps
        let (mut same, mut all) = (0, 0);
        for f in &a[2..] {
            let b = std::fs::read(f).unwrap();
            let x: Vec<f32> = b.chunks_exact(4).map(|c| f32::from_le_bytes([c[0], c[1], c[2], c[3]]) * gain).collect();
            let (t, u) = (text(&x), text(&packed(&x)));
            all += 1;
            if t == u { same += 1 } else { println!("gain {gain} {f}\n  float  {t}\n  16 bit {u}"); }
        }
        println!("gain {gain}: same text {same} of {all}");
    }
}
