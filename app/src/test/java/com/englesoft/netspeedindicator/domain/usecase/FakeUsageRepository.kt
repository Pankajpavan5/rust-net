package com.englesoft.netspeedindicator.domain.usecase

import com.englesoft.netspeedindicator.domain.model.UsageInfo
import com.englesoft.netspeedindicator.domain.repository.UsageRepository

/** Hand-written test double so use-case tests don't need a mocking library. */
class FakeUsageRepository : UsageRepository {

    val savedUsages = mutableListOf<UsageInfo>()
    var monthlyUsageByMonth: Map<String, List<UsageInfo>> = emptyMap()

    override suspend fun saveUsage(usage: UsageInfo) {
        savedUsages.add(usage)
    }

    override suspend fun getUsageByDate(date: String): UsageInfo? = null

    override suspend fun getMonthlyUsage(yearMonth: String): List<UsageInfo> =
        monthlyUsageByMonth[yearMonth] ?: emptyList()
}
