package com.englesoft.netspeedindicator.presentation.screen.main.history

import com.englesoft.netspeedindicator.MainDispatcherRule
import com.englesoft.netspeedindicator.data.manager.TrafficStateManager
import com.englesoft.netspeedindicator.domain.model.UsageInfo
import com.englesoft.netspeedindicator.domain.usecase.FakeUsageRepository
import com.englesoft.netspeedindicator.domain.usecase.GetMonthlyUsageUseCase
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

@RunWith(RobolectricTestRunner::class)
class HistoryViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var repository: FakeUsageRepository
    private lateinit var trafficStateManager: TrafficStateManager
    private lateinit var viewModel: HistoryViewModel

    // T03-BUG-009: fixed clock, so month-boundary runs cannot flake.
    private val fixedDate: LocalDate = LocalDate.of(2026, 1, 15)

    @Before
    fun setUp() {
        repository = FakeUsageRepository()
        trafficStateManager = TrafficStateManager()
        val useCase = GetMonthlyUsageUseCase(repository).apply {
            clock = Clock.fixed(
                fixedDate.atStartOfDay(ZoneOffset.UTC).toInstant(),
                ZoneOffset.UTC
            )
        }
        viewModel = HistoryViewModel(useCase, trafficStateManager)
    }

    @Test
    fun `loads the current month on init`() = runTest {
        val collectJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(0, state.selectedMonthIndex)
        assertFalse(state.isLoading)
        assertEquals(fixedDate.dayOfMonth, state.dailyUsage.size)

        collectJob.cancel()
    }

    @Test
    fun `OnSelectMonth switches to the requested month`() = runTest {
        val collectJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.onEvent(HistoryUiEvent.OnSelectMonth(1))
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(1, state.selectedMonthIndex)
        assertEquals(YearMonth.from(fixedDate).minusMonths(1).lengthOfMonth(), state.dailyUsage.size)

        collectJob.cancel()
    }

    @Test
    fun `live usage overlays today's entry while viewing the current month`() = runTest {
        val collectJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        val todayStr = fixedDate.format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))
        trafficStateManager.updateDailyUsage(UsageInfo(date = todayStr, wifiRxBytes = 12345L))
        advanceUntilIdle()

        val today = viewModel.uiState.value.dailyUsage.first { it.date == todayStr }
        assertEquals(12345L, today.wifiRxBytes)

        collectJob.cancel()
    }

    @Test
    fun `live usage does not overlay when viewing a different month`() = runTest {
        val collectJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()
        viewModel.onEvent(HistoryUiEvent.OnSelectMonth(1))
        advanceUntilIdle()

        val todayStr = fixedDate.format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))
        trafficStateManager.updateDailyUsage(UsageInfo(date = todayStr, wifiRxBytes = 999L))
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.dailyUsage.any { it.date == todayStr })

        collectJob.cancel()
    }
}
