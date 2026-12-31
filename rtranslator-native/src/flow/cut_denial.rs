//! A denial cut before its end is written as the opposite; the next part, which begins half a second before the cut, has it:
//! CutDenial.java in Rust, place by place (UTF-16 units).

const HEAD: usize = 12;
const BEFORE: usize = 4;
const ENDING: usize = 7;
const SAID: &[&str] = &["ました", "でした", "ます", "です", "る", "た", "だ", "う", "く", "ぐ", "す", "つ", "ぬ", "ぶ", "む", "い"];
const DENIED: &[&str] = &["ません", "ない", "なかっ", "なく"];
const ROWS: &[&str] = &["かきくけこい", "がぎぐげごい", "さしすせそ", "たちつてとっ", "なにぬねのん", "ばびぶべぼん", "まみむめもん", "らりるれろっ", "わいうえおっ"];

fn is(c: u16, list: &str) -> bool { list.encode_utf16().any(|l| l == c) }
fn starts(t: &[u16], w: &str) -> bool { t.len() >= w.encode_utf16().count() && w.encode_utf16().zip(t).all(|(a, &b)| a == b) }
fn kana(c: u16) -> bool { ('ぁ' as u16..='ゖ' as u16).contains(&c) }
fn word(c: u16) -> bool { ('一' as u16..=0x9FFF).contains(&c) || c == '々' as u16 || ('ァ' as u16..='ー' as u16).contains(&c) }
fn mark(c: u16) -> bool { is(c, "。．.、，,！!？? 　") }
fn stops(c: u16) -> bool { is(c, "。．？！?!") }
fn denial(t: &[u16], from: usize, to: usize) -> Option<usize> { (from..to).find(|&i| DENIED.iter().any(|d| starts(&t[i..], d))) }
fn row(a: u16, b: u16) -> bool { ROWS.iter().any(|r| is(a, r) && is(b, r)) }

/// the start of the last sentence
pub fn last_sentence(t: &[u16]) -> usize {
    let end = t.iter().rposition(|&c| !mark(c)).map_or(0, |i| i + 1);
    t[..end].iter().rposition(|&c| stops(c)).map_or(0, |i| i + 1)
}

/// Where `said` (the last sentence before the cut) ends and `next` goes on, for one sentence with its denial.
pub fn at(said: &[u16], next: &[u16]) -> Option<(usize, usize)> {
    let end = said.iter().rposition(|&c| !mark(c)).map_or(0, |i| i + 1);
    let b = &said[..end];
    let (ending, stem) = SAID.iter().find_map(|s| { let n = s.encode_utf16().count(); (n <= end && starts(&b[end - n..], s)).then(|| (*s, end - n)) })?;
    if denial(b, end.saturating_sub(8), end).is_some() { return None; }
    let n0 = next.iter().take_while(|&&c| mark(c)).count();
    let stop = n0 + next[n0..].iter().take(HEAD).take_while(|&&c| !stops(c)).count();
    let (polite, copula) = (ending.starts_with('ま'), ending.starts_with('で'));
    if polite && starts(&next[n0..], "せん") { return Some((stem + 1, n0)); }
    let no = denial(next, n0, stop)?;
    if no == n0 { return (polite && starts(&next[n0..], "ません")).then_some((stem, n0)); }
    let w = n0 + next[n0..no].iter().rposition(|&c| !kana(c)).map_or(0, |i| i + 1);
    if w == n0 {
        let y = &next[n0..no];
        if copula && (starts(y, "では") || starts(y, "じゃ")) { return Some((stem, n0)); }
        if !b[..stem].ends_with(y) { return None; }
        let going = stem >= 2 && (starts(&b[stem - 2..], "てい") || starts(&b[stem - 2..], "でい"));
        return (y.len() > 1 || polite && going).then_some((stem - y.len(), n0));
    }
    let v = b.iter().rposition(|&c| !kana(c)).map_or(0, |i| i + 1);
    if v == 0 || end - v > ENDING || no - w > ENDING { return None; }
    let same = b[..v].iter().rev().zip(next[n0..w].iter().rev()).take_while(|(&x, &y)| word(x) && x == y).count();
    let whole = same > 0 && (same == v || !word(b[v - 1 - same]) || same == w - n0 || !word(next[w - 1 - same]));
    if !whole || w - same - n0 > BEFORE { return None; }
    let (after, denied) = (&b[v..], &next[w..]);
    let only = after.len() == end - stem;
    let same_ending = if only && copula {
        starts(denied, "では") || starts(denied, "じゃ")
    } else if after.is_empty() {
        false
    } else if after.len() > end - stem && is(after[0], "がはにもとをのへで") {
        b[v..stem] == next[w..no]
    } else {
        after[0] == denied[0] || after[0] == 'い' as u16 && denied[0] == 'く' as u16 || row(after[0], denied[0])
            || polite && only && starts(denied, "ません") || only && ending == "る" && w == no
    };
    same_ending.then_some((v - same, w - same))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::flow::held::{string, utf16};

    #[test]
    fn the_denial_of_the_next_part_is_put_in() {
        for (said, next, one) in [
            ("昨日から便が出ています。", "便が出ていません。", "昨日から便が出ていません。"),
            ("お昼ごはんは食べます。", "食べませんでした。", "お昼ごはんは食べませんでした。"),
            ("水は飲みます。", "飲んでいません。", "水は飲んでいません。"),
            ("熱があります。", "熱がありません。", "熱がありません。"),
            ("薬は飲む。", "飲まないでください。", "薬は飲まないでください。"),
            ("家に帰ります。", "せん。", "家に帰りません。"),
        ] {
            let (a, b) = (utf16(said), utf16(next));
            let (x, y) = at(&a, &b).unwrap_or_else(|| panic!("{said} {next}"));
            assert_eq!(string(&[&a[..x], &b[y..]].concat()), one);
        }
        for (said, next) in [("食べます。", "飲みません。"), ("薬を飲みます。", "お茶と牛乳は飲みません。"), ("食べません。", "食べません。"), ("食べます。", "食べます。水は飲みません。")] {
            assert_eq!(at(&utf16(said), &utf16(next)), None, "{said} {next}");
        }
    }
}
