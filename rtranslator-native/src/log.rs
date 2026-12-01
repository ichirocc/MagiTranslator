//! Log lines from the native code: logcat on Android (liblog), stderr elsewhere.

#[cfg(target_os = "android")]
#[link(name = "log")]
extern "C" {
    fn __android_log_write(prio: i32, tag: *const std::ffi::c_char, text: *const std::ffi::c_char) -> i32;
}

/// An info line with `tag` (ANDROID_LOG_INFO = 4).
pub fn info(tag: &str, msg: &str) {
    #[cfg(target_os = "android")]
    {
        let (t, m) = (std::ffi::CString::new(tag).unwrap_or_default(), std::ffi::CString::new(msg.replace('\0', " ")).unwrap_or_default());
        unsafe { __android_log_write(4, t.as_ptr(), m.as_ptr()); }
    }
    #[cfg(not(target_os = "android"))]
    if std::env::var_os("RT_LOG").is_some() { eprintln!("I {tag}: {msg}"); }
}
