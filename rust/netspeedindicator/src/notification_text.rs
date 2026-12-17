//! Pure notification text/icon decisions (`core/util/NotificationHelper.kt`).
//!
//! The Android `Notification`/`NotificationChannel`/bitmap drawing
//! stays in Kotlin behind this text model. Strings, spacing (three
//! spaces), defaults, and the icon text-size rule are preserved.

/// Notification channel id (`NotificationHelper.CHANNEL_ID`).
pub const CHANNEL_ID: &str = "speed_monitor_channel_v5";
/// Notification channel name (`CHANNEL_NAME`).
pub const CHANNEL_NAME: &str = "Speed Monitor";
/// Foreground-service notification id (`NOTIFICATION_ID`).
pub const NOTIFICATION_ID: i32 = 1001;
/// Channel description set in `createNotificationChannel`.
pub const CHANNEL_DESCRIPTION: &str = "Shows real-time internet speed";
/// Notification category (`NotificationCompat.CATEGORY_SERVICE`,
/// value `"service"` in `android.app.Notification`).
pub const CATEGORY_SERVICE: &str = "service";

/// Channel configuration data (Android channel creation stays Kotlin-side).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct NotificationChannelConfig {
    /// Channel id.
    pub id: &'static str,
    /// User-visible channel name.
    pub name: &'static str,
    /// Channel description.
    pub description: &'static str,
    /// Importance is `IMPORTANCE_DEFAULT` in the original.
    pub importance_default: bool,
    /// Badge hidden (`setShowBadge(false)`).
    pub show_badge: bool,
    /// Vibration disabled (`enableVibration(false)`).
    pub enable_vibration: bool,
    /// Sound disabled (`setSound(null, null)`).
    pub sound_enabled: bool,
}

impl NotificationChannelConfig {
    /// Whether vibration is enabled on the channel (false).
    pub const fn should_vibrate(&self) -> bool {
        self.enable_vibration
    }

    /// The channel the original creates.
    pub const fn new() -> Self {
        Self {
            id: CHANNEL_ID,
            name: CHANNEL_NAME,
            description: CHANNEL_DESCRIPTION,
            importance_default: true,
            show_badge: false,
            enable_vibration: false,
            sound_enabled: false,
        }
    }
}

impl Default for NotificationChannelConfig {
    fn default() -> Self {
        Self::new()
    }
}

/// Notification title/content strings for one update.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct NotificationText {
    /// Content title (`Down: … Up: …` or `Speed: …`, plus signal).
    pub title: String,
    /// Content text (`Mobile: … WiFi: …`).
    pub text: String,
    /// Ongoing flag (`setOngoing(true)`).
    pub ongoing: bool,
    /// Alert-once flag (`setOnlyAlertOnce(true)`).
    pub only_alert_once: bool,
    /// Silent flag (`setSilent(true)`).
    pub silent: bool,
    /// Priority is `PRIORITY_LOW` in the original.
    pub priority_low: bool,
    /// Notification category (`CATEGORY_SERVICE` = `"service"`).
    pub category: &'static str,
}

/// Builds notification text exactly as `buildNotification` formats it.
///
/// With an upload string the title is `Down: {download}   Up: {upload}`;
/// without one it is `Speed: {total}`. A non-empty signal appends
/// `   Signal {signal}`. Content is `Mobile: {mobile}   WiFi: {wifi}`.
#[must_use]
pub fn build_notification_text(
    download_speed: &str,
    upload_speed: Option<&str>,
    total_speed: &str,
    mobile_usage: &str,
    wifi_usage: &str,
    signal: &str,
) -> NotificationText {
    let mut title = match upload_speed {
        Some(upload) => format!("Down: {download_speed}   Up: {upload}"),
        None => format!("Speed: {total_speed}"),
    };
    if !signal.is_empty() {
        title.push_str(&format!("   Signal {signal}"));
    }
    NotificationText {
        title,
        text: format!("Mobile: {mobile_usage}   WiFi: {wifi_usage}"),
        ongoing: true,
        only_alert_once: true,
        silent: true,
        priority_low: true,
        category: CATEGORY_SERVICE,
    }
}

/// Icon value/unit with the original builder defaults: a missing
/// value becomes `"0"`, a missing unit `"KB/s"`.
#[must_use]
pub fn icon_text<'a>(
    speed_value: Option<&'a str>,
    speed_unit: Option<&'a str>,
) -> (&'a str, &'a str) {
    (speed_value.unwrap_or("0"), speed_unit.unwrap_or("KB/s"))
}

/// Status-bar icon value formatting (bugfix port): keep one decimal
/// below 10 (`"4.2"`), drop the fraction at 10 and above with HALF_UP
/// rounding (`"47.5"` -> `"48"`) so 4+ character values fit the icon.
/// Non-numeric or non-finite text passes through unchanged.
#[must_use]
pub fn format_status_bar_value(value: &str) -> String {
    let parsed: f64 = match value.parse::<f64>() {
        Ok(parsed) if parsed.is_finite() && parsed.abs() >= 10.0 => parsed,
        _ => return value.to_owned(),
    };
    format!("{:.0}", parsed.round())
}

/// Status-icon bitmap edge length in pixels (`size = 96`).
pub const STATUS_ICON_SIZE: f32 = 96.0;
/// Vertical spacing between value and unit in the icon (`spacing = 4f`).
pub const STATUS_ICON_SPACING: f32 = 4.0;
/// Unit text size in the status icon (`unitTextSize = 42f`).
pub const STATUS_ICON_UNIT_TEXT_SIZE: f32 = 42.0;

/// Value text size rule from `createStatusIcon`: 62 when the value has
/// at least 3 chars and no decimal point, else 72.
#[must_use]
pub fn status_icon_value_text_size(value: &str) -> f32 {
    if value.chars().count() >= 3 && !value.contains('.') {
        62.0
    } else {
        72.0
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn channel_config_matches_original_channel() {
        let channel = NotificationChannelConfig::new();
        assert_eq!(channel.id, "speed_monitor_channel_v5");
        assert_eq!(channel.name, "Speed Monitor");
        assert_eq!(channel.description, "Shows real-time internet speed");
        assert_eq!(CHANNEL_DESCRIPTION, "Shows real-time internet speed");
        assert!(channel.importance_default);
        assert!(!channel.should_vibrate());
        assert!(!channel.show_badge);
        assert!(!channel.sound_enabled);
    }

    #[test]
    fn notification_category_is_service() {
        assert_eq!(CATEGORY_SERVICE, "service");
        let text = build_notification_text("1.5 MB/s", None, "2.0 MB/s", "100 MB", "1.5 GB", "");
        assert_eq!(text.category, "service");
        assert_eq!(text.category, CATEGORY_SERVICE);
    }

    #[test]
    fn build_notification_text_with_upload_shows_down_and_up() {
        let text = build_notification_text(
            "1.5 MB/s",
            Some("512 KB/s"),
            "2.0 MB/s",
            "100 MB",
            "1.5 GB",
            "85%",
        );
        assert_eq!(text.title, "Down: 1.5 MB/s   Up: 512 KB/s   Signal 85%");
        assert_eq!(text.text, "Mobile: 100 MB   WiFi: 1.5 GB");
        assert!(text.ongoing);
        assert!(text.only_alert_once);
    }

    #[test]
    fn build_notification_text_without_upload_shows_total_speed() {
        let text = build_notification_text("1.5 MB/s", None, "2.0 MB/s", "100 MB", "1.5 GB", "85%");
        assert_eq!(text.title, "Speed: 2.0 MB/s   Signal 85%");
    }

    #[test]
    fn build_notification_text_with_empty_signal_omits_signal() {
        let text = build_notification_text("1.5 MB/s", None, "2.0 MB/s", "100 MB", "1.5 GB", "");
        assert_eq!(text.title, "Speed: 2.0 MB/s");
        assert!(!text.title.contains("Signal"));
    }

    #[test]
    fn notification_has_low_priority_and_constants() {
        let text = build_notification_text("1.5 MB/s", None, "2.0 MB/s", "100 MB", "1.5 GB", "");
        assert!(text.priority_low);
        assert!(text.silent);
        assert_eq!(NOTIFICATION_ID, 1001);
        assert_eq!(CHANNEL_ID, "speed_monitor_channel_v5");
        assert_eq!(CHANNEL_NAME, "Speed Monitor");
    }

    #[test]
    fn icon_text_defaults_match_builder() {
        assert_eq!(icon_text(None, None), ("0", "KB/s"));
        assert_eq!(icon_text(Some("2.0"), Some("MB/s")), ("2.0", "MB/s"));
        assert_eq!(icon_text(Some(""), Some("")), ("", ""));
    }

    #[test]
    fn status_bar_value_keeps_decimal_below_10() {
        assert_eq!(format_status_bar_value("4.2"), "4.2");
        assert_eq!(format_status_bar_value("9.9"), "9.9");
        assert_eq!(format_status_bar_value("0.0"), "0.0");
        assert_eq!(format_status_bar_value("0"), "0");
    }

    #[test]
    fn status_bar_value_drops_decimal_at_10_and_above() {
        assert_eq!(format_status_bar_value("10.0"), "10");
        assert_eq!(format_status_bar_value("47.4"), "47");
        assert_eq!(format_status_bar_value("47.5"), "48");
        assert_eq!(format_status_bar_value("128.9"), "129");
        assert_eq!(format_status_bar_value("-47.5"), "-48");
        assert_eq!(format_status_bar_value("1e3"), "1000");
        // Beyond i64 range: formatting the rounded f64 must not saturate to i64::MAX.
        assert_eq!(
            format_status_bar_value("100000000000000000000"),
            "100000000000000000000"
        );
    }

    #[test]
    fn status_bar_value_passes_non_numeric_through() {
        assert_eq!(format_status_bar_value("abc"), "abc");
        assert_eq!(format_status_bar_value(""), "");
    }

    #[test]
    fn status_icon_value_text_size_rule() {
        assert_eq!(status_icon_value_text_size("100"), 62.0);
        assert_eq!(status_icon_value_text_size("99"), 72.0);
        assert_eq!(status_icon_value_text_size("1.5"), 72.0);
        assert_eq!(status_icon_value_text_size("123.4"), 72.0);
        assert_eq!(STATUS_ICON_UNIT_TEXT_SIZE, 42.0);
    }
}
