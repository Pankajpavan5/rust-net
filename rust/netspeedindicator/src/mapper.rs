//! Entity/domain conversion (`data/mapper/UsageMapper.kt`).
//!
//! Deliberate difference: `to_entity` takes `now_millis` from the
//! clock seam instead of calling `System.currentTimeMillis()`.

use crate::models::{UsageEntity, UsageInfo};

/// Converts a stored row to the domain model (drops `last_updated`).
#[must_use]
pub fn to_domain(entity: &UsageEntity) -> UsageInfo {
    UsageInfo {
        date: entity.date.clone(),
        wifi_rx_bytes: entity.wifi_rx_bytes,
        wifi_tx_bytes: entity.wifi_tx_bytes,
        mobile_rx_bytes: entity.mobile_rx_bytes,
        mobile_tx_bytes: entity.mobile_tx_bytes,
    }
}

/// Converts a domain model to a stored row stamped with `now_millis`.
#[must_use]
pub fn to_entity(usage: &UsageInfo, now_millis: i64) -> UsageEntity {
    UsageEntity {
        date: usage.date.clone(),
        wifi_rx_bytes: usage.wifi_rx_bytes,
        wifi_tx_bytes: usage.wifi_tx_bytes,
        mobile_rx_bytes: usage.mobile_rx_bytes,
        mobile_tx_bytes: usage.mobile_tx_bytes,
        last_updated: now_millis,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn to_domain_maps_entity_to_domain_model_correctly() {
        let entity = UsageEntity {
            date: "2024-01-15".to_owned(),
            wifi_rx_bytes: 1000,
            wifi_tx_bytes: 500,
            mobile_rx_bytes: 2000,
            mobile_tx_bytes: 750,
            last_updated: 1_234_567_890,
        };
        let domain = to_domain(&entity);
        assert_eq!(domain.date, "2024-01-15");
        assert_eq!(domain.wifi_rx_bytes, 1000);
        assert_eq!(domain.wifi_tx_bytes, 500);
        assert_eq!(domain.mobile_rx_bytes, 2000);
        assert_eq!(domain.mobile_tx_bytes, 750);
    }

    #[test]
    fn to_entity_maps_domain_model_to_entity_correctly() {
        let domain = UsageInfo {
            date: "2024-01-15".to_owned(),
            wifi_rx_bytes: 1000,
            wifi_tx_bytes: 500,
            mobile_rx_bytes: 2000,
            mobile_tx_bytes: 750,
        };
        let entity = to_entity(&domain, 42);
        assert_eq!(entity.date, "2024-01-15");
        assert_eq!(entity.wifi_rx_bytes, 1000);
        assert_eq!(entity.wifi_tx_bytes, 500);
        assert_eq!(entity.mobile_rx_bytes, 2000);
        assert_eq!(entity.mobile_tx_bytes, 750);
        // Original asserted lastUpdated > 0 (wall clock); here the injected
        // value is asserted verbatim, so the check is not vacuous.
        assert_eq!(entity.last_updated, 42);
    }

    #[test]
    fn to_domain_preserves_zero_values() {
        let entity = UsageEntity {
            date: "2024-01-15".to_owned(),
            ..UsageEntity::default()
        };
        let domain = to_domain(&entity);
        assert_eq!(domain.wifi_rx_bytes, 0);
        assert_eq!(domain.wifi_tx_bytes, 0);
        assert_eq!(domain.mobile_rx_bytes, 0);
        assert_eq!(domain.mobile_tx_bytes, 0);
    }

    #[test]
    fn to_entity_sets_last_updated_to_current_time() {
        // Adaptation: the wall clock is the injected now_millis seam, so
        // the value is exactly the injected instant, not a range check.
        let domain = UsageInfo {
            date: "2024-01-15".to_owned(),
            ..UsageInfo::default()
        };
        assert_eq!(to_entity(&domain, 777).last_updated, 777);
    }

    #[test]
    fn round_trip_conversion_preserves_data() {
        let original = UsageInfo {
            date: "2024-01-15".to_owned(),
            wifi_rx_bytes: 12345,
            wifi_tx_bytes: 67890,
            mobile_rx_bytes: 11111,
            mobile_tx_bytes: 22222,
        };
        let restored = to_domain(&to_entity(&original, 99));
        assert_eq!(original, restored);
    }
}
