# Improvement log — Net Indicator (`rust-net`)

- [IMP-001] Reused status-icon scratch objects | Date: 2026-12-19 | Bug: BUG-001 | Category: Code
- Before: `createStatusIcon` allocated bitmap/canvas/paints/rects per ~1s update.
- After: Single reused Bitmap+Canvas+Paints under `@Synchronized`; ARGB_8888 kept (ALPHA_8 left as documented shortcut).
- Impact: Removes a permanent 1Hz allocation source in the foreground service path.

- [IMP-002] Process isolation gated on IPC design | Date: 2026-12-19 | Bug: none (deferred optimization) | Category: Architecture
- Before: `android:process=":monitor"` looked like a one-line manifest win.
- After: Deferred with evidence in CHANGELOG: service/UI share only the in-memory `TrafficStateManager` singleton, one Room DB file, and one SharedPreferences file. Isolation requires a Binder/IPC state channel (and multi-process storage decisions) first; the manifest flag alone freezes Home at zero. `RustBridge`/`loadLibrary` and the boot receiver are not blockers.
- Impact: Prevents a silent UI-freeze regression from a drive-by manifest edit.

- [IMP-003] No subscription-count guard in TrafficStateManager | Date: 2026-12-19 | Bug: none (considered, rejected) | Category: Code
- Before: Guarding `updateSpeed`/`updateDailyUsage` when no UI subscriber looked like free RAM savings.
- After: Rejected and documented in code: peak speed must keep tracking while UI is closed (it lives in the manager), and the service needs `liveUsage` for the notification regardless, so the guard saves ~nothing and would freeze peak.
- Impact: Prevents a correctness regression disguised as an optimization.

- [IMP-004] Rust release profile for libnetspeed.so | Date: 2026-12-19 | Bug: none | Category: Tooling
- Before: Bridge crate had no `[profile.release]`; CI `cargo ndk build --release` used defaults.
- After: `opt-level="z"`, `lto=true`, `codegen-units=1`, `strip=true` on the bridge crate only. `panic="abort"` deliberately omitted (bridge JNI boundary uses `catch_unwind`).
- Impact: Smaller stripped native library in the release APK; host release build verified locally.
