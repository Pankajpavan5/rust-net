# Building the APK

## Structure

- `app/` — Android app (Kotlin/Compose, from NetSpeedIndicator, MIT).
  UI, foreground service, Room and Android framework code stay in Kotlin.
- `rust/netspeedindicator/` — pure Rust core: formatting, speed math,
  usage aggregation, preferences model, ViewModel state logic and seams.
  See its `PORTING.md` for the per-file Kotlin→Rust mapping.
- `rust/netspeedindicator-bridge/` — thin JNI crate (`libnetspeed.so`)
  exposing core formatting functions to Kotlin `RustBridge`.
  `SpeedMonitorService` formats notification strings through this bridge.
- `rust/database-module/` — earlier standalone port of the Hilt
  `DatabaseModule` provider logic.

## GitHub Actions (recommended)

Pushing to `main` (or opening a pull request) runs
`.github/workflows/build-apk.yml`: the workflow's top-level `env` block
is the single source for the NDK/SDK/Rust versions (IMP-003). It installs
Java 21, Android SDK 37 + NDK 28, Rust (pinned toolchain) with the
`aarch64-linux-android` target and a pinned cargo-ndk, runs the Rust host
tests with `--locked` (the unshipped `rust/database-module` crate is no
longer gated; test it manually with
`cargo test --locked --manifest-path rust/database-module/Cargo.toml`),
builds `libnetspeed.so` into `app/src/main/jniLibs/arm64-v8a/` and verifies
its JNI symbols, then runs the Kotlin unit tests unconditionally and
`assembleDebug` as a gate (debug artifact
`rust-net-debug-apk`), decodes the
release keystore from the `KEYSTORE_BASE64`, `KEY_ALIAS`,
`KEY_STORE_PASSWORD` and `KEY_PASSWORD` repo secrets, then runs
`./gradlew assembleRelease` (R8 minify + resource shrink) and uploads
`app-release.apk` as the `rust-net-release-apk` artifact, plus the R8
mapping file as `rust-net-r8-mapping` (keep it with the release: stack
traces from that build are only readable through it).

## Local build

Requirements: JDK 21, Android SDK platform 37 + build-tools 37, Android
NDK 28.x, Rust stable.

```bash
rustup target add aarch64-linux-android
cargo install cargo-ndk

cargo test --manifest-path rust/netspeedindicator-bridge/Cargo.toml

export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/28.2.13676358"
cargo ndk -t arm64-v8a -o app/src/main/jniLibs build --release --locked \
  --manifest-path rust/netspeedindicator-bridge/Cargo.toml

chmod +x gradlew
./gradlew assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

For a signed release build (R8), set all of `RELEASE_STORE_FILE`,
`RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS` and `RELEASE_KEY_PASSWORD`
in the environment, then run `./gradlew assembleRelease`
(APK: `app/build/outputs/apk/release/app-release.apk`). Release builds
without all four fail fast in both CI and Gradle (no silently unsigned
release APK). The debug APK is signed with the debug key and
installs on arm64-v8a Android 28+ devices.
