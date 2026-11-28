package com.reelcounter.feature.tracking.settings

import com.reelcounter.core.domain.tracking.TrackingStatus
import com.reelcounter.core.testing.FakePlatformSettingsRepository
import com.reelcounter.core.testing.FakeReelCountingStatus
import com.reelcounter.core.testing.FakeTrackingRepository
import com.reelcounter.core.testing.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class TrackingSettingsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val tracking = FakeTrackingRepository(TrackingStatus.Active)
    private val platforms = FakePlatformSettingsRepository()
    private val counting = FakeReelCountingStatus(enabled = false, isAvailable = false)

    private fun TestScope.viewModel(): TrackingSettingsViewModel {
        val viewModel = TrackingSettingsViewModel(tracking, platforms, counting)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }
        return viewModel
    }

    private val tiktok = "tiktok"

    @Test
    fun `state combines status, platforms and counting`() = runTest {
        val state = viewModel().uiState.value
        assertFalse(state.isLoading)
        assertEquals(TrackingStatus.Active, state.status)
        assertTrue(state.platforms.isNotEmpty())
        assertFalse(state.countingEnabled)
        assertFalse(state.countingAvailable, "a build without the service hides the counting card")
    }

    @Test
    fun `counting being switched on shows up`() = runTest {
        val viewModel = viewModel()
        counting.enabled.value = true
        assertTrue(viewModel.uiState.value.countingEnabled)
    }

    @Test
    fun `pausing is passed on`() = runTest {
        viewModel().setPaused(true)
        assertEquals(true, tracking.paused)
    }

    @Test
    fun `tracking and estimation toggles change only that platform`() = runTest {
        val viewModel = viewModel()
        viewModel.setTracked(tiktok, false)
        viewModel.setEstimationEnabled(tiktok, false)

        assertFalse(platforms.current(tiktok).isTracked)
        assertFalse(platforms.current(tiktok).estimationEnabled)
        assertTrue(platforms.current("instagram").isTracked)
    }

    @Test
    fun `changing one estimate setting keeps the other`() = runTest {
        val viewModel = viewModel()
        viewModel.setShortFormShare(tiktok, 0.5)
        viewModel.setSecondsPerReel(tiktok, 25.0)

        assertEquals(0.5, platforms.current(tiktok).shortFormShareOverride)
        assertEquals(25.0, platforms.current(tiktok).secondsPerReelOverride)

        viewModel.setShortFormShare(tiktok, 0.7)
        assertEquals(25.0, platforms.current(tiktok).secondsPerReelOverride)
    }

    @Test
    fun `reset clears both overrides`() = runTest {
        val viewModel = viewModel()
        viewModel.setShortFormShare(tiktok, 0.5)
        viewModel.setSecondsPerReel(tiktok, 25.0)
        viewModel.resetEstimation(tiktok)

        assertNull(platforms.current(tiktok).shortFormShareOverride)
        assertNull(platforms.current(tiktok).secondsPerReelOverride)
    }

    @Test
    fun `an unknown platform is ignored`() = runTest {
        viewModel().setShortFormShare("myspace", 0.5)
        assertTrue(platforms.current(tiktok).shortFormShareOverride == null)
    }
}
