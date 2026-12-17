package com.englesoft.netspeedindicator.core.util

/**
 * JNI bridge to the Rust core (`rust/netspeedindicator` via
 * `rust/netspeedindicator-bridge`). Loads `libnetspeed.so`, built by
 * cargo-ndk in CI and packaged from `jniLibs`.
 */
object RustBridge {
    init {
        System.loadLibrary("netspeed")
    }

    external fun formatBytes(value: Long): String
    external fun formatSpeed(value: Long): String
    external fun formatSpeedValue(value: Long): String
    external fun formatSpeedUnit(value: Long): String
    external fun formatDuration(value: Long): String
}
