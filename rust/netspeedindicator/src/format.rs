//! Byte/speed/duration formatting (`core/util/FormatUtils.kt`).
//!
//! Preserved quirks:
//! - Kotlin/Java `String.format %f` rounds HALF_UP (half away from
//!   zero); Rust's `{:.0}` rounds ties to even. Formatting here
//!   rounds half away from zero first, then renders, so ties such as
//!   2.5 KB match Java (`3 KB`), not Rust (`2`).
//! - Group selection uses the same floating-point `ln`/`log10` ratios
//!   and truncation as the original, including its exact-power edges.
//! - `format_bytes_value`/`format_speed_value` do not cap the group.
//! - `format_bytes_unit` stops at TB (no PB) while `format_bytes`
//!   caps at PB: a preserved inconsistency.

/// Appends `value` formatted with `decimals` digits (half away from
/// zero) to `out` (IMP-008: no intermediate `String` allocation).
fn format_half_up_into(out: &mut String, value: f64, decimals: u32) {
    use std::fmt::Write as _;
    let scale = 10f64.powi(i32::try_from(decimals).unwrap_or(0));
    let scaled = (value * scale).round();
    let negative = scaled < 0.0 || (scaled == 0.0 && value.is_sign_negative());
    let magnitude = scaled.abs() as u128;
    let scale_int = 10u128.pow(decimals);
    let int_part = magnitude / scale_int;
    let frac_part = magnitude % scale_int;
    let sign = if negative {
        // Java prints "-0" for a small negative value rounded to 0 too.
        "-"
    } else {
        ""
    };
    if decimals == 0 {
        let _ = write!(out, "{sign}{int_part}");
    } else {
        let _ = write!(
            out,
            "{sign}{int_part}.{frac_part:0width$}",
            width = decimals as usize
        );
    }
}

/// Rounded numeric value (half away from zero), for unit-boundary promotion.
fn round_half_up_value(value: f64, decimals: u32) -> f64 {
    let scale = 10f64.powi(i32::try_from(decimals).unwrap_or(0));
    (value * scale).round() / scale
}

/// Formats `value` with `decimals` digits, rounding half away from zero.
fn format_half_up(value: f64, decimals: u32) -> String {
    let mut out = String::new();
    format_half_up_into(&mut out, value, decimals);
    out
}

/// Byte and speed formatters. Stateless functions, as in the original object.
#[derive(Debug, Default)]
pub struct FormatUtils;

const BYTE_UNITS: [&str; 6] = ["B", "KB", "MB", "GB", "TB", "PB"];
const SPEED_UNITS: [&str; 5] = ["B/s", "KB/s", "MB/s", "GB/s", "TB/s"];

/// Group index from the original floating-point ratio. One source for the
/// group math so value-only and unit-only paths need only the half they use
/// (T03-IMP-001). Callers must handle < 1024 and negative input themselves.
fn speed_group(bytes_per_second: i64) -> i32 {
    ((bytes_per_second as f64).log10() / 1024f64.log10()) as i32
}

/// Value and group after rounding, promoting one group when the displayed
/// value would read `1024.0` (T03-BUG-019). Group is uncapped: the unit
/// caller caps it, matching the preserved value/unit asymmetry.
fn speed_value_group(bytes_per_second: i64) -> (f64, i32) {
    let group = speed_group(bytes_per_second);
    let value = bytes_per_second as f64 / 1024f64.powi(group);
    if round_half_up_value(value, 1) >= 1024.0 {
        (value / 1024.0, group + 1)
    } else {
        (value, group)
    }
}

impl FormatUtils {
    /// Formats bytes human-readably, e.g. `"1.52 GB"`, `"250.1 MB"`, `"10 KB"`.
    /// Non-positive input is `"0 B"`.
    #[must_use]
    pub fn format_bytes(bytes: i64) -> String {
        if bytes <= 0 {
            return "0 B".to_owned();
        }
        let digit_groups = ((bytes as f64).ln() / 1024f64.ln()) as i32;
        let mut digit_groups = digit_groups.min(i32::try_from(BYTE_UNITS.len() - 1).unwrap_or(0));
        let mut value = bytes as f64 / 1024f64.powi(digit_groups);
        let mut decimals = match digit_groups {
            0 | 1 => 0,
            2 => 1,
            _ => 2,
        };
        // T03-BUG-019: rounding must not print "1024 KB".
        if digit_groups < i32::try_from(BYTE_UNITS.len() - 1).unwrap_or(0)
            && round_half_up_value(value, decimals) >= 1024.0
        {
            digit_groups += 1;
            value /= 1024.0;
            decimals = match digit_groups {
                0 | 1 => 0,
                2 => 1,
                _ => 2,
            };
        }
        let unit = BYTE_UNITS[usize::try_from(digit_groups).unwrap_or(0)];
        let mut out = String::new();
        format_half_up_into(&mut out, value, decimals);
        out.push(' ');
        out.push_str(unit);
        out
    }

    /// Formats bytes/second, e.g. `"2.1 MB/s"`. Negative input is `"0 B/s"`.
    #[must_use]
    pub fn format_speed(bytes_per_second: i64) -> String {
        if bytes_per_second < 0 {
            return "0 B/s".to_owned();
        }
        if bytes_per_second < 1024 {
            return format!("{bytes_per_second} B/s");
        }
        let (value, digit_groups) = speed_value_group(bytes_per_second);
        let unit_groups = digit_groups.min(i32::try_from(SPEED_UNITS.len() - 1).unwrap_or(0));
        let unit = SPEED_UNITS[usize::try_from(unit_groups).unwrap_or(0)];
        let mut out = String::new();
        format_half_up_into(&mut out, value, 1);
        out.push(' ');
        out.push_str(unit);
        out
    }

    /// Compact status-bar format: `(value, unit)` e.g. `("50", "KB/s")`.
    ///
    /// No negative/zero guard in the original: values below the MB
    /// threshold (including negatives) go through the KB branch.
    #[must_use]
    pub fn format_speed_compact(bytes_per_second: i64) -> (String, String) {
        let bps = bytes_per_second as f64;
        let (value, unit) = if bps >= 1024.0 * 1024.0 * 1024.0 * 0.9995 {
            (bps / (1024.0 * 1024.0 * 1024.0), "GB")
        } else if bps >= 1024.0 * 1024.0 * 0.9995 {
            (bps / (1024.0 * 1024.0), "MB")
        } else {
            (bps / 1024.0, "KB")
        };
        let formatted = if unit == "KB" || value >= 99.95 {
            format_half_up(value, 0)
        } else {
            format_half_up(value, 1)
        };
        (formatted, format!("{unit}/s"))
    }

    /// `(value, unit)` parts of [`FormatUtils::format_speed`], computing
    /// the `log10` group once (IMP-008). Value group is uncapped and
    /// unit group capped at TB/s, exactly as the separate
    /// `format_speed_value`/`format_speed_unit` pair behaved.
    #[must_use]
    pub fn format_speed_parts(bytes_per_second: i64) -> (String, String) {
        if bytes_per_second < 0 {
            return ("0".to_owned(), "B/s".to_owned());
        }
        if bytes_per_second < 1024 {
            return (bytes_per_second.to_string(), "B/s".to_owned());
        }
        let (value, digit_groups) = speed_value_group(bytes_per_second);
        let unit_groups = digit_groups.min(i32::try_from(SPEED_UNITS.len() - 1).unwrap_or(0));
        (
            format_half_up(value, 1),
            SPEED_UNITS[usize::try_from(unit_groups).unwrap_or(0)].to_owned(),
        )
    }

    /// Numeric part of [`FormatUtils::format_speed`] (group uncapped).
    #[must_use]
    pub fn format_speed_value(bytes_per_second: i64) -> String {
        if bytes_per_second < 0 {
            return "0".to_owned();
        }
        if bytes_per_second < 1024 {
            return bytes_per_second.to_string();
        }
        let (value, _) = speed_value_group(bytes_per_second);
        format_half_up(value, 1)
    }

    /// Unit part of [`FormatUtils::format_speed`] (group capped at TB/s).
    #[must_use]
    pub fn format_speed_unit(bytes_per_second: i64) -> String {
        if bytes_per_second < 1024 {
            return SPEED_UNITS[0].to_owned();
        }
        let (_, group) = speed_value_group(bytes_per_second);
        let group = group.min(i32::try_from(SPEED_UNITS.len() - 1).unwrap_or(0));
        SPEED_UNITS[usize::try_from(group).unwrap_or(0)].to_owned()
    }

    /// Numeric part of [`FormatUtils::format_bytes`] (group uncapped).
    #[must_use]
    pub fn format_bytes_value(bytes: i64) -> String {
        if bytes <= 0 {
            return "0".to_owned();
        }
        if bytes < 1024 {
            return bytes.to_string();
        }
        let mut digit_groups = ((bytes as f64).log10() / 1024f64.log10()) as i32;
        let mut value = bytes as f64 / 1024f64.powi(digit_groups);
        let mut decimals = match digit_groups {
            1 => 0,
            2 => 1,
            _ => 2,
        };
        // T03-BUG-019: promote instead of printing "1024".
        if digit_groups < i32::try_from(BYTE_UNITS.len() - 1).unwrap_or(0)
            && round_half_up_value(value, decimals) >= 1024.0
        {
            digit_groups += 1;
            value /= 1024.0;
            decimals = match digit_groups {
                1 => 0,
                2 => 1,
                _ => 2,
            };
        }
        format_half_up(value, decimals)
    }

    /// Unit part of [`FormatUtils::format_bytes`], by repeated division.
    /// Stops at TB: there is no PB in this unit list (preserved quirk).
    #[must_use]
    pub fn format_bytes_unit(bytes: i64) -> String {
        if bytes <= 0 {
            return "B".to_owned();
        }
        let units = ["B", "KB", "MB", "GB", "TB"];
        let mut value = bytes as f64;
        let mut index = 0usize;
        while value >= 1024.0 && index < units.len() - 1 {
            value /= 1024.0;
            index += 1;
        }
        // T03-BUG-019: match the rounded value shown by format_bytes.
        if index < units.len() - 1 {
            let decimals = match index {
                0 | 1 => 0,
                2 => 1,
                _ => 2,
            };
            if round_half_up_value(value, decimals) >= 1024.0 {
                index += 1;
            }
        }
        units[index].to_owned()
    }

    /// Formats a duration in seconds as `HH:MM:SS`.
    ///
    /// Truncating division/remainder, as in Kotlin: negative input
    /// yields negative fields (e.g. `-65` → `"00:-1:-5"`).
    #[must_use]
    pub fn format_duration(seconds: i64) -> String {
        let h = seconds / 3600;
        let m = (seconds % 3600) / 60;
        let s = seconds % 60;
        format!("{h:02}:{m:02}:{s:02}")
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    // Ported 1:1 from FormatUtilsTest (names below map to the originals).

    #[test]
    fn format_bytes_handles_zero_and_negative_as_zero_bytes() {
        assert_eq!(FormatUtils::format_bytes(0), "0 B");
        assert_eq!(FormatUtils::format_bytes(-100), "0 B");
    }

    #[test]
    fn format_bytes_formats_each_unit_group_with_expected_precision() {
        assert_eq!(FormatUtils::format_bytes(512), "512 B");
        assert_eq!(FormatUtils::format_bytes(1024), "1 KB");
        assert_eq!(FormatUtils::format_bytes(10240), "10 KB");
        assert_eq!(FormatUtils::format_bytes(1024 * 1024), "1.0 MB");
        assert_eq!(FormatUtils::format_bytes(1024 * 1024 * 1024), "1.00 GB");
    }

    #[test]
    fn format_speed_handles_zero_and_negative_as_zero_speed() {
        assert_eq!(FormatUtils::format_speed(0), "0 B/s");
        assert_eq!(FormatUtils::format_speed(-1), "0 B/s");
    }

    #[test]
    fn format_speed_formats_below_and_above_1024() {
        assert_eq!(FormatUtils::format_speed(500), "500 B/s");
        assert_eq!(FormatUtils::format_speed(1536), "1.5 KB/s");
        assert_eq!(FormatUtils::format_speed(1024 * 1024), "1.0 MB/s");
    }

    #[test]
    fn format_speed_compact_switches_units_at_documented_thresholds() {
        assert_eq!(
            FormatUtils::format_speed_compact(50 * 1024),
            ("50".to_owned(), "KB/s".to_owned())
        );
        assert_eq!(
            FormatUtils::format_speed_compact((1.2 * 1024.0 * 1024.0) as i64),
            ("1.2".to_owned(), "MB/s".to_owned())
        );
        assert_eq!(
            FormatUtils::format_speed_compact(2 * 1024 * 1024 * 1024),
            ("2.0".to_owned(), "GB/s".to_owned())
        );
    }

    #[test]
    fn format_speed_value_and_unit_split_same_value() {
        assert_eq!(FormatUtils::format_speed_value(1536), "1.5");
        assert_eq!(FormatUtils::format_speed_unit(1536), "KB/s");
        assert_eq!(FormatUtils::format_speed_value(-5), "0");
        assert_eq!(FormatUtils::format_speed_unit(-5), "B/s");
    }

    #[test]
    fn format_bytes_value_and_unit_split_same_value() {
        assert_eq!(FormatUtils::format_bytes_value(0), "0");
        assert_eq!(FormatUtils::format_bytes_unit(0), "B");
        assert_eq!(FormatUtils::format_bytes_value(1024 * 1024), "1.0");
        assert_eq!(FormatUtils::format_bytes_unit(1024 * 1024), "MB");
    }

    #[test]
    fn format_duration_pads_to_hh_mm_ss() {
        assert_eq!(FormatUtils::format_duration(0), "00:00:00");
        assert_eq!(FormatUtils::format_duration(65), "00:01:05");
        assert_eq!(FormatUtils::format_duration(7200), "02:00:00");
    }

    #[test]
    fn unit_boundary_rounding_promotes_instead_of_printing_1024() {
        // T03-BUG-019: 1048575 B rounds to 1024.0 KB, which must be 1.0 MB.
        assert_eq!(FormatUtils::format_speed(1048575), "1.0 MB/s");
        assert_eq!(FormatUtils::format_speed_value(1048575), "1.0");
        assert_eq!(FormatUtils::format_speed_unit(1048575), "MB/s");
        assert_eq!(FormatUtils::format_bytes(1048575), "1.0 MB");
        assert_eq!(FormatUtils::format_bytes_value(1048575), "1.0");
        assert_eq!(FormatUtils::format_bytes_unit(1048575), "MB");
        // Control: the exact boundary already promoted.
        assert_eq!(FormatUtils::format_speed(1048576), "1.0 MB/s");
        assert_eq!(FormatUtils::format_bytes(1048576), "1.0 MB");
    }

    #[test]
    fn format_speed_handles_very_large_values() {
        assert_eq!(FormatUtils::format_speed(1024i64.pow(4)), "1.0 TB/s");
        assert_eq!(
            FormatUtils::format_speed((5.5 * 1024f64.powi(4)) as i64),
            "5.5 TB/s"
        );
    }

    #[test]
    fn format_speed_unit_handles_very_large_values() {
        assert_eq!(FormatUtils::format_speed_unit(1024i64.pow(4)), "TB/s");
        assert_eq!(FormatUtils::format_speed_unit(10 * 1024i64.pow(4)), "TB/s");
    }

    #[test]
    fn format_speed_compact_shows_gb_near_gb_threshold() {
        let near_gb = (1024.0 * 1024.0 * 1024.0 * 0.9996) as i64;
        assert_eq!(FormatUtils::format_speed_compact(near_gb).1, "GB/s");
    }

    #[test]
    fn format_speed_compact_shows_mb_just_below_gb_threshold() {
        let just_below = (1024.0 * 1024.0 * 1024.0 * 0.9994) as i64;
        assert_eq!(FormatUtils::format_speed_compact(just_below).1, "MB/s");
    }

    // Characterization (no original test): Java HALF_UP tie behavior.
    #[test]
    fn half_up_ties_round_away_from_zero_not_to_even() {
        // 2560 B = 2.5 KB exactly; Java %.0f -> "3", Rust {:.0} would give "2".
        assert_eq!(FormatUtils::format_bytes(2560), "3 KB");
        assert_eq!(FormatUtils::format_speed_compact(2560).0, "3");
    }

    #[test]
    fn format_duration_negative_seconds_keep_kotlin_remainder_semantics() {
        assert_eq!(FormatUtils::format_duration(-65), "00:-1:-5");
    }

    #[test]
    fn format_speed_parts_match_value_unit_and_reconstruct_speed() {
        for v in [-5i64, 0, 500, 1536, 1024 * 1024, 5 * 1024 * 1024] {
            let (value, unit) = FormatUtils::format_speed_parts(v);
            assert_eq!(value, FormatUtils::format_speed_value(v), "value {v}");
            assert_eq!(unit, FormatUtils::format_speed_unit(v), "unit {v}");
            assert_eq!(
                format!("{value} {unit}"),
                FormatUtils::format_speed(v),
                "reconstruct {v}"
            );
        }
    }

    #[test]
    fn format_bytes_unit_stops_at_tb_but_format_bytes_reaches_pb() {
        let pb = 1024i64.pow(5);
        assert_eq!(FormatUtils::format_bytes_unit(pb), "TB");
        assert_eq!(FormatUtils::format_bytes(pb), "1.00 PB");
    }
}
