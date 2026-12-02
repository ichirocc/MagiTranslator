//! Native handles passed to Java as `jlong`: ids in a registry, not raw pointers.
//!
//! A call takes a clone of the handle's `Arc<Mutex<T>>` for its whole duration, so `release` (which only
//! removes the id) can never free an object another thread is still using; calls on one handle are
//! serialised by its mutex, calls on different handles run in parallel. A released or unknown id is an
//! error (a Java exception), not a use after free; releasing twice is a no-op.

use std::any::Any;
use std::collections::HashMap;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, Mutex, MutexGuard, OnceLock};

type Entry = Arc<dyn Any + Send + Sync>;

fn registry() -> &'static Mutex<HashMap<i64, Entry>> {
    static R: OnceLock<Mutex<HashMap<i64, Entry>>> = OnceLock::new();
    R.get_or_init(|| Mutex::new(HashMap::new()))
}

static NEXT: AtomicI64 = AtomicI64::new(1);

fn reg() -> MutexGuard<'static, HashMap<i64, Entry>> { registry().lock().unwrap_or_else(|e| e.into_inner()) }

/// Registers `v` and returns its id (never 0).
pub fn insert<T: Send + 'static>(v: T) -> i64 {
    let id = NEXT.fetch_add(1, Ordering::Relaxed);
    reg().insert(id, Arc::new(Mutex::new(v)));
    id
}

/// The handle `id` (an error when it is 0, released, or of another type).
pub fn get<T: Send + 'static>(id: i64) -> Result<Arc<Mutex<T>>, String> {
    if id == 0 { return Err("null native handle".into()); }
    let e = reg().get(&id).cloned().ok_or_else(|| "native handle already released".to_string())?;
    e.downcast::<Mutex<T>>().map_err(|_| "native handle of another type".to_string())
}

/// Registers an object shared without a lock (`T: Sync`, e.g. an immutable ONNX session that runs
/// concurrently, an atomic flag).
pub fn insert_shared<T: Send + Sync + 'static>(v: T) -> i64 {
    let id = NEXT.fetch_add(1, Ordering::Relaxed);
    reg().insert(id, Arc::new(v));
    id
}

/// Registers an object already shared through an `Arc` (no copy); read back with `get_shared`.
pub fn insert_arc<T: Send + Sync + 'static>(v: Arc<T>) -> i64 {
    let id = NEXT.fetch_add(1, Ordering::Relaxed);
    let e: Entry = v;
    reg().insert(id, e);
    id
}

/// A handle registered with `insert_shared`.
pub fn get_shared<T: Send + Sync + 'static>(id: i64) -> Result<Arc<T>, String> {
    if id == 0 { return Err("null native handle".into()); }
    let e = reg().get(&id).cloned().ok_or_else(|| "native handle already released".to_string())?;
    e.downcast::<T>().map_err(|_| "native handle of another type".to_string())
}

/// Locks a handle; a panic in an earlier call (caught at the JNI boundary) does not make it unusable.
pub fn lock<T>(h: &Arc<Mutex<T>>) -> MutexGuard<'_, T> { h.lock().unwrap_or_else(|e| e.into_inner()) }

/// Unregisters `id`: the object is dropped when the last running call on it returns. Unknown ids are ignored.
/// The registry lock is released before the entry is dropped: dropping the last reference to a model (unmapping
/// a 1.8 GB GGUF, freeing gigabytes of weights) used to run under the global lock and block every other native
/// call (all models, all threads) meanwhile.
pub fn remove(id: i64) -> bool {
    if id == 0 { return false; }
    let entry = reg().remove(&id);   // the guard is a temporary: unlocked at the end of this statement
    entry.is_some()                  // `entry` (maybe the last reference) is dropped here, outside the lock
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Dropping an entry may call back into the registry (a Drop that registers or releases another handle):
    /// with the drop under the lock that deadlocked.
    #[test]
    fn drop_runs_outside_the_registry_lock() {
        struct Reenter;
        impl Drop for Reenter { fn drop(&mut self) { let id = insert(7u8); assert!(remove(id)); } }
        let id = insert(Reenter);
        assert!(remove(id));   // would hang with the drop under the lock
    }

    #[test]
    fn release_while_in_use_and_twice() {
        let id = insert(vec![1u8, 2, 3]);
        let held = get::<Vec<u8>>(id).unwrap();   // a call in progress
        assert!(remove(id));
        assert!(!remove(id));                      // second release: no-op
        assert!(get::<Vec<u8>>(id).is_err());      // use after release: error, not UB
        assert_eq!(lock(&held).len(), 3);          // the running call still has a live object
        assert!(get::<String>(insert(1u32)).is_err()); // wrong type
        assert!(get::<u32>(0).is_err());
    }

    #[test]
    fn different_handles_run_in_parallel() {
        let ids: Vec<i64> = (0..8).map(|i| insert(i as u64)).collect();
        std::thread::scope(|s| {
            for &id in &ids {
                s.spawn(move || { for _ in 0..1000 { let h = get::<u64>(id).unwrap(); *lock(&h) += 1; } });
            }
        });
        for (i, &id) in ids.iter().enumerate() { assert_eq!(*lock(&get::<u64>(id).unwrap()), i as u64 + 1000); remove(id); }
    }
}
