package com.englesoft.netspeedindicator.presentation.screen.main.history

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.englesoft.netspeedindicator.data.manager.TrafficStateManager
import com.englesoft.netspeedindicator.domain.model.UsageInfo
import com.englesoft.netspeedindicator.domain.usecase.GetMonthlyUsageUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * ViewModel for History screen
 * Manages daily and monthly usage history
 */
@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val getMonthlyUsageUseCase: GetMonthlyUsageUseCase,
    private val trafficStateManager: TrafficStateManager
) : ViewModel() {

    companion object {
        private const val TAG = "HistoryViewModel"

        // Indices whose calendar contains today: this month (0) and
        // last-3-months (3) both include the current day (BUG-016).
        private val TODAY_INDICES = setOf(0, 3)
    }

    private val _dailyUsage = MutableStateFlow<List<UsageInfo>>(emptyList())
    private val _isLoading = MutableStateFlow(false)
    private val _selectedMonthIndex = MutableStateFlow(0)

    // BUG-015: loads are tracked and cancelled; the request token
    // additionally guards the writes and the loading flag so a slow,
    // superseded load can never overwrite a newer selection or
    // clear its loading state.
    private var loadJob: Job? = null
    private var loadRequestId = 0

    val uiState: StateFlow<HistoryUiState> = combine(
        _dailyUsage, _isLoading, _selectedMonthIndex
    ) { dailyUsage, isLoading, selectedMonthIndex ->
        HistoryUiState(
            dailyUsage = dailyUsage,
            isLoading = isLoading,
            selectedMonthIndex = selectedMonthIndex
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HistoryUiState())

    init {
        loadDailyUsage(0)
        observeRealtimeUsage()
    }

    fun onEvent(event: HistoryUiEvent) {
        when (event) {
            is HistoryUiEvent.OnSelectMonth -> selectMonth(event.monthsBack)
        }
    }

    private fun selectMonth(monthsBack: Int) {
        _selectedMonthIndex.value = monthsBack
        loadDailyUsage(monthsBack)
    }

    /**
     * Overlays the live, in-memory "today" reading onto any calendar that
     * contains today, as it streams in (BUG-016).
     *
     * T03-IMP-003: only while the UI actually subscribes to [uiState].
     * A plain collector would pin TrafficStateManager's 1 Hz publisher for
     * the ViewModel's whole lifetime, defeating its no-subscriber skip.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeRealtimeUsage() {
        viewModelScope.launch {
            uiState.subscriptionCount
                .map { it > 0 }
                .distinctUntilChanged()
                .flatMapLatest { subscribed ->
                    if (subscribed) trafficStateManager.dailyUsage else emptyFlow()
                }
                .collect { liveUsage ->
                    if (_selectedMonthIndex.value in TODAY_INDICES && !_isLoading.value) {
                        _dailyUsage.value = mergeLiveUsage(_dailyUsage.value, liveUsage)
                    }
                }
        }
    }

    private fun loadDailyUsage(monthsBack: Int) {
        loadJob?.cancel()
        val requestId = ++loadRequestId
        loadJob = viewModelScope.launch {
            _isLoading.value = true
            try {
                var calendar = getMonthlyUsageUseCase.getMonthCalendar(monthsBack)
                if (monthsBack in TODAY_INDICES) {
                    calendar = mergeLiveUsage(calendar, trafficStateManager.dailyUsage.value)
                }
                if (requestId == loadRequestId) {
                    _dailyUsage.value = calendar
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load usage history for monthsBack=$monthsBack", e)
                // T03-BUG-029: never leave the previous month's rows under
                // the newly selected chip.
                if (requestId == loadRequestId) {
                    _dailyUsage.value = emptyList()
                }
            } finally {
                if (requestId == loadRequestId) {
                    _isLoading.value = false
                }
            }
        }
    }

    /** [list] is assumed date-descending; replaces or prepends the entry matching [liveUsage]'s date. Blank-date default usage (service has not published today yet) is ignored, never prepended as an empty row. */
    private fun mergeLiveUsage(list: List<UsageInfo>, liveUsage: UsageInfo): List<UsageInfo> {
        if (liveUsage.date.isBlank()) return list
        val index = list.indexOfFirst { it.date == liveUsage.date }
        if (index == -1) return listOf(liveUsage) + list
        if (list[index] == liveUsage) return list
        return list.toMutableList().apply { this[index] = liveUsage }
    }
}
