package com.englesoft.netspeedindicator.core.util

/**
 * JNI bridge to the Rust core (`rust/netspeedindicator` via
 * `rust/netspeedindicator-bridge`). Loads `libnetspeed.so`, built by
 * cargo-ndk in CI and packaged from `jniLibs`.
 *
 * IMP-022 ruling: Rust stays the service-notification formatter
 * (the shipped native core); screens use Kotlin [FormatUtils] for
 * live values. The zero-caller `formatDuration` JNI export was
 * removed from both sides; the unused FormatUtils import in the
 * service was removed with the inlining in IMP-021.
 */
object RustBridge {
    init {
        System.loadLibrary("netspeed")
    }

    external fun formatBytes(value: Long): String
    external fun formatSpeed(value: Long): String
    external fun formatSpeedValue(value: Long): String
    external fun formatSpeedUnit(value: Long): String
}
