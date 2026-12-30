//! The sound of a part that waits to be heard (HeardPart, WaitingParts of the Java side): as it was handed on for the
//! next in turn, as 16 bit for those behind them, scaled to its own loudest sample so that quiet speech keeps its detail.

use std::sync::Arc;

/// one hour of speech at 16 kHz (silence is not handed on), about 115 MB as 16 bit
pub const MAX_WAITING_SAMPLES: usize = 3600 * 16_000;
/// the parts next in turn stay as they are
pub const UNPACKED: usize = 2;

#[derive(Clone, Debug)]
pub enum Sound {
    Raw(Arc<[f32]>),
    Packed(Box<[i16]>, f32),
}

impl Sound {
    pub fn samples(&self) -> usize {
        match self { Sound::Raw(a) => a.len(), Sound::Packed(a, _) => a.len() }
    }

    pub fn pack(&mut self) {
        let Sound::Raw(a) = self else { return };
        let peak = a.iter().fold(0f32, |p, x| p.max(x.abs()));
        let scale = if peak == 0.0 { 1.0 } else { peak / 32767.0 };
        // half up, as Math.round
        *self = Sound::Packed(a.iter().map(|x| ((x / scale) as f64 + 0.5).floor().clamp(-32767.0, 32767.0) as i16).collect(), scale);
    }

    pub fn unpacked(self) -> Arc<[f32]> {
        match self { Sound::Raw(a) => a, Sound::Packed(a, scale) => a.iter().map(|&x| x as f32 * scale).collect() }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn quiet_speech_keeps_its_detail() {
        let a: Arc<[f32]> = (0..1000).map(|i| (i as f32 * 0.1).sin() * 0.003).collect();
        let mut s = Sound::Raw(a.clone());
        s.pack();
        assert!(matches!(s, Sound::Packed(..)));
        assert_eq!(s.samples(), 1000);
        assert!(s.unpacked().iter().zip(a.iter()).all(|(x, y)| (x - y).abs() < 1e-7));
        let mut quiet = Sound::Raw(Arc::from([0f32; 4]));
        quiet.pack();
        assert_eq!(&*quiet.unpacked(), [0f32; 4]);
    }
}
