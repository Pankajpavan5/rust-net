# Design — New UI + per-app usage (v3.0.4, draft branch)

Date: 2026-12-21. Source mockup: uploaded `code (4).html`
("Net Indicator — Complete 4-Screen Prototype", 4 views: home, history,
app-detail, settings). User decisions: full prototype port (old UI
removed), per-app period = this week, speed-test button deferred to
future scope (omitted), ship on `draft` as v3.0.4 (versionCode 7).
`main` stays untouched.

## Why

Old History screen is a month day-list; users cannot see which apps eat
their data. Prototype adds per-app usage + detail and a chart-first
Data usage screen. Goal: match the prototype screens with real data.

## Goals

1. Replace Home, History (renamed "Data usage"), Settings UI with the
   prototype layouts (Compose, existing theme/glass components).
2. Add per-app usage list for the last 7 days (rolling week incl. today):
   per-app Wi-Fi + mobile split and total, sorted desc.
3. Add app-detail screen: today's hourly chart, foreground/background
   split, transport/set filter chips, app icon/name/version, and a
   "View app settings" external intent.
4. Week bar chart on Data usage from existing daily totals; tapping a
   bar selects the day readout.
5. Dynamic version text under Check for updates in Settings.
6. Keep service, notification, polling, Rust core, Room schema
   untouched. No new dependencies.

## Non-goals

- Speed test button/function (future scope; button omitted from Home).
- Month calendar/list history (removed with old History UI).
- Per-app windows other than rolling 7 days (list) and today (detail).
- In-app APK download/update; Check for updates stays browser intent.
- Rust mirror changes (per-app data is Android-only, stays in Kotlin).

## Approaches considered

- **A. Full prototype port (chosen, user-picked):** restyle all screens,
  delete old UI, add detail screen. One consistent look; largest diff.
- **B. Add-only:** keep old screens, bolt per-app list/detail into
  History. Faster, half-old/half-new look. Rejected by user.
- **C. Middle:** restyle Home+Data usage, keep Settings. Rejected by user.

## Constraints

- Target/compile SDK 37, minSdk 28. No Android SDK locally; CI
  (GitHub Actions) is the compile/test gate, as before.
- Per-app data needs Usage Access (`PACKAGE_USAGE_STATS` already
  declared; `PermissionUtils` helpers exist). Without it, UI shows the
  prototype banner + grant button and empty states.
- Charts are custom Compose Canvas bars. No chart library dependency.
- Canvas must not be the only information carrier: selected-day readout
  and totals are real text; chart containers get content descriptions.
- Existing tests must stay green; new pure aggregation logic gets unit
  tests.

## Screen design

### Bottom navigation

Home / **Data usage** / Settings. Internal route stays
`ScreenRoute.History` (rename would churn navigation); the label string
becomes "Data usage".

### Home ("Dashboard")

- Top bar: title Dashboard, subtitle Real-time monitor, power action
  (existing stop/start behavior) plus a theme-cycle icon matching the
  mockup. Builder call (reviewer F5): `AppTopBar` gains an optional
  second trailing icon; no theme toggle exists in the top bar today.
- Live chip (`Live · System stats` when service running) + session
  timer (existing clock, accumulated-active semantics from T03-BUG-017).
- Hero speed: big total speed value+unit, Peak below. Replaces
  CurrentSpeedCard internals; same data (speed/peak flows).
- Today card: Total, Mobile, Wi-Fi amounts + proportional split bar
  (Canvas/Row weights), "Resets 12:00 AM" caption (data is calendar-day).
- Usage Access banner when granted ("Totals synced from system network
  stats"); when not granted, button opens Usage Access settings
  (prototype `home-usage-access-btn`).
- No Speed test button (future scope).

### Data usage (replaces HistoryScreen)

- Header + trailing power action (as prototype top bar).
- "Daily usage" period label for the rolling 7-day window; selected-day
  readout (`Sat · 2.4 GB`) defaults to today.
- Week bar chart: 7 bars (weekday letter + amount under chart), bar
  tap/click selects day; selected bar highlighted. Values from
  `UsageRepository.getMonthlyUsage` for the months covering the window
  (reuse `GetMonthlyUsageUseCase` calendar logic trimmed to 7 days, or
  repository month query + today overlay via TrafficStateManager as
  today). Chart total + average labels. Builder call: window is rolling
  `today-6 .. today` at start-of-day in the device zone (same window for
  the per-app query, so chart total and list total reconcile).
- **App data usage** section: header total for the window; rows =
  app icon, label, `Wi-Fi X · Mobile Y`, right-aligned total. Tap row →
  app-detail screen. Rows loaded async on IO; icons loaded lazily per
  row (produceState + IO), never on main thread. Builder calls:
  header total = sum of shown rows (always internally consistent);
  list reloads on screen resume / permission return; no row cap
  (LazyColumn over all nonzero apps, sorted desc).
- No Usage Access → section replaced by banner + grant button; chart
  still works from Room/system totals as today.

### App detail (new screen, pushed from Data usage)

- Back button, title "Details", info action (app-info intent).
- App icon, name, version (PackageManager), subtitle like
  `Today (mobile data) · 716.3 MB` reflecting active filter.
- Hourly bar chart for today (24 bars, 0/12/24 labels). Builder-check
  correction: there is no 1-hour bucket parameter. Use
  `queryDetailsForUidTagState(transport, null, dayStart, now, uid,
  TAG_NONE, state)` (API 28+, = minSdk); system returns hour-sized
  buckets and excludes the incomplete current bucket. Map each bucket
  to its hour slot by bucket start time. User accepted this
  approximation (2026-12-21): latest partial hour may be blank and
  chart totals can lag Settings.
- Filter chips: Mobile data / Wi-Fi / Background data. Builder call:
  load all transport×state combos once on open; chips filter the loaded
  buckets in memory (no per-tap queries). Transport chip selects
  mobile/wifi; Background chip on = background only, off =
  foreground+background. Default = mobile data, all states.
- Summary line: `Foreground X · Background Y` for the selected transport.
- "View app settings" button → `ACTION_APPLICATION_DETAILS_SETTINGS`.
- No permission / no data → empty state with grant button.

### Settings

Regrouped like prototype, same underlying prefs:
Appearance (Theme segmented Light/Dark/System — builder adds a
set-value event `OnThemeSelected(index)` in Kotlin SettingsUiEvent +
ViewModel and the Rust `settings_model` mirror, since only cycle exists
today; Dynamic color),
Display notifications (Show upload speed, Show on lock screen),
Data speed (Update interval 1s/2s/3s cycle row),
System (Usage Access status/grant, Battery optimization, Auto-start
kept from current UI — builder keeps it, it is a real feature the
prototype omits), Check for updates with dynamic subtitle
`Version <versionName> · GitHub Releases` (runtime PackageInfo, no
BuildConfig dependency), Stop monitoring dialog unchanged.
Builder call: the Data usage top-bar power action reuses Home stop
semantics exactly (same confirm dialog; confirm stops service and
finishes activity as Home does today).

## Data layer

New domain model `PerAppUsage`:
`uid, packageName, label, wifiBytes, mobileBytes, foregroundBytes,
backgroundBytes` (label/package resolved in data layer; icon stays UI).

In `UsageDataSource` (Android framework stays in data layer).
Builder-check corrections to the first draft of this section:

- `getPerAppUsage(startMs, endMs)`: there is no public per-UID summary
  template overload (`NetworkTemplate` is hidden; the
  `querySummaryForUser(type, subscriber, …)` form returns one aggregate
  bucket). Correct API: `NetworkStatsManager.querySummary(TYPE_WIFI,
  null, start, end)` and the same with `TYPE_MOBILE` — two calls
  returning per-UID buckets (existing code already uses the sibling
  `querySummaryForDevice` aggregate calls at UsageDataSource.kt:57-72;
  null subscriber = default subscription, no phone permission added).
- Grouping must partition by bucket state, not just (uid, transport):
  foreground = buckets with `state == STATE_FOREGROUND`, background =
  `state == STATE_DEFAULT` (not-in-foreground). Do not sum
  `STATE_ALL` rows on top of fg/bg rows (double count); builder verifies
  which states the summary actually returns and unit-tests the pure
  grouping with synthetic rows for every state, then reconciles totals
  against Android Settings on-device during manual test.
- `getPerAppHourly(uid, dayStartMs, endMs)`: `queryDetailsForUidTagState`
  per transport × {FOREGROUND, DEFAULT} (API 28+). No bucket-duration
  parameter exists; buckets are system-sized.
- Pure aggregation (bucket rows → grouped totals, sort) extracted as a
  pure function with unit tests, mirroring existing test style.
- Repository exposes suspend methods on IO dispatcher, following
  `UsageRepositoryImpl` patterns; empty list when permission absent.

Shared UIDs: `PackageManager.getPackagesForUid` may return several
packages; use the first as representative (label from it). Note in code.

Package visibility (user decision 2026-12-21): add a MAIN/LAUNCHER
`<queries>` intent filter to the manifest (the existing OEM-package
queries stay). No `QUERY_ALL_PACKAGES` permission. UIDs whose packages
do not resolve are skipped entirely — no Unknown rows — and the list
header total is the sum of shown rows.

## Navigation changes

- Builder call (reviewer-checked): `ScreenRoute` gains
  `@Serializable data class AppDetail(val uid: Int) : ScreenRoute()`
  (a data object cannot carry args). Hosted in the inner NavHost inside
  `MainScreen` (bottom bar retained); outer host in `AppNavigation`
  stays Main-only. Bottom-nav highlight: Data usage tab also selected
  while AppDetail is shown (both `hasRoute` checks).
- `MainScreen` bottom-nav items: History label → "Data usage".

## Decisions recorded (user, 2026-12-21, from builder check)

1. Package visibility: **`<queries>` MAIN/LAUNCHER intent only**, no
   `QUERY_ALL_PACKAGES`. Unresolved UIDs are skipped (dropped from the
   list; header total = sum of shown rows).
2. Hourly chart approximation: **accepted**. System-sized buckets map
   to hour slots; current partial hour may be missing and totals can
   lag Android Settings slightly.
3. Canonical mockup: **the uploaded prototype**, copied into this repo
   at `docs/superpowers/specs/mockup-4screen-prototype.html` as the
   build reference for colors, spacing, and layout.

## Testing

- Unit: pure per-app aggregation (grouping, wifi/mobile split, sort,
  system-uid exclusion, zero filter).
- Unit: week-window builder (7 days ending today, leap/month edges)
  pure function if extracted.
- Existing Robolectric suite must pass in CI; update History tests for
  renamed/rewired Data usage ViewModel behavior (month selection events
  removed → tests rewritten to week/app-list states).
- Manual on-device (user): install 3.0.4, grant Usage Access, verify
  list totals vs Settings > Apps data usage, detail hourly chart.

## Performance notes

- One summary query per window load (not per app); details query only
  for the opened app. Icons lazy per row.
- No per-tick work added to the service loop.

## Versioning

`versionName = "3.0.4"`, `versionCode = 7` on `draft`; docs strings
(agent.md/summary.md/CHANGELOG.md current version) updated to match.
`main` untouched. CI `both` mode builds debug + signed release APKs to
device Download as before.
