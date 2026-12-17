//! Clock seam replacing `System.currentTimeMillis()`,
//! `SystemClock.elapsedRealtime()` and `LocalDate.now()`.

use crate::date::{format_date, Date};
use std::cell::Cell;
use std::time::{Instant, SystemTime, UNIX_EPOCH};

/// Time source. Implementations are supplied by the platform (Android)
/// or by tests (recording/fixed fakes).
pub trait Clock: std::fmt::Debug {
    /// Milliseconds since some monotonic origin (matches
    /// `SystemClock.elapsedRealtime` differences; origin is arbitrary).
    fn elapsed_realtime_ms(&self) -> i64;
    /// Wall-clock epoch milliseconds (`System.currentTimeMillis`).
    fn now_millis(&self) -> i64;
    /// Today's date as `yyyy-MM-dd` (`LocalDate.now()`).
    fn today(&self) -> String;
}

/// Host clock backed by `std` time.
///
/// Deliberate difference: `today()` uses the UTC date, whereas Kotlin
/// `LocalDate.now()` uses the system default time zone. Android glue
/// must supply a zone-aware clock; tests use [`FixedClock`].
#[derive(Debug)]
pub struct SystemClock {
    origin: Instant,
}

impl SystemClock {
    /// Creates a clock whose elapsed origin is now.
    #[must_use]
    pub fn new() -> Self {
        Self {
            origin: Instant::now(),
        }
    }
}

impl Default for SystemClock {
    fn default() -> Self {
        Self::new()
    }
}

impl Clock for SystemClock {
    fn elapsed_realtime_ms(&self) -> i64 {
        i64::try_from(self.origin.elapsed().as_millis()).unwrap_or(i64::MAX)
    }

    fn now_millis(&self) -> i64 {
        SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map_or(0, |d| i64::try_from(d.as_millis()).unwrap_or(i64::MAX))
    }

    fn today(&self) -> String {
        let days = self.now_millis().div_euclid(86_400_000);
        format_date(&Date::from_days_since_epoch(days))
    }
}

/// Deterministic clock for tests and as a fixed platform value.
#[derive(Debug)]
pub struct FixedClock {
    elapsed_ms: Cell<i64>,
    now_ms: Cell<i64>,
    today: String,
}

impl FixedClock {
    /// Creates a clock fixed at the given values.
    pub fn new(elapsed_ms: i64, now_millis: i64, today: impl Into<String>) -> Self {
        Self {
            elapsed_ms: Cell::new(elapsed_ms),
            now_ms: Cell::new(now_millis),
            today: today.into(),
        }
    }

    /// Replaces the elapsed-realtime reading.
    pub fn set_elapsed_ms(&self, elapsed_ms: i64) {
        self.elapsed_ms.set(elapsed_ms);
    }

    /// Replaces the wall-clock reading.
    pub fn set_now_millis(&self, now_millis: i64) {
        self.now_ms.set(now_millis);
    }
}

impl Clock for FixedClock {
    fn elapsed_realtime_ms(&self) -> i64 {
        self.elapsed_ms.get()
    }

    fn now_millis(&self) -> i64 {
        self.now_ms.get()
    }

    fn today(&self) -> String {
        self.today.clone()
    }
}
