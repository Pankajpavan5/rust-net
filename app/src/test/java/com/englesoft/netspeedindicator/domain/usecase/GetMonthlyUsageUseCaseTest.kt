package com.englesoft.netspeedindicator.domain.usecase

import com.englesoft.netspeedindicator.domain.model.UsageInfo
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

class GetMonthlyUsageUseCaseTest {

    private lateinit var repository: FakeUsageRepository
    private lateinit var useCase: GetMonthlyUsageUseCase

    private val dayFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val monthFormatter = DateTimeFormatter.ofPattern("yyyy-MM")

    // T03-BUG-009: fixed clock, so month-boundary runs cannot flake.
    private val fixedDate: LocalDate = LocalDate.of(2026, 1, 15)

    @Before
    fun setUp() {
        repository = FakeUsageRepository()
        useCase = GetMonthlyUsageUseCase(repository)
        useCase.clock = Clock.fixed(
            fixedDate.atStartOfDay(ZoneOffset.UTC).toInstant(),
            ZoneOffset.UTC
        )
    }

    @Test
    fun `getMonthCalendar for current month zero-fills up to today only`() = runTest {
        val calendar = useCase.getMonthCalendar(monthsBack = 0)

        assertEquals(fixedDate.dayOfMonth, calendar.size)
        assertEquals(fixedDate.format(dayFormatter), calendar.first().date)
        assertTrue(calendar.all { it.totalBytes == 0L })
    }

    @Test
    fun `getMonthCalendar fills known usage and zero-fills the rest of a past month`() = runTest {
        val targetMonth = YearMonth.from(fixedDate).minusMonths(1)
        val knownDate = targetMonth.atDay(1).format(dayFormatter)
        repository.monthlyUsageByMonth = mapOf(
            targetMonth.format(monthFormatter) to listOf(
                UsageInfo(date = knownDate, wifiRxBytes = 1000L)
            )
        )

        val calendar = useCase.getMonthCalendar(monthsBack = 1)

        assertEquals(targetMonth.lengthOfMonth(), calendar.size)
        assertEquals(1000L, calendar.first { it.date == knownDate }.totalBytes)
        assertTrue(calendar.filter { it.date != knownDate }.all { it.totalBytes == 0L })
    }

    @Test
    fun `getMonthCalendar for 3 months returns a single date-descending list`() = runTest {
        val calendar = useCase.getMonthCalendar(monthsBack = 3)

        val currentMonth = YearMonth.from(fixedDate)
        val expectedSize = fixedDate.dayOfMonth +
            currentMonth.minusMonths(1).lengthOfMonth() +
            currentMonth.minusMonths(2).lengthOfMonth()
        assertEquals(expectedSize, calendar.size)

        val dates = calendar.map { LocalDate.parse(it.date) }
        for (i in 0 until dates.lastIndex) {
            assertTrue(
                "Expected ${dates[i]} to be after ${dates[i + 1]}",
                dates[i].isAfter(dates[i + 1])
            )
        }
    }

}
