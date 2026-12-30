//! Which language a two-language part is in, and which model hears it next: Recognizer.java's hearTwo in Rust (docs/flow_design.md, F4).
//!
//! [`two`] is a pure function of what is known of the part so far. It answers, or names the one fact it needs next (a model
//! hears the part, a rule is asked); the caller finds that out and asks again. So nothing is heard that the answer does not
//! need, the same facts always give the same answer, and a part stopped meanwhile is dropped between two questions.

use std::cell::Cell;
use std::collections::HashSet;
use std::sync::LazyLock;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Lang { Ja, Ne, Vi }
use Lang::{Ja, Ne, Vi};

/// What one model wrote for the part.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Heard {
    pub text: String,
    pub score: f64,
    /// Japanese model: the noise reducer found no voice; the sound is Vietnamese whatever the text says
    pub no_voice: bool,
    pub sounds_vietnamese: bool,
}

/// A fact found out only when it is needed.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Need {
    Hear(Lang),
    /// the Nepali model hears only this much of the start (ms): whether it writes anything
    NepaliStart(i64),
    /// the person has spoken only this language in the conversation
    SpeaksOnly(Lang),
    /// a frame of the part is voiced (Voicing)
    Voiced,
    /// a voice detector finds a voice
    AnyVoice,
    /// the text of this model is one that models make up
    MadeUp(Lang),
    /// seconds of the part that are loud ([`loud_seconds`])
    Loud,
}

impl Need {
    pub fn bit(self) -> u32 {
        1 << match self {
            Need::Hear(l) => l as u32,
            Need::NepaliStart(_) => 3,
            Need::SpeaksOnly(l) => 4 + l as u32,
            Need::Voiced => 7,
            Need::AnyVoice => 8,
            Need::MadeUp(l) => 9 + l as u32,
            Need::Loud => 12,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Answer {
    /// the text of this language's model
    Take(Lang),
    /// somebody may have spoken and no text is good enough
    Unheard,
    /// noise
    Nothing,
    /// no model could hear it
    NoModel,
}

/// What is set for the part and what is known of it. `None`: not found out yet.
#[derive(Clone, Debug)]
pub struct Part {
    pub langs: [Lang; 2],
    pub audio_ms: i64,
    /// the recorder's count, below 0: unknown
    pub speech_reads: i32,
    /// the models that can be used, by language
    pub usable: [bool; 3],
    /// the Nepali (Vietnamese) model may take a part by itself (settings parakeetNeFirstDual, vietAsrFirstDual)
    pub first: [bool; 3],
    /// setting dualGuard
    pub guard: bool,
    /// the Japanese model heard it ahead: its text is there already
    pub ahead: bool,
    /// by language: `Some(None)`: the model failed
    pub heard: [Option<Option<Heard>>; 3],
    pub nepali_start: Option<bool>,
    pub only: [Option<bool>; 3],
    pub voiced: Option<bool>,
    pub any_voice: Option<bool>,
    pub made_up: [Option<bool>; 3],
    pub loud: Option<f64>,
}

/// Recognizer / ParakeetJa / ParakeetNe / VietAsr / PhraseSplit constants of the same meaning
const JA_SURE: f64 = -0.3;
const NE_ASK_BELOW: f64 = -0.16;
const NE_TAKE_FROM: f64 = -0.5;
const NE_CLEAR_FROM: f64 = -0.3;
const VI_TAKE_FROM: f64 = -0.3;
const VI_TAKE_OVER_SURE: f64 = -0.2;
const CLEAR_WORDS: usize = 3;
const SHORT_MAX_READS: i32 = 10;
const SHORT_ASK_BELOW: f64 = -0.06;
const SHORT_BEHIND: f64 = 0.25;
const EMPTY_MAX_READS: i32 = 7;
const START_FROM_MS: i64 = 12_000;
const START_MS: i64 = 8_000;
const START_LETTERS: i64 = 3;
const KNOWN_START_FROM_MS: i64 = 5_000;
const KNOWN_START_MS: i64 = 3_000;

/// The answer for the part, or what must be found out first; and the facts it was read from ([`Need::bit`]).
pub fn two(p: &Part) -> (Result<Answer, Need>, u32) {
    let w = Weigh { p, used: Cell::new(0), ne_asked: Cell::new(false), vi_asked: Cell::new(false), ne_early: Cell::new(false) };
    (w.answer(), w.used.get())
}

struct Weigh<'a> {
    p: &'a Part,
    used: Cell<u32>,
    /// the model was asked whether the part is its own; it is not asked twice
    ne_asked: Cell<bool>,
    vi_asked: Cell<bool>,
    /// the Nepali model heard the whole part before the Japanese one
    ne_early: Cell<bool>,
}

type Step<T> = Result<T, Need>;

impl<'a> Weigh<'a> {
    fn know<T>(&self, fact: Option<T>, need: Need) -> Step<T> {
        self.used.set(self.used.get() | need.bit());
        fact.ok_or(need)
    }

    fn heard(&self, l: Lang) -> Step<Option<&'a Heard>> {
        self.know(self.p.heard[l as usize].as_ref(), Need::Hear(l)).map(Option::as_ref)
    }

    fn made_up(&self, l: Lang) -> Step<bool> { self.know(self.p.made_up[l as usize], Need::MadeUp(l)) }

    fn only(&self, l: Lang) -> Step<bool> { self.know(self.p.only[l as usize], Need::SpeaksOnly(l)) }

    fn has(&self, l: Lang) -> bool { self.p.langs.contains(&l) }

    fn answer(&self) -> Step<Answer> {
        if self.has(Ja) && self.p.usable[Ja as usize] {
            if let Some(a) = self.japanese_first()? { return Ok(a); }
        }
        self.weigh_both()
    }

    /// The person has spoken only the other language so far: its model first, and a clear sentence of it is the result.
    fn own_language_first(&self) -> Step<bool> {
        if self.has(Ne) && self.p.first[Ne as usize] && self.only(Ne)? && self.p.usable[Ne as usize] {
            self.ne_early.set(true);
            let clear = self.heard(Ne)?.is_some_and(|h| h.score >= NE_CLEAR_FROM && words(&h.text) >= CLEAR_WORDS);
            return Ok(clear && self.nepali(NE_TAKE_FROM, 0)?);
        }
        if self.has(Vi) && self.p.first[Vi as usize] && self.only(Vi)? && self.p.usable[Vi as usize] {
            let clear = self.heard(Vi)?.is_some_and(|h| vi_clear(h, VI_TAKE_OVER_SURE));
            return Ok(clear && self.vietnamese(false, true)?);
        }
        Ok(false)
    }

    /// Whether the Nepali model takes the part: something written, scored at least `from`. `start` above 0: it hears so
    /// many ms first, and the rest only when it writes something for them.
    fn nepali(&self, from: f64, start: i64) -> Step<bool> {
        if self.ne_asked.get() || !self.has(Ne) || !self.has(Ja) || !self.p.first[Ne as usize] || !self.p.usable[Ne as usize] { return Ok(false); }
        if start > 0 && !self.ne_early.get() && !self.know(self.p.nepali_start, Need::NepaliStart(start))? { return Ok(false); }
        let Some(h) = self.heard(Ne)? else { return Ok(false) };
        self.ne_asked.set(true);
        Ok(!h.text.is_empty() && h.score >= from)
    }

    /// Whether VietASR takes the part. `sounds`: the sound is Vietnamese though Japanese was written; `sure`: that Japanese is sure.
    fn vietnamese(&self, sounds: bool, sure: bool) -> Step<bool> {
        if self.vi_asked.get() || !self.has(Vi) || !self.has(Ja) || !self.p.first[Vi as usize] || !self.p.usable[Vi as usize] { return Ok(false); }
        let Some(h) = self.heard(Vi)? else { return Ok(false) };
        self.vi_asked.set(true);
        if h.text.is_empty() { return Ok(false); }
        let enough = if sure { vi_clear(h, VI_TAKE_OVER_SURE) } else { sounds || vi_clear(h, VI_TAKE_FROM) };
        Ok(enough && !self.made_up(Vi)?)
    }

    fn nothing_from(&self, l: Lang, asked: &Cell<bool>) -> bool {
        asked.get() && matches!(&self.p.heard[l as usize], Some(Some(h)) if h.text.is_empty())
    }

    /// The Japanese model first; the other language's when it is not sure, or could be wrong. None: both texts are weighed.
    fn japanese_first(&self) -> Step<Option<Answer>> {
        let p = self.p;
        if !p.ahead && self.own_language_first()? { return Ok(Some(Answer::Take(if self.ne_asked.get() { Ne } else { Vi }))); }
        let Some(h) = self.heard(Ja)? else { return Ok(None) };
        let text = h.text.as_str();
        let sure = !text.is_empty() && h.score >= JA_SURE && japanese_script(text) && !is_noise(text, h.score) && !(p.guard && sparse(text, p.audio_ms));
        let sounds = self.has(Vi) && !text.is_empty() && h.sounds_vietnamese;
        if h.no_voice && !self.know(p.voiced, Need::Voiced)? { return Ok(Some(Answer::Nothing)); }
        let ask = h.score < NE_ASK_BELOW;
        let mut start = if sure && p.audio_ms >= START_FROM_MS && letters(text) as i64 * 1000 >= START_LETTERS * p.audio_ms { START_MS } else { 0 };
        if sure && !self.has(Vi) && ask && p.audio_ms >= KNOWN_START_FROM_MS && self.only(Ja)? { start = KNOWN_START_MS; }
        if (!sure || ask) && self.nepali(NE_TAKE_FROM, start)? { return Ok(Some(Answer::Take(Ne))); }
        // a short Nepali word is sometimes written as a Japanese one, rather sure of it
        let short = (0..=SHORT_MAX_READS).contains(&p.speech_reads) && h.score < SHORT_ASK_BELOW;
        if sure && short && self.nepali(h.score - SHORT_BEHIND, 0)? { return Ok(Some(Answer::Take(Ne))); }
        if (!sure || sounds) && self.vietnamese(sounds, sure)? { return Ok(Some(Answer::Take(Vi))); }
        let neither = self.nothing_from(Ne, &self.ne_asked) || self.nothing_from(Vi, &self.vi_asked);
        if text.is_empty() && (neither || (0..=EMPTY_MAX_READS).contains(&p.speech_reads)) { return Ok(Some(Answer::Unheard)); }
        Ok(sure.then_some(Answer::Take(Ja)))
    }

    /// No model took it at once: the texts are weighed by TwoLanguageRule. A model that has not heard the part hears it now.
    fn weigh_both(&self) -> Step<Answer> {
        let [one, two] = self.p.langs;
        let (a, b) = (self.heard_if_usable(one)?, self.heard_if_usable(two)?);
        if a.is_none() && b.is_none() { return Ok(Answer::NoModel); }
        let (ta, tb) = (self.good(one, a, b)?, self.good(two, b, a)?);
        let score = |h: Option<&Heard>| h.map_or(0.0, |h| h.score);
        let loud = self.know(self.p.loud, Need::Loud)?;
        let Some(l) = pick((one, ta, score(a)), (two, tb, score(b)), loud) else { return Ok(Answer::Unheard) };
        Ok(if self.know(self.p.any_voice, Need::AnyVoice)? { Answer::Take(l) } else { Answer::Unheard })
    }

    fn heard_if_usable(&self, l: Lang) -> Step<Option<&'a Heard>> { if self.p.usable[l as usize] { self.heard(l) } else { Ok(None) } }

    /// the text, or nothing when it cannot be speech of the language
    fn good(&self, l: Lang, h: Option<&'a Heard>, other: Option<&Heard>) -> Step<&'a str> {
        let Some(h) = h.filter(|h| !h.text.is_empty()) else { return Ok("") };
        let guard = self.p.guard;
        let bad = l == Ja
            && (!japanese_script(&h.text) || is_noise(&h.text, h.score)
                || guard && sparse(&h.text, self.p.audio_ms) && other.is_some_and(|o| !o.text.is_empty())
                || guard && short_unsure(&h.text, h.score));
        Ok(if bad || self.made_up(l)? { "" } else { &h.text })
    }
}

// ---- TwoLanguageRule ----

/// the language whose text counts and scores more; None: neither
fn pick(a: (Lang, &str, f64), b: (Lang, &str, f64), loud: f64) -> Option<Lang> {
    let lead = |l| if l == Ne { 0.2 } else { 0.0 };
    match (counts(a, loud), counts(b, loud)) {
        (false, false) => None,
        (true, false) => Some(a.0),
        (false, true) => Some(b.0),
        _ => {
            let (x, y) = (a.2 + lead(a.0), b.2 + lead(b.0));
            Some(if x == y { if b.0 == Ja { b.0 } else { a.0 } } else if x > y { a.0 } else { b.0 })
        }
    }
}

fn counts((l, text, score): (Lang, &str, f64), loud: f64) -> bool {
    let t = java_trim(text);
    if t.is_empty() { return false; }
    let seconds = (loud - 1.5).max(0.5);
    let units = t.encode_utf16().count() as f64;
    match l {
        Ja => units >= 1.5 * seconds && score >= -1.2,
        Ne => units >= 4.0 * seconds && score >= -0.8,
        Vi => words(t) as f64 >= 1.2 * seconds && score >= -0.6 && (words(t) >= 3 || score >= -0.3),
    }
}

/// the seconds of 16 kHz sound at least a tenth as loud as its loudest 20 ms
pub fn loud_seconds(pcm: &[f32]) -> f64 {
    let level: Vec<f64> = pcm.chunks_exact(320).map(|f| (f.iter().map(|x| (x * x) as f64).sum::<f64>() / 320.0).sqrt()).collect();
    let line = (0.1 * level.iter().copied().fold(0.0, f64::max)).max(0.002);
    level.iter().filter(|&&l| l > line).count() as f64 * 0.02
}

fn short_unsure(text: &str, score: f64) -> bool { score < -0.6 && (1..7).contains(&letters(text)) }

// ---- text ----

fn vi_clear(h: &Heard, from: f64) -> bool { h.score >= from && h.text.trim_end_matches(' ').split(' ').count() >= CLEAR_WORDS }

/// String.trim
fn java_trim(s: &str) -> &str { s.trim_matches(|c| c <= ' ') }

fn words(s: &str) -> usize { java_trim(s).split_whitespace().count() }

/// fewer than one letter for every 2 s of a part of 4 s or more
fn sparse(text: &str, audio_ms: i64) -> bool { audio_ms >= 4000 && (letters(text) as i64) * 2000 < audio_ms }

fn letters(s: &str) -> usize { s.chars().filter(|&c| letter_or_digit(c)).count() }

/// Character.isLetterOrDigit for the scripts the models write (Latin, Japanese, Devanagari): `is_alphabetic` counts
/// vowel signs, circled letters and Roman numerals too
fn letter_or_digit(c: char) -> bool {
    match c {
        '\u{900}'..='\u{903}' | '\u{93A}'..='\u{93C}' | '\u{93E}'..='\u{94F}' | '\u{955}'..='\u{957}' | '\u{962}'..='\u{963}' => false,
        '\u{966}'..='\u{96F}' | '\u{FF10}'..='\u{FF19}' => true,
        '\u{2160}'..='\u{2182}' | '\u{2185}'..='\u{2188}' | '\u{24B6}'..='\u{24E9}' | '\u{3007}' | '\u{3021}'..='\u{3029}' | '\u{3038}'..='\u{303A}' => false,
        _ => c.is_ascii_digit() || c.is_alphabetic(),
    }
}

/// kana or a kanji (Character.UnicodeScript; the long-vowel mark alone is of no script)
fn japanese_script(s: &str) -> bool {
    s.chars().any(|c| matches!(c as u32,
        0x2E80..=0x2E99 | 0x2E9B..=0x2EF3 | 0x2F00..=0x2FD5 | 0x3005 | 0x3007 | 0x3021..=0x3029 | 0x3038..=0x303B | 0x3041..=0x3096
        | 0x309D..=0x309F | 0x30A1..=0x30FA | 0x30FD..=0x30FF | 0x31F0..=0x31FF | 0x32D0..=0x32FE | 0x3300..=0x3357 | 0x3400..=0x4DBF
        | 0x4E00..=0x9FFF | 0xF900..=0xFA6D | 0xFA70..=0xFAD9 | 0xFF66..=0xFF6F | 0xFF71..=0xFF9D | 0x20000..=0x323AF))
}

static SHORT_REPLIES: LazyLock<HashSet<&str>> = LazyLock::new(|| {
    include_str!("../../../app/src/main/resources/jane/short_replies.txt").lines().map(java_trim).filter(|l| !l.is_empty() && !l.starts_with('#')).collect()
});

/// a sound tag or no letter at all, or a very short text scored low that is no common reply
pub fn is_noise(text: &str, score: f64) -> bool {
    let raw = java_trim(text);
    let without;
    let mut text = text;
    let mut raw = raw;
    if raw.starts_with(['[', '(', '（', '【', '♪', '♫']) || raw.starts_with("<|") {
        if raw.starts_with(['♪', '♫']) || raw.starts_with("<|") { return true; }
        without = without_tags(raw);
        raw = java_trim(&without);
        if raw.is_empty() { return true; }
        text = raw;
    }
    if !raw.is_empty() && !raw.chars().any(letter_or_digit) { return true; }
    let t: String = text.chars().filter(|&c| !c.is_whitespace() && !matches!(c, '。' | '、' | '．' | '，' | '.' | ',' | '!' | '?' | '！' | '？')).collect();
    let short = (1..=4).contains(&t.encode_utf16().count());
    short && score < -0.8 && !(score >= -1.6 && SHORT_REPLIES.contains(t.as_str()))
}

fn without_tags(s: &str) -> String {
    let mut out = String::new();
    let mut rest = s;
    while let Some(c) = rest.chars().next() {
        let end = match c {
            '♪' | '♫' => Some(c.len_utf8()),
            '[' | '(' | '（' | '【' => rest.find([']', ')', '）', '】']).map(|i| i + rest[i..].chars().next().map_or(0, char::len_utf8)),
            '<' if rest.starts_with("<|") => rest[2..].find('|').filter(|i| rest[2 + i..].starts_with("|>")).map(|i| i + 4),
            _ => None,
        };
        match end {
            Some(n) => rest = &rest[n..],
            None => { out.push(c); rest = &rest[c.len_utf8()..]; }
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn part(langs: [Lang; 2]) -> Part {
        Part {
            langs, audio_ms: 3000, speech_reads: 20, usable: [true; 3], first: [true; 3], guard: true, ahead: false, heard: [None, None, None],
            nepali_start: None, only: [Some(false); 3], voiced: None, any_voice: Some(true), made_up: [Some(false); 3], loud: Some(2.0),
        }
    }

    fn wrote(text: &str, score: f64) -> Option<Option<Heard>> { Some(Some(Heard { text: text.into(), score, ..Default::default() })) }

    #[test]
    fn sure_japanese_is_heard_once() {
        let mut p = part([Ja, Ne]);
        assert_eq!(two(&p).0, Err(Need::Hear(Ja)));
        p.heard[0] = wrote("今日はよく眠れましたか。", -0.02);
        assert_eq!(two(&p).0, Ok(Answer::Take(Ja)));
    }

    #[test]
    fn the_other_model_is_asked_when_japanese_is_not_sure() {
        let mut p = part([Ne, Ja]);
        p.heard[0] = wrote("アージャ。", -0.6);
        assert_eq!(two(&p).0, Err(Need::Hear(Ne)));
        p.heard[1] = wrote("आज खाना खानुभयो", -0.2);
        assert_eq!(two(&p).0, Ok(Answer::Take(Ne)));
        p.heard[1] = wrote("", 0.0);
        p.heard[0] = wrote("", 0.0);
        assert_eq!(two(&p).0, Ok(Answer::Unheard));
    }

    #[test]
    fn a_long_japanese_part_is_heard_only_at_its_start() {
        let mut p = part([Ja, Ne]);
        p.audio_ms = 15_000;
        p.heard[0] = wrote(&"今日はよく眠れましたか。".repeat(5), -0.2);
        assert_eq!(two(&p).0, Err(Need::NepaliStart(START_MS)));
        p.nepali_start = Some(false);
        assert_eq!(two(&p).0, Ok(Answer::Take(Ja)));
        p.nepali_start = Some(true);
        assert_eq!(two(&p).0, Err(Need::Hear(Ne)));
    }

    #[test]
    fn noise() {
        for (t, s) in [("(拍手)", 0.0), ("♪", 0.0), ("…", 0.0), ("おか", -0.85), ("[音楽](笑)", 0.0)] { assert!(is_noise(t, s), "{t}"); }
        for (t, s) in [("はい。", -1.5), ("（笑）はい、そうです。", 0.0), ("おか", -0.5), ("", -3.0)] { assert!(!is_noise(t, s), "{t}"); }
    }

    #[test]
    fn a_failed_model_ends_in_an_answer() {
        let mut p = part([Ja, Vi]);
        p.heard = [Some(None), Some(None), Some(None)];
        assert_eq!(two(&p).0, Ok(Answer::NoModel));
        p.usable = [false; 3];
        p.heard = [None, None, None];
        assert_eq!(two(&p).0, Ok(Answer::NoModel));
    }
}
