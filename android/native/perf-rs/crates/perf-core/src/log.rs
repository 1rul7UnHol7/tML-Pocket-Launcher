#[cfg(target_os = "android")]
use std::ffi::CString;
#[cfg(target_os = "android")]
use std::os::raw::c_char;
use std::os::raw::c_int;

pub const ANDROID_LOG_INFO: c_int = 4;
pub const ANDROID_LOG_WARN: c_int = 5;

#[cfg(target_os = "android")]
extern "C" {
    fn __android_log_write(prio: c_int, tag: *const c_char, text: *const c_char) -> c_int;
}

pub fn write_tag(prio: c_int, tag: &str, message: &str) {
    #[cfg(target_os = "android")]
    {
        if let (Ok(c_tag), Ok(c_msg)) = (CString::new(tag), CString::new(message)) {
            unsafe {
                __android_log_write(prio, c_tag.as_ptr(), c_msg.as_ptr());
            }
        }
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (prio, tag, message);
    }
}

pub fn info(message: &str) {
    write_tag(ANDROID_LOG_INFO, "tMLPocketCoreClr", message);
}

pub fn warn(message: &str) {
    write_tag(ANDROID_LOG_WARN, "tMLPocketCoreClr", message);
}
