package com.reelcounter.feature.friends.detail

import androidx.lifecycle.SavedStateHandle
import com.reelcounter.core.domain.social.ConnectionsState
import com.reelcounter.core.model.DailyPlatformActivity
import com.reelcounter.core.model.Platform
import com.reelcounter.core.model.PlatformMetric
import com.reelcounter.core.model.UserSummary
import com.reelcounter.core.testing.FakeCurrentDateProvider
import com.reelcounter.core.testing.FakeFriendActivityRepository
import com.reelcounter.core.testing.FakeFriendsRepository
import com.reelcounter.core.testing.FakePresenceRepository
import com.reelcounter.core.testing.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

@OptIn(ExperimentalCoroutinesApi::class)
class FriendDetailViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val today = LocalDate.parse("2026-10-28")
    private val sam = UserSummary(id = "2", username = "sam_r", displayName = null, avatarUrl = null)

    private val friends = FakeFriendsRepository(ConnectionsState.Loaded(listOf(sam), emptyList(), emptyList()))
    private val presence = FakePresenceRepository()
    private val activity = FakeFriendActivityRepository()
    private val dates = FakeCurrentDateProvider(today)

    private fun TestScope.viewModel(userId: String = sam.id): FriendDetailViewModel {
        val viewModel = FriendDetailViewModel(
            SavedStateHandle(mapOf("userId" to userId)),
            friends,
            presence,
            activity,
            dates,
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }
        return viewModel
    }

    private fun estimated(day: LocalDate, count: Int) = DailyPlatformActivity(
        platform = Platform("tiktok", "TikTok"),
        date = day,
        metric = PlatformMetric.Estimated(appTime = 20.minutes, count = count, low = count - 5, high = count + 5),
    )

    @Test
    fun `loading connections shows the loading state`() = runTest {
        friends.state.value = ConnectionsState.Loading
        assertIs<FriendDetailUiState.Loading>(viewModel().uiState.value)
    }

    @Test
    fun `someone who is not a friend is not shown`() = runTest {
        assertIs<FriendDetailUiState.NotFriends>(viewModel(userId = "99").uiState.value)
    }

    @Test
    fun `a friend's week is shown oldest first, with missing days as no data`() = runTest {
        activity.days.value = mapOf(sam.id to listOf(estimated(today, 40), estimated(today.minusDays(1), 20)))
        val state = assertIs<FriendDetailUiState.Content>(viewModel().uiState.value)

        assertTrue(state.loaded)
        assertEquals(7, state.week.size)
        assertEquals(today.minusDays(6), state.week.first().date)
        assertEquals(today, state.week.last().date)
        assertEquals(40, state.today.count)
        assertTrue(state.today.isEstimate)
        assertEquals(20, state.yesterday?.count)
        assertNull(state.week[0].count, "a day without data is null, not 0")
        assertFalse(state.week[0].hasData)
        assertEquals(1, state.todayActivities.size)
        assertTrue(state.sharesAnything)
    }

    @Test
    fun `a friend sharing nothing is loaded but shares nothing`() = runTest {
        val state = assertIs<FriendDetailUiState.Content>(viewModel().uiState.value)
        assertTrue(state.loaded)
        assertFalse(state.sharesAnything)
        assertNull(state.today.count)
    }

    @Test
    fun `online status follows presence`() = runTest {
        val viewModel = viewModel()
        assertFalse(assertIs<FriendDetailUiState.Content>(viewModel.uiState.value).online)
        presence.online.value = setOf(sam.id)
        assertTrue(assertIs<FriendDetailUiState.Content>(viewModel.uiState.value).online)
    }

    @Test
    fun `a live change from this friend reloads, others are ignored`() = runTest {
        val viewModel = viewModel()
        val before = activity.activityCalls

        activity.emitChange("someone-else")
        assertEquals(before, activity.activityCalls)

        activity.days.value = mapOf(sam.id to listOf(estimated(today, 12)))
        activity.emitChange(sam.id)
        assertEquals(before + 1, activity.activityCalls)
        assertEquals(12, assertIs<FriendDetailUiState.Content>(viewModel.uiState.value).today.count)
    }

    @Test
    fun `refresh and pull-to-refresh reload and the spinner stops`() = runTest {
        val viewModel = viewModel()
        val before = activity.activityCalls

        viewModel.refresh()
        assertEquals(before + 1, activity.activityCalls)

        viewModel.pullToRefresh()
        assertEquals(before + 2, activity.activityCalls)
        assertFalse(viewModel.isRefreshing.value)
    }

    @Test
    fun `being unfriended while open switches to not friends`() = runTest {
        val viewModel = viewModel()
        assertIs<FriendDetailUiState.Content>(viewModel.uiState.value)
        friends.state.value = ConnectionsState.Loaded(emptyList(), emptyList(), emptyList())
        assertIs<FriendDetailUiState.NotFriends>(viewModel.uiState.value)
    }

    @Test
    fun `a new day moves the week forward`() = runTest {
        val viewModel = viewModel()
        dates.date.value = today.plusDays(1)
        val state = assertIs<FriendDetailUiState.Content>(viewModel.uiState.value)
        assertEquals(today.plusDays(1), state.today.date)
    }
}
