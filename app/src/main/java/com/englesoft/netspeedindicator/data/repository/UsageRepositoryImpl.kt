package com.englesoft.netspeedindicator.data.repository

import com.englesoft.netspeedindicator.data.datasource.UsageDataSource
import com.englesoft.netspeedindicator.data.local.dao.UsageDao
import com.englesoft.netspeedindicator.data.mapper.toDomain
import com.englesoft.netspeedindicator.data.mapper.toEntity
import com.englesoft.netspeedindicator.domain.model.UsageInfo
import com.englesoft.netspeedindicator.domain.repository.UsageRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Implementation of UsageRepository
 * Combines Room database and NetworkStatsManager data
 *
 * IMP-011: history reads no longer re-query NetworkStats for every
 * day in the window (~92 binder queries + ~92 writes per 3-month
 * open). Only today and days missing from Room are synced, and the
 * sync is written back as one batched [UsageDao.upsertAll].
 */
@Singleton
class UsageRepositoryImpl @Inject constructor(
    private val usageDao: UsageDao,
    private val usageDataSource: UsageDataSource
) : UsageRepository {

    private val dateFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    override suspend fun saveUsage(usage: UsageInfo) = withContext(Dispatchers.IO) {
        usageDao.insertOrUpdate(usage.toEntity())
    }

    override suspend fun getUsageByDate(date: String): UsageInfo? = withContext(Dispatchers.IO) {
        // Try to get accurate data from NetworkStatsManager first
        val systemUsage = usageDataSource.getUsageForDate(date)
        if (systemUsage != null) {
            // Sync with DB, but skip the write when the row already matches.
            if (usageDao.getByDate(date)?.toDomain() != systemUsage) {
                saveUsage(systemUsage)
            }
            return@withContext systemUsage
        }

        usageDao.getByDate(date)?.toDomain()
    }

    override suspend fun getMonthlyUsage(yearMonth: String): List<UsageInfo> =
        withContext(Dispatchers.IO) {
            val yearMonthObj = YearMonth.parse(yearMonth)
            val startDate = yearMonthObj.atDay(1)
            val endExclusive = startDate.plusMonths(1)
            val endDate = yearMonthObj.atEndOfMonth().coerceAtMost(LocalDate.now())

            val startStr = startDate.format(dateFormatter)
            val endExclusiveStr = endExclusive.format(dateFormatter)
            val existingDates = if (startDate.isAfter(endDate)) {
                emptySet()
            } else {
                usageDao.getByMonth(startStr, endExclusiveStr)
                    .map { it.date }
                    .toSet()
            }
            if (!startDate.isAfter(endDate)) {
                syncTodayAndMissing(startDate, endDate, existingDates)
            }

            usageDao.getByMonth(startStr, endExclusiveStr).map { it.toDomain() }
        }

    /**
     * Syncs system usage for [start]..[endInclusive] only where the
     * day is today (still accumulating) or missing from Room, then
     * persists the whole batch in one transaction.
     */
    private suspend fun syncTodayAndMissing(
        start: LocalDate,
        endInclusive: LocalDate,
        existingDates: Set<String>
    ) {
        val today = LocalDate.now()
        val toSync = mutableListOf<UsageInfo>()
        var current = start
        while (!current.isAfter(endInclusive)) {
            val dateStr = current.format(dateFormatter)
            if (current == today || dateStr !in existingDates) {
                usageDataSource.getUsageForDate(dateStr)?.let { toSync.add(it) }
            }
            current = current.plusDays(1)
        }
        if (toSync.isNotEmpty()) {
            usageDao.upsertAll(toSync.map { it.toEntity() })
        }
    }
}
