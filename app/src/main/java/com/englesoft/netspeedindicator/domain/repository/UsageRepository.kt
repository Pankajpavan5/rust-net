package com.englesoft.netspeedindicator.domain.repository

import com.englesoft.netspeedindicator.domain.model.UsageInfo

/**
 * Repository interface for usage data operations
 * Domain layer - defines contract without implementation details
 *
 * IMP-021: zero-caller methods (getTodayUsage/getUsageByDateRange/
 * observeTodayUsage) were deleted from the interface and impl.
 */
interface UsageRepository {
    /**
     * Save or update usage data for a specific date
     */
    suspend fun saveUsage(usage: UsageInfo)

    /**
     * Get usage data for a specific date
     */
    suspend fun getUsageByDate(date: String): UsageInfo?

    /**
     * Get usage data for a month (`yyyy-MM`), date-descending
     */
    suspend fun getMonthlyUsage(yearMonth: String): List<UsageInfo>
}
