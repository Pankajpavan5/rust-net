# New UI + Per-App Usage Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the old UI with the uploaded 4-screen prototype (Home / Data usage / App detail / Settings) and add real per-app usage (rolling 7 days list, today hourly detail), shipped as v3.0.4 on `draft`.

**Architecture:** Android framework stays in the data layer. `UsageDataSource` reads `NetworkStatsManager` per-UID buckets; a pure mapper aggregates them into domain `PerAppUsage`; Repository exposes suspend IO methods; History/Data-usage and new AppDetail ViewModels consume them; Compose screens render charts as Canvas bars. Service, notification, Rust core, Room schema untouched.

**Tech Stack:** Kotlin, Jetpack Compose (Material3), Hilt, Navigation Compose type-safe routes, kotlinx serialization (existing), JUnit/Robolectric (existing). No new dependencies.

**Spec:** `docs/superpowers/specs/2026-12-21-new-ui-per-app-design.md` (canonical mockup: `docs/superpowers/specs/mockup-4screen-prototype.html`)

## Global Constraints

- Version: `versionName = "3.0.4"`, `versionCode = 7`, branch `draft` only; `main` untouched.
- No `QUERY_ALL_PACKAGES`; manifest gets MAIN/LAUNCHER `<queries>` intent only; unresolved UIDs skipped.
- No new dependencies; charts are hand-rolled Canvas. No chart, icon-loading, or stats libraries.
- Service/notification/Rust/Room schema unchanged. Android framework code stays in Kotlin data layer; Rust mirror only gains the theme-set event (Task 8).
- Speed test: omitted entirely (future scope). Do not add a dead button.
- No local Android SDK: Kotlin compile/test verification happens in CI at checkpoints (after Task 2, after Task 6, final Task 9) via `gh workflow run build-apk.yml --ref draft -f build_mode=both` + `gh run watch`. Unit tests are still written test-first per task.
- Keep existing file/class names `History*` for the Data usage screen internals (route `ScreenRoute.History` unchanged); only user-visible label changes to "Data usage".
- Preserve the static-dot fix (commit 998df70): no infinite animations in new Home UI.
- Every Canvas chart has a text equivalent nearby (readout/totals are real Text); chart containers carry `contentDescription`.

## Review Focus

- **No Usage Access permission:** per-app list/detail empty with grant banner; week chart (Room totals) still works; after returning from settings with permission granted, list reloads. Pinned in Task 3 (VM permission test) and Task 4 (banner UI).
- **Uninstalled/shared-UID apps:** unresolved UID rows skipped without crash; shared UID uses first package's label. Pinned in Task 1 mapper tests.
- **`STATE_ALL` bucket double-count:** grouping partitions by bucket state (FOREGROUND vs DEFAULT) and ignores STATE_ALL rows; totals must not double. Pinned in Task 1 mapper test with synthetic rows for all states.
- **Midnight rollover during week load:** week window computed once from a single clock snapshot (today−6..today); no duplicate/missing dates. Pinned in Task 3 `weekDatesDescending` test.
- **Fresh install / zero traffic:** zero-traffic apps filtered, chart bars zero-height with readout `0 B`, average divides by fixed 7. Pinned in Task 1 (zero filter) and Task 3 (empty week state).

---

## File Structure

Create:
- `app/src/main/java/.../domain/model/PerAppUsage.kt` — `PerAppUsage`, `PerAppBucketRow`.
- `app/src/main/java/.../data/mapper/PerAppUsageMapper.kt` — pure aggregation + hourly totals.
- `app/src/main/java/.../presentation/screen/main/appdetail/AppDetailViewModel.kt`
- `app/src/main/java/.../presentation/screen/main/appdetail/AppDetailUiState.kt`
- `app/src/main/java/.../presentation/screen/main/appdetail/AppDetailUiEvent.kt`
- `app/src/main/java/.../presentation/screen/main/appdetail/AppDetailScreen.kt`
- Tests: `data/mapper/PerAppUsageMapperTest.kt`, `data/datasource/SpeedDataSourceTest.kt` exists.

Modify:
- `domain/repository/UsageRepository.kt`, `data/repository/UsageRepositoryImpl.kt`
- `data/datasource/UsageDataSource.kt`
- `AndroidManifest.xml` (`<queries>` MAIN/LAUNCHER)
- `presentation/navigation/ScreenRoute.kt` (+ `AppDetail(uid)`)
- `presentation/screen/main/screen/MainScreen.kt` (detail destination)
- `presentation/component/AppBottomNavigation.kt` (label + detail highlight)
- `presentation/component/AppTopBar.kt` (optional second trailing icon)
- `presentation/screen/main/history/HistoryViewModel.kt`, `HistoryUiState.kt`, `HistoryUiEvent.kt`, `HistoryScreen.kt`
- `presentation/screen/main/home/HomeScreen.kt`
- `presentation/screen/main/settings/SettingsUiEvent.kt`, `SettingsViewModel.kt`, `SettingsScreen.kt`
- `rust/netspeedindicator/src/settings_model.rs` (theme-set event parity)
- `app/src/main/res/values/strings.xml`, `app/build.gradle.kts`, `CHANGELOG.md`, `agent.md`, `summary.md`

Delete: nothing by file; old History month-list UI and `OnSelectMonth` event are removed in place.

---

### Task 1: Pure per-app aggregation

**Files:**
- Create: `domain/model/PerAppUsage.kt`, `data/mapper/PerAppUsageMapper.kt`
- Test: `app/src/test/.../data/mapper/PerAppUsageMapperTest.kt`

**Interfaces:**
- Consumes: nothing.
- Produces:
  - `data class PerAppBucketRow(val uid: Int, val wifi: Boolean, val foreground: Boolean, val startMs: Long, val rxBytes: Long, val txBytes: Long)`
  - `data class PerAppUsage(val uid: Int, val packageName: String, val label: String, val wifiBytes: Long, val mobileBytes: Long, val foregroundBytes: Long, val backgroundBytes: Long)` with `val totalBytes: Long`
  - `fun aggregatePerAppUsage(rows: List<PerAppBucketRow>, resolvePackage: (Int) -> Pair<String, String>?): List<PerAppUsage>` — groups by uid; wifi/mobile split by `wifi`; foreground = sum fg rows, background = sum non-fg rows; skips uid < 10_000, unresolved (resolver null), and zero total; sorted by total desc. `STATE_ALL` filtering happens in Task 2 (rows handed here are already fg/bg-partitioned).
  - `fun hourlyTotals(rows: List<PerAppBucketRow>, dayStartMs: Long): LongArray` — 24 slots; slot = ((startMs − dayStartMs) / 3_600_000) clamped 0..23; sums rx+tx.

- [ ] **Step 1: Write failing tests** — grouping+split+sort; unresolved skipped; uid 9999 and uid −5 skipped; zero-total filtered; fg/bg partition sums; hourly slot mapping (0 → slot 0, 23:59 → slot 23, next-day 24:00 clamped/dropped — builder picks clamp-to-23 vs drop and tests it).
- [ ] **Step 2: Verify red** — CI checkpoint cannot run yet; proceed (tests land with code in Task 2 checkpoint).
- [ ] **Step 3: Implement** both files per signatures above; pure Kotlin, no Android imports.
- [ ] **Step 4: Commit** `feat(usage): pure per-app aggregation + hourly totals`.

### Task 2: NetworkStats per-app queries + repository + visibility

**Files:**
- Modify: `data/datasource/UsageDataSource.kt`, `domain/repository/UsageRepository.kt`, `data/repository/UsageRepositoryImpl.kt`, `app/src/main/AndroidManifest.xml`
- Test: (Task 1 tests execute in CI)

**Interfaces:**
- Consumes: Task 1 `PerAppBucketRow`, `aggregatePerAppUsage`.
- Produces:
  - `UsageDataSource.getPerAppSummaryRows(startMs: Long, endMs: Long): List<PerAppBucketRow>` — `querySummary(TYPE_WIFI, null, …)` + `querySummary(TYPE_MOBILE, null, …)`; per bucket: uid, `state == STATE_FOREGROUND` → foreground=true else false; **skip `state == STATE_ALL` buckets**; startMs = bucket.startTimeStamp.
  - `UsageDataSource.getPerAppDetailRows(uid: Int, startMs: Long, endMs: Long): List<PerAppBucketRow>` — `queryDetailsForUidTagState(type, null, start, end, uid, TAG_NONE, state)` for type ∈ {WIFI, MOBILE}, state ∈ {STATE_FOREGROUND, STATE_DEFAULT}; same row mapping, skip STATE_ALL if present.
  - `UsageRepository.getPerAppUsage(startMs: Long, endMs: Long): List<PerAppUsage>` (IO; resolver via PackageManager: `getPackagesForUid(uid)?.firstOrNull()` → label via `getApplicationLabel`; null → skipped by aggregator; empty list when `!PermissionUtils.hasUsageStatsPermission` — repository takes Context already via Hilt ApplicationContext pattern of impl).
  - `UsageRepository.getPerAppDetailRows(uid, startMs, endMs): List<PerAppBucketRow>` (IO; empty list without permission).
  - Manifest `<queries>` gains MAIN/LAUNCHER intent (existing OEM queries preserved).

- [ ] **Step 1: Implement** data source + repository + manifest per signatures.
- [ ] **Step 2: CI checkpoint** — push, run `build_mode=both`, watch; expect Task 1 tests green. Fix compile errors in place.
- [ ] **Step 3: Commit** `feat(usage): per-app NetworkStats queries + LAUNCHER visibility`.

### Task 3: Data-usage ViewModel (week + per-app state)

**Files:**
- Modify: `presentation/screen/main/history/HistoryViewModel.kt`, `HistoryUiState.kt`, `HistoryUiEvent.kt`
- Test: `app/src/test/.../history/HistoryViewModelTest.kt` (rewrite)

**Interfaces:**
- Consumes: Task 2 repository methods; existing `TrafficStateManager.dailyUsage` live merge; `GetMonthlyUsageUseCase` clock seam.
- Produces:
  - `HistoryUiState(dailyUsage: List<UsageInfo> = emptyList(), isLoading: Boolean = false, selectedDate: String = "", perAppUsage: List<PerAppUsage> = emptyList(), hasUsagePermission: Boolean = true, isPerAppLoading: Boolean = false)` — `selectedMonthIndex` deleted.
  - `HistoryUiEvent.OnResume`, `OnSelectDay(val date: String)` — `OnSelectMonth` deleted.
  - `internal fun weekDatesDescending(today: LocalDate): List<LocalDate>` (7 dates, today first) in HistoryViewModel.kt.
  - VM behavior: init loads week (7 days via existing monthly repository calls covering the window + live-today merge when not loading, as today) and per-app usage for the same window when permission granted; `OnResume` re-checks permission and reloads per-app; load failure clears list (keep T03-BUG-029 pattern); request-token guard retained.

- [ ] **Step 1: Write failing tests** — weekDates 7 descending incl. month boundary (2026-03-02 → Feb dates); init loads 7 entries; no permission → perAppUsage empty + hasUsagePermission false; OnSelectDay updates selectedDate only.
- [ ] **Step 2: Implement** VM/state/event per signatures.
- [ ] **Step 3: Commit** `feat(history): week window + per-app state, drop month selection`.

### Task 4: Data usage screen (chart + per-app list)

**Files:**
- Modify: `presentation/screen/main/history/HistoryScreen.kt`
- Test: compile via CI (Task 6 checkpoint); no new UI tests.

**Interfaces:**
- Consumes: Task 3 state/events; `PerAppUsage`; `PermissionUtils.openUsageAccessSettings` via existing callback pattern.
- Produces: `HistoryScreenContent(uiState, onEvent, onAppClick: (Int) -> Unit = {})`.
- WeekChart: Canvas bars from `dailyUsage` (7 entries), each day a clickable column ≥48dp wide; selected bar highlighted (primary color), others muted; weekday letter + formatted amount under chart; readout line uses existing date formatters; total + average labels (average = total/7).
- Per-app section: header "App data usage" + header total (sum of rows, `FormatUtils.formatBytes`); LazyColumn rows (icon 40dp, label, `Wi-Fi X · Mobile Y` using `R.string` formats, total right); row click → `onAppClick(uid)`; icon via `produceState` IO `PackageManager.getApplicationIcon(pkg)` → bitmap → `asImageBitmap` (hand-rolled, no Coil).
- States: loading spinner row; no-permission banner + grant button (opens Usage Access settings); empty list text when permission granted but no traffic.

- [ ] **Step 1: Implement** screen rewrite + WeekChart + PerAppRow + icon loader.
- [ ] **Step 2: Commit** `feat(ui): Data usage week chart + per-app list`.

### Task 5: App detail screen + ViewModel

**Files:**
- Create: `presentation/screen/main/appdetail/AppDetailViewModel.kt`, `AppDetailUiState.kt`, `AppDetailUiEvent.kt`, `AppDetailScreen.kt`
- Test: unit-test chip filtering logic if extracted pure (filter totals from rows) — builder extracts `fun filteredTotal(rows, wifi: Boolean, backgroundOnly: Boolean): Long` + `hourlyTotals` reuse from Task 1, tests in Task 1 test file append.

**Interfaces:**
- Consumes: Task 2 `getPerAppDetailRows`; Task 1 `hourlyTotals`.
- Produces:
  - `AppDetailViewModel` (`@HiltViewModel`, `SavedStateHandle` reads `uid: Int`) → state: `label, packageName, versionName, isLoading, hasUsagePermission, filterWifi: Boolean = false, backgroundOnly: Boolean = false, hourly: List<Long> (24), foregroundBytes, backgroundBytes, filteredTotalBytes`.
  - Events: `OnTransportSelected(wifi: Boolean)`, `OnBackgroundOnlyChange(enabled: Boolean)`.
  - `AppDetailScreen(vm)` loads detail rows once; chips recompute hourly/totals in memory; subtitle `Today (mobile data|Wi-Fi) · <filteredTotal>`; summary `Foreground X · Background Y` (selected transport); "View app settings" → `ACTION_APPLICATION_DETAILS_SETTINGS` intent; back via `popBackStack`.

- [ ] **Step 1: Write failing tests** for pure filter/total helper (fg+bg default, bg-only, wifi switch).
- [ ] **Step 2: Implement** VM + screen + hourly Canvas chart (24 bars, 0/12/24 labels).
- [ ] **Step 3: Commit** `feat(ui): app detail screen with hourly chart`.

### Task 6: Navigation wiring

**Files:**
- Modify: `ScreenRoute.kt`, `MainScreen.kt`, `AppBottomNavigation.kt`, `strings.xml` (`data_usage` = "Data usage" if absent)
- Test: compile checkpoint.

**Interfaces:**
- Consumes: Task 4 `onAppClick(uid)`, Task 5 screen.
- Produces: `@Serializable data class AppDetail(val uid: Int) : ScreenRoute()`; MainScreen inner NavHost adds `appNavComposable<ScreenRoute.AppDetail>`; HistoryScreen `onAppClick = { uid -> navController.navigate(ScreenRoute.AppDetail(uid)) }`; bottom nav History item label = `R.string.data_usage`; item selected when `hasRoute(History::class) || hasRoute(AppDetail::class)` (generalize isSelected per item: History item also matches AppDetail destination).

- [ ] **Step 1: Implement** route + destination + label/highlight.
- [ ] **Step 2: CI checkpoint** — push, `build_mode=both`, watch; fix compile errors.
- [ ] **Step 3: Commit** `feat(nav): AppDetail route, Data usage label`.

### Task 7: Home restyle

**Files:**
- Modify: `presentation/screen/main/home/HomeScreen.kt`
- Test: existing HomeViewModel/HomeScreen tests stay green (state shape unchanged).

**Interfaces:**
- Consumes: existing `HomeUiState` (unchanged fields).
- Produces: hero layout (Live chip from `isServiceRunning`, session timer, big speed + unit, Peak), Today card with Total/Mobile/Wi-Fi + proportional split bar (Row weights from byte shares, zero-safe), Usage Access banner/button when `!hasUsagePermission` (HomeUiState gains `hasUsagePermission: Boolean` + VM fills from PermissionUtils on init/resume-in-viewmodelScope pattern of SettingsViewModel.checkPermissions).
- No Speed test button. Static dot preserved (998df70).

- [ ] **Step 1: Implement** HomeScreen layout + HomeUiState/VM permission flag (+ test asserting flag defaults/flips with fake probe if seam exists; otherwise compile-only).
- [ ] **Step 2: Commit** `feat(ui): Home hero + today split + usage banner`.

### Task 8: Settings regroup + segmented theme + top-bar icon + version subtitle

**Files:**
- Modify: `SettingsUiEvent.kt`, `SettingsViewModel.kt`, `SettingsScreen.kt`, `AppTopBar.kt`, `rust/netspeedindicator/src/settings_model.rs` (+ its tests)
- Test: `SettingsViewModelTest` (theme-selected event), Rust `settings_model` tests.

**Interfaces:**
- Consumes: existing prefs.
- Produces:
  - `SettingsUiEvent.OnThemeSelected(val index: Int)`; VM: `preferenceManager.setAppTheme(event.index.coerceIn(0, 2))`; Rust mirror: `SettingsUiEvent::OnThemeSelected(i32)` clamped identically + test.
  - `AppTopBar(..., trailingIcon: ImageVector? = null, onTrailingIconClick: (() -> Unit)? = null, secondaryTrailingIcon: ImageVector? = null, onSecondaryTrailingIconClick: (() -> Unit)? = null)` — default nulls keep existing callers identical; Home/Data-usage pass theme-cycle icon → `OnThemeCycle` equivalent (Home/History VMs already? No: theme cycle event lives in Settings VM. Builder call: theme icon on Home/Data-usage top bars cycles via `PreferenceManager` directly is wrong layer; instead reuse Settings event by hoisting a small shared handler — simplest: top-bar theme icon navigates to Settings tab (MainScreen nav) OR cycles through a new shared `ThemeCycle` use-case-free callback passed from MainScreen that calls `preferenceManager.setAppTheme((cur+1)%3)` updated from a collected flow in MainScreen. Builder picks the MainScreen-callback option; document choice in code comment.)
  - Settings sections regrouped (Appearance / Display notifications / Data speed / System) with prototype order; Check-for-updates subtitle = `"Version ${versionName} · GitHub Releases"` from new `SettingsUiState.appVersion: String` (VM fills via PackageManager in init; default "").

- [ ] **Step 1: Write failing tests** (VM theme-selected clamps + persists via fake prefs pattern of existing tests; Rust mirror test).
- [ ] **Step 2: Implement** events (Kotlin+Rust), TopBar second icon, MainScreen theme callback, Settings regroup + version subtitle.
- [ ] **Step 3: Commit** `feat(settings): grouped sections, segmented theme, version subtitle`.

### Task 9: Strings, version bump, final CI + APKs

**Files:**
- Modify: `strings.xml` (data_usage, app_data_usage, daily_usage, foreground, background, view_app_settings, wifi/mobile labels only if missing — reuse first), `app/build.gradle.kts`, `CHANGELOG.md`, `agent.md`, `summary.md`
- Test: full CI.

- [ ] **Step 1: Strings + version** `3.0.4` / code `7` everywhere current-version strings live.
- [ ] **Step 2: Docs** — agent.md screen map mentions Data usage + AppDetail + per-app queries; CHANGELOG current release line.
- [ ] **Step 3: Push + CI** `build_mode=both`; watch green; fix failures in place with follow-up commits.
- [ ] **Step 4: Download artifacts** to `/sdcard/Download/NetSpeedIndicator-3.0.4-{debug,release}.apk`; verify dex contains `AppDetail` symbols.
- [ ] **Step 5: Commit** `chore(release): v3.0.4 strings + version`.

## Self-review notes

- Spec coverage: Home (T7), Data usage chart+list (T3+T4), App detail (T5+T6), Settings (T8), visibility/hourly/mockup decisions (T2/T5, spec Decisions), versioning (T9). Speed test omitted per spec.
- Type consistency: `PerAppUsage`/`PerAppBucketRow` defined T1, consumed T2–T5 with same field names. `HistoryUiState` field removals (selectedMonthIndex) updated in T3 tests + T4 UI together; T4 depends on T3.
