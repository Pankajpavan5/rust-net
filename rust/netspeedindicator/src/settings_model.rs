//! Settings screen state logic (`SettingsUiState`, `SettingsUiEvent`,
//! `SettingsViewModel`).
//!
//! Android permission checks and settings intents stay behind the
//! [`PermissionProbe`] seam; opening system settings screens is
//! returned as a [`SettingsEffect`] for the platform to perform.
//! Theme cycling and toggles persist through [`PreferenceManager`]
//! exactly as the original persists through `SharedPreferences`.

use crate::preferences::{InMemoryPreferenceStore, PreferenceManager, PreferenceStore};

/// Settings UI snapshot.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SettingsUiState {
    /// App theme: 0 system, 1 light, 2 dark.
    pub app_theme: i32,
    /// Dynamic color enabled.
    pub dynamic_color: bool,
    /// Lock-screen notification visible.
    pub lock_screen_notification: bool,
    /// Upload speed shown in the notification.
    pub show_upload_speed: bool,
    /// PACKAGE_USAGE_STATS granted.
    pub has_usage_permission: bool,
    /// Battery optimization disabled for the app.
    pub is_battery_optimization_disabled: bool,
    /// An OEM auto-start manager exists on this device.
    pub is_auto_start_available: bool,
}

impl Default for SettingsUiState {
    fn default() -> Self {
        Self {
            app_theme: 0,
            dynamic_color: true,
            lock_screen_notification: true,
            show_upload_speed: false,
            has_usage_permission: false,
            is_battery_optimization_disabled: false,
            is_auto_start_available: false,
        }
    }
}

/// Settings UI events.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SettingsUiEvent {
    /// Screen resumed: re-check permissions.
    OnResume,
    /// Cycle theme system → light → dark → system.
    OnThemeCycle,
    /// Dynamic-color switch changed.
    OnDynamicColorChanged(bool),
    /// Lock-screen-notification switch changed.
    OnLockScreenNotificationChanged(bool),
    /// Notification-bar (upload speed) switch changed.
    OnNotificationBarChanged(bool),
    /// Request usage-access permission.
    OnRequestUsagePermission,
    /// Request battery-optimization exemption.
    OnRequestBatteryOptimization,
    /// Request OEM auto-start permission.
    OnRequestAutoStart,
}

/// Effects the platform (Android) must perform for the model.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SettingsEffect {
    /// Open usage-access settings.
    OpenUsageAccessSettings,
    /// Ask to ignore battery optimizations (with settings fallback).
    RequestIgnoreBatteryOptimizations,
    /// Open the OEM auto-start manager.
    RequestAutoStartPermission,
}

/// Stored app-theme choice classified from its int
/// (MainActivity/SettingsScreen `when (appTheme)`).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AppThemeChoice {
    /// `1`: light.
    Light,
    /// `2`: dark.
    Dark,
    /// Anything else (incl. default `0`): follow the system.
    System,
}

impl AppThemeChoice {
    /// Classifies a stored theme int: `1` light, `2` dark, else system.
    #[must_use]
    pub const fn from_stored(app_theme: i32) -> Self {
        match app_theme {
            1 => Self::Light,
            2 => Self::Dark,
            _ => Self::System,
        }
    }

    /// Whether the effective theme is dark (MainActivity mapping),
    /// given whether the system is in dark theme.
    #[must_use]
    pub const fn is_dark(self, system_dark: bool) -> bool {
        match self {
            Self::Light => false,
            Self::Dark => true,
            Self::System => system_dark,
        }
    }

    /// Settings-row label (`R.string.light`/`dark`/`system`).
    #[must_use]
    pub const fn label(self) -> &'static str {
        match self {
            Self::Light => "Light",
            Self::Dark => "Dark",
            Self::System => "System",
        }
    }
}

/// Effective dark-theme flag for a stored theme int (MainActivity:
/// `1 -> false, 2 -> true, else isSystemInDarkTheme()`).
#[must_use]
pub const fn dark_theme_for(app_theme: i32, system_dark: bool) -> bool {
    AppThemeChoice::from_stored(app_theme).is_dark(system_dark)
}

/// Colour scheme selected by `NetSpeedIndicatorTheme`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ColorSchemeChoice {
    /// Dynamic dark scheme (Android 12+, dynamic color on).
    DynamicDark,
    /// Dynamic light scheme (Android 12+, dynamic color on).
    DynamicLight,
    /// Static dark scheme.
    StaticDark,
    /// Static light scheme.
    StaticLight,
}

/// Android 12 (`Build.VERSION_CODES.S`) SDK level: the dynamic-color gate.
pub const SDK_INT_ANDROID_S: i32 = 31;

/// Theme.kt selection: dynamic colour only when enabled and
/// `sdk_int >= 31` (Android 12); dynamic variant follows
/// `dark_theme`, otherwise the static dark/light scheme.
#[must_use]
pub const fn color_scheme_choice(
    dynamic_color: bool,
    sdk_int: i32,
    dark_theme: bool,
) -> ColorSchemeChoice {
    if dynamic_color && sdk_int >= SDK_INT_ANDROID_S {
        if dark_theme {
            ColorSchemeChoice::DynamicDark
        } else {
            ColorSchemeChoice::DynamicLight
        }
    } else if dark_theme {
        ColorSchemeChoice::StaticDark
    } else {
        ColorSchemeChoice::StaticLight
    }
}

/// Device permission probe seam (`PermissionUtils`,
/// `AutoStartPermissionUtils`, `PowerManager`).
pub trait PermissionProbe {
    /// Whether PACKAGE_USAGE_STATS is granted.
    fn has_usage_stats_permission(&self) -> bool;
    /// Whether battery optimization is disabled for the app.
    fn is_battery_optimization_disabled(&self) -> bool;
    /// Whether an OEM auto-start screen is available.
    fn is_auto_start_available(&self) -> bool;
}

/// Pure SettingsViewModel state over a preference store.
#[derive(Debug)]
pub struct SettingsModel<S: PreferenceStore> {
    preferences: PreferenceManager<S>,
    has_usage_permission: bool,
    is_battery_optimization_disabled: bool,
    is_auto_start_available: bool,
}

impl<S: PreferenceStore> SettingsModel<S> {
    /// Creates a model and runs the initial permission check, as the
    /// original `init` does.
    pub fn new(preferences: PreferenceManager<S>, probe: &dyn PermissionProbe) -> Self {
        let mut model = Self {
            preferences,
            has_usage_permission: false,
            is_battery_optimization_disabled: false,
            is_auto_start_available: false,
        };
        model.check_permissions(probe);
        model
    }

    /// The preferences (for tests/inspection).
    #[must_use]
    pub const fn preferences(&self) -> &PreferenceManager<S> {
        &self.preferences
    }

    /// Refreshes the three permission flags from the probe.
    pub fn check_permissions(&mut self, probe: &dyn PermissionProbe) {
        self.has_usage_permission = probe.has_usage_stats_permission();
        self.is_battery_optimization_disabled = probe.is_battery_optimization_disabled();
        self.is_auto_start_available = probe.is_auto_start_available();
    }

    /// Current UI snapshot assembled from preferences + probe flags.
    #[must_use]
    pub fn ui_state(&self) -> SettingsUiState {
        SettingsUiState {
            app_theme: self.preferences.app_theme(),
            dynamic_color: self.preferences.dynamic_color(),
            lock_screen_notification: self.preferences.lock_screen_notification(),
            show_upload_speed: self.preferences.show_upload_speed(),
            has_usage_permission: self.has_usage_permission,
            is_battery_optimization_disabled: self.is_battery_optimization_disabled,
            is_auto_start_available: self.is_auto_start_available,
        }
    }

    /// Applies an event, persisting preference changes immediately.
    /// Platform actions are returned as effects; `OnResume` re-checks
    /// permissions through `probe`.
    pub fn on_event(
        &mut self,
        event: SettingsUiEvent,
        probe: &dyn PermissionProbe,
    ) -> Option<SettingsEffect> {
        match event {
            SettingsUiEvent::OnResume => {
                self.check_permissions(probe);
                None
            }
            SettingsUiEvent::OnThemeCycle => {
                // Kotlin % semantics (sign of dividend) preserved:
                // a stored theme of 7 cycles to 2, -1 stays -1+1=0 -> 0.
                // wrapping_add: i32::MAX + 1 wraps like Kotlin Int.
                let next = self.preferences.app_theme().wrapping_add(1) % 3;
                self.preferences.set_app_theme(next);
                None
            }
            SettingsUiEvent::OnDynamicColorChanged(enabled) => {
                self.preferences.set_dynamic_color(enabled);
                None
            }
            SettingsUiEvent::OnLockScreenNotificationChanged(enabled) => {
                self.preferences.set_lock_screen_notification(enabled);
                None
            }
            SettingsUiEvent::OnNotificationBarChanged(enabled) => {
                self.preferences.set_show_upload_speed(enabled);
                None
            }
            SettingsUiEvent::OnRequestUsagePermission => {
                Some(SettingsEffect::OpenUsageAccessSettings)
            }
            SettingsUiEvent::OnRequestBatteryOptimization => {
                Some(SettingsEffect::RequestIgnoreBatteryOptimizations)
            }
            SettingsUiEvent::OnRequestAutoStart => Some(SettingsEffect::RequestAutoStartPermission),
        }
    }
}

impl SettingsModel<InMemoryPreferenceStore> {
    /// Convenience constructor over an in-memory store.
    pub fn with_in_memory(probe: &dyn PermissionProbe) -> Self {
        Self::new(
            PreferenceManager::new(InMemoryPreferenceStore::default()),
            probe,
        )
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[derive(Debug, Default)]
    struct FakeProbe {
        usage: bool,
        battery_disabled: bool,
        auto_start: bool,
    }

    impl PermissionProbe for FakeProbe {
        fn has_usage_stats_permission(&self) -> bool {
            self.usage
        }

        fn is_battery_optimization_disabled(&self) -> bool {
            self.battery_disabled
        }

        fn is_auto_start_available(&self) -> bool {
            self.auto_start
        }
    }

    #[test]
    fn initial_state_matches_preference_defaults() {
        let probe = FakeProbe::default();
        let model = SettingsModel::with_in_memory(&probe);
        let state = model.ui_state();
        assert_eq!(state.app_theme, 0);
        assert!(state.dynamic_color);
        assert!(state.lock_screen_notification);
        assert!(!state.show_upload_speed);
        // Fresh unconfigured device: neither permission nor OEM screen.
        assert!(!state.has_usage_permission);
        assert!(!state.is_auto_start_available);
    }

    #[test]
    fn on_theme_cycle_advances_and_wraps() {
        let probe = FakeProbe::default();
        let mut model = SettingsModel::with_in_memory(&probe);
        model.on_event(SettingsUiEvent::OnThemeCycle, &probe);
        assert_eq!(model.ui_state().app_theme, 1);
        model.on_event(SettingsUiEvent::OnThemeCycle, &probe);
        assert_eq!(model.ui_state().app_theme, 2);
        model.on_event(SettingsUiEvent::OnThemeCycle, &probe);
        assert_eq!(model.ui_state().app_theme, 0);
    }

    #[test]
    fn toggle_events_persist_and_flow_back_into_state() {
        let probe = FakeProbe::default();
        let mut model = SettingsModel::with_in_memory(&probe);
        model.on_event(SettingsUiEvent::OnDynamicColorChanged(false), &probe);
        assert!(!model.ui_state().dynamic_color);
        model.on_event(
            SettingsUiEvent::OnLockScreenNotificationChanged(false),
            &probe,
        );
        assert!(!model.ui_state().lock_screen_notification);
        model.on_event(SettingsUiEvent::OnNotificationBarChanged(true), &probe);
        assert!(model.ui_state().show_upload_speed);
        // Persisted in the store, not only in the snapshot.
        assert!(!model.preferences().dynamic_color());
        assert!(model.preferences().show_upload_speed());
    }

    #[test]
    fn on_resume_rechecks_permissions_and_requests_return_effects() {
        let mut probe = FakeProbe::default();
        let mut model = SettingsModel::with_in_memory(&probe);
        assert!(!model.ui_state().has_usage_permission);
        probe.usage = true;
        probe.battery_disabled = true;
        probe.auto_start = true;
        model.on_event(SettingsUiEvent::OnResume, &probe);
        let state = model.ui_state();
        assert!(state.has_usage_permission);
        assert!(state.is_battery_optimization_disabled);
        assert!(state.is_auto_start_available);

        assert_eq!(
            model.on_event(SettingsUiEvent::OnRequestUsagePermission, &probe),
            Some(SettingsEffect::OpenUsageAccessSettings)
        );
        assert_eq!(
            model.on_event(SettingsUiEvent::OnRequestBatteryOptimization, &probe),
            Some(SettingsEffect::RequestIgnoreBatteryOptimizations)
        );
        assert_eq!(
            model.on_event(SettingsUiEvent::OnRequestAutoStart, &probe),
            Some(SettingsEffect::RequestAutoStartPermission)
        );
    }

    #[test]
    fn theme_cycle_at_i32_max_wraps_like_kotlin_int() {
        let probe = FakeProbe::default();
        let mut prefs = PreferenceManager::new(InMemoryPreferenceStore::default());
        prefs.set_app_theme(i32::MAX);
        let mut model = SettingsModel::new(prefs, &probe);
        assert_eq!(model.ui_state().app_theme, i32::MAX);
        model.on_event(SettingsUiEvent::OnThemeCycle, &probe);
        // i32::MAX + 1 wraps to i32::MIN; i32::MIN % 3 == -2 in Kotlin/Rust.
        assert_eq!(model.ui_state().app_theme, -2);
    }

    #[test]
    fn app_theme_mapping_light_dark_and_system_fallback() {
        assert_eq!(AppThemeChoice::from_stored(1), AppThemeChoice::Light);
        assert_eq!(AppThemeChoice::from_stored(2), AppThemeChoice::Dark);
        assert_eq!(AppThemeChoice::from_stored(0), AppThemeChoice::System);
        assert_eq!(AppThemeChoice::from_stored(7), AppThemeChoice::System);
        assert_eq!(AppThemeChoice::from_stored(-1), AppThemeChoice::System);
        assert_eq!(AppThemeChoice::Light.label(), "Light");
        assert_eq!(AppThemeChoice::Dark.label(), "Dark");
        assert_eq!(AppThemeChoice::System.label(), "System");
        // MainActivity darkTheme mapping.
        assert!(!dark_theme_for(1, true));
        assert!(!dark_theme_for(1, false));
        assert!(dark_theme_for(2, true));
        assert!(dark_theme_for(2, false));
        assert!(dark_theme_for(0, true));
        assert!(!dark_theme_for(0, false));
        assert!(dark_theme_for(99, true));
    }

    #[test]
    fn color_scheme_choice_dynamic_gate_requires_android_s() {
        assert_eq!(SDK_INT_ANDROID_S, 31);
        // Dynamic on + Android 12+ -> dynamic variant follows darkTheme.
        assert_eq!(
            color_scheme_choice(true, 31, true),
            ColorSchemeChoice::DynamicDark
        );
        assert_eq!(
            color_scheme_choice(true, 35, false),
            ColorSchemeChoice::DynamicLight
        );
        // Dynamic on but below Android S -> static.
        assert_eq!(
            color_scheme_choice(true, 30, true),
            ColorSchemeChoice::StaticDark
        );
        assert_eq!(
            color_scheme_choice(true, 30, false),
            ColorSchemeChoice::StaticLight
        );
        // Dynamic off -> static even on Android 12+.
        assert_eq!(
            color_scheme_choice(false, 35, true),
            ColorSchemeChoice::StaticDark
        );
        assert_eq!(
            color_scheme_choice(false, 35, false),
            ColorSchemeChoice::StaticLight
        );
    }
}
