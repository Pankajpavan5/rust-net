//! Thin JNI bridge: Kotlin `RustBridge` (package
//! `com.englesoft.netspeedindicator.core.util`) calls into the pure Rust
//! core crate. All logic lives in `netspeedindicator`; this crate only
//! converts `jlong`/`jstring` and guards panics at the boundary.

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

pub fn format_duration(value: i64) -> String {
    FormatUtils::format_duration(value)
}

fn to_jstring(env: &mut JNIEnv<'_>, value: String) -> jstring {
    match env.new_string(value) {
        Ok(s) => s.into_raw(),
        Err(_) => ptr::null_mut(),
    }
}

fn call(env: &mut JNIEnv<'_>, f: impl FnOnce() -> String) -> jstring {
    match catch_unwind(AssertUnwindSafe(f)) {
        Ok(s) => to_jstring(env, s),
        Err(_) => ptr::null_mut(),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_englesoft_netspeedindicator_core_util_RustBridge_formatBytes(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    value: jlong,
) -> jstring {
    call(&mut env, || format_bytes(value))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_englesoft_netspeedindicator_core_util_RustBridge_formatSpeed(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    value: jlong,
) -> jstring {
    call(&mut env, || format_speed(value))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_englesoft_netspeedindicator_core_util_RustBridge_formatSpeedValue(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    value: jlong,
) -> jstring {
    call(&mut env, || format_speed_value(value))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_englesoft_netspeedindicator_core_util_RustBridge_formatSpeedUnit(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    value: jlong,
) -> jstring {
    call(&mut env, || format_speed_unit(value))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_englesoft_netspeedindicator_core_util_RustBridge_formatDuration(
    mut env: JNIEnv<'_>,
    _this: JObject<'_>,
    value: jlong,
) -> jstring {
    call(&mut env, || format_duration(value))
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
        assert_eq!(
            format_duration(7200),
            FormatUtils::format_duration(7200)
        );
    }
}
