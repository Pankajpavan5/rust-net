# Bug log — Net Indicator (`rust-net`)

- [BUG-001] 96x96 icon bitmap + Canvas + 2 Paints allocated every notification update | Date: 2026-12-19 | Severity: Medium | Status: Fixed (Kotlin compile unverified locally)
- Location: app/src/main/java/com/englesoft/netspeedindicator/core/util/NotificationHelper.kt:144 (pre-fix)
- Symptom: Expected steady-state icon rendering with no per-tick allocation. Actual: ~36KB bitmap plus Canvas/Paint/Rect objects allocated ~1x/sec for the life of the foreground service. Trigger: every `buildNotification` from the speed collector.
- Hypotheses Tested: H1 allocation site in `createStatusIcon` — confirmed by code inspection (createBitmap per call). H2 allocation elsewhere (notification builder) — rejected, minor vs bitmap. H3 ALPHA_8 required — rejected as smallest safe fix; OEM-dependent AA text, kept ARGB_8888.
- Root Cause: `createStatusIcon` created a fresh bitmap/canvas/paints per draw instead of reusing one scratch icon.
- Fix: Reuse one lazy Bitmap+Canvas and two Paints/React bounds in the `NotificationHelper` object; `@Synchronized` (callers on main + Default threads); `eraseColor(TRANSPARENT)` per draw; paint textSize reset per draw because `fitTextToWidth` mutates it.
- Verification: Kotlin tests updated (channel) but NOT run locally (no Android SDK); CI `testDebugUnitTest` must confirm. Counterfactual: reverting to per-call allocation restores the churn (inspection-level proof).
- Lesson: Any per-tick draw helper must own reused scratch objects; grep allocation sites before adding periodic work.

- [BUG-002] Notification channel stuck at IMPORTANCE_DEFAULT | Date: 2026-12-19 | Severity: Low | Status: Fixed (Kotlin compile unverified locally)
- Location: NotificationHelper.kt:27,65 (pre-fix)
- Symptom: Expected silent/low-importance channel. Actual: `speed_monitor_channel_v5` created with `IMPORTANCE_DEFAULT`; Android makes importance immutable after creation, so editing the level on the same id is a no-op on existing installs.
- Hypotheses Tested: H1 change importance in place — falsified by Android API semantics. H2 new channel id required — confirmed.
- Root Cause: Channel importance was set on an already-created channel id; ids carry their creation-time importance forever.
- Fix: New id `speed_monitor_channel_v6` with `IMPORTANCE_LOW`; legacy v5 deleted in `createNotificationChannel`; `NotificationHelperTest` assertion updated DEFAULT -> LOW.
- Verification: Test updated, not run locally (no SDK). CI must confirm.
- Lesson: Channel id is part of the importance contract; bump the id suffix whenever importance/soundness changes.

- [BUG-003] Session usage accumulation assumes 1s polls | Date: 2026-12-19 | Severity: High (latent, triggered by adding configurable interval) | Status: Fixed
- Location: SpeedMonitorService.kt:265-273 (pre-fix); mirrored in rust/netspeedindicator/src/session.rs `on_speed`
- Symptom: Expected usage totals correct at any polling interval. Actual: counters added bytes/sec once per sample, implicitly assuming 1 sample = 1 second; at 2s/3s polls totals (notification text + saved Room snapshot) would undercount 2-3x.
- Hypotheses Tested: H1 source emits bytes (not bytes/sec) — rejected, SpeedDataSource normalizes by elapsed time. H2 accumulation assumes 1s — confirmed in service and Rust mirror.
- Root Cause: Per-sample accumulation conflated rate with quantity; the 1s assumption was implicit in both implementations.
- Fix: Scale by normalized interval seconds in Kotlin service (`bps * intervalSec`, captured at `startMonitoring`) and Rust `SessionTracker::on_speed_with_interval`; new tests pin 3s scaling and garbage-interval normalization to 1s. Polling interval preference (1/2/3s) added end-to-end: PreferenceManager -> Settings UI -> use case/repository -> SpeedDataSource.
- Verification: Rust `session::tests::interval_scales_session_bytes_and_normalizes_garbage` PASS, `preferences::tests::polling_interval_default_is_1000_and_normalizes` PASS (cargo test). Kotlin tests added, not run locally (no SDK).
- Lesson: Any rate-to-total accumulation must name its dt explicitly; mirror pure logic in Rust tests whenever Kotlin timing changes.
