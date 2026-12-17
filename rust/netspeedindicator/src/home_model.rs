//! Home screen state logic (`HomeUiState`, `HomeUiEvent`, `HomeViewModel`).
//!
//! The Combine/StateFlow wiring and the 1-second ticker loop stay
//! Kotlin/Android-side. Ported: the state record, the event set, the
//! dialog/finish transitions (with the service-stop returned as an
//! effect for the platform to perform), mirroring of
//! [`TrafficStateManager`], and the session-duration derivation.

use crate::models::{SpeedInfo, UsageInfo};
use crate::traffic_state::TrafficStateManager;

/// Home UI snapshot.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct HomeUiState {
    /// Whether monitoring is running.
    pub is_service_running: bool,
    /// Latest speed.
    pub current_speed: SpeedInfo,
    /// Today's usage.
    pub today_usage: UsageInfo,
    /// Peak total speed since monitoring started.
    pub peak_speed: i64,
    /// Seconds since monitoring started (0 when not started).
    pub session_duration_seconds: i64,
    /// Stop-confirmation dialog visible.
    pub show_stop_dialog: bool,
    /// The activity should finish itself.
    pub should_finish_activity: bool,
}

/// Home UI events (mirrors the sealed interface).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum HomeUiEvent {
    /// Stop button tapped.
    OnStopClick,
    /// Dialog dismissed.
    OnDismissDialog,
    /// Stop confirmed in the dialog.
    OnConfirmStop,
    /// Activity finished (flag consumed).
    OnActivityFinished,
}

/// Effects the platform (Android) must perform for the model.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum HomeEffect {
    /// Stop the foreground service (`context.stopService`).
    StopService,
}

/// Which of upload/download is the larger share of total usage
/// (HomeScreen gauge title, `R.string.upload`/`R.string.download`).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum DominantUsageKind {
    /// Upload share (wins ties: the Kotlin `>=` comparison).
    Upload,
    /// Download share.
    Download,
}

impl DominantUsageKind {
    /// Gauge label (`R.string.upload`/`R.string.download`).
    #[must_use]
    pub const fn label(self) -> &'static str {
        match self {
            Self::Upload => "Upload",
            Self::Download => "Download",
        }
    }
}

/// The gauge's dominant share: kind plus its percentage.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct DominantUsage {
    /// Upload or download.
    pub kind: DominantUsageKind,
    /// That share's percentage of total bytes.
    pub percentage: f32,
}

/// Upload/download percentages of `usage`'s total bytes, as in
/// HomeScreen's total-usage card: each is `share / total * 100`,
/// or 0 when total is not positive.
#[must_use]
pub fn upload_download_percentages(usage: &UsageInfo) -> (f32, f32) {
    let total = usage.total_bytes();
    if total > 0 {
        let total = total as f32;
        (
            usage.total_upload_bytes() as f32 / total * 100.0,
            usage.total_download_bytes() as f32 / total * 100.0,
        )
    } else {
        (0.0, 0.0)
    }
}

/// Larger of the upload/download percentages; ties resolve to
/// upload (Kotlin `uploadPercentage >= downloadPercentage`).
#[must_use]
pub fn dominant_usage(usage: &UsageInfo) -> DominantUsage {
    let (upload, download) = upload_download_percentages(usage);
    if upload >= download {
        DominantUsage {
            kind: DominantUsageKind::Upload,
            percentage: upload,
        }
    } else {
        DominantUsage {
            kind: DominantUsageKind::Download,
            percentage: download,
        }
    }
}

/// Gauge percentage text (`"${maxPercentage.toInt()}%"`): Kotlin
/// `Float.toInt()` truncates toward zero (and saturates), as does
/// Rust's `as i32` cast.
#[must_use]
pub fn format_max_percentage_label(max_percentage: f32) -> String {
    format!("{}%", max_percentage as i32)
}

/// Session duration in seconds: 0 when monitoring never started
/// (start stamp 0), else `(now - start) / 1000` truncating toward
/// zero, exactly as the ViewModel ticker computes it. The
/// subtraction wraps like Kotlin `Long` instead of panicking.
#[must_use]
pub const fn session_duration_seconds(start_elapsed_ms: i64, now_elapsed_ms: i64) -> i64 {
    if start_elapsed_ms == 0 {
        0
    } else {
        now_elapsed_ms.wrapping_sub(start_elapsed_ms) / 1000
    }
}

/// Pure HomeViewModel state machine (dialog/finish flags).
#[derive(Debug, Default, Clone, PartialEq, Eq)]
pub struct HomeModel {
    show_stop_dialog: bool,
    should_finish_activity: bool,
}

impl HomeModel {
    /// Creates a model with dialog hidden and no finish pending.
    #[must_use]
    pub fn new() -> Self {
        Self::default()
    }

    /// Whether the stop dialog is showing.
    #[must_use]
    pub const fn show_stop_dialog(&self) -> bool {
        self.show_stop_dialog
    }

    /// Whether an activity finish is pending.
    #[must_use]
    pub const fn should_finish_activity(&self) -> bool {
        self.should_finish_activity
    }

    /// Applies an event; returns the platform effect for `OnConfirmStop`.
    pub fn on_event(&mut self, event: HomeUiEvent) -> Option<HomeEffect> {
        match event {
            HomeUiEvent::OnStopClick => {
                self.show_stop_dialog = true;
                None
            }
            HomeUiEvent::OnDismissDialog => {
                self.show_stop_dialog = false;
                None
            }
            HomeUiEvent::OnConfirmStop => {
                self.show_stop_dialog = false;
                self.should_finish_activity = true;
                Some(HomeEffect::StopService)
            }
            HomeUiEvent::OnActivityFinished => {
                self.should_finish_activity = false;
                None
            }
        }
    }

    /// Combines this model's flags with the shared traffic state and
    /// the current elapsed-realtime reading into a UI snapshot.
    #[must_use]
    pub fn ui_state(&self, traffic: &TrafficStateManager, now_elapsed_ms: i64) -> HomeUiState {
        HomeUiState {
            is_service_running: traffic.is_service_running(),
            current_speed: *traffic.speed(),
            today_usage: traffic.daily_usage().clone(),
            peak_speed: traffic.peak_speed_bytes_per_second(),
            session_duration_seconds: session_duration_seconds(
                traffic.monitoring_start_elapsed_realtime(),
                now_elapsed_ms,
            ),
            show_stop_dialog: self.show_stop_dialog,
            should_finish_activity: self.should_finish_activity,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::clock::FixedClock;

    fn traffic() -> TrafficStateManager {
        TrafficStateManager::new(Box::new(FixedClock::new(10_000, 0, "2024-01-01")))
    }

    #[test]
    fn initial_state_is_not_running_with_no_dialog_shown() {
        let model = HomeModel::new();
        let state = model.ui_state(&traffic(), 10_000);
        assert!(!state.is_service_running);
        assert!(!state.show_stop_dialog);
        assert!(!state.should_finish_activity);
    }

    #[test]
    fn on_stop_click_shows_dialog_and_dismiss_hides_it() {
        let mut model = HomeModel::new();
        assert_eq!(model.on_event(HomeUiEvent::OnStopClick), None);
        assert!(model.show_stop_dialog());
        assert_eq!(model.on_event(HomeUiEvent::OnDismissDialog), None);
        assert!(!model.show_stop_dialog());
    }

    #[test]
    fn on_confirm_stop_hides_dialog_and_requests_activity_finish() {
        let mut model = HomeModel::new();
        model.on_event(HomeUiEvent::OnStopClick);
        let effect = model.on_event(HomeUiEvent::OnConfirmStop);
        assert_eq!(effect, Some(HomeEffect::StopService));
        assert!(!model.show_stop_dialog());
        assert!(model.should_finish_activity());
    }

    #[test]
    fn on_activity_finished_clears_finish_flag() {
        let mut model = HomeModel::new();
        model.on_event(HomeUiEvent::OnConfirmStop);
        assert!(model.should_finish_activity());
        model.on_event(HomeUiEvent::OnActivityFinished);
        assert!(!model.should_finish_activity());
    }

    #[test]
    fn service_running_and_peak_speed_mirror_traffic_state_manager() {
        let mut manager = traffic();
        let model = HomeModel::new();
        manager.set_service_running(true);
        manager.update_speed(SpeedInfo {
            download_bytes_per_second: 500,
            upload_bytes_per_second: 100,
            total_bytes_per_second: 600,
            timestamp: 0,
        });
        manager.update_speed(SpeedInfo {
            download_bytes_per_second: 200,
            upload_bytes_per_second: 50,
            total_bytes_per_second: 250,
            timestamp: 0,
        });
        let state = model.ui_state(&manager, 10_000);
        assert!(state.is_service_running);
        assert_eq!(state.peak_speed, 600);
        assert_eq!(state.current_speed.total_bytes_per_second, 250);
    }

    #[test]
    fn session_duration_derivation() {
        assert_eq!(session_duration_seconds(0, 99_999), 0);
        assert_eq!(session_duration_seconds(10_000, 10_000), 0);
        assert_eq!(session_duration_seconds(10_000, 71_500), 61);
        // Truncation toward zero for a clock behind the start stamp.
        assert_eq!(session_duration_seconds(10_000, 9_500), 0);
        // Kotlin Long wrap: i64::MIN - 1 wraps to i64::MAX (no panic).
        assert_eq!(
            session_duration_seconds(1, i64::MIN),
            i64::MAX / 1000,
            "start>now overflow wraps like Kotlin"
        );
    }

    fn usage(download: i64, upload: i64) -> UsageInfo {
        UsageInfo {
            date: "2024-03-15".to_owned(),
            wifi_rx_bytes: download,
            wifi_tx_bytes: upload,
            ..UsageInfo::default()
        }
    }

    #[test]
    fn upload_download_percentages_and_dominant_share() {
        // 75% download / 25% upload.
        assert_eq!(upload_download_percentages(&usage(75, 25)), (25.0, 75.0));
        let dominant = dominant_usage(&usage(75, 25));
        assert_eq!(dominant.kind, DominantUsageKind::Download);
        assert_eq!(dominant.kind.label(), "Download");
        assert_eq!(dominant.percentage, 75.0);
        assert_eq!(format_max_percentage_label(dominant.percentage), "75%");

        // Upload-majority.
        let dominant = dominant_usage(&usage(25, 75));
        assert_eq!(dominant.kind, DominantUsageKind::Upload);
        assert_eq!(dominant.percentage, 75.0);
    }

    #[test]
    fn dominant_usage_tie_resolves_to_upload_and_zero_total_is_zero() {
        // Tie: Kotlin `>=` picks upload.
        let dominant = dominant_usage(&usage(50, 50));
        assert_eq!(dominant.kind, DominantUsageKind::Upload);
        assert_eq!(dominant.percentage, 50.0);
        // Zero total: both percentages 0, upload shown at "0%".
        assert_eq!(upload_download_percentages(&usage(0, 0)), (0.0, 0.0));
        let dominant = dominant_usage(&usage(0, 0));
        assert_eq!(dominant.kind, DominantUsageKind::Upload);
        assert_eq!(format_max_percentage_label(dominant.percentage), "0%");
        // Negative total also yields 0 percentages (guard is `total > 0`).
        assert_eq!(upload_download_percentages(&usage(-5, -5)), (0.0, 0.0));
    }

    #[test]
    fn format_max_percentage_label_truncates_like_kotlin_to_int() {
        assert_eq!(format_max_percentage_label(75.9), "75%");
        assert_eq!(format_max_percentage_label(33.333), "33%");
        assert_eq!(format_max_percentage_label(-12.9), "-12%");
        // Non-integer share through the full path: 1 of 3 bytes up.
        let dominant = dominant_usage(&usage(2, 1));
        assert_eq!(format_max_percentage_label(dominant.percentage), "66%");
    }
}
