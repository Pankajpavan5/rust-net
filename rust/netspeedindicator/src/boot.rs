//! Boot auto-start decision (`core/receiver/BootCompletedReceiver.kt`).
//!
//! The `BroadcastReceiver` and foreground-service start stay in
//! Kotlin; only the action predicate is ported.

/// `Intent.ACTION_BOOT_COMPLETED`.
pub const ACTION_BOOT_COMPLETED: &str = "android.intent.action.BOOT_COMPLETED";
/// Quick-boot power-on action (HTC-style extra used by the original).
pub const ACTION_QUICKBOOT_POWERON: &str = "android.intent.action.QUICKBOOT_POWERON";

/// Whether receiving `action` should start the monitoring service:
/// exactly the two boot actions, nothing else (including `None`).
#[must_use]
pub fn should_start_service_on_boot(action: Option<&str>) -> bool {
    matches!(
        action,
        Some(ACTION_BOOT_COMPLETED) | Some(ACTION_QUICKBOOT_POWERON)
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn starts_service_on_boot_completed() {
        assert!(should_start_service_on_boot(Some(ACTION_BOOT_COMPLETED)));
        assert_eq!(
            ACTION_BOOT_COMPLETED,
            "android.intent.action.BOOT_COMPLETED"
        );
    }

    #[test]
    fn starts_service_on_quickboot_poweron() {
        assert!(should_start_service_on_boot(Some(
            "android.intent.action.QUICKBOOT_POWERON"
        )));
    }

    #[test]
    fn does_not_start_service_on_unrelated_action() {
        assert!(!should_start_service_on_boot(Some(
            "android.intent.action.VIEW"
        )));
        assert!(!should_start_service_on_boot(None));
        assert!(!should_start_service_on_boot(Some("")));
        // Case-sensitive, like Kotlin == on strings.
        assert!(!should_start_service_on_boot(Some(
            "ANDROID.INTENT.ACTION.BOOT_COMPLETED"
        )));
    }
}
