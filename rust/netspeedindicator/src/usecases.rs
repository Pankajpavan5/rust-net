//! Use cases (`domain/usecase/*`).
//!
//! `Flow` returns become snapshot values; `LocalDate.now()` becomes
//! the [`Clock`] seam (`today()`), passed to constructors so tests are
//! deterministic without a wall clock.

use crate::clock::Clock;
use crate::date::{format_date, Date, DateError, YearMonth};
use crate::models::{SpeedInfo, UsageInfo};
use crate::repositories::{SpeedRepository, UsageRepository};
use std::collections::HashMap;

/// Observes current speed (delegates to the repository).
#[derive(Debug)]
pub struct GetCurrentSpeedUseCase<R: SpeedRepository> {
    repository: R,
}

impl<R: SpeedRepository> GetCurrentSpeedUseCase<R> {
    /// Creates the use case over a repository.
    pub const fn new(repository: R) -> Self {
        Self { repository }
    }

    /// The repository's observed speed emissions snapshot.
    pub fn invoke(&mut self) -> Vec<SpeedInfo> {
        self.repository.observe_speed()
    }
}

/// Daily usage queries.
#[derive(Debug)]
pub struct GetDailyUsageUseCase<R: UsageRepository, C: Clock> {
    repository: R,
    clock: C,
}

impl<R: UsageRepository, C: Clock> GetDailyUsageUseCase<R, C> {
    /// Creates the use case.
    pub const fn new(repository: R, clock: C) -> Self {
        Self { repository, clock }
    }

    /// Today's usage.
    pub fn get_today(&mut self) -> Option<UsageInfo> {
        self.repository.get_today_usage()
    }

    /// Snapshot of observing today's usage.
    #[must_use]
    pub fn observe_today(&self) -> Option<UsageInfo> {
        self.repository.observe_today_usage()
    }

    /// Usage for a specific date.
    ///
    /// # Errors
    /// [`DateError`] when `date` is not a strict `yyyy-MM-dd` date
    /// (propagated from the repository, as the original throws).
    pub fn get_by_date(&mut self, date: &str) -> Result<Option<UsageInfo>, DateError> {
        self.repository.get_usage_by_date(date)
    }

    /// Last `days` days ending today (inclusive range).
    ///
    /// Formula preserved: start = today − (`days` − 1), so `days = 0`
    /// requests the empty range starting tomorrow.
    ///
    /// # Errors
    /// [`DateError`] if the clock's today or the repository rejects a bound.
    pub fn get_last_n_days(&mut self, days: i32) -> Result<Vec<UsageInfo>, DateError> {
        let end = Date::parse(&self.clock.today())?;
        let start = end.add_days(1 - i64::from(days));
        self.repository
            .get_usage_by_date_range(&format_date(&start), &format_date(&end))
    }
}

/// Monthly usage queries, calendar building and aggregation.
#[derive(Debug)]
pub struct GetMonthlyUsageUseCase<R: UsageRepository, C: Clock> {
    repository: R,
    clock: C,
}

impl<R: UsageRepository, C: Clock> GetMonthlyUsageUseCase<R, C> {
    /// Creates the use case.
    pub const fn new(repository: R, clock: C) -> Self {
        Self { repository, clock }
    }

    /// Current month's recorded usage.
    ///
    /// # Errors
    /// [`DateError`] if the repository rejects the month.
    pub fn get_current_month(&mut self) -> Result<Vec<UsageInfo>, DateError> {
        let today = Date::parse(&self.clock.today())?;
        self.repository
            .get_monthly_usage(&today.year_month().to_string())
    }

    /// Recorded usage for `year_month` (`yyyy-MM`).
    ///
    /// # Errors
    /// [`DateError`] if the repository rejects the month.
    pub fn get_by_month(&mut self, year_month: &str) -> Result<Vec<UsageInfo>, DateError> {
        self.repository.get_monthly_usage(year_month)
    }

    /// Day-by-day calendar, zero-filling unrecorded days, date-descending.
    ///
    /// Preserved rules:
    /// - `months_back <= 1`: a single month (`months_back` months ago;
    ///   negative values therefore mean future months, as in Kotlin).
    /// - `months_back > 1`: months `0..months_back` concatenated.
    /// - The current month is clamped to today; past months are full.
    /// - Repository rows are keyed by date with last-duplicate-wins
    ///   (`associateBy` semantics).
    ///
    /// # Errors
    /// [`DateError`] if the clock's today is malformed.
    pub fn get_month_calendar(&mut self, months_back: i32) -> Result<Vec<UsageInfo>, DateError> {
        let month_offsets: Vec<i64> = if months_back <= 1 {
            vec![i64::from(months_back)]
        } else {
            (0..i64::from(months_back)).collect()
        };
        let today = Date::parse(&self.clock.today())?;
        let current_month = today.year_month();

        let mut calendar = Vec::new();
        for offset in month_offsets {
            let target_month: YearMonth = current_month.minus_months(offset);
            let rows = self
                .repository
                .get_monthly_usage(&target_month.to_string())?;
            let mut by_date: HashMap<String, UsageInfo> = HashMap::new();
            for row in rows {
                by_date.insert(row.date.clone(), row);
            }
            let last_day_to_show = if offset == 0 {
                today.day()
            } else {
                target_month.length_of_month()
            };
            for day in (1..=last_day_to_show).rev() {
                let date_str = target_month
                    .at_day(day)
                    .map_or_else(|| target_month.to_string(), |d| format_date(&d));
                calendar.push(by_date.remove(&date_str).unwrap_or(UsageInfo {
                    date: date_str,
                    ..UsageInfo::default()
                }));
            }
        }
        Ok(calendar)
    }

    /// Total usage for the current month.
    ///
    /// # Errors
    /// [`DateError`] propagated from [`Self::get_current_month`], or if
    /// today's month cannot be derived for the empty case.
    pub fn get_current_month_total(&mut self) -> Result<UsageInfo, DateError> {
        let monthly = self.get_current_month()?;
        Ok(self.aggregate_usage(&monthly))
    }

    /// Sums a usage list. Empty input yields a zeroed record dated the
    /// first of the current month (`yyyy-MM-01`), as in the original.
    fn aggregate_usage(&self, usage_list: &[UsageInfo]) -> UsageInfo {
        if usage_list.is_empty() {
            let today = Date::parse(&self.clock.today()).unwrap_or(Date::from_days_since_epoch(0));
            return UsageInfo {
                date: format!("{}-01", today.year_month()),
                ..UsageInfo::default()
            };
        }
        let mut total = usage_list[0].clone();
        for item in &usage_list[1..] {
            total.wifi_rx_bytes = total.wifi_rx_bytes.wrapping_add(item.wifi_rx_bytes);
            total.wifi_tx_bytes = total.wifi_tx_bytes.wrapping_add(item.wifi_tx_bytes);
            total.mobile_rx_bytes = total.mobile_rx_bytes.wrapping_add(item.mobile_rx_bytes);
            total.mobile_tx_bytes = total.mobile_tx_bytes.wrapping_add(item.mobile_tx_bytes);
        }
        total
    }
}

/// Persists usage by delegating to the repository.
#[derive(Debug)]
pub struct SaveUsageUseCase<R: UsageRepository> {
    repository: R,
}

impl<R: UsageRepository> SaveUsageUseCase<R> {
    /// Creates the use case.
    pub const fn new(repository: R) -> Self {
        Self { repository }
    }

    /// Saves `usage`.
    pub fn invoke(&mut self, usage: &UsageInfo) {
        self.repository.save_usage(usage);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::clock::FixedClock;
    use crate::date::DateError;
    use std::cell::RefCell;

    /// Recording fake mirroring FakeUsageRepository.kt semantics.
    #[derive(Debug, Default)]
    struct FakeUsageRepository {
        saved: Vec<UsageInfo>,
        monthly_by_month: HashMap<String, Vec<UsageInfo>>,
        date_range_result: Vec<UsageInfo>,
        by_date_result: Option<UsageInfo>,
        by_date_calls: RefCell<Vec<String>>,
        last_range: RefCell<Option<(String, String)>>,
        monthly_calls: RefCell<Vec<String>>,
    }

    impl UsageRepository for FakeUsageRepository {
        fn save_usage(&mut self, usage: &UsageInfo) {
            self.saved.push(usage.clone());
        }

        fn get_today_usage(&mut self) -> Option<UsageInfo> {
            None
        }

        fn get_usage_by_date(&mut self, date: &str) -> Result<Option<UsageInfo>, DateError> {
            self.by_date_calls.borrow_mut().push(date.to_owned());
            Ok(self.by_date_result.clone())
        }

        fn get_usage_by_date_range(
            &mut self,
            start_date: &str,
            end_date: &str,
        ) -> Result<Vec<UsageInfo>, DateError> {
            *self.last_range.borrow_mut() = Some((start_date.to_owned(), end_date.to_owned()));
            Ok(self.date_range_result.clone())
        }

        fn observe_today_usage(&self) -> Option<UsageInfo> {
            None
        }

        fn get_monthly_usage(&mut self, year_month: &str) -> Result<Vec<UsageInfo>, DateError> {
            self.monthly_calls.borrow_mut().push(year_month.to_owned());
            Ok(self
                .monthly_by_month
                .get(year_month)
                .cloned()
                .unwrap_or_default())
        }
    }

    #[derive(Debug, Default)]
    struct FakeSpeedRepository {
        speed_result: SpeedInfo,
        observe_result: Vec<SpeedInfo>,
    }

    impl SpeedRepository for FakeSpeedRepository {
        fn observe_speed(&mut self) -> Vec<SpeedInfo> {
            if self.observe_result.is_empty() {
                vec![SpeedInfo::default()]
            } else {
                self.observe_result.clone()
            }
        }

        fn get_current_speed(&mut self) -> SpeedInfo {
            self.speed_result
        }
    }

    fn clock(today: &str) -> FixedClock {
        FixedClock::new(0, 0, today.to_owned())
    }

    // --- GetCurrentSpeedUseCaseTest ---

    #[test]
    fn invoke_delegates_to_repository_observe_speed() {
        let expected = SpeedInfo {
            download_bytes_per_second: 1024,
            upload_bytes_per_second: 512,
            total_bytes_per_second: 1536,
            timestamp: 0,
        };
        let repo = FakeSpeedRepository {
            observe_result: vec![expected],
            ..FakeSpeedRepository::default()
        };
        let mut use_case = GetCurrentSpeedUseCase::new(repo);
        assert_eq!(use_case.invoke().first(), Some(&expected));
    }

    #[test]
    fn invoke_returns_default_speed_info_when_repository_emits_default() {
        let mut use_case = GetCurrentSpeedUseCase::new(FakeSpeedRepository::default());
        let result = use_case.invoke();
        assert_eq!(result[0].download_bytes_per_second, 0);
        assert_eq!(result[0].upload_bytes_per_second, 0);
        assert_eq!(result[0].total_bytes_per_second, 0);
    }

    // --- GetDailyUsageUseCaseTest ---

    #[test]
    fn get_last_n_days_requests_inclusive_range_ending_today() {
        let repo = FakeUsageRepository {
            date_range_result: vec![UsageInfo {
                date: "2024-01-15".to_owned(),
                ..UsageInfo::default()
            }],
            ..FakeUsageRepository::default()
        };
        let mut use_case = GetDailyUsageUseCase::new(repo, clock("2024-01-15"));
        let result = use_case.get_last_n_days(7).expect("range");
        let expected = Some(("2024-01-09".to_owned(), "2024-01-15".to_owned()));
        assert_eq!(use_case.repository.last_range.borrow().clone(), expected);
        assert_eq!(result[0].date, "2024-01-15");
    }

    #[test]
    fn get_by_date_delegates_to_the_repository() {
        let expected = UsageInfo {
            date: "2026-01-01".to_owned(),
            wifi_rx_bytes: 42,
            ..UsageInfo::default()
        };
        let repo = FakeUsageRepository {
            by_date_result: Some(expected.clone()),
            ..FakeUsageRepository::default()
        };
        let mut use_case = GetDailyUsageUseCase::new(repo, clock("2026-01-01"));
        assert_eq!(
            use_case.get_by_date("2026-01-01"),
            Ok(Some(expected.clone()))
        );
        // The exact date string reaches the repository unaltered.
        assert_eq!(
            use_case.repository.by_date_calls.borrow().as_slice(),
            ["2026-01-01"]
        );
        assert_eq!(use_case.get_by_date("2024-02-29"), Ok(Some(expected)));
        assert_eq!(
            use_case.repository.by_date_calls.borrow().as_slice(),
            ["2026-01-01", "2024-02-29"]
        );
    }

    // --- GetMonthlyUsageUseCaseTest ---

    #[test]
    fn get_month_calendar_current_month_zero_fills_up_to_today_only() {
        let mut use_case =
            GetMonthlyUsageUseCase::new(FakeUsageRepository::default(), clock("2024-03-15"));
        let calendar = use_case.get_month_calendar(0).expect("calendar");
        assert_eq!(calendar.len(), 15);
        assert_eq!(calendar.first().expect("first").date, "2024-03-15");
        assert!(calendar.iter().all(|u| u.total_bytes() == 0));
        assert_eq!(calendar.last().expect("last").date, "2024-03-01");
    }

    #[test]
    fn get_month_calendar_fills_known_usage_and_zero_fills_past_month() {
        let mut repo = FakeUsageRepository::default();
        repo.monthly_by_month.insert(
            "2024-02".to_owned(),
            vec![UsageInfo {
                date: "2024-02-01".to_owned(),
                wifi_rx_bytes: 1000,
                ..UsageInfo::default()
            }],
        );
        let mut use_case = GetMonthlyUsageUseCase::new(repo, clock("2024-03-15"));
        let calendar = use_case.get_month_calendar(1).expect("calendar");
        assert_eq!(calendar.len(), 29);
        assert_eq!(
            calendar
                .iter()
                .find(|u| u.date == "2024-02-01")
                .expect("known")
                .total_bytes(),
            1000
        );
        assert!(calendar
            .iter()
            .filter(|u| u.date != "2024-02-01")
            .all(|u| u.total_bytes() == 0));
    }

    #[test]
    fn get_month_calendar_duplicate_dates_last_wins() {
        // `associateBy` semantics: when the repository returns two
        // rows for one date, the later row replaces the earlier.
        let mut repo = FakeUsageRepository::default();
        repo.monthly_by_month.insert(
            "2024-02".to_owned(),
            vec![
                UsageInfo {
                    date: "2024-02-01".to_owned(),
                    wifi_rx_bytes: 100,
                    ..UsageInfo::default()
                },
                UsageInfo {
                    date: "2024-02-02".to_owned(),
                    wifi_rx_bytes: 7,
                    ..UsageInfo::default()
                },
                UsageInfo {
                    date: "2024-02-01".to_owned(),
                    wifi_rx_bytes: 999,
                    ..UsageInfo::default()
                },
            ],
        );
        let mut use_case = GetMonthlyUsageUseCase::new(repo, clock("2024-03-15"));
        let calendar = use_case.get_month_calendar(1).expect("calendar");
        assert_eq!(calendar.len(), 29);
        let feb_01 = calendar
            .iter()
            .find(|u| u.date == "2024-02-01")
            .expect("known date");
        // Last duplicate wins (999), not the first (100) nor the sum (1099).
        assert_eq!(feb_01.wifi_rx_bytes, 999);
        assert_eq!(
            calendar
                .iter()
                .find(|u| u.date == "2024-02-02")
                .expect("known date")
                .wifi_rx_bytes,
            7
        );
    }

    #[test]
    fn get_month_calendar_3_months_returns_single_descending_list() {
        let mut use_case =
            GetMonthlyUsageUseCase::new(FakeUsageRepository::default(), clock("2024-03-15"));
        let calendar = use_case.get_month_calendar(3).expect("calendar");
        // 15 (Mar to today) + 29 (Feb) + 31 (Jan)
        assert_eq!(calendar.len(), 15 + 29 + 31);
        for window in calendar.windows(2) {
            let a = Date::parse(&window[0].date).expect("date");
            let b = Date::parse(&window[1].date).expect("date");
            assert!(a > b, "expected {a} after {b}");
        }
    }

    #[test]
    fn get_current_month_total_aggregates_all_records() {
        let mut repo = FakeUsageRepository::default();
        repo.monthly_by_month.insert(
            "2024-03".to_owned(),
            vec![
                UsageInfo {
                    date: "2024-03-01".to_owned(),
                    wifi_rx_bytes: 100,
                    mobile_tx_bytes: 50,
                    ..UsageInfo::default()
                },
                UsageInfo {
                    date: "2024-03-02".to_owned(),
                    wifi_rx_bytes: 200,
                    mobile_tx_bytes: 25,
                    ..UsageInfo::default()
                },
            ],
        );
        let mut use_case = GetMonthlyUsageUseCase::new(repo, clock("2024-03-15"));
        let total = use_case.get_current_month_total().expect("total");
        assert_eq!(total.wifi_rx_bytes, 300);
        assert_eq!(total.mobile_tx_bytes, 75);
        assert_eq!(total.date, "2024-03-01");
    }

    #[test]
    fn get_current_month_total_returns_zeroed_when_no_records() {
        let mut use_case =
            GetMonthlyUsageUseCase::new(FakeUsageRepository::default(), clock("2024-03-15"));
        let total = use_case.get_current_month_total().expect("total");
        assert_eq!(total.total_bytes(), 0);
        assert_eq!(total.date, "2024-03-01");
    }

    // --- SaveUsageUseCaseTest ---

    #[test]
    fn save_invoke_delegates_to_repository_save_usage() {
        let mut use_case = SaveUsageUseCase::new(FakeUsageRepository::default());
        let usage = UsageInfo {
            date: "2024-01-15".to_owned(),
            wifi_rx_bytes: 1000,
            wifi_tx_bytes: 500,
            mobile_rx_bytes: 2000,
            mobile_tx_bytes: 750,
        };
        use_case.invoke(&usage);
        assert_eq!(use_case.repository.saved, vec![usage]);
    }

    #[test]
    fn save_invoke_can_be_called_multiple_times() {
        let mut use_case = SaveUsageUseCase::new(FakeUsageRepository::default());
        let usage1 = UsageInfo {
            date: "2024-01-15".to_owned(),
            wifi_rx_bytes: 100,
            ..UsageInfo::default()
        };
        let usage2 = UsageInfo {
            date: "2024-01-16".to_owned(),
            wifi_rx_bytes: 200,
            ..UsageInfo::default()
        };
        use_case.invoke(&usage1);
        use_case.invoke(&usage2);
        assert_eq!(use_case.repository.saved, vec![usage1, usage2]);
    }
}
