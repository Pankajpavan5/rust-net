//! History screen state logic (`HistoryUiState`, `HistoryUiEvent`,
//! `HistoryViewModel`).
//!
//! Synchronous adaptation: the original loads inside `viewModelScope`
//! and sets `is_loading` around the suspend call. Here the caller
//! loads the calendar (via `GetMonthlyUsageUseCase`) and hands it to
//! [`HistoryModel::load_calendar`]/[`HistoryModel::on_event`]; after
//! each call loading is finished, matching the observable end state
//! the original tests assert. The live-usage merge rule is preserved.

use crate::date::{Date, YearMonth};
use crate::format::FormatUtils;
use crate::models::UsageInfo;

/// History UI snapshot.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct HistoryUiState {
    /// Day-by-day calendar, date-descending.
    pub daily_usage: Vec<UsageInfo>,
    /// Whether a load is in flight (false once a load completes).
    pub is_loading: bool,
    /// Selected month offset (0 = current month).
    pub selected_month_index: i32,
}

/// History UI events.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum HistoryUiEvent {
    /// Select the month `months_back` months ago.
    OnSelectMonth(i32),
}

/// Replaces or prepends the entry matching `live_usage.date`.
/// The list is assumed date-descending (original doc rule). A blank
/// date (default usage before the service publishes today) is ignored,
/// never prepended as an empty row.
#[must_use]
pub fn merge_live_usage(list: &[UsageInfo], live_usage: &UsageInfo) -> Vec<UsageInfo> {
    if live_usage.date.trim().is_empty() {
        return list.to_vec();
    }
    match list.iter().position(|u| u.date == live_usage.date) {
        None => {
            let mut out = vec![live_usage.clone()];
            out.extend(list.iter().cloned());
            out
        }
        Some(index) => {
            let mut out = list.to_vec();
            out[index] = live_usage.clone();
            out
        }
    }
}

/// Locale.US month abbreviations (`MMM` pattern).
const MONTH_ABBR_US: [&str; 12] = [
    "Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec",
];

/// Locale.US weekday abbreviations (`EEE` pattern), indexed by
/// days-since-epoch mod 7 (epoch day 0, 1970-01-01, was a Thursday).
const WEEKDAY_ABBR_US_FROM_THURSDAY: [&str; 7] = ["Thu", "Fri", "Sat", "Sun", "Mon", "Tue", "Wed"];

fn month_abbr_us(month: u32) -> &'static str {
    MONTH_ABBR_US
        .get(month.wrapping_sub(1) as usize)
        .copied()
        .unwrap_or("")
}

/// `yyyy-MM` prefix of the month `selected_month_index` months before
/// `today` (HistoryScreen's `targetMonthPrefix`).
#[must_use]
pub fn target_month_prefix(today: Date, selected_month_index: i32) -> String {
    today
        .year_month()
        .minus_months(i64::from(selected_month_index))
        .to_string()
}

/// Month-summary total row: rows of `daily_usage` whose date starts
/// with `target_month_prefix`, summed field-wise (wrapping, like
/// Kotlin `Long` `sumOf`), dated `"Total"` (HistoryScreen footer).
#[must_use]
pub fn month_total_usage(daily_usage: &[UsageInfo], target_month_prefix: &str) -> UsageInfo {
    let mut total = UsageInfo {
        date: "Total".to_owned(),
        ..UsageInfo::default()
    };
    for usage in daily_usage
        .iter()
        .filter(|usage| usage.date.starts_with(target_month_prefix))
    {
        total.wifi_rx_bytes = total.wifi_rx_bytes.wrapping_add(usage.wifi_rx_bytes);
        total.wifi_tx_bytes = total.wifi_tx_bytes.wrapping_add(usage.wifi_tx_bytes);
        total.mobile_rx_bytes = total.mobile_rx_bytes.wrapping_add(usage.mobile_rx_bytes);
        total.mobile_tx_bytes = total.mobile_tx_bytes.wrapping_add(usage.mobile_tx_bytes);
    }
    total
}

/// Footer range label, e.g. `"Mar 1 - Mar 15"` (`MMM d - MMM d`, US
/// locale). The current month (`selected_month_index == 0`) ends at
/// `today`; earlier months end at their last day. An unparseable
/// `target_month_prefix` yields `""`, as the Kotlin `catch` does.
#[must_use]
pub fn month_range_label(
    target_month_prefix: &str,
    selected_month_index: i32,
    today: Date,
) -> String {
    let Ok(year_month) = YearMonth::parse(target_month_prefix) else {
        return String::new();
    };
    let start = year_month.at_day_one();
    let end = if selected_month_index == 0 {
        today
    } else {
        year_month.at_end_of_month()
    };
    format!(
        "{} {} - {} {}",
        month_abbr_us(start.month()),
        start.day(),
        month_abbr_us(end.month()),
        end.day()
    )
}

/// Row day-of-week label (HistoryScreen `formatDayOfWeek`):
/// `"This Month"`/`"Today"`/`"Yesterday"` pass through verbatim;
/// otherwise today/yesterday are named, other dates use the US
/// weekday abbreviation, and unparseable input passes through.
#[must_use]
pub fn format_day_of_week(date_string: &str, today: Date) -> String {
    if matches!(date_string, "This Month" | "Today" | "Yesterday") {
        return date_string.to_owned();
    }
    let Ok(date) = Date::parse(date_string) else {
        return date_string.to_owned();
    };
    if date == today {
        "Today".to_owned()
    } else if date == today.add_days(-1) {
        "Yesterday".to_owned()
    } else {
        let index = date.days_since_epoch().rem_euclid(7) as usize;
        WEEKDAY_ABBR_US_FROM_THURSDAY
            .get(index)
            .copied()
            .unwrap_or("")
            .to_owned()
    }
}

/// Row date parts (`(MMM, dd)`, HistoryScreen `formatDateParts`):
/// the special strings and unparseable input yield `("", input)`.
#[must_use]
pub fn format_date_parts(date_string: &str) -> (String, String) {
    if matches!(date_string, "This Month" | "Today" | "Yesterday") {
        return (String::new(), date_string.to_owned());
    }
    match Date::parse(date_string) {
        Ok(date) => (
            month_abbr_us(date.month()).to_owned(),
            format!("{:02}", date.day()),
        ),
        Err(_) => (String::new(), date_string.to_owned()),
    }
}

/// Byte value/unit split for history rows, delegating to
/// [`FormatUtils`] exactly as the Kotlin helper does.
#[must_use]
pub fn format_data_parts(bytes: i64) -> (String, String) {
    (
        FormatUtils::format_bytes_value(bytes),
        FormatUtils::format_bytes_unit(bytes),
    )
}

/// Pure HistoryViewModel state.
#[derive(Debug, Default, Clone, PartialEq, Eq)]
pub struct HistoryModel {
    daily_usage: Vec<UsageInfo>,
    is_loading: bool,
    selected_month_index: i32,
}

impl HistoryModel {
    /// Creates a model and loads the current month (`monthsBack = 0`),
    /// merging the live reading, as `init` does in the original.
    pub fn new(calendar: Vec<UsageInfo>, live_usage: &UsageInfo) -> Self {
        let mut model = Self::default();
        model.load_calendar(0, calendar, live_usage);
        model
    }

    /// Current UI snapshot.
    #[must_use]
    pub fn ui_state(&self) -> HistoryUiState {
        HistoryUiState {
            daily_usage: self.daily_usage.clone(),
            is_loading: self.is_loading,
            selected_month_index: self.selected_month_index,
        }
    }

    fn begin_load(&mut self, months_back: i32) {
        self.is_loading = true;
        // Selected index switches before the load is attempted
        // (`selectMonth` sets it, then calls `loadDailyUsage`).
        self.selected_month_index = months_back;
    }

    fn apply_calendar(
        &mut self,
        months_back: i32,
        calendar: Vec<UsageInfo>,
        live_usage: &UsageInfo,
    ) {
        self.daily_usage = if months_back == 0 {
            merge_live_usage(&calendar, live_usage)
        } else {
            calendar
        };
    }

    /// Completes a load for `months_back`; merges live usage only for
    /// the current month (0), matching `loadDailyUsage`.
    pub fn load_calendar(
        &mut self,
        months_back: i32,
        calendar: Vec<UsageInfo>,
        live_usage: &UsageInfo,
    ) {
        self.begin_load(months_back);
        self.apply_calendar(months_back, calendar, live_usage);
        self.is_loading = false;
    }

    /// Fallible load: on `Err` the previous list is preserved, the
    /// selected index has already switched, and loading is cleared —
    /// matching `loadDailyUsage`'s catch/finally (minus the log).
    /// Kotlin rethrows `CancellationException`; coroutine
    /// cancellation is not modelled in this synchronous port (see
    /// `PORTING.md`).
    ///
    /// # Errors
    /// Returns the caller's error unchanged.
    pub fn load_calendar_result<E>(
        &mut self,
        months_back: i32,
        calendar: Result<Vec<UsageInfo>, E>,
        live_usage: &UsageInfo,
    ) -> Result<(), E> {
        self.begin_load(months_back);
        let result = match calendar {
            Ok(calendar) => {
                self.apply_calendar(months_back, calendar, live_usage);
                Ok(())
            }
            Err(error) => Err(error),
        };
        self.is_loading = false;
        result
    }

    /// Applies an event. Month selection needs the loaded calendar,
    /// supplied by the caller (the platform/usecase seam).
    pub fn on_event(
        &mut self,
        event: HistoryUiEvent,
        calendar: Vec<UsageInfo>,
        live_usage: &UsageInfo,
    ) {
        match event {
            HistoryUiEvent::OnSelectMonth(months_back) => {
                self.load_calendar(months_back, calendar, live_usage);
            }
        }
    }

    /// Fallible [`HistoryModel::on_event`]: a failed calendar load
    /// preserves the previous list (see [`HistoryModel::load_calendar_result`]).
    ///
    /// # Errors
    /// Returns the caller's error unchanged.
    pub fn on_event_result<E>(
        &mut self,
        event: HistoryUiEvent,
        calendar: Result<Vec<UsageInfo>, E>,
        live_usage: &UsageInfo,
    ) -> Result<(), E> {
        match event {
            HistoryUiEvent::OnSelectMonth(months_back) => {
                self.load_calendar_result(months_back, calendar, live_usage)
            }
        }
    }

    /// Overlays a live reading onto the list, but only while viewing
    /// the current month (`observeRealtimeUsage` rule).
    pub fn on_live_usage(&mut self, live_usage: &UsageInfo) {
        if self.selected_month_index == 0 {
            self.daily_usage = merge_live_usage(&self.daily_usage, live_usage);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn calendar_for(prefix: &str, days: u32) -> Vec<UsageInfo> {
        (1..=days)
            .rev()
            .map(|d| UsageInfo {
                date: format!("{prefix}-{d:02}"),
                ..UsageInfo::default()
            })
            .collect()
    }

    #[test]
    fn loads_the_current_month_on_init() {
        // Fixed-date adaptation of the wall-clock original (15th here).
        let calendar = calendar_for("2024-03", 15);
        let model = HistoryModel::new(calendar, &UsageInfo::default());
        let state = model.ui_state();
        assert_eq!(state.selected_month_index, 0);
        assert!(!state.is_loading);
        // Default live usage has a blank date and is ignored by the
        // merge (fixed in Kotlin and Rust together), so the calendar
        // keeps exactly its 15 rows with no empty-date row prepended.
        assert_eq!(state.daily_usage.len(), 15);
    }

    #[test]
    fn on_select_month_switches_to_requested_month() {
        let live = UsageInfo {
            date: "2024-03-15".to_owned(),
            ..UsageInfo::default()
        };
        let mut model = HistoryModel::new(calendar_for("2024-03", 15), &live);
        model.on_event(
            HistoryUiEvent::OnSelectMonth(1),
            calendar_for("2024-02", 29),
            &live,
        );
        let state = model.ui_state();
        assert_eq!(state.selected_month_index, 1);
        assert_eq!(state.daily_usage.len(), 29);
    }

    #[test]
    fn live_usage_overlays_todays_entry_while_viewing_current_month() {
        let today = UsageInfo {
            date: "2024-03-15".to_owned(),
            ..UsageInfo::default()
        };
        let mut model = HistoryModel::new(calendar_for("2024-03", 15), &today);
        model.on_live_usage(&UsageInfo {
            date: "2024-03-15".to_owned(),
            wifi_rx_bytes: 12345,
            ..UsageInfo::default()
        });
        let state = model.ui_state();
        let found = state
            .daily_usage
            .iter()
            .find(|u| u.date == "2024-03-15")
            .expect("today row");
        assert_eq!(found.wifi_rx_bytes, 12345);
    }

    #[test]
    fn live_usage_does_not_overlay_when_viewing_a_different_month() {
        let today = UsageInfo {
            date: "2024-03-15".to_owned(),
            ..UsageInfo::default()
        };
        let mut model = HistoryModel::new(calendar_for("2024-03", 15), &today);
        model.on_event(
            HistoryUiEvent::OnSelectMonth(1),
            calendar_for("2024-02", 29),
            &today,
        );
        model.on_live_usage(&UsageInfo {
            date: "2024-03-15".to_owned(),
            wifi_rx_bytes: 999,
            ..UsageInfo::default()
        });
        assert!(!model
            .ui_state()
            .daily_usage
            .iter()
            .any(|u| u.date == "2024-03-15"));
    }

    #[test]
    fn merge_live_usage_replaces_in_place_and_prepends_when_absent() {
        let list = calendar_for("2024-03", 3);
        let live = UsageInfo {
            date: "2024-03-02".to_owned(),
            wifi_rx_bytes: 5,
            ..UsageInfo::default()
        };
        let merged = merge_live_usage(&list, &live);
        assert_eq!(merged.len(), 3);
        assert_eq!(merged[1].date, "2024-03-02");
        assert_eq!(merged[1].wifi_rx_bytes, 5);

        let absent = UsageInfo {
            date: "2024-03-04".to_owned(),
            ..UsageInfo::default()
        };
        let merged = merge_live_usage(&list, &absent);
        assert_eq!(merged.len(), 4);
        assert_eq!(merged[0].date, "2024-03-04");

        let blank = UsageInfo::default();
        assert_eq!(merge_live_usage(&list, &blank), list);
    }

    fn today() -> Date {
        Date::parse("2024-03-15").expect("fixed today")
    }

    #[test]
    fn month_total_usage_filters_by_prefix_sums_and_dates_total() {
        let rows = vec![
            UsageInfo {
                date: "2024-03-01".to_owned(),
                wifi_rx_bytes: 100,
                wifi_tx_bytes: 10,
                mobile_rx_bytes: 1000,
                mobile_tx_bytes: 100,
            },
            UsageInfo {
                date: "2024-03-02".to_owned(),
                wifi_rx_bytes: 200,
                wifi_tx_bytes: 20,
                mobile_rx_bytes: 2000,
                mobile_tx_bytes: 200,
            },
            UsageInfo {
                date: "2024-02-28".to_owned(),
                wifi_rx_bytes: 9999,
                ..UsageInfo::default()
            },
            UsageInfo::default(),
        ];
        let total = month_total_usage(&rows, "2024-03");
        assert_eq!(total.date, "Total");
        assert_eq!(total.wifi_rx_bytes, 300);
        assert_eq!(total.wifi_tx_bytes, 30);
        assert_eq!(total.mobile_rx_bytes, 3000);
        assert_eq!(total.mobile_tx_bytes, 300);
        // No matching rows: zeroed "Total" record.
        assert_eq!(
            month_total_usage(&rows, "2023-01"),
            UsageInfo {
                date: "Total".to_owned(),
                ..UsageInfo::default()
            }
        );
    }

    #[test]
    fn month_range_label_current_month_ends_today_past_month_ends_at_month_end() {
        assert_eq!(target_month_prefix(today(), 0), "2024-03");
        assert_eq!(target_month_prefix(today(), 1), "2024-02");
        assert_eq!(target_month_prefix(today(), 3), "2023-12");
        assert_eq!(month_range_label("2024-03", 0, today()), "Mar 1 - Mar 15");
        assert_eq!(month_range_label("2024-02", 1, today()), "Feb 1 - Feb 29");
        assert_eq!(month_range_label("2024-13", 0, today()), "");
        assert_eq!(month_range_label("garbage", 2, today()), "");
    }

    #[test]
    fn format_day_of_week_today_yesterday_weekday_and_fallbacks() {
        // 2024-03-15 was a Friday.
        assert_eq!(format_day_of_week("2024-03-15", today()), "Today");
        assert_eq!(format_day_of_week("2024-03-14", today()), "Yesterday");
        assert_eq!(format_day_of_week("2024-03-13", today()), "Wed");
        assert_eq!(format_day_of_week("2024-03-16", today()), "Sat");
        assert_eq!(format_day_of_week("Today", today()), "Today");
        assert_eq!(format_day_of_week("Yesterday", today()), "Yesterday");
        assert_eq!(format_day_of_week("This Month", today()), "This Month");
        assert_eq!(format_day_of_week("not-a-date", today()), "not-a-date");
        assert_eq!(format_day_of_week("2024-02-30", today()), "2024-02-30");
    }

    #[test]
    fn format_date_parts_month_and_day_and_fallbacks() {
        assert_eq!(
            format_date_parts("2024-03-05"),
            ("Mar".to_owned(), "05".to_owned())
        );
        assert_eq!(
            format_date_parts("2024-12-25"),
            ("Dec".to_owned(), "25".to_owned())
        );
        assert_eq!(
            format_date_parts("Today"),
            ("".to_owned(), "Today".to_owned())
        );
        assert_eq!(
            format_date_parts("garbage"),
            ("".to_owned(), "garbage".to_owned())
        );
        assert_eq!(
            format_date_parts("2024-02-30"),
            ("".to_owned(), "2024-02-30".to_owned())
        );
    }

    #[test]
    fn format_data_parts_delegates_to_format_utils() {
        assert_eq!(
            format_data_parts(1024 * 1024),
            ("1.0".to_owned(), "MB".to_owned())
        );
        assert_eq!(format_data_parts(0), ("0".to_owned(), "B".to_owned()));
    }

    #[test]
    fn failed_load_preserves_list_switches_month_and_clears_loading() {
        let live = UsageInfo {
            date: "2024-03-15".to_owned(),
            ..UsageInfo::default()
        };
        let mut model = HistoryModel::new(calendar_for("2024-03", 15), &live);
        let before = model.ui_state().daily_usage;

        let result = model.load_calendar_result(1, Err("db down"), &live);
        assert_eq!(result, Err("db down"));
        let state = model.ui_state();
        assert_eq!(state.selected_month_index, 1);
        assert_eq!(state.daily_usage, before);
        assert!(!state.is_loading);

        // Same preservation through the event entry point.
        let result =
            model.on_event_result(HistoryUiEvent::OnSelectMonth(3), Err("still down"), &live);
        assert_eq!(result, Err("still down"));
        let state = model.ui_state();
        assert_eq!(state.selected_month_index, 3);
        assert_eq!(state.daily_usage, before);
        assert!(!state.is_loading);
    }

    #[test]
    fn successful_result_load_still_replaces_list() {
        let live = UsageInfo {
            date: "2024-03-15".to_owned(),
            ..UsageInfo::default()
        };
        let mut model = HistoryModel::new(calendar_for("2024-03", 15), &live);
        let result: Result<(), &str> =
            model.load_calendar_result(1, Ok(calendar_for("2024-02", 29)), &live);
        assert_eq!(result, Ok(()));
        let state = model.ui_state();
        assert_eq!(state.selected_month_index, 1);
        assert!(!state.is_loading);
        assert_eq!(state.daily_usage.len(), 29);
        assert_eq!(state.daily_usage[0].date, "2024-02-29");
    }
}
