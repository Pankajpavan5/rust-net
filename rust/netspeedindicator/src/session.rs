//! Pure monitoring-session math from `SpeedMonitorService`.
//!
//! The Android service/receiver/notification framework stays in
//! Kotlin. What is ported here: base+session usage accumulation with
//! Wi-Fi/mobile attribution, the periodic-save snapshot rule, the
//! Wi-Fi signal percentage table, and the lock-screen visibility choice.

use crate::models::{SpeedInfo, UsageInfo};

/// Live session accumulation on top of a base snapshot loaded at start.
///
/// Preserved rules from the service:
/// - Session counters reset only when the base is (re)loaded.
/// - Saving never resets the session counters and never rebases.
/// - The saved/observed date is always the base's date.
#[derive(Debug, Default, Clone, PartialEq, Eq)]
pub struct SessionTracker {
    base_usage: Option<UsageInfo>,
    session_rx_bytes: i64,
    session_tx_bytes: i64,
    session_wifi_rx_bytes: i64,
    session_wifi_tx_bytes: i64,
    session_mobile_rx_bytes: i64,
    session_mobile_tx_bytes: i64,
}

impl SessionTracker {
    /// Creates an empty tracker (no base loaded).
    #[must_use]
    pub fn new() -> Self {
        Self::default()
    }

    /// Loads the base usage and resets every session counter
    /// (`loadTodayUsage` semantics).
    pub fn load_base(&mut self, base: UsageInfo) {
        self.base_usage = Some(base);
        self.session_rx_bytes = 0;
        self.session_tx_bytes = 0;
        self.session_wifi_rx_bytes = 0;
        self.session_wifi_tx_bytes = 0;
        self.session_mobile_rx_bytes = 0;
        self.session_mobile_tx_bytes = 0;
    }

    /// Attributes one speed sample to Wi-Fi or mobile and returns the
    /// live usage (base + session). Before any base is loaded the
    /// original uses today's date and zero base values; `today` is
    /// that fallback date (clock seam).
    pub fn on_speed(&mut self, speed: &SpeedInfo, is_wifi: bool, today: &str) -> UsageInfo {
        self.session_rx_bytes = self
            .session_rx_bytes
            .wrapping_add(speed.download_bytes_per_second);
        self.session_tx_bytes = self
            .session_tx_bytes
            .wrapping_add(speed.upload_bytes_per_second);
        if is_wifi {
            self.session_wifi_rx_bytes = self
                .session_wifi_rx_bytes
                .wrapping_add(speed.download_bytes_per_second);
            self.session_wifi_tx_bytes = self
                .session_wifi_tx_bytes
                .wrapping_add(speed.upload_bytes_per_second);
        } else {
            self.session_mobile_rx_bytes = self
                .session_mobile_rx_bytes
                .wrapping_add(speed.download_bytes_per_second);
            self.session_mobile_tx_bytes = self
                .session_mobile_tx_bytes
                .wrapping_add(speed.upload_bytes_per_second);
        }
        self.live_usage(today)
    }

    /// Base + session usage for `today` (fallback date when unloaded).
    #[must_use]
    pub fn live_usage(&self, today: &str) -> UsageInfo {
        let base = self.base_usage.as_ref();
        UsageInfo {
            date: base.map_or_else(|| today.to_owned(), |b| b.date.clone()),
            wifi_rx_bytes: base
                .map_or(0, |b| b.wifi_rx_bytes)
                .wrapping_add(self.session_wifi_rx_bytes),
            wifi_tx_bytes: base
                .map_or(0, |b| b.wifi_tx_bytes)
                .wrapping_add(self.session_wifi_tx_bytes),
            mobile_rx_bytes: base
                .map_or(0, |b| b.mobile_rx_bytes)
                .wrapping_add(self.session_mobile_rx_bytes),
            mobile_tx_bytes: base
                .map_or(0, |b| b.mobile_tx_bytes)
                .wrapping_add(self.session_mobile_tx_bytes),
        }
    }

    /// Snapshot for periodic save: `None` until a base is loaded, and
    /// saving does not reset the session or rebase (preserved).
    #[must_use]
    pub fn current_total_for_save(&self) -> Option<UsageInfo> {
        let base = self.base_usage.as_ref()?;
        Some(UsageInfo {
            date: base.date.clone(),
            wifi_rx_bytes: base.wifi_rx_bytes.wrapping_add(self.session_wifi_rx_bytes),
            wifi_tx_bytes: base.wifi_tx_bytes.wrapping_add(self.session_wifi_tx_bytes),
            mobile_rx_bytes: base
                .mobile_rx_bytes
                .wrapping_add(self.session_mobile_rx_bytes),
            mobile_tx_bytes: base
                .mobile_tx_bytes
                .wrapping_add(self.session_mobile_tx_bytes),
        })
    }

    /// Whether a base snapshot has been loaded.
    #[must_use]
    pub const fn has_base(&self) -> bool {
        self.base_usage.is_some()
    }
}

/// Wi-Fi RSSI (dBm) to percentage, exactly the service's table,
/// clamped to `0..=100`.
#[must_use]
pub fn signal_percentage(rssi: i32) -> i32 {
    let pct = if rssi >= -50 {
        100
    } else if rssi >= -60 {
        80 + (rssi + 60) * 2
    } else if rssi >= -70 {
        60 + (rssi + 70) * 2
    } else if rssi >= -80 {
        40 + (rssi + 80) * 2
    } else if rssi >= -90 {
        20 + (rssi + 90) * 2
    } else {
        (100 + rssi).max(0)
    };
    pct.clamp(0, 100)
}

/// Notification visibility choice from the lock-screen preference.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum NotificationVisibility {
    /// Shown on the lock screen (`VISIBILITY_PUBLIC`).
    Public,
    /// Hidden on the lock screen (`VISIBILITY_SECRET`).
    Secret,
}

/// Maps the lock-screen preference to a visibility (service rule).
#[must_use]
pub const fn notification_visibility(show_on_lock_screen: bool) -> NotificationVisibility {
    if show_on_lock_screen {
        NotificationVisibility::Public
    } else {
        NotificationVisibility::Secret
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn speed(down: i64, up: i64) -> SpeedInfo {
        SpeedInfo {
            download_bytes_per_second: down,
            upload_bytes_per_second: up,
            total_bytes_per_second: down + up,
            timestamp: 0,
        }
    }

    #[test]
    fn session_accumulates_base_plus_attributed_deltas() {
        let mut tracker = SessionTracker::new();
        tracker.load_base(UsageInfo {
            date: "2024-01-01".to_owned(),
            wifi_rx_bytes: 100,
            wifi_tx_bytes: 10,
            mobile_rx_bytes: 50,
            mobile_tx_bytes: 5,
        });
        let live = tracker.on_speed(&speed(1000, 200), true, "2024-01-01");
        assert_eq!(
            live,
            UsageInfo {
                date: "2024-01-01".to_owned(),
                wifi_rx_bytes: 1100,
                wifi_tx_bytes: 210,
                mobile_rx_bytes: 50,
                mobile_tx_bytes: 5,
            }
        );
        let live = tracker.on_speed(&speed(300, 100), false, "2024-01-01");
        assert_eq!(live.mobile_rx_bytes, 350);
        assert_eq!(live.mobile_tx_bytes, 105);
        assert_eq!(live.wifi_rx_bytes, 1100);
    }

    #[test]
    fn save_snapshot_does_not_reset_session_or_rebase() {
        let mut tracker = SessionTracker::new();
        assert_eq!(tracker.current_total_for_save(), None);
        tracker.load_base(UsageInfo {
            date: "2024-01-01".to_owned(),
            wifi_rx_bytes: 100,
            ..UsageInfo::default()
        });
        tracker.on_speed(&speed(50, 0), true, "2024-01-01");
        let saved = tracker.current_total_for_save().expect("base loaded");
        assert_eq!(saved.wifi_rx_bytes, 150);
        // Second sample still builds on the original base + full session.
        let live = tracker.on_speed(&speed(50, 0), true, "2024-01-01");
        assert_eq!(live.wifi_rx_bytes, 200);
        assert_eq!(
            tracker
                .current_total_for_save()
                .expect("base")
                .wifi_rx_bytes,
            200
        );
    }

    #[test]
    fn load_base_resets_session_counters() {
        let mut tracker = SessionTracker::new();
        tracker.on_speed(&speed(999, 999), true, "2024-01-01");
        tracker.load_base(UsageInfo {
            date: "2024-01-02".to_owned(),
            wifi_rx_bytes: 7,
            ..UsageInfo::default()
        });
        let live = tracker.live_usage("2024-01-02");
        assert_eq!(live.date, "2024-01-02");
        assert_eq!(live.wifi_rx_bytes, 7);
        assert_eq!(live.wifi_tx_bytes, 0);
    }

    #[test]
    fn before_base_loads_live_uses_today_and_zero_base() {
        let mut tracker = SessionTracker::new();
        assert!(!tracker.has_base());
        let live = tracker.on_speed(&speed(10, 5), false, "2024-06-06");
        assert_eq!(live.date, "2024-06-06");
        assert_eq!(live.mobile_rx_bytes, 10);
        assert_eq!(live.mobile_tx_bytes, 5);
    }

    #[test]
    fn signal_percentage_matches_service_table() {
        assert_eq!(signal_percentage(-40), 100);
        assert_eq!(signal_percentage(-50), 100);
        assert_eq!(signal_percentage(-55), 90);
        assert_eq!(signal_percentage(-60), 80);
        assert_eq!(signal_percentage(-65), 70);
        assert_eq!(signal_percentage(-75), 50);
        assert_eq!(signal_percentage(-85), 30);
        assert_eq!(signal_percentage(-90), 20);
        assert_eq!(signal_percentage(-95), 5);
        assert_eq!(signal_percentage(-100), 0);
        assert_eq!(signal_percentage(-200), 0);
    }

    #[test]
    fn lock_screen_preference_maps_to_visibility() {
        assert_eq!(
            notification_visibility(true),
            NotificationVisibility::Public
        );
        assert_eq!(
            notification_visibility(false),
            NotificationVisibility::Secret
        );
    }
}
