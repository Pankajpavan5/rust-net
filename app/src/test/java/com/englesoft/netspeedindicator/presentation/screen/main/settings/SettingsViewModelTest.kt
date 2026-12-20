package com.englesoft.netspeedindicator.presentation.screen.main.settings

import android.app.Application
import android.content.Context
import android.app.AppOpsManager
import android.content.Intent
import android.os.Process
import androidx.test.core.app.ApplicationProvider
import com.englesoft.netspeedindicator.MainDispatcherRule
import com.englesoft.netspeedindicator.data.preferences.PreferenceManager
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
import org.robolectric.Shadows

@RunWith(RobolectricTestRunner::class)
class SettingsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var preferenceManager: PreferenceManager
    private lateinit var viewModel: SettingsViewModel
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        // SharedPreferences survive between test methods in the same
        // Robolectric sandbox; clear them so each test starts from
        // defaults regardless of execution order.
        context.getSharedPreferences("app_preferences", Context.MODE_PRIVATE)
            .edit().clear().commit()
        // Robolectric's AppOps shadow defaults unsafeCheckOpNoThrow to
        // MODE_ALLOWED, which would make hasUsagePermission true.
        // Pin it to IGNORED so the defaults assertion is meaningful.
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        Shadows.shadowOf(appOps).setMode(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName,
            AppOpsManager.MODE_IGNORED
        )
        preferenceManager = PreferenceManager(context)
        viewModel = SettingsViewModel(context, preferenceManager)
    }

    @Test
    fun `initial state matches PreferenceManager defaults`() = runTest {
        val collectJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(0, state.appTheme)
        assertTrue(state.dynamicColor)
        assertTrue(state.lockScreenNotification)
        assertFalse(state.showUploadSpeed)
        assertEquals(1, state.pollingIntervalSeconds)
        // A fresh, unconfigured Robolectric device has neither permission granted
        // nor a recognized OEM auto-start manager.
        assertFalse(state.hasUsagePermission)
        assertFalse(state.isAutoStartAvailable)

        collectJob.cancel()
    }

    @Test
    fun `OnThemeCycle advances through System, Light, Dark and wraps around`() = runTest {
        val collectJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.onEvent(SettingsUiEvent.OnThemeCycle)
        assertEquals(1, viewModel.uiState.value.appTheme)

        viewModel.onEvent(SettingsUiEvent.OnThemeCycle)
        assertEquals(2, viewModel.uiState.value.appTheme)

        viewModel.onEvent(SettingsUiEvent.OnThemeCycle)
        assertEquals(0, viewModel.uiState.value.appTheme)

        collectJob.cancel()
    }

    @Test
    fun `toggle events persist through PreferenceManager and flow back into state`() = runTest {
        val collectJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.onEvent(SettingsUiEvent.OnDynamicColorChanged(false))
        assertFalse(viewModel.uiState.value.dynamicColor)

        viewModel.onEvent(SettingsUiEvent.OnLockScreenNotificationChanged(false))
        assertFalse(viewModel.uiState.value.lockScreenNotification)

        viewModel.onEvent(SettingsUiEvent.OnShowUploadSpeedChanged(true))
        assertTrue(viewModel.uiState.value.showUploadSpeed)

        collectJob.cancel()
    }

    @Test
    fun `OnPollingIntervalCycle advances 1s to 2s to 3s and wraps`() = runTest {
        val collectJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.onEvent(SettingsUiEvent.OnPollingIntervalCycle)
        assertEquals(2, viewModel.uiState.value.pollingIntervalSeconds)

        viewModel.onEvent(SettingsUiEvent.OnPollingIntervalCycle)
        assertEquals(3, viewModel.uiState.value.pollingIntervalSeconds)

        viewModel.onEvent(SettingsUiEvent.OnPollingIntervalCycle)
        assertEquals(1, viewModel.uiState.value.pollingIntervalSeconds)

        collectJob.cancel()
    }

    @Test
    fun `OnCheckForUpdates opens the GitHub releases page`() {
        viewModel.onEvent(SettingsUiEvent.OnCheckForUpdates)

        val intent = Shadows.shadowOf(context as Application).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(
            "https://github.com/Pankajpavan5/rust-net/releases/latest",
            intent.dataString
        )
        // Context is the application context; without NEW_TASK this crashes on device.
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }
}
