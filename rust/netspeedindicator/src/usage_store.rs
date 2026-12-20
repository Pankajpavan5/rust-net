//! Usage persistence semantics (`data/local/dao/UsageDao.kt`,
//! `data/local/AppDatabase.kt`).
//!
//! Room stays in Kotlin behind the [`UsageStore`] seam. The in-memory
//! implementation preserves the SQL behaviour: insert-or-replace by
//! primary key, inclusive `BETWEEN`, `date LIKE prefix || '%'` month
//! match, `date < before` delete, and `ORDER BY date DESC` listings.
//!
//! `DatabaseModule.kt` itself was ported previously as the separate
//! `database-module-rs` crate (`DatabaseOpener` seam); it is not
//! duplicated here. Its one value used by this crate’s predecessor,
//! [`DATABASE_NAME`], is defined in `AppDatabase.kt` and ported below.

use crate::models::UsageEntity;
use std::collections::BTreeMap;

/// Room database name from `AppDatabase.DATABASE_NAME`.
pub const DATABASE_NAME: &str = "net_speed_indicator.db";
/// Room database schema version (`exportSchema = false` in the original).
pub const DATABASE_VERSION: i32 = 1;

/// Usage row storage seam (Room DAO on device).
pub trait UsageStore {
    /// Insert or replace the row for its date (`OnConflictStrategy.REPLACE`).
    fn insert_or_update(&mut self, usage: UsageEntity);
    /// Row for `date`, if present.
    fn get_by_date(&self, date: &str) -> Option<UsageEntity>;
    /// Rows with `start_date <= date <= end_date`, `date DESC`
    /// (empty when start > end, as in SQL `BETWEEN`).
    fn get_by_date_range(&self, start_date: &str, end_date: &str) -> Vec<UsageEntity>;
    /// Snapshot equivalent of observing one date (no live Flow on host).
    fn observe_by_date(&self, date: &str) -> Option<UsageEntity> {
        self.get_by_date(date)
    }
    /// Rows matching `date LIKE year_month || '%'`, `date DESC`.
    ///
    /// SQLite `LIKE` wildcards in `year_month` itself (`%`, `_`) keep
    /// their wildcard meaning, and matching folds ASCII case (SQLite
    /// default). Dates are ASCII `yyyy-MM-dd`, so this only matters
    /// for adversarial `year_month` inputs.
    fn get_by_month(&self, year_month: &str) -> Vec<UsageEntity>;
    /// Deletes rows with `date < before_date`.
    fn delete_old_records(&mut self, before_date: &str);
    /// All rows, `date DESC`.
    fn get_all(&self) -> Vec<UsageEntity>;
}

/// In-memory [`UsageStore`] keyed by date (BTreeMap keeps SQL ordering easy).
#[derive(Debug, Default, Clone)]
pub struct InMemoryUsageStore {
    rows: BTreeMap<String, UsageEntity>,
}

impl InMemoryUsageStore {
    /// Creates an empty store.
    #[must_use]
    pub fn new() -> Self {
        Self::default()
    }

    /// Number of stored rows.
    #[must_use]
    pub fn len(&self) -> usize {
        self.rows.len()
    }

    /// Whether no rows are stored.
    #[must_use]
    pub fn is_empty(&self) -> bool {
        self.rows.is_empty()
    }
}

impl UsageStore for InMemoryUsageStore {
    fn insert_or_update(&mut self, usage: UsageEntity) {
        self.rows.insert(usage.date.clone(), usage);
    }

    fn get_by_date(&self, date: &str) -> Option<UsageEntity> {
        self.rows.get(date).cloned()
    }

    fn get_by_date_range(&self, start_date: &str, end_date: &str) -> Vec<UsageEntity> {
        self.rows
            .values()
            .filter(|row| row.date.as_str() >= start_date && row.date.as_str() <= end_date)
            .rev()
            .cloned()
            .collect()
    }

    fn get_by_month(&self, year_month: &str) -> Vec<UsageEntity> {
        // Collect the pattern once, not per row (IMP-R1).
        let pattern: Vec<char> = format!("{year_month}%").chars().collect();
        self.rows
            .values()
            .filter(|row| like_matches(&pattern, &row.date))
            .rev()
            .cloned()
            .collect()
    }

    fn delete_old_records(&mut self, before_date: &str) {
        self.rows.retain(|date, _| date.as_str() >= before_date);
    }

    fn get_all(&self) -> Vec<UsageEntity> {
        self.rows.values().rev().cloned().collect()
    }
}

/// SQLite `LIKE` match: `%` any run, `_` any single char, ASCII
/// case-insensitive. No `ESCAPE` clause in the original query.
/// Iterative two-pointer match with last-`%` backtracking: linear
/// amortized time instead of the exponential recursive scan (IMP-R1).
fn like_matches(pattern: &[char], value: &str) -> bool {
    let v: Vec<char> = value.chars().collect();
    let (mut pi, mut vi) = (0usize, 0usize);
    let (mut star, mut retry) = (usize::MAX, 0usize);
    while vi < v.len() {
        if pi < pattern.len() && pattern[pi] == '%' {
            star = pi;
            retry = vi;
            pi += 1;
        } else if pi < pattern.len()
            && (pattern[pi] == '_' || pattern[pi].eq_ignore_ascii_case(&v[vi]))
        {
            pi += 1;
            vi += 1;
        } else if star != usize::MAX {
            pi = star + 1;
            retry += 1;
            vi = retry;
        } else {
            return false;
        }
    }
    while pi < pattern.len() && pattern[pi] == '%' {
        pi += 1;
    }
    pi == pattern.len()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn entity(date: &str, wifi_rx: i64) -> UsageEntity {
        UsageEntity {
            date: date.to_owned(),
            wifi_rx_bytes: wifi_rx,
            ..UsageEntity::default()
        }
    }

    fn dates(rows: &[UsageEntity]) -> Vec<&str> {
        rows.iter().map(|r| r.date.as_str()).collect()
    }

    #[test]
    fn insert_or_update_replaces_same_date() {
        let mut store = InMemoryUsageStore::new();
        store.insert_or_update(entity("2024-01-01", 100));
        store.insert_or_update(entity("2024-01-01", 250));
        assert_eq!(store.len(), 1);
        assert_eq!(
            store.get_by_date("2024-01-01").expect("row").wifi_rx_bytes,
            250
        );
        assert!(store.get_by_date("2024-01-02").is_none());
    }

    #[test]
    fn get_by_date_range_is_inclusive_and_descending() {
        let mut store = InMemoryUsageStore::new();
        for (d, v) in [
            ("2024-01-01", 1),
            ("2024-01-02", 2),
            ("2024-01-03", 3),
            ("2024-01-04", 4),
        ] {
            store.insert_or_update(entity(d, v));
        }
        let rows = store.get_by_date_range("2024-01-02", "2024-01-03");
        assert_eq!(dates(&rows), ["2024-01-03", "2024-01-02"]);
        assert!(store
            .get_by_date_range("2024-01-03", "2024-01-02")
            .is_empty());
    }

    #[test]
    fn get_by_month_prefix_match_descending() {
        let mut store = InMemoryUsageStore::new();
        store.insert_or_update(entity("2024-01-31", 31));
        store.insert_or_update(entity("2024-01-01", 1));
        store.insert_or_update(entity("2024-02-01", 2));
        store.insert_or_update(entity("2024-11-15", 3));
        assert_eq!(
            dates(&store.get_by_month("2024-01")),
            ["2024-01-31", "2024-01-01"]
        );
        // LIKE '2024-0%': matches both 01 and 02 months descending,
        // and excludes 2024-11 (the '_'/'%' is not a plain prefix here:
        // the trailing '%' in the pattern absorbs the day suffix).
        assert_eq!(
            dates(&store.get_by_month("2024-0")),
            ["2024-02-01", "2024-01-31", "2024-01-01"]
        );
    }

    #[test]
    fn get_by_month_underscore_wildcard_matches_any_single_char() {
        // Pattern is "2024_01%": '_' matches any single character, so
        // both '-' and 'X' at that position match; "2024-02-..." does
        // not (the literal '1' after the wildcard fails).
        let mut store = InMemoryUsageStore::new();
        store.insert_or_update(entity("2024-01-15", 1));
        store.insert_or_update(entity("2024X01-15", 2));
        store.insert_or_update(entity("2024-02-15", 3));
        store.insert_or_update(entity("2024-11-15", 4));
        assert_eq!(
            dates(&store.get_by_month("2024_01")),
            ["2024X01-15", "2024-01-15"]
        );
        // The wildcard matches exactly one char: pattern "2024_1%"
        // needs a '1' immediately after the wildcard char, so only
        // "2024-11-15" matches ('-' consumed by '_', then '1').
        // "2024-01-15"/"2024X01-15" have '0' there and fail.
        assert_eq!(dates(&store.get_by_month("2024_1")), ["2024-11-15"]);
    }

    #[test]
    fn get_by_month_like_is_ascii_case_insensitive() {
        // SQLite LIKE folds ASCII case: pattern "2024-A%" matches
        // both cases of the letter, and no other letter.
        let mut store = InMemoryUsageStore::new();
        store.insert_or_update(entity("2024-A1-01", 1));
        store.insert_or_update(entity("2024-a1-01", 2));
        store.insert_or_update(entity("2024-B1-01", 3));
        let expected = ["2024-a1-01", "2024-A1-01"];
        assert_eq!(dates(&store.get_by_month("2024-A")), expected);
        assert_eq!(dates(&store.get_by_month("2024-a")), expected);
    }

    #[test]
    fn delete_old_records_is_strictly_before() {
        let mut store = InMemoryUsageStore::new();
        store.insert_or_update(entity("2024-01-01", 1));
        store.insert_or_update(entity("2024-01-02", 2));
        store.delete_old_records("2024-01-02");
        assert_eq!(dates(&store.get_all()), ["2024-01-02"]);
    }

    #[test]
    fn get_all_descending_and_database_constants() {
        let mut store = InMemoryUsageStore::new();
        store.insert_or_update(entity("2024-01-02", 2));
        store.insert_or_update(entity("2024-01-01", 1));
        assert_eq!(dates(&store.get_all()), ["2024-01-02", "2024-01-01"]);
        assert_eq!(DATABASE_NAME, "net_speed_indicator.db");
        assert_eq!(DATABASE_VERSION, 1);
        assert!(!store.is_empty());
    }

    #[test]
    fn like_many_percents_against_long_non_match_terminates() {
        let mut store = InMemoryUsageStore::new();
        store.insert_or_update(entity("2024-01-15", 1));
        // Adversarial pattern that is exponential for a naive
        // recursive matcher; the iterative match answers directly.
        assert!(store.get_by_month("%_%_%_%_%_z").is_empty());
        assert_eq!(dates(&store.get_by_month("2024-%-15")), ["2024-01-15"]);
    }
}
