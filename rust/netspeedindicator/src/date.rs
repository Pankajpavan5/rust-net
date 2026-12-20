//! Minimal `yyyy-MM-dd` civil-date arithmetic (proleptic Gregorian).
//!
//! Replaces the `java.time.LocalDate`/`YearMonth` uses in the original.
//! Parsing is strict: exactly `dddd-dd-dd` (resp. `dddd-dd` for months)
//! with a valid day-of-month. Java's ISO parsers accept a few wider
//! forms (signed/expanded years); that exotic difference is listed in
//! `PORTING.md` and not shimmed.

use std::fmt;

/// Error returned when a date string cannot be parsed.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DateError {
    input: String,
}

impl DateError {
    /// Creates an error carrying the offending input.
    #[must_use]
    pub fn new(input: impl Into<String>) -> Self {
        Self {
            input: input.into(),
        }
    }

    /// The offending input.
    #[must_use]
    pub fn input(&self) -> &str {
        &self.input
    }
}

impl fmt::Display for DateError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "invalid date: {:?}", self.input)
    }
}

impl std::error::Error for DateError {}

/// A calendar date.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct Date {
    year: i32,
    month: u32,
    day: u32,
}

impl Date {
    /// Creates a date, or `None` if month/day are out of range.
    #[must_use]
    pub fn new(year: i32, month: u32, day: u32) -> Option<Self> {
        if !(1..=12).contains(&month) || day == 0 || day > days_in_month(year, month) {
            return None;
        }
        Some(Self { year, month, day })
    }

    /// Parses `yyyy-MM-dd`.
    pub fn parse(input: &str) -> Result<Self, DateError> {
        let bytes = input.as_bytes();
        let shape_ok = bytes.len() == 10
            && bytes[4] == b'-'
            && bytes[7] == b'-'
            && bytes
                .iter()
                .enumerate()
                .all(|(i, b)| i == 4 || i == 7 || b.is_ascii_digit());
        if !shape_ok {
            return Err(DateError::new(input.to_owned()));
        }
        let year: i32 = input[0..4]
            .parse()
            .map_err(|_| DateError::new(input.to_owned()))?;
        let month: u32 = input[5..7]
            .parse()
            .map_err(|_| DateError::new(input.to_owned()))?;
        let day: u32 = input[8..10]
            .parse()
            .map_err(|_| DateError::new(input.to_owned()))?;
        Self::new(year, month, day).ok_or_else(|| DateError::new(input.to_owned()))
    }

    /// Calendar year.
    #[must_use]
    pub const fn year(self) -> i32 {
        self.year
    }

    /// Month, 1-based.
    #[must_use]
    pub const fn month(self) -> u32 {
        self.month
    }

    /// Day of month, 1-based.
    #[must_use]
    pub const fn day(self) -> u32 {
        self.day
    }

    /// The date `days` later (negative moves back).
    #[must_use]
    pub fn add_days(self, days: i64) -> Self {
        Self::from_days_since_epoch(self.days_since_epoch().saturating_add(days))
    }

    /// Days since 1970-01-01 (Howard Hinnant's civil algorithm).
    #[must_use]
    pub fn days_since_epoch(self) -> i64 {
        let y = i64::from(self.year) - i64::from(self.month <= 2);
        let era = y.div_euclid(400);
        let yoe = y - era * 400;
        let mp = i64::from((self.month + 9) % 12);
        let doy = (153 * mp + 2) / 5 + i64::from(self.day) - 1;
        let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
        era * 146_097 + doe - 719_468
    }

    /// Inverse of [`Date::days_since_epoch`].
    #[must_use]
    pub fn from_days_since_epoch(z: i64) -> Self {
        let z = z.saturating_add(719_468);
        let era = z.div_euclid(146_097);
        let doe = z - era * 146_097;
        let yoe = (doe - doe / 1_460 + doe / 36_524 - doe / 146_096) / 365;
        let y = yoe + era * 400;
        let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
        let mp = (5 * doy + 2) / 153;
        let day = u32::try_from(doy - (153 * mp + 2) / 5 + 1).unwrap_or(1);
        let month = u32::try_from(if mp < 10 { mp + 3 } else { mp - 9 }).unwrap_or(1);
        // Clamp instead of masking overflow as year 0 (BUG-019).
        let year = (y + i64::from(month <= 2)).clamp(i64::from(i32::MIN), i64::from(i32::MAX));
        // Clamping the year can change leap-year status: keep month/day valid.
        let day = day.min(days_in_month(year as i32, month));
        Self {
            year: year as i32,
            month,
            day,
        }
    }

    /// First day of this date's month.
    #[must_use]
    pub fn year_month(self) -> YearMonth {
        YearMonth {
            year: self.year,
            month: self.month,
        }
    }
}

impl fmt::Display for Date {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{:04}-{:02}-{:02}", self.year, self.month, self.day)
    }
}

/// Formats a date as `yyyy-MM-dd` (the Kotlin `DateTimeFormatter` pattern).
#[must_use]
pub fn format_date(date: &Date) -> String {
    date.to_string()
}

/// Whether `year` is a leap year.
#[must_use]
pub const fn is_leap_year(year: i32) -> bool {
    year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)
}

/// Number of days in `month` (1-based) of `year`; 0 for invalid months.
#[must_use]
pub const fn days_in_month(year: i32, month: u32) -> u32 {
    match month {
        1 | 3 | 5 | 7 | 8 | 10 | 12 => 31,
        4 | 6 | 9 | 11 => 30,
        2 => {
            if is_leap_year(year) {
                29
            } else {
                28
            }
        }
        _ => 0,
    }
}

/// A calendar month (`yyyy-MM`), replacing `java.time.YearMonth`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct YearMonth {
    year: i32,
    month: u32,
}

impl YearMonth {
    /// Creates a year-month, or `None` if `month` is out of range.
    #[must_use]
    pub const fn new(year: i32, month: u32) -> Option<Self> {
        if month >= 1 && month <= 12 {
            Some(Self { year, month })
        } else {
            None
        }
    }

    /// Parses `yyyy-MM`.
    pub fn parse(input: &str) -> Result<Self, DateError> {
        let bytes = input.as_bytes();
        let shape_ok = bytes.len() == 7
            && bytes[4] == b'-'
            && bytes
                .iter()
                .enumerate()
                .all(|(i, b)| i == 4 || b.is_ascii_digit());
        if !shape_ok {
            return Err(DateError::new(input.to_owned()));
        }
        let year: i32 = input[0..4]
            .parse()
            .map_err(|_| DateError::new(input.to_owned()))?;
        let month: u32 = input[5..7]
            .parse()
            .map_err(|_| DateError::new(input.to_owned()))?;
        Self::new(year, month).ok_or_else(|| DateError::new(input.to_owned()))
    }

    /// Calendar year.
    #[must_use]
    pub const fn year(self) -> i32 {
        self.year
    }

    /// Month, 1-based.
    #[must_use]
    pub const fn month(self) -> u32 {
        self.month
    }

    /// Number of days in this month.
    #[must_use]
    pub fn length_of_month(self) -> u32 {
        days_in_month(self.year, self.month)
    }

    /// The month `months` earlier (positive moves back, matching Java
    /// `YearMonth.minusMonths`; negative moves forward).
    #[must_use]
    pub fn minus_months(self, months: i64) -> Self {
        let total = i64::from(self.year)
            .saturating_mul(12)
            .saturating_add(i64::from(self.month - 1))
            .saturating_sub(months);
        let year =
            total.div_euclid(12).clamp(i64::from(i32::MIN), i64::from(i32::MAX));
        Self {
            year: year as i32,
            month: u32::try_from(total.rem_euclid(12) + 1).unwrap_or(1),
        }
    }

    /// The month `months` later (positive moves forward; alias of
    /// `minus_months(-months)` for callers who think in plus terms).
    #[must_use]
    pub fn plus_months(self, months: i64) -> Self {
        self.minus_months(months.saturating_neg())
    }

    /// Day `day` of this month, or `None` if out of range.
    #[must_use]
    pub fn at_day(self, day: u32) -> Option<Date> {
        Date::new(self.year, self.month, day)
    }

    /// First day of this month.
    #[must_use]
    pub fn at_day_one(self) -> Date {
        self.at_day(1).unwrap_or(Date {
            year: self.year,
            month: self.month,
            day: 1,
        })
    }

    /// Last day of this month.
    #[must_use]
    pub fn at_end_of_month(self) -> Date {
        self.at_day(self.length_of_month())
            .unwrap_or(self.at_day_one())
    }
}

impl fmt::Display for YearMonth {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "{:04}-{:02}", self.year, self.month)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn date_parse_format_roundtrip_and_arithmetic() {
        let d = Date::parse("2024-02-29").expect("leap day");
        assert_eq!(d.to_string(), "2024-02-29");
        assert_eq!(d.add_days(1).to_string(), "2024-03-01");
        assert_eq!(d.add_days(-1).to_string(), "2024-02-28");
        assert_eq!(Date::parse("2023-02-29"), Err(DateError::new("2023-02-29")));
        assert!(Date::parse("2024-13-01").is_err());
        assert!(Date::parse("2024-1-1").is_err());
        assert!(Date::parse("").is_err());
    }

    #[test]
    fn epoch_conversion_matches_known_dates() {
        assert_eq!(Date::from_days_since_epoch(0).to_string(), "1970-01-01");
        assert_eq!(
            Date::parse("1970-01-01").expect("epoch").days_since_epoch(),
            0
        );
        assert_eq!(
            Date::parse("2000-01-01").expect("y2k").days_since_epoch(),
            10_957
        );
    }

    #[test]
    fn clamped_year_keeps_a_valid_date() {
        // Extreme offset whose unclamped year overflows i32.
        let d = Date::from_days_since_epoch(784_351_576_836);
        assert_eq!(Date::new(d.year(), d.month(), d.day()), Some(d));
    }

    #[test]
    fn year_month_arithmetic() {
        let ym = YearMonth::parse("2024-01").expect("jan");
        assert_eq!(ym.minus_months(1).to_string(), "2023-12");
        assert_eq!(ym.minus_months(13).to_string(), "2022-12");
        assert_eq!(
            YearMonth::parse("2024-02").expect("feb").length_of_month(),
            29
        );
        assert_eq!(
            YearMonth::parse("2023-02").expect("feb").length_of_month(),
            28
        );
        assert_eq!(ym.at_end_of_month().to_string(), "2024-01-31");
        assert!(YearMonth::parse("2024-13").is_err());
    }

    #[test]
    fn minus_months_negative_moves_forward() {
        let ym = YearMonth::parse("2024-01").expect("jan");
        assert_eq!(ym.minus_months(-1).to_string(), "2024-02");
        assert_eq!(ym.minus_months(-13).to_string(), "2025-02");
    }

    #[test]
    fn extreme_arithmetic_saturates_instead_of_panicking_or_year_zero() {
        let d = Date::parse("2024-01-15").expect("date");
        assert_eq!(d.add_days(i64::MAX).year(), i32::MAX);
        assert_eq!(d.add_days(i64::MIN).year(), i32::MIN);
        assert_eq!(Date::from_days_since_epoch(i64::MIN).year(), i32::MIN);
        assert_eq!(Date::from_days_since_epoch(i64::MAX).year(), i32::MAX);
        let ym = YearMonth::parse("2024-01").expect("jan");
        assert_eq!(ym.minus_months(i64::MAX).year(), i32::MIN);
        assert_eq!(ym.minus_months(i64::MIN).year(), i32::MAX);
        assert!((1..=12).contains(&ym.minus_months(i64::MAX).month()));
    }
}
