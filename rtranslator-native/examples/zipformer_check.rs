//! Recognises clips with a Zipformer transducer in the app's runtime.
//! zipformer_check MODEL_DIR LIST.txt [OUT.tsv [PREFIX [BLANK_LESS]]]   PREFIX of the file names; BLANK_LESS as in Zipformer::load; LIST = one raw 16 kHz float32 file per line; OUT = file, text, score, ms, the lone word dropped as a sound
use rtranslator_native::zipformer::Zipformer;
use std::io::Write;

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let t = std::time::Instant::now();
    let z = Zipformer::load(&a[1], a.get(4).map_or("", |p| p), a.get(5).map_or(0.0, |v| v.parse().unwrap())).unwrap();
    eprintln!("loaded in {} ms", t.elapsed().as_millis());
    let mut out: Box<dyn Write> = match a.get(3) { Some(p) => Box::new(std::io::BufWriter::new(std::fs::File::create(p).unwrap())), None => Box::new(std::io::stdout()) };
    let (mut n, mut sec, mut ms) = (0, 0.0, [0u64; 3]);
    for f in std::fs::read_to_string(&a[2]).unwrap().lines().filter(|l| !l.is_empty()) {
        let pcm: Vec<f32> = std::fs::read(f).unwrap().chunks_exact(4).map(|c| f32::from_le_bytes(c.try_into().unwrap())).collect();
        // ENC_HASH: a hash of the encoder's output, to see that a change keeps every bit
        if std::env::var_os("ENC_HASH").is_some() {
            let (feats, frames) = z.features(&pcm);
            let t = std::time::Instant::now();
            let (enc, _) = z.encode(feats, frames).unwrap();
            let h = enc.iter().fold(0xcbf29ce484222325u64, |h, v| (h ^ v.to_bits() as u64).wrapping_mul(0x100000001b3));
            eprintln!("{f} encoder {} ms hash {h:016x}", t.elapsed().as_millis());
        }
        let o = z.transcribe(&pcm).unwrap();
        writeln!(out, "{f}\t{}\t{:.4}\t{}\t{}", o.text, o.log_prob, o.feat_ms + o.enc_ms + o.dec_ms, o.sound.unwrap_or_default()).unwrap();
        n += 1;
        sec += pcm.len() as f64 / 16000.0;
        for (s, v) in ms.iter_mut().zip([o.feat_ms, o.enc_ms, o.dec_ms]) { *s += v; }
    }
    out.flush().unwrap();
    eprintln!("{n} clips, {sec:.0} s of audio; features {} ms, encoder {} ms, decoding {} ms", ms[0], ms[1], ms[2]);
    for (op, t) in rtranslator_native::onnx::profile_report().iter().take(std::env::var("RT_PROFILE_TOP").ok().and_then(|v| v.parse().ok()).unwrap_or(12)) { eprintln!("  {op:<24} {t:8.3}s"); }
}
