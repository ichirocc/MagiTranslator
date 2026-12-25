//! The words the user added (UserGlossary, with their readings), written the user's way whenever they are said: 斉藤 for
//! 斎藤, カロナール for 軽ナール. Found as the care terms are (sound_repair.rs): what the model believed in and the
//! distance in sound have to agree. The care terms were chosen and measured one by one, these are not, so a word that
//! is easily a piece of something else has to show more:
//!  - a short word in kanji, mostly a person's name (伊東 in ～したいと, 河合 in かわいい): a title follows it (さん, 様), or
//!    it has the very sound of what was written, and that is neither hiragana alone nor an everyday word;
//!  - any other word: as a care term.

use crate::sound_repair::{Fix, SoundTerms, CUE, LAMBDA, SAME, STRONG, THETA, VERY_NEAR};

const TITLES: [&str; 8] = ["さん", "さま", "様", "氏", "先生", "ちゃん", "くん", "君"];
/// characters and sounds of a word in kanji, at most, to be taken for a name
const NAME: usize = 3;
const NAME_SOUNDS: usize = 8;
/// readings in names that the dictionary of characters does not have (渡辺)
const IN_NAMES: [(char, &str); 3] = [('辺', "なべ"), ('邊', "なべ"), ('邉', "なべ")];

pub struct MyWords(SoundTerms);

fn is_kanji(c: char) -> bool { ('\u{4e00}'..='\u{9fff}').contains(&c) || c == '々' }
fn is_hiragana(c: char) -> bool { ('ぁ'..='ゖ').contains(&c) || c == 'ー' }

/// the characters from hiragana to katakana, or back
fn kana(s: &str, katakana: bool) -> String {
    s.chars().map(|c| match c {
        'ぁ'..='ゖ' if katakana => char::from_u32(c as u32 + 0x60).unwrap_or(c),
        'ァ'..='ヶ' if !katakana => char::from_u32(c as u32 - 0x60).unwrap_or(c),
        _ => c,
    }).collect()
}

impl MyWords {
    /// `rows`: a word and its reading in kana a line, separated by a tab; others are left out. `guard`: SoundTerms::new
    pub fn new(rows: &str, guard: &str, vocab: &[String]) -> MyWords {
        // a name may have a character the model lacks: its reading is looked for as well
        let lines: String = rows.lines().filter_map(|l| l.split_once('\t')).filter(|(w, r)| !w.is_empty() && !r.is_empty() && !w.contains('|'))
            .map(|(w, r)| format!("{w}\t{}\t{w}|{}|{}\t0\n", kana(r, true), kana(r, false), kana(r, true))).collect();
        let mut terms = SoundTerms::new(&lines, guard, "", vocab);
        terms.mixed = true;
        for (c, r) in IN_NAMES { terms.also_read(c, r); }
        MyWords(terms)
    }

    pub fn len(&self) -> usize { self.0.len() }
    pub fn is_empty(&self) -> bool { self.0.is_empty() }
    pub fn words(&self) -> impl Iterator<Item = &str> { self.0.terms.iter().map(|t| t.word.as_str()) }

    /// puts the words right in the written characters (SoundTerms::characters); returns what was changed. `keep`: words
    /// left as they are when written
    pub fn repair<'a>(&'a self, lp: &[f32], nv: usize, len: usize, text: &mut Vec<(char, usize)>, keep: impl Iterator<Item = &'a str>) -> Vec<Fix> {
        let mut found = vec![];
        for c in self.0.candidates(lp, nv, len, text, |_| THETA - CUE - SAME, None) {
            let word = &self.0.terms[c.term];
            let (piece, after): (Vec<char>, String) = (text[c.from..c.to].iter().map(|x| x.0).collect(), text[c.to..].iter().take(3).map(|x| x.0).collect());
            let titled = TITLES.iter().any(|t| after.starts_with(t));
            let everyday = self.0.everyday(text, c.from, c.to);
            let name = word.word.chars().all(is_kanji) && word.word.chars().count() <= NAME && word.sound.len() <= NAME_SOUNDS;
            let near = c.distance <= VERY_NEAR;
            let score = c.gap - LAMBDA * c.distance;
            let (allowed, more) = if name && titled { (true, CUE) }
                else if name { (near && !everyday && !piece.iter().all(|&c| is_hiragana(c)), 0.0) }
                else { (score >= STRONG || !everyday, 0.0) };
            let total = score + more + if near && !everyday { SAME } else { 0.0 };
            if allowed && total >= THETA { found.push(self.0.found(text, total, &c, false)); }
        }
        let done = self.0.chosen(text, found, keep);
        for (a, z, f) in done.iter().rev() {
            let (first, last, n) = (text[*a].1, text[*z - 1].1, f.to.chars().count());
            let word: Vec<(char, usize)> = f.to.chars().enumerate().map(|(i, c)| (c, first + (last - first) * i / n.max(2).saturating_sub(1))).collect();
            text.splice(*a..*z, word);
        }
        done.into_iter().map(|d| d.2).collect()
    }
}
