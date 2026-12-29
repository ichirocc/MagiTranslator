//! The TPU trial's path on a host: what the phone gives the fixed-length encoder and what it writes from its output.
//! `features <model dir> <t> <out dir> <f32le 16k file>...`: per sound, the text as today (the int8 encoder), then
//! NAME.features.f32 ([t][80]) and NAME.mask.f32 ([t]) with a line `NAME frames`; a sound over `t` frames: `NAME long`.
//! With PAD=<samples> that much silence is appended and the sound's own length given as valid (the app's tail padding
//! with parakeetValidLength on); with ALLVALID too, all of it counts as sound (the app's default). NOCPU: no text as today.
//! `decode <model dir> <d> <enc f32le file> <frames>...` (pairs): the text from an encoder output [T/STEP][d] computed
//! elsewhere, its valid length taken from the frames as the phone does. STEP: input frames to an output frame (8; Nepali 4).
use rtranslator_native::parakeet::Parakeet;

fn floats(path: &str) -> Vec<f32> {
    std::fs::read(path).unwrap().chunks_exact(4).map(|c| f32::from_le_bytes([c[0], c[1], c[2], c[3]])).collect()
}

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let p = Parakeet::load(&a[2]).unwrap();
    match a[1].as_str() {
        "features" => {
            let t: usize = a[3].parse().unwrap();
            let pad: usize = std::env::var("PAD").ok().and_then(|v| v.parse().ok()).unwrap_or(0);
            for path in &a[5..] {
                let name = std::path::Path::new(path).file_stem().unwrap().to_string_lossy().to_string();
                let mut pcm = floats(path);
                let valid = if pad > 0 && std::env::var("ALLVALID").is_err() { pcm.len() } else { usize::MAX };
                pcm.extend(std::iter::repeat_n(0f32, pad));
                if std::env::var("NOCPU").is_err() {
                    let o = p.transcribe_valid(&pcm, valid, None).unwrap();
                    println!("cpu\t{name}\t{}", o.text);
                }
                match p.features_fixed(&pcm, valid, t) {
                    Some((x, m, frames)) => {
                        std::fs::write(format!("{}/{name}.features.f32", a[4]), x.iter().flat_map(|v| v.to_le_bytes()).collect::<Vec<u8>>()).unwrap();
                        std::fs::write(format!("{}/{name}.mask.f32", a[4]), m.iter().flat_map(|v| v.to_le_bytes()).collect::<Vec<u8>>()).unwrap();
                        println!("fixed\t{name}\t{frames}");
                    }
                    None => println!("fixed\t{name}\tlong"),
                }
            }
        }
        "decode" => {
            let d: usize = a[3].parse().unwrap();
            let step: usize = std::env::var("STEP").ok().and_then(|v| v.parse().ok()).unwrap_or(8);
            for pair in a[4..].chunks(2) {
                let name = std::path::Path::new(&pair[0]).file_stem().unwrap().to_string_lossy().to_string();
                let enc = floats(&pair[0]);
                let frames: usize = pair[1].parse().unwrap();
                let len = (frames - 1) / step + 1;
                let o = p.transcribe_encoded(&enc[..len * d], d, len, None).unwrap();
                println!("tpu\t{name}\t{}", o.text);
            }
        }
        other => panic!("unknown mode {other}"),
    }
}
