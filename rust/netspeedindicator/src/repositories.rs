//! Repository contracts and logic (`domain/repository/*`,
//! `data/repository/*`, `data/datasource/*` seams).
//!
//! Kotlin `Flow`/`suspend` become synchronous host calls: `observe_*`
//! returns one snapshot value (the value `Flow.first()`/current state
//! would yield). Android sources (`TrafficStats`,
//! `NetworkStatsManager`, connectivity) are seam traits.

use crate::clock::Clock;
use crate::date::{Date, DateError, YearMonth};
use crate::mapper::{to_domain, to_entity};
use crate::models::{SpeedInfo, UsageInfo};
use crate::speed_source::{SpeedCalculator, TrafficSource};
use crate::usage_store::UsageStore;

/// Speed repository contract (domain layer).
pub trait SpeedRepository {
    /// Snapshot of the live emission sequence source.
    fn observe_speed(&mut self) -> Vec<SpeedInfo>;
    /// Current-speed snapshot. The original implementation returns
    /// zeros here unconditionally (preserved quirk, see impl).
    fn get_current_speed(&mut self) -> SpeedInfo;
}

/// Builds a [`SpeedInfo`] from one poll, as `SpeedRepositoryImpl.observeSpeed`
/// maps `(download, upload)` emissions.
#[must_use]
pub fn speed_info(download: i64, upload: i64, timestamp_millis: i64) -> SpeedInfo {
    SpeedInfo {
        download_bytes_per_second: download,
        upload_bytes_per_second: upload,
        total_bytes_per_second: download.wrapping_add(upload),
        timestamp: timestamp_millis,
    }
}

/// Polling speed repository over a [`TrafficSource`] + [`Clock`].
///
/// `observe_speed` performs one poll and returns a one-element vec
/// (the next emission); driving the 1-second loop is the caller's /
/// platform's job, exactly as the Kotlin `flow { delay }` loop is
/// Android-side. `get_current_speed` preserves the original quirk:
/// it always returns zero speeds stamped with the current time.
#[derive(Debug)]
pub struct PollingSpeedRepository {
    calculator: Option<SpeedCalculator>,
    source: Box<dyn TrafficSource>,
    clock: Box<dyn Clock>,
}

impl PollingSpeedRepository {
    /// Creates the repository. The baseline is seeded lazily on the
    /// first poll, matching the original: `SpeedDataSource`'s flow
    /// body seeds counters/time when collection starts (the first
    /// emission step here), not when the singleton is constructed.
    pub fn new(source: Box<dyn TrafficSource>, clock: Box<dyn Clock>) -> Self {
        Self {
            calculator: None,
            source,
            clock,
        }
    }

    /// Polls the source once at `timestamp_ms` (one emission step).
    /// The first poll seeds the baseline from that very sample, so
    /// it reports zero speeds, exactly as an immediately-constructed
    /// repository's first poll would.
    pub fn poll_once(&mut self, timestamp_ms: i64) -> SpeedInfo {
        let calculator = match &mut self.calculator {
            Some(calculator) => calculator,
            None => {
                let seeded = SpeedCalculator::from_source(&*self.source, timestamp_ms);
                self.calculator = Some(seeded);
                self.calculator
                    .as_mut()
                    .expect("calculator seeded just above")
            }
        };
        let (down, up) = calculator.poll(&*self.source, timestamp_ms);
        speed_info(down, up, timestamp_ms)
    }
}

impl SpeedRepository for PollingSpeedRepository {
    fn observe_speed(&mut self) -> Vec<SpeedInfo> {
        vec![self.poll_once(self.clock.now_millis())]
    }

    fn get_current_speed(&mut self) -> SpeedInfo {
        // Original quirk: snapshot ignores the source and returns
        // zeros stamped with the current wall-clock time.
        zero_speed_snapshot(self.clock.now_millis())
    }
}

/// Zero-speed snapshot with the original's timestamp behaviour factored out:
/// `SpeedRepositoryImpl.getCurrentSpeed` always zeroes the speeds.
#[must_use]
pub const fn zero_speed_snapshot(timestamp_millis: i64) -> SpeedInfo {
    SpeedInfo {
        download_bytes_per_second: 0,
        upload_bytes_per_second: 0,
        total_bytes_per_second: 0,
        timestamp: timestamp_millis,
    }
}

/// System usage source seam (`NetworkStatsManager` queries).
/// `None` means unavailable/permission-denied (original returns null).
pub trait SystemUsageSource {
    /// Usage for one `yyyy-MM-dd` date, if the system can provide it.
    fn usage_for_date(&self, date: &str) -> Option<UsageInfo>;
}

/// Connectivity seam (`ConnectivityManager` transport checks).
pub trait NetworkTypeSource {
    /// Whether the active network is Wi-Fi.
    fn is_wifi_connected(&self) -> bool;
    /// Whether the active network is cellular.
    fn is_mobile_connected(&self) -> bool;
}

/// Usage repository contract (domain layer).
pub trait UsageRepository {
    /// Saves/updates usage for its date.
    fn save_usage(&mut self, usage: &UsageInfo);
    /// Today's usage (date from the clock seam), system-synced first.
    fn get_today_usage(&mut self) -> Option<UsageInfo>;
    /// Usage for `date`, system-synced first.
    ///
    /// # Errors
    /// [`DateError`] when `date` is not a strict `yyyy-MM-dd` date
    /// (the original throws from `LocalDate.parse` in the data
    /// source before querying anything).
    fn get_usage_by_date(&mut self, date: &str) -> Result<Option<UsageInfo>, DateError>;
    /// Usage for the inclusive range, syncing each day first.
    ///
    /// # Errors
    /// [`DateError`] when either bound is not a strict `yyyy-MM-dd`
    /// date. Deliberate difference: the original's `yyyy-MM-dd`
    /// formatter resolves SMART, clamping e.g. `2024-02-30` to
    /// `2024-02-29` for its sync loop; this port rejects
    /// out-of-range days instead (see `PORTING.md`).
    fn get_usage_by_date_range(
        &mut self,
        start_date: &str,
        end_date: &str,
    ) -> Result<Vec<UsageInfo>, DateError>;
    /// Snapshot of observing today's stored usage.
    fn observe_today_usage(&self) -> Option<UsageInfo>;
    /// One month's rows (`yyyy-MM`), syncing the month first.
    ///
    /// # Errors
    /// [`DateError`] when `year_month` is not `yyyy-MM`.
    fn get_monthly_usage(&mut self, year_month: &str) -> Result<Vec<UsageInfo>, DateError>;
}

/// `UsageRepositoryImpl`: store + system source + clock.
///
/// Behaviour preserved: single-date reads prefer the system value and
/// write it through to the store before returning it; range/month
/// reads sync every day in the period (future month days excluded)
/// and then read the store. `observe_today_usage` reads only the
/// store (no system sync), as in the original.
#[derive(Debug)]
pub struct UsageRepositoryImpl<S, D, C>
where
    S: UsageStore,
    D: SystemUsageSource,
    C: Clock,
{
    store: S,
    system: D,
    clock: C,
}

impl<S, D, C> UsageRepositoryImpl<S, D, C>
where
    S: UsageStore,
    D: SystemUsageSource,
    C: Clock,
{
    /// Creates the repository over its seams.
    pub const fn new(store: S, system: D, clock: C) -> Self {
        Self {
            store,
            system,
            clock,
        }
    }

    /// The underlying store (tests/inspection).
    #[must_use]
    pub const fn store(&self) -> &S {
        &self.store
    }

    fn save_usage_now(&mut self, usage: &UsageInfo) {
        let entity = to_entity(usage, self.clock.now_millis());
        self.store.insert_or_update(entity);
    }
}

impl<S, D, C> UsageRepository for UsageRepositoryImpl<S, D, C>
where
    S: UsageStore,
    D: SystemUsageSource,
    C: Clock,
{
    fn save_usage(&mut self, usage: &UsageInfo) {
        self.save_usage_now(usage);
    }

    fn get_today_usage(&mut self) -> Option<UsageInfo> {
        let today = self.clock.today();
        // The clock seam must supply a valid `yyyy-MM-dd` today (the
        // original formats `LocalDate.now()`, always valid); a
        // malformed seam value yields no usage instead of panicking.
        self.get_usage_by_date(&today).ok().flatten()
    }

    fn get_usage_by_date(&mut self, date: &str) -> Result<Option<UsageInfo>, DateError> {
        // Strict validation first: the original parses the date in
        // the data source and throws before any system/store query.
        Date::parse(date)?;
        if let Some(system_usage) = self.system.usage_for_date(date) {
            let usage = system_usage;
            self.save_usage_now(&usage);
            return Ok(Some(usage));
        }
        Ok(self.store.get_by_date(date).map(|e| to_domain(&e)))
    }

    fn get_usage_by_date_range(
        &mut self,
        start_date: &str,
        end_date: &str,
    ) -> Result<Vec<UsageInfo>, DateError> {
        let start = Date::parse(start_date)?;
        let end = Date::parse(end_date)?;
        let mut current = start;
        while current <= end {
            let date_str = current.to_string();
            if let Some(system_usage) = self.system.usage_for_date(&date_str) {
                self.save_usage_now(&system_usage);
            }
            current = current.add_days(1);
        }
        Ok(self
            .store
            .get_by_date_range(start_date, end_date)
            .iter()
            .map(to_domain)
            .collect())
    }

    fn observe_today_usage(&self) -> Option<UsageInfo> {
        let today = self.clock.today();
        self.store.observe_by_date(&today).map(|e| to_domain(&e))
    }

    fn get_monthly_usage(&mut self, year_month: &str) -> Result<Vec<UsageInfo>, DateError> {
        let month = YearMonth::parse(year_month)?;
        let start = month.at_day_one();
        let month_end = month.at_end_of_month();
        let today = Date::parse(&self.clock.today())?;
        let end = if month_end > today { today } else { month_end };

        let mut current = start;
        while current <= end {
            let date_str = current.to_string();
            if let Some(system_usage) = self.system.usage_for_date(&date_str) {
                self.save_usage_now(&system_usage);
            }
            current = current.add_days(1);
        }
        Ok(self
            .store
            .get_by_month(year_month)
            .iter()
            .map(to_domain)
            .collect())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::clock::FixedClock;
    use crate::usage_store::InMemoryUsageStore;
    use std::collections::HashMap;

    /// Recording system-source fake; `queried` records every lookup.
    use std::cell::RefCell;
    #[derive(Debug, Default)]
    struct FakeSystemCell {
        by_date: HashMap<String, UsageInfo>,
        queried: RefCell<Vec<String>>,
    }

    impl SystemUsageSource for FakeSystemCell {
        fn usage_for_date(&self, date: &str) -> Option<UsageInfo> {
            self.queried.borrow_mut().push(date.to_owned());
            self.by_date.get(date).cloned()
        }
    }

    fn usage(date: &str, wifi_rx: i64) -> UsageInfo {
        UsageInfo {
            date: date.to_owned(),
            wifi_rx_bytes: wifi_rx,
            ..UsageInfo::default()
        }
    }

    fn repo(
        store: InMemoryUsageStore,
        system: FakeSystemCell,
    ) -> UsageRepositoryImpl<InMemoryUsageStore, FakeSystemCell, FixedClock> {
        UsageRepositoryImpl::new(store, system, FixedClock::new(0, 555, "2024-01-15"))
    }

    #[test]
    fn get_by_date_prefers_system_and_writes_through() {
        let mut system = FakeSystemCell::default();
        system
            .by_date
            .insert("2024-01-15".to_owned(), usage("2024-01-15", 999));
        let mut repo = repo(InMemoryUsageStore::new(), system);
        let got = repo
            .get_usage_by_date("2024-01-15")
            .expect("valid date")
            .expect("system value");
        assert_eq!(got.wifi_rx_bytes, 999);
        let stored = repo.store().get_by_date("2024-01-15").expect("written");
        assert_eq!(stored.wifi_rx_bytes, 999);
        assert_eq!(stored.last_updated, 555);
    }

    #[test]
    fn get_by_date_falls_back_to_store_without_system() {
        let mut store = InMemoryUsageStore::new();
        store.insert_or_update(crate::mapper::to_entity(&usage("2024-01-15", 12), 1));
        let mut repo = repo(store, FakeSystemCell::default());
        assert_eq!(
            repo.get_usage_by_date("2024-01-15")
                .expect("valid date")
                .expect("stored")
                .wifi_rx_bytes,
            12
        );
        assert_eq!(repo.get_usage_by_date("2024-01-16"), Ok(None));
        assert_eq!(repo.get_today_usage().expect("today").wifi_rx_bytes, 12);
    }

    #[test]
    fn get_by_date_rejects_invalid_dates_before_querying_system() {
        let mut repo = repo(InMemoryUsageStore::new(), FakeSystemCell::default());
        for bad in ["2024-02-30", "2024-13-01", "not-a-date", "2024-1-15", ""] {
            assert_eq!(
                repo.get_usage_by_date(bad),
                Err(DateError::new(bad)),
                "input {bad:?}"
            );
        }
        // Validation happens before the system source is queried.
        assert!(repo.system.queried.borrow().is_empty());
        // A valid leap day is accepted (and simply absent).
        assert_eq!(repo.get_usage_by_date("2024-02-29"), Ok(None));
        assert_eq!(repo.system.queried.borrow().as_slice(), ["2024-02-29"]);
    }

    #[test]
    fn range_syncs_each_day_then_reads_store_descending() {
        let mut system = FakeSystemCell::default();
        system
            .by_date
            .insert("2024-01-02".to_owned(), usage("2024-01-02", 20));
        let mut repo = repo(InMemoryUsageStore::new(), system);
        repo.save_usage(&usage("2024-01-01", 10));
        repo.save_usage(&usage("2024-01-03", 30));
        let rows = repo
            .get_usage_by_date_range("2024-01-01", "2024-01-03")
            .expect("range");
        let dates: Vec<&str> = rows.iter().map(|u| u.date.as_str()).collect();
        assert_eq!(dates, ["2024-01-03", "2024-01-02", "2024-01-01"]);
        assert_eq!(rows[1].wifi_rx_bytes, 20);
        assert!(repo.get_usage_by_date_range("bad", "2024-01-03").is_err());
    }

    #[test]
    fn monthly_sync_stops_at_today_and_observe_reads_store_only() {
        let mut system = FakeSystemCell::default();
        system
            .by_date
            .insert("2024-01-15".to_owned(), usage("2024-01-15", 15));
        system
            .by_date
            .insert("2024-01-20".to_owned(), usage("2024-01-20", 20));
        let mut repo = repo(InMemoryUsageStore::new(), system);
        let rows = repo.get_monthly_usage("2024-01").expect("month");
        // 2024-01-20 is after the fixed today (15th): never synced.
        assert_eq!(rows.len(), 1);
        assert_eq!(rows[0].date, "2024-01-15");
        assert_eq!(repo.observe_today_usage().expect("today").wifi_rx_bytes, 15);
        assert!(repo.get_monthly_usage("2024-13").is_err());
    }

    /// Shared mutable counters behind a [`TrafficSource`] fake.
    #[derive(Debug, Default)]
    struct CounterCell {
        rx: std::cell::Cell<i64>,
        tx: std::cell::Cell<i64>,
    }

    #[derive(Debug)]
    struct SharedCounters(std::rc::Rc<CounterCell>);

    impl TrafficSource for SharedCounters {
        fn total_rx_bytes(&self) -> i64 {
            self.0.rx.get()
        }
        fn total_tx_bytes(&self) -> i64 {
            self.0.tx.get()
        }
    }

    fn shared_counters() -> (SharedCounters, std::rc::Rc<CounterCell>) {
        let cell = std::rc::Rc::new(CounterCell::default());
        (SharedCounters(cell.clone()), cell)
    }

    fn polling_repo(source: SharedCounters) -> PollingSpeedRepository {
        PollingSpeedRepository::new(
            Box::new(source),
            Box::new(FixedClock::new(0, 0, "2024-01-01")),
        )
    }

    #[test]
    fn speed_snapshot_zero_quirk_and_poll_once() {
        assert_eq!(
            zero_speed_snapshot(42),
            SpeedInfo {
                download_bytes_per_second: 0,
                upload_bytes_per_second: 0,
                total_bytes_per_second: 0,
                timestamp: 42,
            }
        );
        let (source, handle) = shared_counters();
        let mut repo = polling_repo(source);
        // First poll seeds the baseline at (0,0,t=1000) and emits 0.
        assert_eq!(repo.poll_once(1000), speed_info(0, 0, 1000));
        // Counters advance 2000/1000 over the next second.
        handle.rx.set(2000);
        handle.tx.set(1000);
        let info = repo.poll_once(2000);
        assert_eq!(info, speed_info(2000, 1000, 2000));
        assert_eq!(info.total_bytes_per_second, 3000);
        // Trait get_current_speed preserves the original zero quirk.
        assert_eq!(repo.get_current_speed(), zero_speed_snapshot(0));
    }

    #[test]
    fn first_poll_seeds_baseline_at_poll_time_not_construction() {
        // Construct at counters (0,0), then let traffic accumulate
        // for 5s before the first poll (collection start). The
        // pre-poll traffic must not inflate the first sample.
        let (source, handle) = shared_counters();
        let mut delayed = polling_repo(source);
        handle.rx.set(10_000);
        handle.tx.set(5_000);
        let delayed_first = delayed.poll_once(5_000);
        assert_eq!(delayed_first, speed_info(0, 0, 5_000));

        // A repository constructed at poll time gives the same first poll.
        let (source_now, _) = shared_counters();
        source_now.0.rx.set(10_000);
        source_now.0.tx.set(5_000);
        let mut immediate = polling_repo(source_now);
        assert_eq!(immediate.poll_once(5_000), delayed_first);

        // Baseline is the first-poll sample: +2000/+1000 in 1s -> 2000/1000.
        handle.rx.set(12_000);
        handle.tx.set(6_000);
        assert_eq!(delayed.poll_once(6_000), speed_info(2000, 1000, 6_000));
    }
}
