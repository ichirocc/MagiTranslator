//! How a sentence is translated when its turn comes: by how long it waited and how many wait behind it
//! (Translator.translateInternal, StaleQueueDrop.drop, PlamoTranslator.busy).

const STALE_MS: i64 = 45_000;
const STALE_BEHIND: i64 = 3;
/// never by the number alone: one recording of a talk gives 5 to 8 sentences at once
const STALE_MANY_MS: i64 = 20_000;
const STALE_MANY_BEHIND: i64 = 5;
const BUSY_MS: i64 = 1_500;
const LONG_CHARS: usize = 40;
const VERY_BUSY_MS: i64 = 10_000;
const VERY_BUSY_BEHIND: i64 = 2;

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Settings {
    /// voiceQueueDropStale
    pub drop_stale: bool,
    /// plamoLongHistory, plamoBusyLastTurn, plamoBusyNoExamples
    pub long_keeps_history: bool,
    pub last_turn: bool,
    pub no_examples: bool,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Sentence {
    pub waited_ms: i64,
    pub behind: i64,
    /// UTF-16 units; without the space around it
    pub chars: usize,
    pub trimmed: usize,
    /// not from the text screen
    pub voice: bool,
    /// a draft or its correction: its final result must arrive
    pub planned: bool,
    /// it may tell an amount, a medicine, a "not" or an emergency, or nobody has seen it (the screen was off)
    pub keep: bool,
}

/// How much of the conversation goes with it.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum History { All, LastTurn, None }

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Turn {
    /// not translated: it stays on the screen with a mark
    Stale,
    Translate { history: History, examples: bool },
}

pub fn turn(s: &Sentence, on: &Settings) -> Turn {
    let late = s.waited_ms > STALE_MS && s.behind >= STALE_BEHIND || s.waited_ms > STALE_MANY_MS && s.behind >= STALE_MANY_BEHIND;
    if on.drop_stale && s.voice && !s.planned && late && !s.keep { return Turn::Stale; }
    let busy = s.waited_ms >= BUSY_MS || s.behind > 0 || !on.long_keeps_history && s.chars >= LONG_CHARS;
    if !busy { return Turn::Translate { history: History::All, examples: true }; }
    let very = s.behind >= VERY_BUSY_BEHIND || s.waited_ms >= VERY_BUSY_MS;
    let last = on.last_turn && !very && s.trimmed < LONG_CHARS;
    Turn::Translate { history: if last { History::LastTurn } else { History::None }, examples: !(very && on.no_examples) }
}
