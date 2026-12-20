package com.englesoft.netspeedindicator.domain.usecase

import com.englesoft.netspeedindicator.domain.model.UsageInfo
import com.englesoft.netspeedindicator.domain.repository.UsageRepository
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import javax.inject.Inject

/**
 * Use case to get monthly usage data.
 *
 * IMP-021: the zero-caller helpers (getCurrentMonth/getByMonth/
 * getCurrentMonthTotal/aggregateUsage) were deleted; only the
 * calendar builder below has production callers.
 */
class GetMonthlyUsageUseCase @Inject constructor(
    private val usageRepository: UsageRepository
) {
    /** Test seam (T03-BUG-009): override with a fixed clock in tests. */
    internal var clock: Clock = Clock.systemDefaultZone()
    /**
     * Build a day-by-day usage calendar, zero-filling any days with no recorded usage.
     *
     * @param monthsBack For 0 or 1, returns a single month (this month / N months ago).
     * For values > 1 (e.g. 3 for "Last 3 Months"), aggregates that many consecutive months
     * ending with the current one into a single date-descending list.
     * The current month is always clamped to "up to today" (no future dates).
     */
    suspend fun getMonthCalendar(monthsBack: Int): List<UsageInfo> {
        val monthOffsets = if (monthsBack <= 1) listOf(monthsBack) else (0 until monthsBack).toList()
        // T03-BUG-005: one clock snapshot for the whole load. Re-reading the
        // clock per month across the DB suspension could pair today's day with
        // next month's calendar (duplicate dates) at a rollover.
        val today = LocalDate.now(clock)
        val currentMonth = YearMonth.from(today)
        val dayFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
        val monthFormatter = DateTimeFormatter.ofPattern("yyyy-MM")

        return monthOffsets.flatMap { offset ->
            val targetMonth = currentMonth.minusMonths(offset.toLong())
            val dbUsageMap = usageRepository.getMonthlyUsage(targetMonth.format(monthFormatter))
                .associateBy { it.date }

            val lastDayToShow = if (offset == 0) today.dayOfMonth else targetMonth.lengthOfMonth()

            (lastDayToShow downTo 1).map { day ->
                val dateStr = targetMonth.atDay(day).format(dayFormatter)
                dbUsageMap[dateStr] ?: UsageInfo(date = dateStr)
            }
        }
    }
}
