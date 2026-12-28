//! The rules by the kind names of `tools/Parity.java` (the Java of the phone app): one entry the app calls
//! through JNI (rtranslator-native `jni_text.rs`), and the test that compares every kind with the Java's
//! outputs (`rewrite/java_parity.tsv`). `a` holds the kind's fields after the kind, as in a parity line.
use crate::glossary::Term;
use crate::rewrite::*;

fn terms(t: Vec<Term>) -> String {
    let t: Vec<String> = t
        .iter()
        .map(|t| format!("{}={}", t.source, t.target))
        .collect();
    t.join("|")
}

/// The output of `kind` for the fields `a`, as Parity.java writes it; None for a kind it does not know or too
/// few fields.
pub fn run(kind: &str, a: &[&str]) -> Option<String> {
    let f = |i: usize| a.get(i).copied();
    Some(match kind {
        "phr" => ja_input(f(0)?),
        "spell" => ne_spelling(f(0)?),
        "punct" => ne_punctuation(f(0)?),
        "nenum" => ne_numbers(f(0)?),
        "nereq" => ne_input(f(0)?),
        "viin" => vi_input(f(0)?),
        "call" => {
            let (call, rest) = ne_call(f(0)?);
            format!("{call}|{rest}")
        }
        "last" => ne_without_last(f(0)?),
        "quote" => ne_quotes(f(0)?),
        // all of JaNumberPhrases.forNepali, as the translator calls it
        "phrne" => ja_input_ne(f(0)?),
        "whone" => subject::who(&bans::ne(&ja_input_ne(f(0)?))),
        "withback" => subject::with_back(f(0)?),
        "phrvi" => ja_input_vi(f(0)?),
        "whovi" => subject::who(&bans::vi(&ja_input_vi(f(0)?))),
        "back" => subject::without_back(f(0)?),
        "subj" => {
            // question, the other's last words (empty: none), then turns as pairs; a parity line ends with the
            // Java's output, which the caller has cut off
            let turns: Vec<(&str, &str)> = a
                .get(2..)?
                .as_chunks::<2>()
                .0
                .iter()
                .map(|p| (p[0], p[1]))
                .collect();
            subject::add(f(0)?, Some(f(1)?).filter(|q| !q.is_empty()), &turns)
        }
        "usual" => crate::phrases::phrase_key(f(0)?),
        "count" => counting::to_ne(f(0)?).unwrap_or("-".to_string()),
        "neg" => crate::neg_request::repair(f(0)?, f(1)?).unwrap_or("-".to_string()),
        "hint" => {
            let (s, x, y) = (f(0)?, f(1)?, f(2)?);
            terms(hints::everyday(
                s,
                x,
                y,
                names::add(s, x, y, hints::fixed(s, x, y, vec![])),
            ))
        }
        // with fixed_terms_own.tsv
        "own" => {
            let (s, x, y) = (f(0)?, f(1)?, f(2)?);
            let t = hints::own(s, x, y, hints::fixed(s, x, y, vec![]));
            terms(hints::everyday(s, x, y, names::add(s, x, y, t)))
        }
        // what was heard: JaCareAsrFix.fixRules and fixWithContext, NameHints.fix
        "care" => crate::heard::by_words(f(0)?),
        "context" => crate::heard::by_context(f(0)?, f(1)?),
        "name" => crate::name_hints::fix(f(0)?, f(1)?),
        "declines" => crate::prep::declines(f(0)?),
        _ => return None,
    })
}
