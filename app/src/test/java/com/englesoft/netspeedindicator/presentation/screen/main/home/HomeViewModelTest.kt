package com.englesoft.netspeedindicator.presentation.screen.main.home

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.englesoft.netspeedindicator.MainDispatcherRule
import com.englesoft.netspeedindicator.data.manager.TrafficStateManager
import com.englesoft.netspeedindicator.data.preferences.PreferenceManager
import com.englesoft.netspeedindicator.domain.model.SpeedInfo
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HomeViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var trafficStateManager: TrafficStateManager
    private lateinit var preferenceManager: PreferenceManager
    private lateinit var viewModel: HomeViewModel

    @Before
    fun setUp() {
        trafficStateManager = TrafficStateManager()
        val context = ApplicationProvider.getApplicationContext<Context>()
        preferenceManager = PreferenceManager(context)
        viewModel = HomeViewModel(context, trafficStateManager, preferenceManager)
    }

    @Test
    fun `initial state is not running with no dialog shown`() = runTest {
        val collectJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isServiceRunning)
        assertFalse(state.showStopDialog)
        assertFalse(state.shouldFinishActivity)

        collectJob.cancel()
    }

    @Test
    fun `OnStopClick shows the dialog and OnDismissDialog hides it`() = runTest {
        val collectJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.onEvent(HomeUiEvent.OnStopClick)
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.showStopDialog)

        viewModel.onEvent(HomeUiEvent.OnDismissDialog)
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.showStopDialog)

        collectJob.cancel()
    }

    @Test
    fun `OnConfirmStop hides the dialog and requests an activity finish`() = runTest {
        val collectJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.onEvent(HomeUiEvent.OnStopClick)
        viewModel.onEvent(HomeUiEvent.OnConfirmStop)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.showStopDialog)
        assertTrue(state.shouldFinishActivity)
        // Testing report 4.4: explicit Stop persists service OFF.
        assertFalse(preferenceManager.serviceEnabled.first())

        collectJob.cancel()
    }

    @Test
    fun `OnActivityFinished clears the finish flag`() = runTest {
        val collectJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.onEvent(HomeUiEvent.OnConfirmStop)
        viewModel.onEvent(HomeUiEvent.OnActivityFinished)
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.shouldFinishActivity)

        collectJob.cancel()
    }

    @Test
    fun `service running and peak speed mirror TrafficStateManager`() = runTest {
        val collectJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        trafficStateManager.setServiceRunning(true)
        trafficStateManager.updateSpeed(
            SpeedInfo(downloadBytesPerSecond = 500L, uploadBytesPerSecond = 100L, totalBytesPerSecond = 600L)
        )
        trafficStateManager.updateSpeed(
            SpeedInfo(downloadBytesPerSecond = 200L, uploadBytesPerSecond = 50L, totalBytesPerSecond = 250L)
        )
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.isServiceRunning)
        // Peak should hold the highest total seen, not the latest sample.
        assertEquals(600L, state.peakSpeed)
        assertEquals(250L, state.currentSpeed.totalBytesPerSecond)

        collectJob.cancel()
    }

    @Test
    fun `OnStartClick persists service enabled`() = runTest {
        val collectJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        preferenceManager.setServiceEnabled(false)
        viewModel.onEvent(HomeUiEvent.OnStartClick)

        assertTrue(preferenceManager.serviceEnabled.first())

        collectJob.cancel()
    }
}
