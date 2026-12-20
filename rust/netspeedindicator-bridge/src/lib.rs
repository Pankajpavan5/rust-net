//! Thin JNI bridge: Kotlin `RustBridge` (package
//! `com.englesoft.netspeedindicator.core.util`) calls into the pure Rust
//! core crate. All logic lives in `netspeedindicator`; this crate only
//! converts `jlong`/`jstring` and guards panics at the boundary.
//!
//! Format functions return static fallbacks (`"0 B"`, `"0 B/s"`, `"0"`,
//! `"B/s"`) on panic or `new_string` failure instead of a bare
//! `ptr::null_mut()` into Kotlin's non-null `String` returns (BUG-018).

use std::panic::{catch_unwind, AssertUnwindSafe};
use std::ptr;

use jni::objects::JObject;
use jni::sys::{jlong, jstring};
use jni::JNIEnv;
use netspeedindicator::format::FormatUtils;

pub fn format_bytes(value: i64) -> String {
    FormatUtils::format_bytes(value)
}

pub fn format_speed(value: i64) -> String {
    FormatUtils::format_speed(value)
}

pub fn format_speed_value(value: i64) -> String {
    FormatUtils::format_speed_value(value)
}

pub fn format_speed_unit(value: i64) -> String {
    FormatUtils::format_speed_unit(value)
}

/// Runs `f` under `catch_unwind`, yielding `fallback` on panic.
fn guard(f: impl FnOnce() -> String, fallback: &str) -> String {
    match catch_unwind(AssertUnwindSafe(f)) {
        Ok(s) => s,
        Err(_) => fallback.to_owned(),
    }
}

fn call(env: &mut JNIEnv<'_>, fallback: &str, f: impl FnOnce() -> String) -> jstring {
    let value = guard(f, fallback);
    match env.new_string(value) {
        Ok(s) => s.into_raw(),
        Err(_) => {
            // `new_string` failed (usually with a pending exception).
            // Clear it and retry with the static fallback so Kotlin
            // never receives null for a non-null `String` (BUG-018).
            // If even the fallback cannot be allocated, return null
            // with the fresh pending exception as the honest signal.
            let _ = env.exception_clear();
            match env.new_string(fallback) {
                Ok(s) => s.into_raw(),
                Err(_) => ptr::null_mut(),
            }
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_englesoft_netspeedindicator_core_util_RustBridge_formatBytes(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    value: jlong,
) -> jstring {
    call(&mut env, "0 B", || format_bytes(value))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_englesoft_netspeedindicator_core_util_RustBridge_formatSpeed(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    value: jlong,
) -> jstring {
    call(&mut env, "0 B/s", || format_speed(value))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_englesoft_netspeedindicator_core_util_RustBridge_formatSpeedValue(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    value: jlong,
) -> jstring {
    call(&mut env, "0", || format_speed_value(value))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_englesoft_netspeedindicator_core_util_RustBridge_formatSpeedUnit(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    value: jlong,
) -> jstring {
    call(&mut env, "B/s", || format_speed_unit(value))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn wrappers_match_core() {
        assert_eq!(format_bytes(10240), FormatUtils::format_bytes(10240));
        assert_eq!(format_speed(1536), FormatUtils::format_speed(1536));
        assert_eq!(
            format_speed_value(1536),
            FormatUtils::format_speed_value(1536)
        );
        assert_eq!(
            format_speed_unit(1536),
            FormatUtils::format_speed_unit(1536)
        );
    }

    #[test]
    fn guard_returns_fallback_on_panic() {
        assert_eq!(guard(|| panic!("boom"), "0 B"), "0 B");
        assert_eq!(guard(|| "ok".to_owned(), "0 B"), "ok");
    }
}
