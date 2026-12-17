//! Domain and entity models (`SpeedInfo`, `UsageInfo`, `UsageEntity`).

/// Real-time speed sample.
///
/// Deliberate difference: Kotlin defaults `timestamp` to
/// `System.currentTimeMillis()`; Rust defaults it to `0` and callers
/// supply the reading from the [`crate::Clock`] seam.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct SpeedInfo {
    /// Download bytes per second.
    pub download_bytes_per_second: i64,
    /// Upload bytes per second.
    pub upload_bytes_per_second: i64,
    /// Total bytes per second.
    pub total_bytes_per_second: i64,
    /// Sample time, epoch milliseconds.
    pub timestamp: i64,
}

/// Daily usage totals. `date` is `yyyy-MM-dd`.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct UsageInfo {
    /// Date string, `yyyy-MM-dd`.
    pub date: String,
    /// Wi-Fi received bytes.
    pub wifi_rx_bytes: i64,
    /// Wi-Fi transmitted bytes.
    pub wifi_tx_bytes: i64,
    /// Mobile received bytes.
    pub mobile_rx_bytes: i64,
    /// Mobile transmitted bytes.
    pub mobile_tx_bytes: i64,
}

impl UsageInfo {
    /// All bytes: wifi rx+tx + mobile rx+tx.
    ///
    /// Kotlin `Long` addition wraps on overflow; `wrapping_add`
    /// preserves that instead of panicking in debug builds.
    #[must_use]
    pub fn total_bytes(&self) -> i64 {
        self.wifi_rx_bytes
            .wrapping_add(self.wifi_tx_bytes)
            .wrapping_add(self.mobile_rx_bytes)
            .wrapping_add(self.mobile_tx_bytes)
    }

    /// Wi-Fi bytes: rx+tx.
    #[must_use]
    pub fn wifi_total_bytes(&self) -> i64 {
        self.wifi_rx_bytes.wrapping_add(self.wifi_tx_bytes)
    }

    /// Mobile bytes: rx+tx.
    #[must_use]
    pub fn mobile_total_bytes(&self) -> i64 {
        self.mobile_rx_bytes.wrapping_add(self.mobile_tx_bytes)
    }

    /// Download bytes: wifi rx + mobile rx.
    #[must_use]
    pub fn total_download_bytes(&self) -> i64 {
        self.wifi_rx_bytes.wrapping_add(self.mobile_rx_bytes)
    }

    /// Upload bytes: wifi tx + mobile tx.
    #[must_use]
    pub fn total_upload_bytes(&self) -> i64 {
        self.wifi_tx_bytes.wrapping_add(self.mobile_tx_bytes)
    }
}

/// Stored daily usage row (Room `usage` table). `date` is the primary key.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct UsageEntity {
    /// Date string, `yyyy-MM-dd` (primary key).
    pub date: String,
    /// Wi-Fi received bytes.
    pub wifi_rx_bytes: i64,
    /// Wi-Fi transmitted bytes.
    pub wifi_tx_bytes: i64,
    /// Mobile received bytes.
    pub mobile_rx_bytes: i64,
    /// Mobile transmitted bytes.
    pub mobile_tx_bytes: i64,
    /// Last update, epoch milliseconds.
    pub last_updated: i64,
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn usage_info_derived_totals() {
        let u = UsageInfo {
            date: "2024-01-15".to_owned(),
            wifi_rx_bytes: 1000,
            wifi_tx_bytes: 500,
            mobile_rx_bytes: 2000,
            mobile_tx_bytes: 750,
        };
        assert_eq!(u.total_bytes(), 4250);
        assert_eq!(u.wifi_total_bytes(), 1500);
        assert_eq!(u.mobile_total_bytes(), 2750);
        assert_eq!(u.total_download_bytes(), 3000);
        assert_eq!(u.total_upload_bytes(), 1250);
    }

    #[test]
    fn defaults_are_zero_and_empty() {
        let s = SpeedInfo::default();
        assert_eq!(
            (s.download_bytes_per_second, s.total_bytes_per_second),
            (0, 0)
        );
        let u = UsageInfo::default();
        assert!(u.date.is_empty());
        assert_eq!(u.total_bytes(), 0);
    }
}
