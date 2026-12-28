//! A rule table the user can change in the app's settings (DictOverlay): the built-in one until `use_table`
//! gives another. A reader keeps the table it began with; the next text is read with the new one.
use std::sync::{Arc, PoisonError, RwLock};

pub(crate) struct InUse<T> {
    builtin: fn() -> T,
    now: RwLock<Option<Arc<T>>>,
}

impl<T> InUse<T> {
    pub(crate) const fn new(builtin: fn() -> T) -> InUse<T> {
        InUse {
            builtin,
            now: RwLock::new(None),
        }
    }

    pub(crate) fn get(&self) -> Arc<T> {
        if let Some(t) = &*self.now.read().unwrap_or_else(PoisonError::into_inner) {
            return t.clone();
        }
        let mut now = self.now.write().unwrap_or_else(PoisonError::into_inner);
        now.get_or_insert_with(|| Arc::new((self.builtin)()))
            .clone()
    }

    /// None: the built-in one again
    fn set(&self, table: Option<T>) {
        let table = Arc::new(table.unwrap_or_else(self.builtin));
        *self.now.write().unwrap_or_else(PoisonError::into_inner) = Some(table);
    }
}

/// Reads a dictionary (its id in DictOverlay) from `text`, the whole file with the user's changes in it
/// (DictOverlay.open), or the built-in one for None. False: this dictionary is not one the rules here read.
pub fn use_table(id: &str, text: Option<&str>) -> bool {
    match id {
        "asr_care_fix" => crate::heard::FIX.set(text.map(crate::heard::read_fix)),
        "hint_words" => {
            crate::rewrite::hints::WORD_LISTS.set(text.map(crate::rewrite::hints::read_words))
        }
        _ => return false,
    }
    true
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_builtin_until_another_is_given_and_again() {
        static T: InUse<Vec<u8>> = InUse::new(|| vec![1]);
        let first = T.get();
        T.set(Some(vec![2]));
        assert_eq!((&*first, &*T.get()), (&vec![1], &vec![2]));
        T.set(None);
        assert_eq!(*T.get(), vec![1]);
        assert!(!use_table("no such dictionary", None));
    }
}
