//! Shared traffic state (`data/manager/TrafficStateManager.kt`).
//!
//! Kotlin `StateFlow`s become plain owned fields read through getters;
//! the caller owns the manager. The elapsed-realtime clock is injected
//! through the [`Clock`] seam instead of calling `SystemClock` directly.

use crate::clock::Clock;
use crate::models::{SpeedInfo, UsageInfo};

/// Single source of truth for live speed/usage shared by service and UI.
#[derive(Debug)]
pub struct TrafficStateManager {
    speed: SpeedInfo,
    daily_usage: UsageInfo,
    is_service_running: bool,
    peak_speed_bytes_per_second: i64,
    monitoring_start_elapsed_realtime: i64,
    clock: Box<dyn Clock>,
}

impl TrafficStateManager {
    /// Creates a manager with the default (zero) state.
    pub fn new(clock: Box<dyn Clock>) -> Self {
        Self {
            speed: SpeedInfo::default(),
            daily_usage: UsageInfo::default(),
            is_service_running: false,
            peak_speed_bytes_per_second: 0,
            monitoring_start_elapsed_realtime: 0,
            clock,
        }
    }

    /// Latest speed sample.
    #[must_use]
    pub fn speed(&self) -> &SpeedInfo {
        &self.speed
    }

    /// Latest daily-usage reading.
    #[must_use]
    pub fn daily_usage(&self) -> &UsageInfo {
        &self.daily_usage
    }

    /// Whether the monitoring service is running.
    #[must_use]
    pub const fn is_service_running(&self) -> bool {
        self.is_service_running
    }

    /// Highest total speed seen since monitoring (re)started.
    #[must_use]
    pub const fn peak_speed_bytes_per_second(&self) -> i64 {
        self.peak_speed_bytes_per_second
    }

    /// Elapsed-realtime when monitoring last started, or 0 if never.
    #[must_use]
    pub const fn monitoring_start_elapsed_realtime(&self) -> i64 {
        self.monitoring_start_elapsed_realtime
    }

    /// Stores `speed`; raises the peak if its total is a new maximum.
    /// The peak never decreases here (preserved from the original).
    pub fn update_speed(&mut self, speed: SpeedInfo) {
        self.speed = speed;
        if speed.total_bytes_per_second > self.peak_speed_bytes_per_second {
            self.peak_speed_bytes_per_second = speed.total_bytes_per_second;
        }
    }

    /// Stores the latest daily usage.
    pub fn update_daily_usage(&mut self, usage: UsageInfo) {
        self.daily_usage = usage;
    }

    /// Sets the running flag. Starting resets the peak to 0 and stamps
    /// the monitoring start time; stopping resets neither (preserved).
    pub fn set_service_running(&mut self, is_running: bool) {
        self.is_service_running = is_running;
        if is_running {
            self.peak_speed_bytes_per_second = 0;
            self.monitoring_start_elapsed_realtime = self.clock.elapsed_realtime_ms();
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::clock::FixedClock;

    fn manager_with_elapsed(elapsed: i64) -> TrafficStateManager {
        TrafficStateManager::new(Box::new(FixedClock::new(elapsed, 0, "2024-01-01")))
    }

    #[test]
    fn initial_state_has_default_values() {
        let manager = manager_with_elapsed(0);
        assert_eq!(manager.speed().download_bytes_per_second, 0);
        assert_eq!(manager.speed().upload_bytes_per_second, 0);
        assert_eq!(manager.speed().total_bytes_per_second, 0);
        assert_eq!(manager.daily_usage().wifi_rx_bytes, 0);
        assert_eq!(manager.daily_usage().wifi_tx_bytes, 0);
        assert_eq!(manager.daily_usage().mobile_rx_bytes, 0);
        assert_eq!(manager.daily_usage().mobile_tx_bytes, 0);
        assert!(!manager.is_service_running());
        assert_eq!(manager.peak_speed_bytes_per_second(), 0);
        assert_eq!(manager.monitoring_start_elapsed_realtime(), 0);
    }

    #[test]
    fn update_speed_updates_speed_and_tracks_peak() {
        let mut manager = manager_with_elapsed(0);
        manager.update_speed(SpeedInfo {
            total_bytes_per_second: 100,
            ..SpeedInfo::default()
        });
        assert_eq!(manager.speed().total_bytes_per_second, 100);
        assert_eq!(manager.peak_speed_bytes_per_second(), 100);

        manager.update_speed(SpeedInfo {
            total_bytes_per_second: 50,
            ..SpeedInfo::default()
        });
        assert_eq!(manager.speed().total_bytes_per_second, 50);
        assert_eq!(manager.peak_speed_bytes_per_second(), 100);

        manager.update_speed(SpeedInfo {
            total_bytes_per_second: 200,
            ..SpeedInfo::default()
        });
        assert_eq!(manager.speed().total_bytes_per_second, 200);
        assert_eq!(manager.peak_speed_bytes_per_second(), 200);
    }

    #[test]
    fn update_daily_usage_updates_daily_usage() {
        let mut manager = manager_with_elapsed(0);
        let usage = UsageInfo {
            date: "2024-01-01".to_owned(),
            wifi_rx_bytes: 1000,
            ..UsageInfo::default()
        };
        manager.update_daily_usage(usage.clone());
        assert_eq!(&usage, manager.daily_usage());
    }

    #[test]
    fn set_service_running_updates_state_and_resets_peak_on_start() {
        let mut manager = manager_with_elapsed(123_456);
        manager.update_speed(SpeedInfo {
            total_bytes_per_second: 500,
            ..SpeedInfo::default()
        });
        assert_eq!(manager.peak_speed_bytes_per_second(), 500);

        manager.set_service_running(true);
        assert!(manager.is_service_running());
        assert_eq!(manager.peak_speed_bytes_per_second(), 0);
        // Original asserted > 0 via the real clock; the injected seam
        // makes the exact stamp observable instead.
        assert_eq!(manager.monitoring_start_elapsed_realtime(), 123_456);
    }

    #[test]
    fn set_service_running_false_does_not_reset_peak() {
        let mut manager = manager_with_elapsed(99);
        manager.set_service_running(true);
        manager.update_speed(SpeedInfo {
            total_bytes_per_second: 300,
            ..SpeedInfo::default()
        });
        assert_eq!(manager.peak_speed_bytes_per_second(), 300);

        manager.set_service_running(false);
        assert!(!manager.is_service_running());
        assert_eq!(manager.peak_speed_bytes_per_second(), 300);
        // Stop also leaves the start stamp untouched (same code path).
        assert_eq!(manager.monitoring_start_elapsed_realtime(), 99);
    }
}
