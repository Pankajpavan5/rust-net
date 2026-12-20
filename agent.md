# Net Indicator (`rust-net`) — agent guide

Read this before changing code. It is the working guide for the hybrid
Kotlin + Rust Android app in this repository. `README.md` is inherited
upstream documentation and contains stale claims; trust the code and this
file.

## 1. Identity and quick facts

| Item | Value |
|---|---|
| App label | NetSpeed Indicator |
| Application id / namespace | `com.englesoft.netspeedindicator` |
| Repository | `https://github.com/Pankajpavan5/rust-net` |
| Upstream | `https://github.com/ronyaburaihan/NetSpeedIndicator` (MIT) |
| Current app version | `versionName = "3.0.2"`, `versionCode = 5` |
| Latest GitHub release | See the Releases page (current app version 3.0.2) |
| SDK | `minSdk 28`, `compileSdk 37`, `targetSdk 37` |
| Toolchain | AGP 9.3.0, Kotlin 2.4.10, JDK 21, Gradle wrapper |
| Languages | Kotlin/Jetpack Compose UI + pure Rust core via JNI |
| Native library | `lib/arm64-v8a/libnetspeed.so` only |
| CI | `.github/workflows/build-apk.yml`, GitHub Actions |

The app shows real-time network speed in the status bar / foreground
notification and tracks daily and monthly data usage.

## 2. What the app does

- Starts a foreground service (`specialUse`) when `MainActivity` is created
  and also after boot via `BootCompletedReceiver`.
- Samples `TrafficStats` once per second and publishes download, upload,
  and total speed to the notification and the Jetpack Compose UI.
- Draws the status-bar speed icon on a small Canvas bitmap with dynamic
  text fitting. One decimal below 10; whole number rounded HALF_UP at 10+.
- Tracks Wi-Fi and mobile usage separately, with today's total and a
  day-by-day month calendar, using `NetworkStatsManager` when the Usage
  Access permission is granted and Room/SharedPreferences as fallback.
- Stores settings: theme (system/light/dark), dynamic color, lock-screen
  notification visibility, upload-speed display, battery optimization,
  OEM auto-start, and a Check for Updates link to this repository's
  Releases page.
- Pauses polling when the screen is off or the default network has no
  WiFi/cellular/Ethernet transport; resumes on `ACTION_SCREEN_ON` /
  transport changes. Reconnect does not permanently kill monitoring
  during a Wi-Fi↔mobile handover.

## 3. Architecture in one picture

```
Kotlin (Android / Compose)
  MainActivity ──> Navigation ──> Home / History / Settings screens
       │                              ▲
       │                              │ StateFlow
       ▼                              │
  SpeedMonitorService ──> TrafficStateManager (singleton)
       │
       ├─ SpeedRepositoryImpl -> SpeedDataSource (TrafficStats)
       ├─ GetMonthlyUsageUseCase
       │        -> UsageRepositoryImpl -> UsageDataSource (NetworkStatsManager)
       │                              -> Room (UsageDao / AppDatabase)
       ├─ UsageRepository -> Room (periodic + pause, midnight, destroy)
       └─ RustBridge (JNI) ──> libnetspeed.so (Rust formatting core)

Rust (pure logic, host-tested)
  netspeedindicator/         18 modules, no unsafe, no external deps
  netspeedindicator-bridge/  JNI exports called by RustBridge.kt
  database-module/           provider/singleton logic ported from DatabaseModule.kt
```

The Rust core does **not** contain Android framework code, Compose, Hilt,
Room, or the foreground service. Android APIs live behind seam traits in
the Rust tests (`Clock`, traffic source, usage store, preference store,
permission probe). `rust/netspeedindicator/PORTING.md` maps the original
69 Kotlin files to ported Rust logic or documented Kotlin-stays glue.

## 4. Runtime flow (important details)

1. **Startup.** `MainActivity.onCreate` calls
   `startForegroundService(SpeedMonitorService)` and requests
   `POST_NOTIFICATIONS` on Android 13+. `NetSpeedApplication` is the Hilt
   application entry.
2. **Service create.** `SpeedMonitorService.onCreate` creates the
   notification channel, registers a not-exported screen on/off receiver,
   registers a default `ConnectivityManager.NetworkCallback`, and collects
   the two notification preference flows. Initial `screenOn` comes from
   `PowerManager.isInteractive`; the network gate is
   `hasInternetTransport()` (WiFi, cellular or Ethernet on the default network).
3. **Foreground.** `onStartCommand` posts the persistent notification with
   `FOREGROUND_SERVICE_TYPE_SPECIAL_USE` on Android 34+ (untyped below) and
   starts monitoring only when screen-on and an internet transport exists.
   `START_STICKY` keeps it alive; a redundant start does not reset
   session/peak counters.
4. **Speed loop.** `startMonitoringLocked` loads today's base, cancels/
   restarts the polling job when needed, then collects the speed Flow:
   `TrafficStats` deltas with the measured period → `SpeedInfo` →
   `TrafficStateManager` → notification and UI. The delta math is in
   `SpeedDataSource`; the safe signed/zero handling and Rust mirror are in
   `speed_source.rs`. A stream failure retries with capped backoff.
5. **Usage model.** The service keeps only primitive `Long` counters and a
   primitive base snapshot (`baseDate`, `baseWifiRxBytes`, …). Live usage is
   `base + session`, accumulated as rate × measured period. On midnight
   rollover the collector saves and re-syncs yesterday, then reloads today's
   base. A snapshot is also saved every 60 s while running, on pause, and
   once in `onDestroy` (bounded async save, no `runBlocking`).
   With Usage Access, `UsageRepositoryImpl` syncs `NetworkStatsManager`
   data into Room on demand; without it, Room is the only source.
6. **Idle behavior.** Screen off cancels the polling job and publishes an
   idle zero notification; losing WiFi/cellular/Ethernet on the default
   network does the same (re-evaluated on available/lost/capabilities
   changes, so handover does not go idle). A status-bar-visibility idle
   state is intentionally not implemented: a background service has no
   public API for it without an overlay window.
7. **UI binding.** Screens use `collectAsStateWithLifecycle`; ViewModels use
   `stateIn(..., WhileSubscribed(5000), ...)`. Closing the app detaches UI
   collectors; the service retains no Activity, Compose state, or ViewModel
   reference.
8. **Persistence.** Room has one entity, `UsageEntity`, in
   `net_speed_indicator.db` v1 with `insertOrUpdate`, `getByDate`,
   `getByDateRange`, `getByMonth`, `observeByDate`, and delete-before
   semantics in `UsageDao`. Preferences use SharedPreferences file
   `app_preferences`, *not* DataStore.
9. **Restart.** Boot receiver handles `BOOT_COMPLETED` only (exported =
   false; it is a protected broadcast). `onTaskRemoved` schedules a
   best-effort AlarmManager foreground-service restart, so the service may
   survive being swiped from Recents.

## 5. Where to change things

| Task | Start here |
|---|---|
| Speed calculation / notification strings | `core/service/SpeedMonitorService.kt`, `core/util/NotificationHelper.kt`, `rust/.../src/format.rs`, `notification_text.rs` |
| Status-bar icon clipping | `NotificationHelper.formatStatusBarValue` + `fitTextToWidth`; keep Rust `format_status_bar_value` in sync |
| Idle / power behavior | screen receiver + network callback in `SpeedMonitorService.kt` |
| History / month calendar | `HistoryViewModel.kt`, `GetMonthlyUsageUseCase.kt`, `rust/.../history_model.rs`, `usage_store.rs` |
| Settings / update link | `SettingsScreen.kt`, `SettingsViewModel.kt`, `SettingsUiEvent.kt`, `PreferenceManager.kt`, `rust/.../settings_model.rs`, `preferences.rs` |
| Performance / RAM | Read-only checker at `/storage/emulated/0/antigem/rust-port-output/device-monitor/check_cpu_ram.sh` (run via `rish`) |
| CI / APK build | `.github/workflows/build-apk.yml`, `BUILDING.md`, `app/build.gradle.kts`, `gradle/libs.versions.toml` |
| Porting notes / parity | `rust/netspeedindicator/PORTING.md`, `rust/database-module/PORTING.md`, `CHANGELOG.md` |

Bug fixes: find the root cause in the shared layer first, then change the
smallest number of files. Keep Kotlin and Rust mirrors in sync where a
pure-logic function exists on both sides. Never add a dependency for a few
lines; the Rust core deliberately has zero dependencies.

## 6. Permissions

Declared in `AndroidManifest.xml`:
`ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `FOREGROUND_SERVICE`,
`FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`, `PACKAGE_USAGE_STATS`
(manual Usage Access grant), `RECEIVE_BOOT_COMPLETED`,
`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`.

Settings helpers: `PermissionUtils` (Usage Access), `AutoStartPermissionUtils`
(OEM auto-start), and the battery-optimization request in
`SettingsViewModel`.

## 7. Tests and verification

- Rust core: `cargo test --manifest-path rust/netspeedindicator/Cargo.toml`
  (currently 128 tests). On this phone's `noexec` storage use
  `CARGO_TARGET_DIR="$TMPDIR/netspeedindicator-target"`.
- Bridge: `cargo test --manifest-path rust/netspeedindicator-bridge/Cargo.toml`.
- Database module port: `cargo test --manifest-path rust/database-module/Cargo.toml`.
- Lint: `cargo clippy --all-targets -- -D warnings` per crate.
- Kotlin unit tests: `./gradlew testDebugUnitTest` on a machine with the
  Android SDK, or via CI `build_mode=debug|both`. Robolectric tests cover
  formatting, notification, preferences, mapper, traffic state, boot
  predicate, use cases, and the three ViewModels.
- CI: `gh workflow run build-apk.yml -R Pankajpavan5/rust-net -f build_mode=release`.
  Modes: `both` (default on push), `debug`, `release`. The debug gate runs
  unit tests + `assembleDebug` before signing/R8; `release` skips that gate.

## 8. Build / release facts

- Release signing: keystore secrets `KEYSTORE_BASE64`, `KEY_ALIAS`,
  `KEY_STORE_PASSWORD`, `KEY_PASSWORD` on the GitHub repo. CI decodes it
  under `$RUNNER_TEMP/signing/` and exports `RELEASE_*` env vars.
- Local signing backup: `~/.rust-net-signing/` (never commit it). Losing the
  keystore means no update can reuse this signature.
- R8 always enabled for release: `isMinifyEnabled + isShrinkResources`, JNI
  keep rules for `RustBridge`, mapping uploaded as artifact
  `rust-net-r8-mapping`.
- Native lib is built only for `arm64-v8a` with cargo-ndk from the bridge
  crate directory. Other ABIs will not load `RustBridge`.
- Current release: see https://github.com/Pankajpavan5/rust-net/releases (3.0.2)
- Working build docs: `BUILDING.md`, `CHANGELOG.md`.

## 9. Known traps / stale docs

- `README.md` was inherited upstream text and has had its toolchain/
  dependency claims corrected for this snapshot; it is still less precise
  than this file. Trust the code and this file.
- The real version comes from Gradle (`versionName`/`versionCode`), not
  from a string resource.
- The Rust skill tool can serve a stale cache after edits. The `/gitbuild`
  and `/rustport` commands read their SKILL.md from disk directly.
- On shared/phone storage `git` may report "dubious ownership"; use
  `git -c safe.directory="$PWD" ...`. Test binaries need
  `CARGO_TARGET_DIR="$TMPDIR/..."` because the storage is noexec.
- On-device CPU/RAM monitoring is read-only via Shizuku:
  `rish -c 'pidof com.englesoft.netspeedindicator'` and the script at
  `/storage/emulated/0/antigem/rust-port-output/device-monitor/check_cpu_ram.sh`.
  A normal app shell cannot see other UIDs' processes (`hidepid`).

## 10. Rules for agents

1. Preserve observable behavior. When original code and a test conflict,
   keep code behavior, pin it with a characterization test, and document it.
2. Keep Android framework code in Kotlin; keep Rust pure and host-testable.
3. Keep JNI symbols and `RustBridge.kt` method names identical; R8 must keep
   that class.
4. Validate at boundaries, never panic across JNI (`catch_unwind` in bridge).
5. Verify before claiming done: run the relevant cargo tests/clippy and
   GitHub Actions; state plainly what was skipped.
6. For skill changes learned during a task, propose and ask permission
   first (harness rule in `gitbuild` / `rust-port` skills).
