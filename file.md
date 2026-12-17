# Repository file map

Generated from the working tree at commit `bcfd926`. Regenerate with:

```bash
find . -path ./.git -prune -o -type f -print | sort
```

Root docs and build:

```text
.
├── agent.md                     # Whole-app agent guide (read first)
├── file.md                      # This file map
├── BUILDING.md                  # Local + GitHub Actions APK build guide
├── CHANGELOG.md                 # v2.0 change list, done/deferred notes
├── README.md                    # Inherited upstream README; partly stale
├── CONTRIBUTING.md
├── LICENSE                      # MIT, upstream copyright
├── build.gradle.kts             # Root Gradle config
├── settings.gradle.kts
├── gradle.properties
├── gradle/
│   ├── libs.versions.toml       # Version catalog (AGP 9.3, Kotlin 2.4.10, …)
│   ├── gradle-daemon-jvm.properties
│   └── wrapper/
│       ├── gradle-wrapper.jar
│       └── gradle-wrapper.properties
├── gradlew / gradlew.bat        # Gradle wrapper
├── .gitignore                   # Ignores target/, .so outputs, IDE/local files
├── .github/
│   └── workflows/
│       └── build-apk.yml        # build_mode: both|debug|release; APK + mapping
└── app/
    ├── .gitignore
    ├── build.gradle.kts         # SDK 28/37, signingConfigs, R8, deps
    ├── proguard-rules.pro       # R8 JNI keep rules for RustBridge
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml
        │   ├── ic_launcher-playstore.png
        │   ├── java/com/englesoft/netspeedindicator/
        │   │   ├── NetSpeedApplication.kt        # @HiltAndroidApp entry
        │   │   ├── core/
        │   │   │   ├── di/
        │   │   │   │   ├── DatabaseModule.kt     # Room singleton + DAO providers
        │   │   │   │   └── RepositoryModule.kt   # @Binds repository bindings
        │   │   │   ├── receiver/
        │   │   │   │   └── BootCompletedReceiver.kt
        │   │   │   ├── service/
        │   │   │   │   └── SpeedMonitorService.kt # foreground monitoring, idle gates
        │   │   │   └── util/
        │   │   │       ├── AutoStartPermissionUtils.kt
        │   │   │       ├── FormatUtils.kt        # Kotlin formatter (kept for parity/tests)
        │   │   │       ├── NotificationHelper.kt # channel, notification, Canvas icon
        │   │   │       ├── PermissionUtils.kt    # Usage Access settings
        │   │   │       └── RustBridge.kt         # external fun -> libnetspeed.so
        │   │   ├── data/
        │   │   │   ├── datasource/
        │   │   │   │   ├── SpeedDataSource.kt    # TrafficStats 1 Hz deltas
        │   │   │   │   └── UsageDataSource.kt    # NetworkStatsManager queries
        │   │   │   ├── local/
        │   │   │   │   ├── AppDatabase.kt        # Room, net_speed_indicator.db v1
        │   │   │   │   ├── dao/UsageDao.kt       # insert/get/range/month/observe
        │   │   │   │   └── entity/UsageEntity.kt
        │   │   │   ├── manager/
        │   │   │   │   └── TrafficStateManager.kt # singleton StateFlows: bridge UI/service
        │   │   │   ├── mapper/
        │   │   │   │   └── UsageMapper.kt        # entity <-> domain
        │   │   │   ├── preferences/
        │   │   │   │   └── PreferenceManager.kt  # SharedPreferences app_preferences
        │   │   │   └── repository/
        │   │   │       ├── SpeedRepositoryImpl.kt
        │   │   │       └── UsageRepositoryImpl.kt # system-first, Room fallback/cache
        │   │   ├── domain/
        │   │   │   ├── model/
        │   │   │   │   ├── SpeedInfo.kt
        │   │   │   │   └── UsageInfo.kt
        │   │   │   ├── repository/
        │   │   │   │   ├── SpeedRepository.kt
        │   │   │   │   └── UsageRepository.kt
        │   │   │   └── usecase/
        │   │   │       ├── GetCurrentSpeedUseCase.kt
        │   │   │       ├── GetDailyUsageUseCase.kt
        │   │   │       ├── GetMonthlyUsageUseCase.kt
        │   │   │       └── SaveUsageUseCase.kt
        │   │   └── presentation/
        │   │       ├── app/MainActivity.kt       # Compose host, service start, theme
        │   │       ├── component/
        │   │       │   ├── AppBottomNavigation.kt
        │   │       │   ├── AppTopBar.kt
        │   │       │   └── StopMonitoringDialog.kt
        │   │       ├── navigation/
        │   │       │   ├── AppNavigation.kt
        │   │       │   └── ScreenRoute.kt
        │   │       ├── screen/
        │   │       │   ├── main/
        │   │       │   │   ├── history/
        │   │       │   │   │   ├── HistoryScreen.kt
        │   │       │   │   │   ├── HistoryUiEvent.kt
        │   │       │   │   │   ├── HistoryUiState.kt
        │   │       │   │   │   └── HistoryViewModel.kt
        │   │       │   │   ├── home/
        │   │       │   │   │   ├── HomeScreen.kt
        │   │       │   │   │   ├── HomeUiEvent.kt
        │   │       │   │   │   ├── HomeUiState.kt
        │   │       │   │   │   └── HomeViewModel.kt
        │   │       │   │   ├── screen/MainScreen.kt
        │   │       │   │   └── settings/
        │   │       │   │       ├── SettingsScreen.kt    # includes Check for Updates
        │   │       │   │       ├── SettingsUiEvent.kt
        │   │       │   │       ├── SettingsUiState.kt
        │   │       │   │       └── SettingsViewModel.kt # opens GitHub Releases
        │   │       │   └── onboarding/OnboardingScreen.kt
        │   │       ├── theme/
        │   │       │   ├── AppDimensions.kt
        │   │       │   ├── Color.kt
        │   │       │   ├── Theme.kt
        │   │       │   └── Type.kt
        │   │       └── util/
        │   │           ├── CompositionLocal.kt
        │   │           └── NavigationTransitions.kt
        │   └── res/
        │       ├── drawable/            # launcher + notification-off vector assets
        │       ├── font/                # Outfit font family (4 weights)
        │       ├── mipmap-*/            # launcher icons per density
        │       ├── values/
        │       │   ├── colors.xml
        │       │   ├── ic_launcher_background.xml
        │       │   ├── strings.xml      # UI strings incl. Check for Updates
        │       │   └── themes.xml
        │       └── xml/
        │           ├── backup_rules.xml
        │           └── data_extraction_rules.xml
        └── test/java/com/englesoft/netspeedindicator/
            ├── MainDispatcherRule.kt            # UnconfinedTestDispatcher rule
            ├── core/
            │   ├── receiver/BootCompletedReceiverTest.kt
            │   └── util/
            │       ├── FormatUtilsTest.kt
            │       └── NotificationHelperTest.kt # includes status-bar formatting
            ├── data/
            │   ├── manager/TrafficStateManagerTest.kt
            │   ├── mapper/UsageMapperTest.kt
            │   └── preferences/PreferenceManagerTest.kt
            ├── domain/usecase/
            │   ├── FakeSpeedRepository.kt
            │   ├── FakeUsageRepository.kt
            │   ├── GetCurrentSpeedUseCaseTest.kt
            │   ├── GetDailyUsageUseCaseTest.kt
            │   ├── GetMonthlyUsageUseCaseTest.kt
            │   └── SaveUsageUseCaseTest.kt
            └── presentation/screen/main/
                ├── history/HistoryViewModelTest.kt
                ├── home/HomeViewModelTest.kt
                └── settings/SettingsViewModelTest.kt  # includes update intent test
```

Rust side:

```text
rust/
├── netspeedindicator/            # Pure core, std-only, #![forbid(unsafe_code)] via lints
│   ├── Cargo.toml
│   ├── Cargo.lock
│   ├── PORTING.md                # per-file map of the original 69 .kt files
│   └── src/
│       ├── lib.rs                # module exports + re-exports
│       ├── format.rs             # FormatUtils: bytes/speed/duration
│       ├── models.rs             # SpeedInfo, UsageInfo, UsageEntity
│       ├── date.rs               # YearMonth/Date helpers
│       ├── clock.rs              # Clock, FixedClock, SystemClock seam
│       ├── mapper.rs             # entity <-> domain
│       ├── traffic_state.rs      # speed/peak/start-time state
│       ├── preferences.rs        # keys/defaults + preference store seam
│       ├── usage_store.rs        # Room DAO SQL semantics + in-memory store
│       ├── speed_source.rs       # TrafficStats delta/reset math
│       ├── session.rs            # service session math, signal %, visibility
│       ├── repositories.rs       # repository traits + sync/write-through logic
│       ├── usecases.rs           # 4 use cases incl. month calendar
│       ├── notification_text.rs  # notification strings + status-bar value rule
│       ├── boot.rs               # boot auto-start predicate
│       ├── history_model.rs      # History state + screen helpers
│       ├── home_model.rs         # Home state + gauge helpers
│       └── settings_model.rs     # theme mapping + dynamic color gate
├── netspeedindicator-bridge/     # JNI cdylib -> libnetspeed.so
│   ├── Cargo.toml
│   ├── Cargo.lock
│   └── src/lib.rs                # Java_…_RustBridge_* extern "system" exports
└── database-module/              # port of core/di/DatabaseModule.kt
    ├── Cargo.toml
    ├── Cargo.lock
    ├── PORTING.md
    └── src/lib.rs                # DatabaseOpener seam, MigrationPolicy, singleton
```

Other assets:

```text
screenshots/
├── dashboard.png
├── history.png
└── settings.png
```

External to this repo but referenced by the guides:

```text
/storage/emulated/0/antigem/rust-port-output/
├── device-monitor/check_cpu_ram.sh       # read-only rish CPU/RAM sampler
├── rust-net-release-v200/                # release notes + R8 mapping artifact
├── NetIndicator-v2.0.0.apk               # local copy of the v2.0.0 asset
├── NetSpeedIndicator-src/                # read-only upstream clone used for porting
└── rust-net-work/                        # this repository working tree
```
