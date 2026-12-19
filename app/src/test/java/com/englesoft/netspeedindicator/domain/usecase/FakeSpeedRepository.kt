package com.englesoft.netspeedindicator.domain.usecase

import com.englesoft.netspeedindicator.domain.model.SpeedInfo
import com.englesoft.netspeedindicator.domain.repository.SpeedRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

class FakeSpeedRepository : SpeedRepository {

    var speedResult: SpeedInfo = SpeedInfo()
    var observeSpeedResult: Flow<SpeedInfo> = flowOf(SpeedInfo())
    var lastObserveIntervalMs: Long? = null

    override fun observeSpeed(intervalMs: Long): Flow<SpeedInfo> {
        lastObserveIntervalMs = intervalMs
        return observeSpeedResult
    }

    override suspend fun getCurrentSpeed(): SpeedInfo = speedResult
}
