//! A Nepali number said digit by digit: the trained model leaves digits out of it, the model it was trained from does not.
//! Which parts the base model hears too, and whose text is taken (ne_digits.tsv: the examples of the measuring side,
//! ColabMagi asr/ne_digits.py). The texts are the models' own, before any number repair.

/// digits in a row from which the base model is asked: below it, it is wrong more often
const ASK_FROM: usize = 3;

/// how many digits a word stands for; 0: it is no digit
fn digits(word: &str) -> usize {
    let w = word.trim_matches(['।', ',', '.', '?', '!', '-']);
    match w {
        "शून्य" | "सुन्य" | "शुन्य" | "एक" | "दुई" | "तीन" | "तिन" | "चार" | "पाँच" | "पांच" | "छ" | "सात" | "आठ" | "नौ" | "नो" => 1,
        _ if w.chars().all(|c| matches!(c, '0'..='9' | '०'..='९')) => w.chars().count(),
        _ => 0,
    }
}

/// the longest row of digits, and all of them
fn count(text: &str) -> (usize, usize) {
    let (mut row, mut longest, mut all) = (0, 0, 0);
    for n in text.split_whitespace().map(digits) {
        row = if n == 0 { 0 } else { row + n };
        longest = longest.max(row);
        all += n;
    }
    (longest, all)
}

/// whether the base model hears the part too
pub fn ask(text: &str) -> bool { count(text).0 >= ASK_FROM }

/// whether the base model's text takes the place of the whole text
pub fn take(text: &str, base: &str) -> bool { ask(text) && count(base).1 > count(text).1 }

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_examples_of_the_measuring_side() {
        let mut n = 0;
        for line in include_str!("ne_digits.tsv").lines().filter(|l| !l.starts_with('#') && !l.is_empty()) {
            let f: Vec<&str> = line.split('\t').collect();
            assert_eq!(ask(f[0]), f[3] == "はい", "{line}");
            assert_eq!(take(f[0], f[1]), f[4] == "元", "{line}");
            n += 1;
        }
        assert_eq!(n, 11);
    }

    #[test]
    fn nothing_written_is_never_taken() {
        assert!(!take("९८४१", "") && !ask("") && !take("", "९८४१२") && !ask("-"));
    }
}
