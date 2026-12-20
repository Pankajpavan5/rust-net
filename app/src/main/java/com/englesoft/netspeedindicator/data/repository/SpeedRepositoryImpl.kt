package com.englesoft.netspeedindicator.data.repository

import com.englesoft.netspeedindicator.data.datasource.SpeedDataSource
import com.englesoft.netspeedindicator.data.preferences.PreferenceManager
import com.englesoft.netspeedindicator.domain.model.SpeedInfo
import com.englesoft.netspeedindicator.domain.repository.SpeedRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Implementation of SpeedRepository
 * Bridges data source and domain layer
 */
@Singleton
class SpeedRepositoryImpl @Inject constructor(
    private val speedDataSource: SpeedDataSource,
    private val preferenceManager: PreferenceManager
) : SpeedRepository {

    // Polling cadence (Settings: 1s/2s/3s). flatMapLatest restarts the
    // datasource flow when the preference changes; the datasource
    // reseeds its TrafficStats baseline on (re)collection, so an
    // interval switch never emits a whole-boot counter spike.
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeSpeed(): Flow<SpeedInfo> =
        preferenceManager.pollingIntervalSeconds
            .flatMapLatest { seconds ->
                speedDataSource.observeSpeed(intervalMs = seconds.toLong() * 1000L)
            }
            .map { (downloadSpeed, uploadSpeed, elapsedMs) ->
                SpeedInfo(
                    downloadBytesPerSecond = downloadSpeed,
                    uploadBytesPerSecond = uploadSpeed,
                    totalBytesPerSecond = downloadSpeed + uploadSpeed,
                    sampleElapsedMs = elapsedMs
                )
            }
}
