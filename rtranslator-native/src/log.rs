//! Log lines from the native code: logcat on Android (liblog), stderr elsewhere.

#[cfg(target_os = "android")]
#[link(name = "log")]
extern "C" {
    fn __android_log_write(prio: i32, tag: *const std::ffi::c_char, text: *const std::ffi::c_char) -> i32;
}

/// An info line with `tag` (ANDROID_LOG_INFO = 4).
pub fn info(tag: &str, msg: &str) { write(4, tag, msg); }

/// From now on a panic is logged with the place in the source it came from: the JNI entries catch it and hand Java
/// only its message. Never the message itself here, as it can hold a piece of the conversation.
pub fn report_panics() {
    static ONCE: std::sync::Once = std::sync::Once::new();
    ONCE.call_once(|| std::panic::set_hook(Box::new(|p| {
        let at = p.location().map_or("an unknown place".to_string(), |l| format!("{}:{}", l.file(), l.line()));
        write(6 /* ANDROID_LOG_ERROR */, "rust_panic", &format!("at {at}, thread {}", std::thread::current().name().unwrap_or("?")));
    })));
}

fn write(prio: i32, tag: &str, msg: &str) {
    #[cfg(target_os = "android")]
    {
        let (t, m) = (std::ffi::CString::new(tag).unwrap_or_default(), std::ffi::CString::new(msg.replace('\0', " ")).unwrap_or_default());
        // SAFETY: two NUL-terminated strings that live through the call
        unsafe { __android_log_write(prio, t.as_ptr(), m.as_ptr()); }
    }
    #[cfg(not(target_os = "android"))]
    if std::env::var_os("RT_LOG").is_some() { eprintln!("{} {tag}: {msg}", if prio >= 6 { "E" } else { "I" }); }
}
