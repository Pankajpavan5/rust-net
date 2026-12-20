package com.englesoft.netspeedindicator.domain.model

import androidx.compose.runtime.Immutable

// IMP-015: the unused `timestamp` field (changed on every emit,
// dirtying Compose state forever) is removed. Speeds are samples on
// a 1 Hz cadence; callers that need a time read the clock directly.
@Immutable
data class SpeedInfo(
    val downloadBytesPerSecond: Long = 0L,
    val uploadBytesPerSecond: Long = 0L,
    val totalBytesPerSecond: Long = 0L
)
