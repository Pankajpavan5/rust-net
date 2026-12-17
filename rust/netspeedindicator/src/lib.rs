//! Host-testable port of NetSpeedIndicator's portable logic.
//!
//! Compose UI, Android framework calls, Room/Hilt wiring stay in Kotlin.
//! Android APIs sit behind seam traits: [`Clock`], traffic source,
//! system-usage source, preference store, usage store, permission probe.
//! See `PORTING.md` for the per-file mapping of the original 69 `.kt` files.

pub mod boot;
pub mod clock;
pub mod date;
pub mod format;
pub mod history_model;
pub mod home_model;
pub mod mapper;
pub mod models;
pub mod notification_text;
pub mod preferences;
pub mod repositories;
pub mod session;
pub mod settings_model;
pub mod speed_source;
pub mod traffic_state;
pub mod usage_store;
pub mod usecases;

pub use boot::should_start_service_on_boot;
pub use clock::{Clock, FixedClock, SystemClock};
pub use format::FormatUtils;
pub use models::{SpeedInfo, UsageEntity, UsageInfo};
