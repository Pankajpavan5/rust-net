package com.englesoft.netspeedindicator.domain.model

import androidx.compose.runtime.Immutable

// IMP-015: the unused `timestamp` field (changed on every emit,
// dirtying Compose state forever) is removed. Speeds are samples on
// a 1 Hz cadence; callers that need a time read the clock directly.
@Immutable
data class SpeedInfo(
    val downloadBytesPerSecond: Long = 0L,
    val uploadBytesPerSecond: Long = 0L,
    val totalBytesPerSecond: Long = 0L,
    // T03-BUG-003: period this rate was measured over. Accumulators must
    // multiply by it; a rate is not a byte delta. 1 s default keeps
    // display-only constructions on the legacy cadence.
    val sampleElapsedMs: Long = 1000L
)
