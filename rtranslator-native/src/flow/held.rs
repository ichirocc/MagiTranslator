//! A Japanese part that stops in the middle of a sentence waits for the next part of its recording: HeldPart.java in Rust
//! (docs/flow_design.md, F5). A pure state machine: the caller gives the time (ms) and does what comes back.
//!
//! Texts are UTF-16 units, so that every length and place is the one Java counts.

use super::cut_denial;
use magi_text::check::jregex::space;

/// a held part is translated on its own after this long without speech
pub const MAX_MS: i64 = 2000;
/// ... and this long after it was held, whoever speaks
pub const CAP_MS: i64 = 15000;
/// how often a held part looks whether the part being recognised after it has been answered
pub const LOOK_MS: i64 = 200;
/// the longer wait while a sound as loud as a voice goes on that the recorder's detector takes for none
pub const MORE_MS: i64 = 1000;
/// a longer part is no clipped phrase
const MAX_CHARS: usize = 60;
/// a part cut at the cap that already holds an earlier one is held again only up to this length
const CAP_JOINED_MAX_CHARS: usize = 60;
const CAP_ONE_SENTENCE_NOW_CHARS: usize = 20;
/// a held text of fewer characters is joined even when the next part begins with it
const SAID_AGAIN_MIN_CHARS: usize = 3;
const OVERLAP_MIN_CHARS: usize = 3;
const OVERLAP_MAX_CHARS: usize = 10;
const OVERLAP_END_SLACK: usize = 2;

type Text = Vec<u16>;

pub fn utf16(s: &str) -> Text { s.encode_utf16().collect() }
pub fn string(t: &[u16]) -> String { String::from_utf16_lossy(t) }

fn is(c: u16, list: &str) -> bool { list.encode_utf16().any(|l| l == c) }
fn white(c: u16) -> bool { char::from_u32(c as u32).is_some_and(space) }

/// Java's trim()
fn trim(t: &[u16]) -> &[u16] {
    let from = t.iter().position(|&c| c > 32).unwrap_or(t.len());
    let to = t.iter().rposition(|&c| c > 32).map_or(from, |i| i + 1);
    &t[from..to]
}

fn without_end(t: &[u16], off: impl Fn(u16) -> bool) -> &[u16] {
    &t[..t.iter().rposition(|&c| !off(c)).map_or(0, |i| i + 1)]
}

fn any(list: &[&str], test: impl Fn(&[u16]) -> bool) -> bool { list.iter().any(|w| test(&utf16(w))) }

/// nothing but bracketed tags
pub fn is_meta(t: &[u16]) -> bool {
    let mut i = t.iter().take_while(|&&c| white(c)).count();
    if i == t.len() { return false; }
    while i < t.len() {
        if !is(t[i], "[(（") { return false; }
        let Some(close) = t[i + 1..].iter().position(|&c| is(c, "])）")) else { return false };
        i += close + 2;
        while i < t.len() && (white(t[i]) || is(t[i], "。、.,])）")) { i += 1; }
    }
    true
}

const CASE: &[&str] = &["を", "に", "が", "で", "と", "へ", "まで", "けど", "ので", "のに", "ながら", "ように", "ための", "という"];
const GOES_ON_AFTER: &[&str] = &[
    "を", "に", "が", "は", "で", "と", "へ", "から", "まで", "より", "の", "も", "や", "て", "って", "けど", "けれど", "けれども", "ので", "のに", "たら", "なら",
    "ながら", "ように", "ための", "ため", "という", "必要な", "大切な", "大事な", "きれいな", "簡単な", "安全な", "色々な", "いろいろな", "様々な", "さまざまな", "、", ",",
];

/// a full stop the recogniser put after a case particle: the text without it
fn cut_period(t: &[u16]) -> Option<&[u16]> {
    let (&last, before) = without_end(t, white).split_last()?;
    (is(last, "。．.") && any(CASE, |w| before.ends_with(w))).then_some(before)
}

/// the part stops in the middle of a sentence
pub fn continues(text: &[u16]) -> bool {
    let t = trim(text);
    let end = without_end(t, white);
    cut_period(t).is_some() || end.last().is_some_and(|&c| !is(c, "。．.？?！!」』")) && any(GOES_ON_AFTER, |w| end.ends_with(w))
}

/// `whole`: the text is a sentence said to its end
fn whole(t: &[u16]) -> bool { magi_text::sentences::over(&string(t), "ja") }

/// (earlier sentences, last sentence) of a part cut at the cap
fn cap_split(text: &[u16]) -> Option<(&[u16], &[u16])> {
    let mut t = trim(text);
    while let Some((&c, before)) = t.split_last() {
        if !is(c, "。．") { break; }
        t = trim(before);
    }
    let i = t.iter().rposition(|&c| is(c, "。．？！?!")).map_or(0, |i| i + 1);
    let last = trim(&t[i..]);
    (!last.is_empty()).then(|| (trim(&t[..i]), last))
}

/// what of a part cut at the cap goes now, and what waits; None: all of it goes now
fn cap_hold(text: &[u16], again: bool, whole_now: bool) -> Option<(&[u16], &[u16])> {
    let (earlier, last) = cap_split(text)?;
    if whole_now && (whole(last) || earlier.is_empty() && last.len() >= CAP_ONE_SENTENCE_NOW_CHARS) { return None; }
    if again && earlier.is_empty() && last.len() > CAP_JOINED_MAX_CHARS { return None; }
    Some((earlier, last))
}

/// the start of a part that goes on with the sentence before it
fn goes_on(n: &[u16]) -> bool {
    const ALONE: &[&str] = &["よ", "ね", "けど", "けれど", "ござ", "でし", "です", "っけ", "もん", "もの", "から", "ので", "って", "わ", "ー", "ぞ", "らね", "、", ",", "，"];
    const BEFORE: &[(&str, &str)] = &[("が", "、,ね"), ("か", "ねなー"), ("し", "、,ね"), ("な", "ー、"), ("さ", "、ー"), ("う", "にながで"), ("ら", "、,"), ("と", "思言か")];
    any(ALONE, |w| n.starts_with(w)) || n.len() > 1 && BEFORE.iter().any(|(a, b)| is(n[0], a) && is(n[1], b))
}

/// a held text and the next part, one text
fn join(held: &[u16], next: &[u16]) -> Text {
    let n = trim(next);
    let h = without_end(trim(held), |c| is(c, "。．.！？!?、,，"));
    if h.len() >= SAID_AGAIN_MIN_CHARS && n.starts_with(h) { return next.to_vec(); }
    let stop = !n.is_empty() && !goes_on(n) && whole(held);
    let mut all = held.to_vec();
    if stop { all.extend(utf16("。")); }
    all.extend(next);
    all
}

/// the next part without the words of the one before that its lead-in heard again
fn drop_overlap(prev: &[u16], next: &[u16]) -> Text {
    let mark = |c| is(c, "。．.、，,！!？?") || white(c);
    let (p, n) = (without_end(trim(prev), mark), trim(next));
    if p.is_empty() || n.is_empty() { return next.to_vec(); }
    let tail = &p[p.len().saturating_sub(OVERLAP_MAX_CHARS + OVERLAP_END_SLACK)..];
    for k in (OVERLAP_MIN_CHARS..=OVERLAP_MAX_CHARS.min(n.len())).rev() {
        if (0xD800..0xDC00).contains(&n[k - 1]) || n[..k].iter().any(|&c| mark(c)) { continue; }   //not through the middle of a character
        let Some(at) = tail.windows(k).rposition(|w| w == &n[..k]) else { continue };
        if at + k + OVERLAP_END_SLACK < tail.len() { continue; }
        let rest = &n[k + n[k..].iter().take_while(|&&c| is(c, "。．.、，,") || white(c)).count()..];
        return if rest.is_empty() { next } else { rest }.to_vec();
    }
    next.to_vec()
}

/// a particle or a sentence ending alone says nothing
fn says_nothing(text: &[u16]) -> bool {
    const LIST: &[&str] = &["です", "ます", "でした", "ました", "ございます", "の", "が", "を", "に", "へ", "と", "で", "は", "や", "から", "まで", "より"];
    let t = trim(text);
    let t = match t.split_last() { Some((&c, before)) if is(c, "。．.、") => before, _ => t };
    any(LIST, |w| t == w)
}

/// A language of the conversation: the caller's number for it, and whether it is Japanese.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Lang { pub id: i32, pub ja: bool }

#[derive(Clone, Debug, PartialEq)]
pub struct Held { pub text: Text, pub lang: Lang, pub recording: i32, pub since: i64, for_part: bool, more_end: Option<i64> }

/// A part that was recognised, and how things are now.
#[derive(Clone, Debug)]
pub struct Heard {
    pub text: Text,
    pub lang: Lang,
    /// the recording's id; minus the id for a part cut off while it goes on
    pub recording: i32,
    /// cut at the length cap
    pub cap_cut: bool,
    /// begins with speech the part before it held too
    pub lead_spoken: bool,
    /// this recording is still going on: a later part can come
    pub goes_on: bool,
    /// settings capPartJoin and capWholeNow
    pub cap_join: bool,
    pub whole_now: bool,
}

/// What becomes of a text.
#[derive(Clone, Debug, PartialEq)]
pub enum End {
    Translate(Text),
    /// it waits (nothing is translated now)
    Wait,
    /// a sentence ending or a particle alone: dropped
    Nothing(Text),
    /// its language is no longer one of the two: dropped
    OtherLanguage(Text),
}

#[derive(Clone, Debug, PartialEq)]
pub struct Out {
    /// the part held before went on its own first
    pub before: Option<(End, Lang)>,
    pub end: End,
    /// something of this part is held now (its earlier sentences may still be in `end`)
    pub held: bool,
    /// characters of its lead-in heard twice
    pub dropped: usize,
    /// the sentence translated before that says the opposite of what was said; `end` has it right
    pub wrong: Option<Text>,
}

#[derive(Clone, Debug, Default)]
pub struct Holder {
    held: Option<Held>,
    last: Option<(Text, Lang, i32)>,
    speaking: bool,
    speech_ended: i64,
}

impl Holder {
    pub fn held(&self) -> Option<&Held> { self.held.as_ref() }

    /// `selected`: the two languages of the conversation
    pub fn heard(&mut self, h: Heard, selected: [i32; 2], now: i64) -> Out {
        let (mut text, lang, rec) = (h.text, h.lang, h.recording.wrapping_abs());
        let (mut dropped, mut wrong, mut put_right) = (0, None, None);
        if !is_meta(&text) {
            let whole_text = text.clone();
            if let Some((prev, _, _)) = self.last.as_ref().filter(|(_, l, r)| h.lead_spoken && *r == rec && l.id == lang.id) {
                let waits = self.held.as_ref().filter(|w| w.recording == rec && w.lang.id == lang.id);
                let said = waits.map_or(&prev[cut_denial::last_sentence(prev)..], |w| &w.text);
                if let Some((end, from)) = lang.ja.then(|| cut_denial::at(said, &text)).flatten() {
                    let one = [&said[..end], &text[from..]].concat();
                    if waits.is_some() { put_right = Some(one.clone()); } else { wrong = Some(said.to_vec()); }
                    text = one;
                } else {
                    let rest = drop_overlap(prev, &text);
                    dropped = text.len() - rest.len();
                    text = rest;
                }
            }
            self.last = Some((whole_text, lang, rec));
        }
        let (mut before, mut joined_since, mut noise) = (None, None, false);
        let joined = match &self.held {
            Some(w) if w.recording == rec && w.lang.id == lang.id => {
                joined_since = Some(w.since);
                noise = is_meta(&text);
                let j = if let Some(one) = put_right { one } else if noise { w.text.clone() } else if lang.ja { join(&w.text, &text) } else { [&w.text[..], &text].concat() };
                self.held = None;
                j
            }
            _ => { before = self.flush(selected); text }
        };
        if lang.ja && says_nothing(&joined) { return Out { before, end: End::Nothing(joined), held: false, dropped, wrong }; }
        let may_wait = h.recording < 0 && h.goes_on && lang.ja && !is_meta(&joined);
        let hold = |text: &[u16], since| Some(Held { text: text.to_vec(), lang, recording: rec, since, for_part: false, more_end: None });
        let mut goes = None;
        if let Some((earlier, last)) = (h.cap_cut && h.cap_join && may_wait).then(|| cap_hold(&joined, joined_since.is_some(), h.whole_now)).flatten() {
            self.held = hold(last, if earlier.is_empty() { joined_since.unwrap_or(now) } else { now });
            if earlier.is_empty() { return Out { before, end: End::Wait, held: true, dropped, wrong }; }
            goes = Some(earlier.to_vec());
        }
        //a text that already waited once is not held again; a noise between is no second hold
        if goes.is_none() && (joined_since.is_none() || noise) && may_wait && joined.len() <= MAX_CHARS && continues(&joined) {
            let t = trim(&joined);
            self.held = hold(cut_period(t).unwrap_or(&joined), if noise { joined_since.unwrap_or(now) } else { now });
            return Out { before, end: End::Wait, held: true, dropped, wrong };
        }
        let end = if selected.contains(&lang.id) { End::Translate(goes.clone().unwrap_or(joined)) } else { End::OtherLanguage(joined) };
        Out { before, end, held: goes.is_some(), dropped, wrong }
    }

    /// speech of the next part began or ended
    pub fn voice(&mut self, on: bool, now: i64) {
        self.speaking = on;
        if !on { self.speech_ended = now; }
    }

    /// when the held part goes on its own; None: nothing is held
    pub fn at(&self, now: i64) -> Option<i64> {
        let cap = self.held.as_ref()?.since + CAP_MS;
        Some(if self.speaking { cap } else { now.max(self.speech_ended + MAX_MS).min(cap) })
    }

    /// The wait ran out: Err(when to look again) while a later part of the recording is recognised (`coming`), and once more
    /// after its answer, which is about to be joined; or for MORE_MS at most while a voice may be missed (`missing`).
    pub fn due(&mut self, coming: bool, missing: bool, selected: [i32; 2], now: i64) -> Result<Option<(End, Lang)>, i64> {
        if let Some(h) = &mut self.held {
            let cap = h.since + CAP_MS;
            if (coming || h.for_part) && now < cap {
                h.for_part = coming;
                return Err(cap.min(now + LOOK_MS));
            }
            if missing && now < cap && h.more_end.is_none_or(|end| now < end) {
                let end = *h.more_end.get_or_insert(now + MORE_MS);
                return Err(cap.min(end).min(now + LOOK_MS));
            }
        }
        Ok(self.flush(selected))
    }

    /// the held part goes on its own now
    pub fn flush(&mut self, selected: [i32; 2]) -> Option<(End, Lang)> {
        let Held { text, lang, .. } = self.held.take()?;
        let end = if !selected.contains(&lang.id) { End::OtherLanguage(text) } else if lang.ja && says_nothing(&text) { End::Nothing(text) } else { End::Translate(text) };
        Some((end, lang))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    const JA: Lang = Lang { id: 0, ja: true };

    fn part(text: &str, recording: i32) -> Heard {
        Heard { text: utf16(text), lang: JA, recording, cap_cut: false, lead_spoken: false, goes_on: true, cap_join: true, whole_now: true }
    }
    fn go(text: &str) -> End { End::Translate(utf16(text)) }

    #[test]
    fn a_clipped_part_goes_with_the_next_one() {
        let mut h = Holder::default();
        assert_eq!(h.heard(part("窓を三人で。", -1), [0, 1], 10).end, End::Wait);
        assert_eq!(string(&h.held().unwrap().text), "窓を三人で");
        assert_eq!(h.heard(part("開けます。", 1), [0, 1], 900).end, go("窓を三人で開けます。"));
        assert!(h.at(900).is_none());
    }

    #[test]
    fn it_waits_for_speech_and_for_the_part_being_recognised() {
        let mut h = Holder::default();
        h.voice(false, 0);
        h.heard(part("窓を", -1), [0, 1], 500);
        assert_eq!(h.at(500), Some(2000));
        h.voice(true, 600);
        assert_eq!(h.at(600), Some(500 + CAP_MS));
        h.voice(false, 3000);
        assert_eq!(h.at(3000), Some(5000));
        assert_eq!(h.due(true, false, [0, 1], 5000), Err(5200));
        assert_eq!(h.due(false, false, [0, 1], 5200), Err(5400));
        assert_eq!(h.due(false, false, [0, 1], 5400), Ok(Some((go("窓を"), JA))));
        assert_eq!(h.due(true, false, [0, 1], 5600), Ok(None));
        h.heard(part("窓を", -1), [0, 1], 6000);
        assert!(h.due(true, false, [0, 1], 6000 + CAP_MS).is_ok());
    }

    #[test]
    fn it_waits_a_second_more_for_a_voice_that_may_be_missed() {
        let mut h = Holder::default();
        h.voice(false, 0);
        h.heard(part("窓を", -1), [0, 1], 500);
        let mut now = 2000;
        while let Err(look) = h.due(false, true, [0, 1], now) { now = look; }
        assert_eq!(now, 3000);
        h.heard(part("窓を", -1), [0, 1], 4000);
        assert_eq!(h.due(false, true, [0, 1], 6000), Err(6200));
        assert!(h.due(false, false, [0, 1], 6200).is_ok());
    }

    #[test]
    fn another_recording_or_language_lets_it_go_first() {
        let mut h = Holder::default();
        h.heard(part("窓を", -1), [0, 1], 0);
        let o = h.heard(part("こんにちは", 2), [0, 1], 9);
        assert_eq!((o.before, o.end), (Some((go("窓を"), JA)), go("こんにちは")));
        h.heard(part("窓を", -3), [0, 1], 10);
        assert_eq!(h.flush([1, 2]).unwrap().0, End::OtherLanguage(utf16("窓を")));
    }

    #[test]
    fn a_part_cut_at_the_cap_keeps_its_last_sentence() {
        let mut h = Holder::default();
        let cap = |t| Heard { cap_cut: true, ..part(t, -1) };
        let o = h.heard(cap("雨です。明日の朝ご飯。"), [0, 1], 5);
        assert_eq!((o.end, o.held), (go("雨です。"), true));
        assert_eq!(string(&h.held().unwrap().text), "明日の朝ご飯");
    }

    #[test]
    fn words_heard_twice_are_dropped() {
        let mut h = Holder::default();
        h.heard(part("今日は公園の中村さんめん", -1), [0, 1], 0);
        let o = h.heard(Heard { lead_spoken: true, ..part("村さんですよろしく", 1) }, [0, 1], 9);
assert_eq!((o.end, o.dropped), (go("ですよろしく"), 3));
    }
}
