# Project summary — Net Indicator (`rust-net`)

Status as of 2026-12-18. Source of truth: code, `agent.md`, `file.md`,
`CHANGELOG.md`. The upstream `README.md` is stale in places.

## What this project is

Net Indicator is an Android app for live network speed and data usage.
It shows download/upload/total speed in a persistent foreground
notification and a small status-bar bitmap icon, and tracks Wi-Fi and
mobile usage per day and per month.

- Package: `com.englesoft.netspeedindicator`
- Repository: https://github.com/Pankajpavan5/rust-net
- Upstream: https://github.com/ronyaburaihan/NetSpeedIndicator (MIT)
- Current release: `v2.0.0`, APK `NetIndicator-v2.0.0.apk`
- App version: `2.0` / code `2`
- SDK: min 28, compile/target 37, JDK 21, AGP 9.3.0, Kotlin 2.4.10

The v2.0.0 release is live:
https://github.com/Pankajpavan5/rust-net/releases/tag/v2.0.0

## Architecture

Hybrid Kotlin + Rust:

- **Kotlin/Compose** owns UI, ViewModels, Android lifecycle, foreground
  service, Room, SharedPreferences, permissions, and notifications.
- **Rust** owns portable logic: formatting, speed math, usage
  aggregation, mapper, state models, preference model, and repository
  logic. It is host-tested with no Android dependencies.
- **JNI bridge** (`RustBridge.kt` → `libnetspeed.so`) exposes five
  formatting functions used by the notification path. The native library
  is built for `arm64-v8a` only.

Data flow:

```text
TrafficStats 1 Hz -> SpeedDataSource -> SpeedRepositoryImpl
  -> GetCurrentSpeedUseCase -> TrafficStateManager -> UI + Rust formatting
  -> NotificationHelper (Canvas icon) -> foreground notification

NetworkStatsManager -> UsageDataSource -> UsageRepositoryImpl -> Room cache
  -> GetDaily/GetMonthlyUseCase -> History/Home UI
```

`TrafficStateManager` is the singleton bridge between the service and UI.
The UI uses `collectAsStateWithLifecycle`; the service holds only primitive
counters and a primitive base snapshot. No Activity, Compose state, or
ViewModel reference is retained by the service.

## Features

- Live speed, peak speed, and session duration on Home.
- Daily and monthly usage with Wi-Fi/mobile split and month calendar.
- Silent ongoing notification with reusable Canvas bitmap icon.
- Lock-screen visibility and upload-speed toggles.
- Light/dark/system themes, Material You dynamic color.
- Usage Access, battery-optimization, and OEM auto-start helpers.
- Boot restart and restart after swipe-from-Recents.
- Settings → Check for Updates opens the GitHub Releases page.

## v2.0 changes

1. **Idle states**: screen-off cancels polling; screen-on resumes. No
   default network pauses monitoring and posts an idle notification.
   Network handover no longer kills the service.
2. **Service decoupling**: lifecycle-aware UI collection; primitive-only
   service state; no periodic Room writes.
3. **Persistence**: base usage syncs from system stats on start/resume;
   snapshot saved on pause, midnight rollover, and destroy.
4. **Icon fix**: one decimal below 10, HALF_UP whole numbers at 10+, text
   scaled with `paint.measureText()` so long values do not clip.
5. **Audit fixes**: midnight attribution, save-before-reset, double-parse
   guard, TrafficStats `-1` guard, overflow wrap parity, explicit
   lifecycle-compose dependency.
6. **Update check**: Settings row linking to GitHub Releases.

Full list, including deferred items, is in `CHANGELOG.md`.

## Repository layout

- `app/src/main/java/...` — Kotlin app: `core`, `data`, `domain`,
  `presentation`.
- `app/src/test/...` — Robolectric/JUnit unit tests.
- `rust/netspeedindicator/` — pure Rust core, 18 modules, 120 tests.
- `rust/netspeedindicator-bridge/` — JNI `cdylib`.
- `rust/database-module/` — ported Hilt database provider logic.
- `.github/workflows/build-apk.yml` — APK build pipeline.
- `agent.md` — detailed working guide for agents.
- `file.md` — full file/directory map.
- `BUILDING.md`, `CHANGELOG.md` — build and release history.

See `file.md` for the complete tree.

## Build, test, release

Local Rust verification (phone storage is noexec):

```bash
CARGO_TARGET_DIR="$TMPDIR/netspeedindicator-target" \
  cargo test --manifest-path rust/netspeedindicator/Cargo.toml
```

CI workflow supports `build_mode=both|debug|release`:

```bash
gh workflow run build-apk.yml --repo Pankajpavan5/rust-net -f build_mode=release
```

Release build: Rust host tests → Rust `.so` → decode keystore →
`assembleRelease` with R8 → signed APK + R8 mapping artifact. Signing
secrets live on GitHub; local keystore backup is in `~/.rust-net-signing/`.

The v2.0.0 asset SHA-256:
`eea51a32d3d92f6c76acbf09396973f71708d11ad65e99b6ffac70fce68d34ef`.

## Runtime measurement

On 2026-12-17, read-only sampling via Shizuku `rish` on SM-A346E
(Android 15), app PID 19322, 15 samples at ~1s intervals:

- CPU: mostly 1.4–3.6%, first interval 5.9%.
- RSS: settled around 144–149 MB after startup.
- PSS: settled around 36 MB (real per-app cost).
- PID stayed stable; no restart during sampling.

Sampler script (outside repo):
`/storage/emulated/0/antigem/rust-port-output/device-monitor/check_cpu_ram.sh`.

## Known limitations

- Native library is arm64-v8a only; x86 emulators cannot load the Rust
  bridge.
- Status-bar-visibility idle detection is not implemented; no public API
  exists for a background service without an overlay.
- Without Usage Access and after a process kill, in-memory usage delta
  since the last pause can be lost — deliberate trade-off after removing
  periodic Room writes.
- Kotlin suite has not yet been proven green in CI after the latest fixes;
  release-only runs skip the debug/test gate by request.
- `README.md` claims Kotlin-only, DataStore, WorkManager, target 36, and a
  custom `Result` wrapper. Actual code uses Kotlin+Rust, SharedPreferences,
  no WorkManager, target 37, and stdlib `Result`.

## Next sensible steps

1. Run one `build_mode=debug` CI gate to prove all Kotlin tests pass.
2. Install `NetIndicator-v2.0.0.apk` and smoke-test icon, History,
   Settings update row, screen-off pause, and reconnect.
3. Re-measure RAM/CPU after any further performance change using the
   read-only checker.
