//! One two-language part heard: asks [`two`] what it needs, finds it out, until there is an answer. Where the person spoke
//! before in the other language, its model hears the part beside the Japanese one instead of after it.

use super::choose::{loud_seconds, two, Answer, Heard, Lang, Need, Part};
use crate::onnx::pool::{working_on, Work};

/// The speech models; heard on several threads at once.
pub trait Models: Sync {
    /// None: the model failed
    fn hear(&self, l: Lang, audio: &[f32]) -> Option<Heard>;
}

/// The rules that are not in Rust, or need the sound.
pub trait Rules {
    fn speaks_only(&self, l: Lang) -> bool;
    fn voiced(&self, audio: &[f32]) -> bool;
    fn any_voice(&self, audio: &[f32]) -> bool;
    fn made_up(&self, l: Lang, text: &str) -> bool;
}

/// The answer, with the texts found out on the way in `part`. `beside`: this language's model is started together with the
/// Japanese one. None: `stopped` said so between two steps.
pub fn settle(part: &mut Part, audio: &[f32], models: &dyn Models, rules: &dyn Rules, beside: Option<Lang>, stopped: &dyn Fn() -> bool) -> Option<Answer> {
    // heard beside the Japanese model and not asked for yet: `two` sees the text only once it asks
    let mut early: Option<(Lang, Option<Heard>)> = None;
    loop {
        if stopped() { return None; }
        let need = match two(part).0 { Ok(a) => return Some(a), Err(n) => n };
        match need {
            Need::Hear(l) => {
                let heard = match early.take_if(|e| e.0 == l) {
                    Some(e) => e.1,
                    None => match beside.filter(|&b| l == Lang::Ja && part.langs.contains(&b) && part.usable[b as usize] && part.heard[b as usize].is_none()) {
                        Some(b) => {
                            let (mine, other) = std::thread::scope(|s| {
                                let t = s.spawn(|| working_on(Work::Hearing, || models.hear(b, audio)));
                                (models.hear(l, audio), t.join().unwrap_or(None))
                            });
                            early = Some((b, other));
                            mine
                        }
                        None => models.hear(l, audio),
                    },
                };
                part.heard[l as usize] = Some(heard);
            }
            Need::NepaliStart(ms) => {
                let end = (ms as usize * 16).min(audio.len());
                // a failure decides nothing: the whole part is heard
                part.nepali_start = Some(models.hear(Lang::Ne, &audio[..end]).is_none_or(|h| !h.text.is_empty()));
            }
            Need::SpeaksOnly(l) => part.only[l as usize] = Some(rules.speaks_only(l)),
            Need::Voiced => part.voiced = Some(rules.voiced(audio)),
            Need::AnyVoice => part.any_voice = Some(rules.any_voice(audio)),
            Need::Loud => part.loud = Some(loud_seconds(audio)),
            Need::MadeUp(l) => {
                let text = part.heard[l as usize].as_ref().and_then(Option::as_ref).map_or("", |h| &h.text);
                part.made_up[l as usize] = Some(rules.made_up(l, text));
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::atomic::{AtomicUsize, Ordering::SeqCst};
    use std::sync::Barrier;
    use Lang::{Ja, Ne, Vi};

    struct Fake { wrote: [Option<(&'static str, f64)>; 3], runs: [AtomicUsize; 3], together: Option<Barrier> }
    impl Models for Fake {
        fn hear(&self, l: Lang, _: &[f32]) -> Option<Heard> {
            self.runs[l as usize].fetch_add(1, SeqCst);
            if let Some(b) = &self.together { b.wait(); }
            self.wrote[l as usize].map(|(t, score)| Heard { text: t.into(), score, ..Default::default() })
        }
    }
    struct Plain;
    impl Rules for Plain {
        fn speaks_only(&self, _: Lang) -> bool { false }
        fn voiced(&self, _: &[f32]) -> bool { true }
        fn any_voice(&self, _: &[f32]) -> bool { true }
        fn made_up(&self, _: Lang, _: &str) -> bool { false }
    }

    fn fake(wrote: [Option<(&'static str, f64)>; 3], together: bool) -> Fake { Fake { wrote, runs: Default::default(), together: together.then(|| Barrier::new(2)) } }

    fn part(langs: [Lang; 2]) -> Part {
        Part {
            langs, audio_ms: 2000, speech_reads: 12, usable: [true; 3], first: [true; 3], guard: true, ahead: false, heard: [None, None, None],
            nepali_start: None, only: [None; 3], voiced: None, any_voice: None, made_up: [None; 3], loud: None,
        }
    }

    fn runs(f: &Fake) -> [usize; 3] { std::array::from_fn(|i| f.runs[i].load(SeqCst)) }

    #[test]
    fn beside_gives_the_same_answer() {
        let audio = vec![0.1f32; 32_000];
        let texts = [None, Some(("", 0.0)), Some(("おはようございます。", -0.05)), Some(("आज खाना खानुभयो", -0.4)), Some(("bác đau ở đâu", -0.1))];
        for ja in texts {
            for other in texts {
                for l in [Ne, Vi] {
                    let wrote = [ja, other, other];
                    let (a, b) = (fake(wrote, false), fake(wrote, true));
                    let (mut p, mut q) = (part([Ja, l]), part([Ja, l]));
                    let one = settle(&mut p, &audio, &a, &Plain, None, &|| false);
                    // the barrier opens only when both models hear at once
                    let both = settle(&mut q, &audio, &b, &Plain, Some(l), &|| false);
                    assert_eq!(one, both, "{ja:?} {other:?}");
                    assert_eq!(p.heard, q.heard);
                    assert!(runs(&a)[l as usize] <= 1 && runs(&b)[l as usize] == 1);
                }
            }
        }
    }

    #[test]
    fn a_stopped_part_is_dropped() {
        let f = fake([Some(("おか", -0.5)); 3], false);
        let asked = AtomicUsize::new(0);
        assert_eq!(settle(&mut part([Ja, Ne]), &[0.1; 1600], &f, &Plain, None, &|| asked.fetch_add(1, SeqCst) >= 2), None);
        assert_eq!(runs(&f)[1], 0);
    }
}
