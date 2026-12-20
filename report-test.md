# Net Speed Indicator — Install Test Report (v3.0.2 Release)

| Field | Value |
|---|---|
| App | `com.englesoft.netspeedindicator` |
| Version tested | 3.0.2 / versionCode 5 (release APK) |
| Device in reports | SM-A346E, Android 15, device-89, PID 31633 |
| Report date | 2026-12-21 |
| Evidence base | Three on-device reports (A/B/C below), pasted code audit, local 3.0.2 source at `rust-net/`, release binary check (`rust-net-apk-v3.0.2/release-v3.0.2.apk` + R8 mapping) |
| This session | Source/binary analysis only. No device commands, no code edits, no tests run. |

## Executive summary

App works after install: 1 Hz `TrafficStats` polling itself is cheap, 0.0% CPU instantaneous when idle/stopped (Report A). High CPU/RAM feeling in reports comes mostly from:

1. **Infinite blink animation on Home screen** — still present in 3.0.2 release binary. Main RenderThread/Mali/gfxinfo load.
2. **1 Hz foreground notification updates under traffic** — SystemUI/launcher/surfaceflinger react every posted tick. This is inherent feature cost, small when idle.
3. **Native heap + GL retained after UI use** — same process for Activity + service. Magnitude varies by state/time; not attributable from source alone.
4. **Misread metrics in reports** — cumulative thread TIME+, SQLite cache misses, RSS shared code. These inflated several conclusions.

History collector bug from v3.0.1-era reports is **already fixed in the 3.0.2 release binary** (binary-proven, see §4), but its CPU effect was always tiny and reports measured it on the wrong thread/dispatcher.

## 1. Problems seen after install

### P1. Blink animation redraws continuously (confirmed, still in release)

- `HomeScreen` uses `rememberInfiniteTransition(label = "BlinkShared")`, alpha read in `drawBehind` (`app/src/main/java/com/englesoft/netspeedindicator/presentation/screen/main/home/HomeScreen.kt:103-112,476-490`).
- Draw-phase only: no recomposition (IMP-016), but alpha changes every frame, so frame clock runs while Home is composed and Activity is not STOPPED.
- No RESUMED gate. If a translucent overlay (e.g. `googlequicksearchbox`) leaves Activity PAUSED instead of STOPPED, blink keeps running.
- Release evidence: R8 mapping contains `BlinkingDot` at source lines 476–488; `rememberInfiniteTransition` present. Blink fix from audit was never applied before 3.0.2 release build.
- Observed match: Report C — 3,607 gfxinfo frames in ~276 s with Google app top resumed; RenderThread 11.7 s cumulative, main 8.76 s, `mali-cmar-backe` active.

### P2. 1 Hz notification cascade under traffic (real, by design)

- Service polls every 1 s by default (`data/preferences/PreferenceManager.kt:63-64`), formats 6 Rust JNI strings and builds/posts notification when visible key changes (`core/service/SpeedMonitorService.kt:502-537`).
- Dedupe works for idle/unchanged ticks. Under moving traffic, speed value changes most seconds → new key → icon redraw/copy → `notify()` → SystemUI rebind, launcher badge listeners, compositor redraw.
- Observed match: Report B — SystemUI 33.3% instantaneous, surfaceflinger 20.0%, composer 13.3%, system_server 10.0% during active updates; logcat `notify(1001)` with `parcelDataSize=3688`, BigTextStyle on `speed_monitor_channel_v5`.
- Idle counter-evidence: Report A — 0.0% instantaneous CPU, all 46 threads, background stopped.

### P3. Native heap and GL memory stay resident after UI use (plausible, unverified attribution)

- Activity and `SpeedMonitorService` run in same process (no `android:process` in `app/src/main/AndroidManifest.xml:40-63`; activity auto-starts service `presentation/app/MainActivity.kt:51-59`).
- Reports: Native Heap 17.2–20.6 MB PSS, GL mtrack 3.34–5.7 MB PSS, 1 Skia Vulkan context retained after stop.
- Source cannot attribute heap. Contributors possible: Compose/Skia/HWUI caches, glyph cache, icon bitmap copies, normal process arenas. Needs heapprofd/perfetto trace before any fix claims a number.

### P4. History live-merge cost (was real on v3.0.1 snapshot, fixed in 3.0.2 binary)

- Old mechanism: `observeRealtimeUsage()` collected `dailyUsage` in `viewModelScope` forever; bottom nav `popUpTo(saveState=true)` kept History ViewModel alive off-screen (`presentation/component/AppBottomNavigation.kt:98-104`).
- Current code: merge inside `uiState` combine, `SharingStarted.WhileSubscribed(5000)` (`presentation/screen/main/history/HistoryViewModel.kt:49-65`); `TrafficStateManager` skips publishing with no subscribers (`data/manager/TrafficStateManager.kt:58-62`).
- Release binary proof: mapping shows constructor `combine` (line 49) + `WhileSubscribed` (line 65); `observeRealtimeUsage` 0 hits in mapping and dex.
- Why reports still show cost: cumulative thread times since process start + wrong dispatcher attribution (see §3). Merge runs on Main, not `DefaultDispatch`. Copy is ≤92 items, only when today's entry differs (`HistoryViewModel.kt:113-119`) — microseconds/tick.

### P5. Monitoring returns after swipe / reboot (behavior, may surprise user)

- Swipe from Recents: `onTaskRemoved` schedules FGS restart in 1 s (`SpeedMonitorService.kt:659-704`) unless user pressed Stop in app.
- Boot: receiver + `serviceEnabled=true` default (`PreferenceManager.kt:69`) restarts monitoring after reboot.
- Opening app: `MainActivity` auto-starts service if not explicitly stopped (`MainActivity.kt:51-59`).
- Only explicit Stop on Home (`HomeViewModel.kt:107-114`, sets `serviceEnabled=false` + `finishAffinity`) fully stops persistence.

### P6. Channel badge may persist on existing installs (unverified on device)

- Code sets `setShowBadge(false)` (`core/util/NotificationHelper.kt:106`).
- Android locks channel settings at creation. Channel `speed_monitor_channel_v5` (`:29`) created by an older build can keep old badge setting despite code.
- Report B launcher reaction suggests device channel state needs checking. Source-only session cannot confirm.

## 2. CPU usage

Reports are same PID 31633 at different times/states. Numbers cannot be chained causally.

| Metric | Report A (device-89) | Report B | Report C |
|---|---|---|---|
| Instant CPU idle/stopped | 0.0% all threads (`mStopped=true`) | — | — |
| Process CPU total | Historical only: DefaultDispatch 1.00 s + 0.71 s, binder 1.10 s, DefaultExecutor 0.31 s | 36.38 s in 33m05s ≈ 1.8% avg direct | dumpsys cpuinfo style % over uptime, not instant rate |
| Top threads (cumulative) | — | 7 DefaultDispatch workers alive | RenderThread 11.7 s, main 8.76 s, DefaultDispatch ~1–1.6 s each, binder:31633_4 1.10 s |
| Direct polling work | Tiny at idle | ~1–2% | DefaultDispatch ~0.1% ea instant |

Reading rules:

- Thread TIME+ / cumulative CPU seconds accumulate since process start. They never reset by leaving a tab. Rate needs T0/T+60s deltas in a fixed state.
- `DefaultDispatch` is shared pool: service collector (`serviceScope = Dispatchers.Default`, `SpeedMonitorService.kt:99`) + repository work. History merge cost lands on Main. Attributing DefaultDispatch time to History is wrong.
- `%` in dumpsys cpuinfo/top instant samples during traffic include SystemUI cascade (P2), not app polling alone.
- Screen-off polling pause works (`SpeedMonitorService.kt:126-139,181-200`: cancel + join). Report A 0.0% stopped sample supports this.

## 3. RAM usage

| Metric | Report A | Report B | Report C |
|---|---|---|---|
| Total PSS | 62.3 MB | 35.0 MB (+10.1 MB swapped) | 38.8 MB (28.2 MB private dirty) |
| RSS | 175.4 MB | 141.8 MB | 152.5 MB |
| SwapPSS | 4.2 MB | 10.1 MB pushed | — |
| Native Heap PSS | 20.6 MB (25.5 MB alloc / 54.6 MB size) | 52.9 MB size, 13.8 MB alloc, 35.7 MB free retained | 17.2 MB PSS (19.4 MB alloc / 32.2 MB size) |
| Dalvik Heap PSS | 13.2 MB | 7.4 MB | 4.1 MB |
| Graphics GL mtrack | 5.7 MB PSS (164.9 KB GPU textures, 560.7 KB glyph cache) | Render/hwui threads resident | 3.34 MB allocated |

Explainers:

- RSS inflated by shared mapped code: ~103–104 MB RSS vs only ~2.4 MB PSS for Code (Report A). PSS is real footprint metric. Audit verdict correct.
- PSS variation 35–62 MB across reports = different states (UI used vs not, swap pressure, heap growth/retention), not growth leak proof.
- Native heap size >> alloc in B = retained free arenas after churn (icon copies, Compose). Alloc is live data; size/free is allocator retention. GC/allocator behavior, not necessarily leak.
- DB memory 179 KB (24 KB disk) all reports — negligible.

## 4. Improvements already in 3.0.2 (verified in source and/or release binary)

1. **History gating** — combine + `WhileSubscribed(5000)` (`HistoryViewModel.kt:49-65`). Binary-proven in release mapping.
2. **Subscription-gated publishing** — `TrafficStateManager` skips `speed`/`dailyUsage` publish at zero subscribers (`TrafficStateManager.kt:53-62`). Peak/session stamp still tracked.
3. **Notification dedupe** — visible-key compare before `notify()` (`SpeedMonitorService.kt:259-278,519-524`).
4. **Icon cache + reused bitmap** — one 96×96 `ALPHA_8` scratch bitmap/Canvas/Paints, icon cached by (value,unit), copy only handed out on change (`NotificationHelper.kt:41-53,176-187,248`). ~9 KB vs ~36 KB ARGB claim correct.
5. **Screen-off / no-network pause** — collector cancelled and joined, snapshot saved (`SpeedMonitorService.kt:126-200`).
6. **Silent low-importance channel** — `IMPORTANCE_LOW`, `setShowBadge(false)`, no sound/vibration, `setOnlyAlertOnce` (`NotificationHelper.kt:98-114,160-165`). Existing-install caveat P6.
7. **Polling on background dispatcher** — `Dispatchers.Default`, fixed-rate deadline loop, `sampleElapsedMs` scaling (`SpeedDataSource.kt:25-35`, `SpeedMonitorService.kt:99,465-466`).
8. **DB write batching** — no per-tick writes; pause/rollover/destroy/load + periodic 60 s save (`SpeedMonitorService.kt:82,483-489,548,735`). History syncs only today/missing days in one batch (`UsageRepositoryImpl.kt:80-98`).
9. **Polling interval setting 1/2/3 s** — wired end-to-end (PreferenceManager → `SpeedRepositoryImpl.kt:29-33` flatMapLatest → Settings UI).
10. **Status-icon fit** — decimals dropped ≥10, `fitTextToWidth` shrink (`NotificationHelper.kt:79-92`). Gemini turn-7 clipping claim (`"47. KB/s"`) not present in this code path.
11. **Compose immutability/caching** — `@Immutable` models, remembered format strings (IMP-015/016 comments in `HomeScreen.kt:73-75,99-102,248-254`).

## 5. Bugs and non-bugs

### Confirmed defects in 3.0.2 release

| # | Defect | Evidence | Severity |
|---|---|---|---|
| B1 | Infinite blink animation never fixed before release; continuous draw while Home composed / Activity PAUSED | `HomeScreen.kt:103-112,476-490`; release mapping `BlinkingDot` 476–488 | Main CPU defect. Fix in §6 R1. |
| B2 | Notify key includes cumulative usage strings, so posts continue during steady-speed transfers even if speed text stable | Key parts `SpeedMonitorService.kt:519-523` include `mobileUsageStr`/`wifiUsageStr` | Perf opportunity, not correctness bug. Tradeoff in R4. |

### Report claims rejected / misread (not bugs)

| Claim | Why rejected |
|---|---|
| Per-tick bitmap/Paint allocation | Reused scratch bitmap/Paints; copy only on (value,unit) change. Under fluctuating traffic copy can occur most ticks — 9 KB, not fresh 36 KB alloc/tick. |
| Per-tick SQLite writes | Writes listed in §4.8. Reads happen on resume/load and History open. |
| DB 44–311 misses prove waste | SQLite prepared-statement cache hits/misses. First use of each SQL string misses normally in short-lived process. DB RAM 179 KB. |
| RSS 152–181 MB = app bloat | ~104 MB shared code RSS. Use PSS (35–62 MB by state). |
| Stopped Activity retained = leak | Normal Android back-stack retention, single instance. No static/Context leak found in reviewed source; `HomeViewModel` uses `@ApplicationContext` (`HomeViewModel.kt:25`). |
| `:monitor` process saves 15–25 MB PSS | Unverified guess. Rejected in `CHANGELOG-v3.md:226-229`: needs IPC redesign, breaks shared `TrafficStateManager`/Room. |
| History fix absent from release APK | False. Binary mapping proves combine+WhileSubscribed present (§1 P4). |

### Unverified (needs device measurement, not source)

- Google-overlay PAUSED theory for blink (mechanism in code, device state unconfirmed in this session).
- Native heap attribution 17–29 MB (needs heapprofd).
- Device notification channel badge state (P6).
- Installed APK hash equals workspace `release-v3.0.2.apk` hash (assumed; verify before retest).

## 6. Recommended improvements (ranked)

### R1. Remove blink — static dot (highest value, small change)

In `HomeScreen.kt`: delete blink transition block (lines 99–112); remove `blinkAlpha` params from `CurrentSpeedCard` (line 242) and `TotalUsageCard` (line 523); replace `BlinkingDot` calls (lines 283, 626–629) with:

```kotlin
@Composable
private fun StatusDot(color: Color = MaterialTheme.colorScheme.onPrimary) {
    Box(Modifier.size(8.dp).clip(CircleShape).background(color))
}
```

Remove unused imports: animation-core (lines 5–10), `State` (line 36), `drawBehind` (line 44). Expected: gfxinfo frames ≈0 sitting on Home; frames stay 0 in PAUSED overlay state. Static beats RESUMED-gated blink (zero frame clock, no lifecycle edge cases).

### R2. Do not reapply History patch — verify by delta test instead

Already in release. Prove with: force-stop → open History → leave tab → wait 10 s → thread stat delta T0/T+60s on fixed tab/screen state. Expect Main merge delta ≈0 off-screen. `DefaultDispatch` delta from service tick belongs to P2, not History.

### R3. Test 2 s polling via existing setting before changing default

Settings → interval 2 s (or 3 s). Halves/thirds TrafficStats wakeups, notify posts, icon copies. Measure same traffic at 1 s vs 2 s: binder thread delta, logcat notify count/min. Only then consider default change at `PreferenceManager.kt:64` (1→2). Tradeoff: icon freshness.

### R4. Optional notify-key refinement (only if logcat proves waste)

Exclude cumulative `mobileUsageStr`/`wifiUsageStr` from dedupe key (`SpeedMonitorService.kt:519-523`) so steady-speed ticks skip `notify()`. Tradeoff: expanded shade totals go stale until speed changes. Skip unless measured posts with unchanged speed text are frequent.

### R5. Channel badge: check device, bump ID only if wrong

Inspect channel `speed_monitor_channel_v5` badge state on device. If badge on despite code false, bump `CHANNEL_ID` to v6 (`NotificationHelper.kt:29`) to force fresh channel. Cost: user notification prefs reset. Do not bump blind.

### R6. Native heap: profile before fixing

Perfetto `heapprofd` before/after UI open/close, stopped state capture. Do not split `:monitor` process without IPC design (singleton state/Room/prefs are process-local). Do not expect finish-on-back to free heap while same-process FGS lives.

## 7. Verification protocol (per state, delta-based)

States: swiped from Recents, Home open, Home pressed (STOPPED), Google overlay on top (PAUSED).

```text
dumpsys gfxinfo com.englesoft.netspeedindicator reset
sleep 60
dumpsys gfxinfo com.englesoft.netspeedindicator | grep -E "Total frames|Janky"
dumpsys activity activities | grep -A3 netspeedindicator
dumpsys meminfo com.englesoft.netspeedindicator
top -H -n 1 -p <pid>          # compare TIME+ deltas at T0/T+60, not totals
```

Pass criteria after R1: frames ≈0 on Home and in PAUSED overlay; RenderThread/mali deltas ≈0 stopped/swiped. After R3: notify/min and binder delta scale ~1/interval at same traffic.

## 8. Other notes

- Graphics baseline (Report A): 3,804 frames, 0.42% jank (16), p50 frame 10 ms, GPU p50 3 ms, 0 slow bitmap uploads. Frame count is blink-era artifact, jank itself low.
- Threads: 36–46 across reports (normal pool variance: DefaultDispatch workers, Room arch_disk_io, binder pool, RenderThread, hwuiTask0/1, mali). Idle pool threads cost no CPU.
- Rust scope: JNI formatters only (`RustBridge.kt:19-22`; `format.rs` pure formatting, no loop). Rust is not background CPU source per source.
- Gemini Chat 1 turn 7 fixes (icon clipping, decouple service, NetworkStatsManager switch, names “VelocityNet”/`com.master.velocitynet`) do not match this codebase/package and were not used as evidence here.
- Chat 2 (Net Speed CPU Fix) contains only initial user prompt, no model response. No evidence taken from it.

## 9. Skipped / risks

- Skipped: device commands (source-only choice), code edits, unit-test runs, APK rebuild.
- Risk 1: device APK ≠ workspace release file hash — retest conclusions (P4 binary proof) assume same build.
- Risk 2: cumulative/dumpsys percentages in reports reused without raw re-measurement — R2/R3 delta protocol required for proof.
- Risk 3: native heap + overlay PAUSED + channel badge remain unverified until device checks in §7.
