//! Settings model, keys and defaults (`data/preferences/PreferenceManager.kt`).
//!
//! `SharedPreferences` sits behind [`PreferenceStore`]; Kotlin `Flow`s
//! become synchronous reads (`Flow.first()` semantics). No validation
//! is added: the original stores any `Int` theme verbatim.
//!
//! Deliberate difference (wrong-type semantics): Android
//! `SharedPreferences` is a single namespace — reading a key with
//! the wrong type (e.g. `getInt` on a stored `Boolean`) throws
//! `ClassCastException`. This port's seam returns the caller's
//! default instead of throwing, and [`InMemoryPreferenceStore`]
//! keeps int/bool entries in separate maps, so a same-named entry
//! of the other type does not shadow the typed read. The app only
//! ever accesses each key with its own type, so behaviour for the
//! app's own keys is unchanged; see `PORTING.md`.

use std::collections::HashMap;

/// SharedPreferences file name (`getSharedPreferences` in the
/// original `PreferenceManager`).
pub const PREFERENCES_FILE_NAME: &str = "app_preferences";

/// Raw key/value storage seam (Android `SharedPreferences` on device).
///
/// Unlike Android, implementations return `default_value` for a
/// wrong-typed entry rather than throwing (see module docs).
pub trait PreferenceStore {
    /// Stored int for `key`, or `default_value` when absent/wrong type.
    fn get_int(&self, key: &str, default_value: i32) -> i32;
    /// Stored bool for `key`, or `default_value` when absent/wrong type.
    fn get_bool(&self, key: &str, default_value: bool) -> bool;
    /// Persists an int (`apply()` semantics on Android).
    fn put_int(&mut self, key: &str, value: i32);
    /// Persists a bool.
    fn put_bool(&mut self, key: &str, value: bool);
}

/// In-memory [`PreferenceStore`] (host tests and previews).
///
/// Int and bool entries live in separate maps (documented
/// divergence from Android's single namespace, see module docs):
/// a bool stored under an int key does not affect int reads.
#[derive(Debug, Default, Clone)]
pub struct InMemoryPreferenceStore {
    ints: HashMap<String, i32>,
    bools: HashMap<String, bool>,
}

impl PreferenceStore for InMemoryPreferenceStore {
    fn get_int(&self, key: &str, default_value: i32) -> i32 {
        self.ints.get(key).copied().unwrap_or(default_value)
    }

    fn get_bool(&self, key: &str, default_value: bool) -> bool {
        self.bools.get(key).copied().unwrap_or(default_value)
    }

    fn put_int(&mut self, key: &str, value: i32) {
        self.ints.insert(key.to_owned(), value);
    }

    fn put_bool(&mut self, key: &str, value: bool) {
        self.bools.insert(key.to_owned(), value);
    }
}

/// Typed access to the five app preferences, with the original keys
/// and defaults.
#[derive(Debug)]
pub struct PreferenceManager<S: PreferenceStore> {
    store: S,
}

/// `app_theme` key: int, `0` system / `1` light / `2` dark.
pub const KEY_APP_THEME: &str = "app_theme";
/// `dynamic_color` key: bool.
pub const KEY_DYNAMIC_COLOR: &str = "dynamic_color";
/// `lock_screen_notification` key: bool.
pub const KEY_LOCK_SCREEN_NOTIFICATION: &str = "lock_screen_notification";
/// `show_upload_speed` key: bool.
pub const KEY_SHOW_UPLOAD_SPEED: &str = "show_upload_speed";
/// `polling_interval_ms` key: int milliseconds. Only 1000/2000/3000
/// are offered; anything else normalizes to the 1000 default.
pub const KEY_POLLING_INTERVAL_MS: &str = "polling_interval_ms";

/// Normalizes a stored polling interval to 1000, 2000 or 3000 ms
/// (default 1000), mirroring `PreferenceManager.normalizePollingIntervalMs`.
#[must_use]
pub const fn normalize_polling_interval_ms(value: i32) -> i64 {
    match value {
        2000 => 2000,
        3000 => 3000,
        _ => 1000,
    }
}

impl<S: PreferenceStore> PreferenceManager<S> {
    /// Wraps a backing store.
    #[must_use]
    pub const fn new(store: S) -> Self {
        Self { store }
    }

    /// The backing store.
    #[must_use]
    pub const fn store(&self) -> &S {
        &self.store
    }

    /// The backing store, mutably (for recording fakes in tests).
    #[must_use]
    pub const fn store_mut(&mut self) -> &mut S {
        &mut self.store
    }

    /// App theme: 0 system, 1 light, 2 dark (default 0).
    #[must_use]
    pub fn app_theme(&self) -> i32 {
        self.store.get_int(KEY_APP_THEME, 0)
    }

    /// Stores the theme verbatim (no range validation, as in the original).
    pub fn set_app_theme(&mut self, theme: i32) {
        self.store.put_int(KEY_APP_THEME, theme);
    }

    /// Dynamic color enabled (default true).
    #[must_use]
    pub fn dynamic_color(&self) -> bool {
        self.store.get_bool(KEY_DYNAMIC_COLOR, true)
    }

    /// Stores the dynamic-color flag.
    pub fn set_dynamic_color(&mut self, enabled: bool) {
        self.store.put_bool(KEY_DYNAMIC_COLOR, enabled);
    }

    /// Lock-screen notification visible (default true).
    #[must_use]
    pub fn lock_screen_notification(&self) -> bool {
        self.store.get_bool(KEY_LOCK_SCREEN_NOTIFICATION, true)
    }

    /// Stores the lock-screen flag.
    pub fn set_lock_screen_notification(&mut self, enabled: bool) {
        self.store.put_bool(KEY_LOCK_SCREEN_NOTIFICATION, enabled);
    }

    /// Upload speed in the notification (default false).
    #[must_use]
    pub fn show_upload_speed(&self) -> bool {
        self.store.get_bool(KEY_SHOW_UPLOAD_SPEED, false)
    }

    /// Stores the upload-speed flag.
    pub fn set_show_upload_speed(&mut self, enabled: bool) {
        self.store.put_bool(KEY_SHOW_UPLOAD_SPEED, enabled);
    }

    /// Polling interval in ms, normalized to 1000/2000/3000 (default 1000).
    #[must_use]
    pub fn polling_interval_ms(&self) -> i64 {
        normalize_polling_interval_ms(self.store.get_int(KEY_POLLING_INTERVAL_MS, 1000))
    }

    /// Stores the polling interval (normalized, as in Kotlin).
    pub fn set_polling_interval_ms(&mut self, interval_ms: i64) {
        #[allow(clippy::cast_possible_truncation)]
        let stored = normalize_polling_interval_ms(interval_ms as i32);
        #[allow(clippy::cast_possible_truncation)]
        self.store.put_int(KEY_POLLING_INTERVAL_MS, stored as i32);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn manager() -> PreferenceManager<InMemoryPreferenceStore> {
        PreferenceManager::new(InMemoryPreferenceStore::default())
    }

    #[test]
    fn app_theme_default_is_system() {
        assert_eq!(manager().app_theme(), 0);
    }

    #[test]
    fn set_app_theme_persists_and_emits_new_value() {
        let mut prefs = manager();
        prefs.set_app_theme(1);
        assert_eq!(prefs.app_theme(), 1);
        prefs.set_app_theme(2);
        assert_eq!(prefs.app_theme(), 2);
    }

    #[test]
    fn dynamic_color_default_is_true() {
        assert!(manager().dynamic_color());
    }

    #[test]
    fn set_dynamic_color_persists_and_emits_new_value() {
        let mut prefs = manager();
        prefs.set_dynamic_color(false);
        assert!(!prefs.dynamic_color());
        prefs.set_dynamic_color(true);
        assert!(prefs.dynamic_color());
    }

    #[test]
    fn lock_screen_notification_default_is_true() {
        assert!(manager().lock_screen_notification());
    }

    #[test]
    fn set_lock_screen_notification_persists_and_emits_new_value() {
        let mut prefs = manager();
        prefs.set_lock_screen_notification(false);
        assert!(!prefs.lock_screen_notification());
    }

    #[test]
    fn show_upload_speed_default_is_false() {
        assert!(!manager().show_upload_speed());
    }

    #[test]
    fn set_show_upload_speed_persists_and_emits_new_value() {
        let mut prefs = manager();
        prefs.set_show_upload_speed(true);
        assert!(prefs.show_upload_speed());
    }

    #[test]
    fn polling_interval_default_is_1000_and_normalizes() {
        let mut prefs = manager();
        assert_eq!(prefs.polling_interval_ms(), 1000);
        prefs.set_polling_interval_ms(3000);
        assert_eq!(prefs.polling_interval_ms(), 3000);
        prefs.set_polling_interval_ms(500);
        assert_eq!(prefs.polling_interval_ms(), 1000);
        assert_eq!(normalize_polling_interval_ms(42), 1000);
        assert_eq!(normalize_polling_interval_ms(2000), 2000);
    }

    // Characterization: raw keys stored verbatim (SharedPreferences file
    // interop), and out-of-range theme ints are not rejected.
    #[test]
    fn keys_are_the_original_shared_preferences_keys() {
        assert_eq!(PREFERENCES_FILE_NAME, "app_preferences");
        let mut prefs = manager();
        prefs.set_app_theme(7);
        assert_eq!(prefs.store().get_int("app_theme", 0), 7);
        assert_eq!(prefs.app_theme(), 7);
    }

    // Characterization of the documented divergence: in the
    // in-memory model a wrong-typed same-key entry does not shadow
    // the typed read (Android would throw ClassCastException).
    #[test]
    fn wrong_type_entry_does_not_shadow_typed_read_in_memory() {
        let mut prefs = manager();
        prefs.store_mut().put_bool("app_theme", true);
        assert_eq!(prefs.app_theme(), 0);
        prefs.store_mut().put_int("dynamic_color", 1);
        assert!(prefs.dynamic_color());
    }
}
