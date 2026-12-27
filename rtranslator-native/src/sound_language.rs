//! Whether a part sounds Vietnamese although the Japanese model wrote a sure Japanese sentence for it.
//!
//! The Japanese model writes sure Japanese for 7% of short Vietnamese replies (0.6 to 4 s), and neither its score nor
//! its text tells them apart. What its encoder heard does: the mean, the spread and the highest value over time of the
//! 1,024 encoder outputs, times one weight each (a logistic regression, ColabMagi asr/lang_probe.py). Measured on clips
//! it did not learn from: 41 of 76 Vietnamese clips written as sure Japanese are recognised, and none of 961 Japanese ones.
//!
//! data/sound_language.bin: the FNV-1a hash (u64) of the ctc_b.bin of the model the weights were made with, the bias, and
//! 3 * 1,024 weights (f32), little-endian. The weights mean nothing for another encoder: no answer then.

const FILE: &[u8] = include_bytes!("../data/sound_language.bin");

fn f32_at(i: usize) -> f32 { f32::from_le_bytes([FILE[i], FILE[i + 1], FILE[i + 2], FILE[i + 3]]) }

fn fnv(bytes: impl Iterator<Item = u8>) -> u64 { bytes.fold(0xcbf2_9ce4_8422_2325, |h, b| (h ^ b as u64).wrapping_mul(0x100_0000_01b3)) }

/// whether the weights were made with the model that has this CTC bias
pub fn fits(ctc_bias: &[f32]) -> bool { FILE[..8] == fnv(ctc_bias.iter().flat_map(|v| v.to_le_bytes())).to_le_bytes() }

/// above 0: Vietnamese; `enc` is frame-major [len][d]
pub fn vietnamese(enc: &[f32], d: usize, len: usize) -> Option<f32> {
    if len == 0 || d == 0 || enc.len() < len * d || FILE.len() != 12 + 12 * d { return None; }
    let (mut sum, mut squares, mut most) = (vec![0f64; d], vec![0f64; d], vec![f32::MIN; d]);
    for frame in enc[..len * d].chunks_exact(d) {
        for (i, &v) in frame.iter().enumerate() {
            sum[i] += v as f64;
            squares[i] += v as f64 * v as f64;
            most[i] = most[i].max(v);
        }
    }
    let n = len as f64;
    let weight = |k: usize| f32_at(12 + 4 * k) as f64;
    let score: f64 = (0..d).map(|i| {
        let mean = sum[i] / n;
        weight(i) * mean + weight(d + i) * (squares[i] / n - mean * mean).max(0.0).sqrt() + weight(2 * d + i) * most[i] as f64
    }).sum();
    Some((score + f32_at(8) as f64) as f32)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_file_is_whole() {
        assert_eq!(FILE.len(), 12 + 12 * 1024);
        assert!((0..3 * 1024).all(|k| f32_at(12 + 4 * k).is_finite()));
    }

    #[test]
    fn another_model_has_no_answer() {
        assert!(!fits(&[0.0; 3]));
        assert_eq!(vietnamese(&[0.0; 8], 4, 2), None);
        assert_eq!(vietnamese(&[], 1024, 0), None);
    }

    /// frames that never change have no spread: the score is the mean's and the highest value's weights and the bias
    #[test]
    fn still_frames() {
        let enc = [0.5f32; 3 * 1024];
        let want: f64 = f32_at(8) as f64 + (0..1024).map(|i| 0.5 * (f32_at(12 + 4 * i) as f64 + f32_at(12 + 4 * (2048 + i)) as f64)).sum::<f64>();
        assert!((vietnamese(&enc, 1024, 3).unwrap() as f64 - want).abs() < 1e-3);
    }
}
