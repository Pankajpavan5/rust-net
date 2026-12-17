//! Speed sampling math (`data/datasource/SpeedDataSource.kt`).
//!
//! `TrafficStats` totals sit behind [`TrafficSource`]. The original
//! flow seeds its baseline with the totals at collection start, then
//! emits after each interval; [`SpeedCalculator`] mirrors that:
//! construct it with the baseline sample, then feed each new sample.
//!
//! Preserved quirks:
//! - Unsupported counters (`-1`): delta is 0, so a `-1` -> valid
//!   transition does not count the boot total as one interval.
//! - Counter reset (negative delta after reboot/overflow): the delta
//!   is replaced by the current counter value itself.
//! - Non-positive time delta yields 0 bytes/s for that sample.
//! - `(delta * 1000) / time_delta` truncates toward zero (Kotlin
//!   `Long` division); the `* 1000` uses wrapping arithmetic like
//!   Kotlin `Long` overflow instead of panicking.
//! - Each speed is clamped at 0 on emission (`coerceAtLeast(0)`).

/// Cumulative byte counters seam (`TrafficStats.getTotalRx/TxBytes`).
pub trait TrafficSource: std::fmt::Debug {
    /// Total received bytes.
    fn total_rx_bytes(&self) -> i64;
    /// Total transmitted bytes.
    fn total_tx_bytes(&self) -> i64;
}

/// Stateful delta calculator seeded with a baseline sample.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SpeedCalculator {
    last_rx_bytes: i64,
    last_tx_bytes: i64,
    last_timestamp_ms: i64,
}

impl SpeedCalculator {
    /// Seeds the baseline, as the original flow does before its loop.
    #[must_use]
    pub const fn new(rx_bytes: i64, tx_bytes: i64, timestamp_ms: i64) -> Self {
        Self {
            last_rx_bytes: rx_bytes,
            last_tx_bytes: tx_bytes,
            last_timestamp_ms: timestamp_ms,
        }
    }

    /// Creates a calculator from the source/clock at construction time.
    #[must_use]
    pub fn from_source<S: TrafficSource + ?Sized>(source: &S, timestamp_ms: i64) -> Self {
        Self::new(
            source.total_rx_bytes(),
            source.total_tx_bytes(),
            timestamp_ms,
        )
    }

    /// Feeds one counter sample; returns `(download, upload)` bytes/sec.
    /// The baseline advances to this sample, exactly as the original loop.
    pub fn on_sample(&mut self, rx_bytes: i64, tx_bytes: i64, timestamp_ms: i64) -> (i64, i64) {
        let mut rx_delta = if self.last_rx_bytes < 0 || rx_bytes < 0 {
            0
        } else {
            rx_bytes.wrapping_sub(self.last_rx_bytes)
        };
        let mut tx_delta = if self.last_tx_bytes < 0 || tx_bytes < 0 {
            0
        } else {
            tx_bytes.wrapping_sub(self.last_tx_bytes)
        };
        let time_delta = timestamp_ms.wrapping_sub(self.last_timestamp_ms);

        if rx_delta < 0 {
            rx_delta = rx_bytes;
        }
        if tx_delta < 0 {
            tx_delta = tx_bytes;
        }

        let download = if time_delta > 0 {
            rx_delta.wrapping_mul(1000) / time_delta
        } else {
            0
        };
        let upload = if time_delta > 0 {
            tx_delta.wrapping_mul(1000) / time_delta
        } else {
            0
        };

        self.last_rx_bytes = rx_bytes;
        self.last_tx_bytes = tx_bytes;
        self.last_timestamp_ms = timestamp_ms;

        (download.max(0), upload.max(0))
    }

    /// Polls `source` once at `timestamp_ms` and returns the speeds.
    pub fn poll<S: TrafficSource + ?Sized>(&mut self, source: &S, timestamp_ms: i64) -> (i64, i64) {
        self.on_sample(
            source.total_rx_bytes(),
            source.total_tx_bytes(),
            timestamp_ms,
        )
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn delta_over_interval_gives_bytes_per_second() {
        let mut calc = SpeedCalculator::new(10_000, 2_000, 1_000);
        // +3000 rx / +1000 tx over 1000 ms -> 3000 / 1000 B/s.
        assert_eq!(calc.on_sample(13_000, 3_000, 2_000), (3000, 1000));
        // Truncation: +1500 over 2000 ms -> 750 (and 2500*1000/2000=1250).
        assert_eq!(calc.on_sample(14_500, 5_500, 4_000), (750, 1250));
    }

    #[test]
    fn counter_reset_uses_current_counter_as_delta() {
        let mut calc = SpeedCalculator::new(50_000, 40_000, 1_000);
        // Counters dropped (reboot): delta becomes the current value.
        assert_eq!(calc.on_sample(2_000, 500, 2_000), (2000, 500));
    }

    #[test]
    fn non_positive_time_delta_yields_zero_but_advances_baseline() {
        let mut calc = SpeedCalculator::new(1_000, 1_000, 5_000);
        assert_eq!(calc.on_sample(3_000, 3_000, 5_000), (0, 0));
        // Baseline moved to (3000,3000,5000) despite the zero emission.
        assert_eq!(calc.on_sample(4_000, 4_000, 6_000), (1000, 1000));
    }

    #[test]
    fn negative_result_is_clamped_to_zero() {
        // Unknown counters (-1) after a positive baseline: delta<0 ->
        // delta = current (-1); rate truncates negative, clamped to 0.
        let mut calc = SpeedCalculator::new(1_000, 1_000, 0);
        assert_eq!(calc.on_sample(-1, -1, 1_000), (0, 0));
    }

    #[test]
    fn unsupported_seed_to_valid_counters_has_no_boot_total_spike() {
        let mut calc = SpeedCalculator::new(-1, -1, 0);
        assert_eq!(calc.on_sample(1_000_000, 500_000, 1_000), (0, 0));
        assert_eq!(calc.on_sample(1_001_000, 501_000, 2_000), (1000, 1000));
    }

    #[test]
    fn first_emission_uses_baseline_from_construction_not_first_sample() {
        // The original seeds last*=current totals before delaying, so
        // the first emitted sample after 1s measures movement since
        // collection start, not since the first poll.
        let mut calc = SpeedCalculator::new(0, 0, 0);
        assert_eq!(calc.on_sample(100, 50, 1_000), (100, 50));
    }
}
