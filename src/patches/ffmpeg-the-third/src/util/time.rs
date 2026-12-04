// Patched for the Android build: the generated FFmpeg bindings on Windows
// miss libavutil/time.h's four functions, so the clock comes from std.
use crate::Error;

#[inline(always)]
pub fn current() -> i64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_micros() as i64)
        .unwrap_or(0)
}

#[inline(always)]
pub fn relative() -> i64 {
    use std::sync::OnceLock;
    use std::time::Instant;
    static START: OnceLock<Instant> = OnceLock::new();
    START.get_or_init(Instant::now).elapsed().as_micros() as i64
}

#[inline(always)]
pub fn is_monotonic() -> bool {
    true
}

#[inline(always)]
pub fn sleep(usec: u32) -> Result<(), Error> {
    std::thread::sleep(std::time::Duration::from_micros(usec as u64));
    Ok(())
}
