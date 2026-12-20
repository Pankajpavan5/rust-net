# Changelog — v3

Audit remediation for `rust-net` (base: `fad7fff`), executing every verified
item from `final-report.md` — bugs `BUG-001`–`BUG-021`, improvements
`IMP-001`–`IMP-024`, recheck `IMP-R1` — plus a follow-up optimization pass
(idle/power, RAM, storage, rendering, UX polish). False positives listed in
the report were not touched.

## Phase 1 — CI, signing & build safety

- **BUG-001** — Kotlin unit tests (`testDebugUnitTest`) now run
  unconditionally as their own step, gating debug *and* release builds.
- **BUG-002** — Release builds require all four signing secrets
  (`KEYSTORE_BASE64`, alias, store password, key password) in CI
  (`exit 1` naming any missing secret, `test -s` on the decoded keystore)
  and in Gradle (`GradleException` for partial config, empty keystore, or a
  release task graph without signing env). No more silently unsigned
  "release" APKs. `BUILDING.md` updated accordingly.
- **BUG-004** — `pull_request` trigger added; release steps are gated with
  `github.event_name != 'pull_request' && inputs.build_mode != 'debug'`.
- **BUG-005** — New `verifyNativeLib` Gradle task fails packaging fast when
  `jniLibs/arm64-v8a/libnetspeed.so` is missing/empty, wired into
  `packageDebug`/`packageRelease`; `ndk { abiFilters += "arm64-v8a" }`.
- **BUG-003** — Actions pinned by commit SHA, Rust toolchain pinned to
  1.85.0, cargo-ndk pinned to 4.1.2, `--locked` on all cargo commands.
- **IMP-001** — Gradle cache (`setup-gradle`, read-only on PRs), Rust cache,
  `timeout-minutes: 45`, `concurrency` cancel-in-progress.
- **IMP-002** — After the cargo-ndk build, CI verifies
  `libnetspeed.so` exists and all remaining `Java_…_RustBridge_format*`
  JNI symbols are present via `llvm-nm -D --defined-only` (4 symbols; the
  zero-caller `formatDuration` export was removed under IMP-022).
- **IMP-003** — `NDK_VERSION` / SDK / toolchain versions hoisted to a single
  top-level `env` block in the workflow.
- **IMP-004** — Unshipped `rust/database-module` dropped from the required
  CI gate (manual command kept in `BUILDING.md`).

## Phase 2 — Android 15+ FGS compliance & boot safety

- **BUG-006** — Service type changed `dataSync → specialUse` with the
  `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` justification property and
  `FOREGROUND_SERVICE_SPECIAL_USE` permission (dataSync may not start from
  `BOOT_COMPLETED` on Android 15+). Boot receiver is now
  `android:exported="false"` (system protected broadcast still delivered)
  and the unprotected `QUICKBOOT_POWERON` action was dropped.
- **BUG-007** — `onTimeout(startId, fgsType)` overridden: ordered snapshot
  save, state reset, `stopSelf(startId)` (also covers the pre-34 dataSync
  path used on older APIs).

## Phase 3 — Service concurrency, persistence & lifecycle

`SpeedMonitorService` was rewritten around two mutexes:

- **BUG-008 + BUG-009** — `lifecycleMutex` serializes start/pause
  transitions (check + `cancelAndJoin` + assign is atomic, so concurrent
  resumes can't orphan a collector); `stateMutex` serializes counter
  mutations, snapshots, and saves, with formatting/notification done from
  an immutable snapshot outside the lock. Pause saves are ordered (no
  detached `launch`), and the collector is always joined before counters
  reset — no torn snapshots, no lost/overwritten usage.
- **BUG-012** — Removed `runBlocking { join() }` from `onDestroy` (ANR
  risk). Teardown cancels the collector and does a bounded (2 s join)
  ordered final save on `serviceScope`, cancelling the scope afterwards.
- **BUG-010** — Shared `postNotification()` applies lock-screen visibility
  on both the active and idle (`onLost`) paths.
- **BUG-011** — Transport classified WIFI / CELLULAR / OTHER from a single
  per-tick `NetworkCapabilities` snapshot; Ethernet/VPN/Bluetooth/other
  bytes are no longer bucketed as mobile.
- **BUG-013** — Session start stamp + peak reset moved from `onCreate` to
  `TrafficStateManager.beginMonitoringSession()` (active transition);
  `endMonitoringSession()` clears the clock on pause/stop so idle time is
  not counted as session duration.
- **BUG-014** — `PreferenceManager` registers its
  `OnSharedPreferenceChangeListener` and *then* sends the current value
  inside `callbackFlow`; the racy `.onStart { emit(...) }` was dropped.

## Phase 4 — History UI & data bugs

- **BUG-015** — `HistoryViewModel` tracks `loadJob` (cancelled before each
  new load) plus a request token guarding list writes and the loading
  flag, so slow superseded loads can't overwrite newer selections or
  clear loading early.
- **BUG-016** — Live "today" usage is overlaid whenever the loaded
  calendar contains today — indices 0 **and** 3 — in both the collector
  and the initial load.
- **BUG-017** — Last-3-Months (`selectedMonthIndex == 3`) now sums all
  loaded rows (previously filtered by `minusMonths(3)`, matching zero
  rows → 0 B totals) and derives the date-range chip from the loaded
  min/max dates.

## Phase 5 — CPU / RAM optimization

- **IMP-009** — Notification helper caches the content `PendingIntent`,
  reuses `Paint`/`Rect`, and caches the last status icon by (value, unit);
  the service skips `notify()` entirely when (title, text, icon,
  visibility) is unchanged.
- **IMP-007** — Hoisted `DateTimeFormatter`, per-day cached `todayStr`,
  one `NetworkCapabilities` fetch per tick passed to helpers, total-speed
  string skipped when the upload title branch is shown, signal-strength
  reads throttled to 5 s with a cached `WifiManager`.
- **IMP-008** — Service derives the total from one value+unit JNI pair
  instead of three format calls; Rust core gained `format_speed_parts`
  (one `log10` per call) and `format_half_up_into` buffer reuse.
- **IMP-010** — `SpeedDataSource` uses `SystemClock.elapsedRealtime()`
  with a fixed-rate deadline loop (wall-clock jumps and per-tick work no
  longer skew or drift the cadence).
- **IMP-011** — `UsageDao.getByMonth` is now a PK range query
  (`date >= start AND date < next`); history syncs only today/missing
  days instead of re-querying ~92 days per open, written back with one
  batched `upsertAll` transaction.
- **IMP-012** — History formatters hoisted, each row's date parsed once
  with `today` passed in, footer range `remember`ed by window/bounds
  only, `LazyColumn` given `key = { it.date }`, `UsageInfo` marked
  `@Immutable`.
- **IMP-013** — Session ticker runs only under `WhileSubscribed(5000)`
  (via `flatMapLatest` on the start stamp); `MainActivity` guards
  `startForegroundService` with `isServiceRunning`; Settings permission
  binder checks run on `Dispatchers.IO`.
- **IMP-014** — `HomeViewModel.uiState` is a single 7-input `combine`
  pass (Iterable overload; typed overloads cap at five) instead of a
  5-way combine plus two trailing `copy` combines.
- **IMP-015** — Unused `timestamp` removed from `SpeedInfo`;
  `SpeedInfo`/`HomeUiState` marked `@Immutable`; `onEvent` hoisted with
  `remember`; formatted strings cached per value; session timer isolated
  in a leaf composable.
- **IMP-016** — The two blink `rememberInfiniteTransition`s merged into
  one shared transition whose alpha is read inside `drawBehind {}` —
  draw-phase invalidation only, no 60–120 Hz recomposition.
- **IMP-017** — Tab transitions are now 120 ms fade-only (was 300 ms
  fade+slide keeping both screens composed); nav items/labels hoisted,
  double `stringResource` collapsed, selected 15 dp shadow dropped.

## Phase 6 — Rust core, JNI safety & release size

- **BUG-018** — Bridge returns static fallbacks (`"0 B"`, `"0 B/s"`, `"0"`,
  `"B/s"`) on panic or `new_string` failure (with exception-clear + retry)
  instead of `ptr::null_mut()` into Kotlin's non-null `String`; conversion
  is inside the guard, and a host-tested `guard()` helper was extracted.
- **IMP-023** — `[profile.release]` for the bridge: `lto = true`,
  `codegen-units = 1`, `strip = "symbols"`, `opt-level = "z"`, with
  `panic = "unwind"` kept so `catch_unwind` works.
- **BUG-019** — `add_days`/`from_days_since_epoch`/`minus_months` use
  saturating arithmetic and clamp years to `i32` bounds; the silent
  year-0 masking is gone (edge-case tests added, RED first).
- **BUG-020** — `minus_months` doc corrected (positive = earlier, negative
  = forward, matching Java) with a negative-argument test; `plus_months`
  alias added.
- **BUG-021** — `SystemClock::now_millis` preserves negative pre-epoch
  times instead of collapsing to 0 / 1970-01-01.
- **IMP-024** — `FixedClock::set_today()` for midnight-rollover tests
  (backed by `RefCell` — `Cell<String>` cannot derive `Debug`).
- **IMP-R1** — `InMemoryUsageStore` LIKE matcher rewritten iteratively
  (no exponential recursion) with the pattern collected once per query.

## Phase 7 — Dead code, assets & dependencies

- **IMP-019** — Deleted empty `OnboardingScreen` + route, both unused
  `CompositionLocal`s, the never-shown `SnackbarHost` wiring,
  `AppTopBar` title/subtitle defaults, and 8 unused `AppDimensions`
  fields (trimmed to the 4 read via `dimens`); dynamic color scheme is
  now `remember`ed. Also removed the parent directory of the deleted
  onboarding screen.
- **IMP-020** — Removed the dead non-clickable **Language** and **Unit
  Display** Settings rows, their strings, and imports.
- **IMP-021** — Inlined the 1-line delegate use cases
  (`GetCurrentSpeedUseCase`, `SaveUsageUseCase`, `GetDailyUsageUseCase`)
  into `SpeedMonitorService` (repositories injected directly; only the
  calendar logic in `GetMonthlyUsageUseCase` remains a use case) and
  deleted grep-verified dead repository/DAO/datasource APIs
  (`getTodayUsage`, `observeTodayUsage`, `getUsageByDateRange`,
  `getCurrentSpeed` snapshot, `getLastNDays`, `getCurrentMonth*`,
  `getByMonth`, `deleteOldRecords`, `getAll`, `isWifiConnected`/
  `isMobileConnected` on the datasource, `getCurrentTotalBytes`).
  `lifecycle-viewmodel-compose` dropped (no direct call site).
- **IMP-022** — Ruling: Rust stays the service-notification formatter
  (the shipped native core); screens keep Kotlin `FormatUtils` for live
  values. Removed zero-caller `FormatUtils.formatBytes`/
  `formatSpeedCompact`, the Rust `formatDuration` JNI export +
  `RustBridge.formatDuration`, and the service's unused `FormatUtils`
  import.
- **IMP-005** — `material-icons-extended` replaced with
  `material-icons-core` (Home/Settings/Info/Refresh) plus 20 vendored
  glyphs in `presentation/theme/icons/VendoredIcons.kt`, copied verbatim
  (Apache-2.0) from androidx's extended sources so only used icons ship.
- **IMP-006** — Dead `androidTestImplementation` deps and the test
  runner removed (no `androidTest` source set exists).
- **IMP-018** — Deleted legacy mipmap `.webp` launchers (shadowed by
  adaptive icons at minSdk 28), template `colors.xml` and the unused
  grid `ic_launcher_background` drawable, 10 unused typography styles,
  and unused strings. `outfit_medium` is kept — it **is** used.

## Optimization follow-up — idle, RAM, storage, UX

Applied from the follow-up optimization list:

- **Configurable polling interval** — Settings → Display → *Update
  Interval* cycles 1s → 2s → 3s (`PreferenceManager.pollingIntervalSeconds`,
  coerced to 1–3); `SpeedRepositoryImpl` restarts the datasource flow at
  the chosen cadence via `flatMapLatest` (baseline reseeds on collection,
  so no counter spikes). Longer intervals roughly halve wakeups and
  `notify()` Binder calls.
- **Reused status-icon bitmap** — `NotificationHelper` now draws into a
  single cached 96×96 `ALPHA_8` Bitmap/Canvas (cleared with
  `PorterDuff.Mode.CLEAR`) instead of allocating per tick
  (~9 KB vs ~36 KB ARGB_8888 per allocation).
- **Silent channel** — notification channel importance is now
  `IMPORTANCE_LOW` with the builder's silent/alert-once settings, so
  1-second updates never peek, chime, or vibrate (Android locks channel
  importance at creation; existing installs keep theirs).
- **Subscription-gated publishing** — `TrafficStateManager` always tracks
  peak speed, but skips publishing `speed`/`dailyUsage` StateFlow values
  when `subscriptionCount == 0` (UI closed), eliminating background
  per-second StateFlow churn; subscribers receive the next tick's sample.

Already present before this pass (verified, kept as-is): screen-off and
network-loss polling pauses, status-bar value formatting +
`fitTextToWidth`, release R8 minify + resource shrink, the trimmed Rust
release profile, `serviceScope` teardown (no `MainScope`), the in-app
GitHub release check, the battery-optimization exemption prompt, and the
absence of periodic Room writes.

Deliberately **not** applied, with reasons:

- *Pause when the status bar is hidden* — no public API lets a background
  service observe status-bar visibility; it would require an overlay
  window or an accessibility service (new permission/surface).
- *Isolate the service in `:monitor` process* — a process attribute alone
  gives the service separate `TrafficStateManager`/Room instances from
  the UI, silently disconnecting Home from live updates; it needs a real
  IPC redesign (Binder/Messenger) first.
- *Drop manual counting / remove Room entirely* — manual `TrafficStats`
  counting is the fallback when `PACKAGE_USAGE_STATS` is denied and
  drives the notification's mobile/Wi-Fi split; Room provides offline
  history. Per-second DB writes were already gone.

## Tests & verification

- Rust: `cargo test` — 126 core tests + 2 bridge tests pass (incl. new
  date/clock/parts/LIKE edge cases, watched RED before the fixes);
  `cargo clippy -- -D warnings` clean for both crates.
- Kotlin: unit tests updated/extended (boot receiver QUICKBOOT-negative,
  `TrafficStateManager` session stamp + subscription guard,
  `PreferenceManager` polling coercion, Settings interval cycle,
  `IMPORTANCE_LOW`, deleted-delegate test files removed). **Not run
  locally** — this environment has no JDK/Android SDK; CI's
  `testDebugUnitTest` (now gating every build mode) is the gate.
- Workflow YAML validated; XML resources validated; no dangling
  references to removed APIs.
