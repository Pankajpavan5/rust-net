# Changelog

## Unreleased

- Configurable polling interval (Settings → Display → Update Interval,
  1s/2s/3s, default 1s). Session usage scaling follows the interval so
  totals stay correct at slower polls.
- Status-bar icon bitmap/Canvas/paints are reused across updates instead
  of allocating a 96×96 bitmap every second.
- Notification channel moved from `speed_monitor_channel_v5` (DEFAULT)
  to `speed_monitor_channel_v6` (LOW) — channel importance is immutable
  per id, so the id had to change; the legacy channel is deleted.
- `libnetspeed.so` release profile: size optimization, LTO, single
  codegen unit, stripped (no `panic="abort"`; JNI relies on
  `catch_unwind`).
- Deferred: isolating `SpeedMonitorService` in `android:process=":monitor"`.
  The service and UI share state only through the in-memory
  `TrafficStateManager` singleton (plus one Room DB and one
  SharedPreferences file), so a second process needs a Binder/IPC state
  channel first; the manifest flag alone freezes the UI at zero speed.

## 2.0

### 1. Idle & power-saving states
- Screen off pauses monitoring: a receiver for `ACTION_SCREEN_OFF`
  cancels the polling job; `ACTION_SCREEN_ON` restarts it (reseeding
  the speed baseline and refreshing today's base from system stats).
- Disconnected idle: a default-network callback cancels polling and
  removes the notification on `onLost`; `onAvailable` resumes.
- Status-bar-hidden idle: **not implemented** — a background service
  has no public API to observe status bar visibility. It would need an
  overlay window with insets, out of scope here.

### 2. UI / ForegroundService decoupling
- UI collects state with `collectAsStateWithLifecycle()` (detaches
  below `STARTED`); ViewModel `stateInWhileSubscribed` unchanged.
- Service state is primitive `Long` counters/timestamps plus a base
  snapshot held as primitive fields. No Activity, Compose state, or
  ViewModel references in the service (verified by inspection; it
  injects only use cases and singleton managers).

### 3. Data usage counting
- Periodic Room writes removed: the per-minute save loop is gone.
  Today's base refreshes from `NetworkStatsManager` (via the daily
  usage use case) whenever monitoring (re)starts, a final save runs
  once in `onDestroy`, and History loads sync from system stats on
  demand.
- Per-second live delta still uses `TrafficStats` counters in memory.
  Querying `NetworkStatsManager` every second would cost more battery
  (binder IPC) than the arithmetic it replaces.

### 4. Status bar icon & notification
- Speed drawn on a small Canvas bitmap via `IconCompat.createWithBitmap`.
- Overflow fix: one decimal below 10 (`4.2`), whole number rounded
  HALF_UP at 10 and above (`47.5` → `48`), plus dynamic text-size
  fitting with `paint.measureText()` against the icon width.
- Notification stays silent, ongoing, alert-once, service category.

### 5. Optional enhancements
- Battery-optimization prompt already existed in Settings → System.
- Deferred (optional, not in 2.0): configurable polling interval,
  daily data-limit alerts, quick Wi-Fi/mobile toggles.

### 6. In-app update check
- Settings → System → **Check for Updates** opens
  https://github.com/Pankajpavan5/rust-net/releases/latest in the
  browser (`ACTION_VIEW`). No version-compare API call in 2.0.

### Fixes bundled in 2.0
- Blank-date live usage no longer prepends an empty row in History.
- ViewModel unit tests fixed to advance the test scheduler before
  asserting `uiState` (they previously read stale state). New test
  covers the update-check intent.
