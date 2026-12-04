package com.reelcounter.feature.friends.follow

import com.reelcounter.core.domain.social.SocialError
import com.reelcounter.core.model.FollowRequest
import com.reelcounter.core.model.UserSummary
import com.reelcounter.core.testing.FakeFollowRepository
import com.reelcounter.core.testing.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FollowRequestsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = FakeFollowRepository()

    private fun request(id: String) = FollowRequest(UserSummary(id, "user_$id", null, null), "2026-12-04T10:00:00Z")

    private fun TestScope.viewModel(): FollowRequestsViewModel {
        val viewModel = FollowRequestsViewModel(repository)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }
        return viewModel
    }

    @Test
    fun `requests are loaded on start`() = runTest {
        repository.requestList = listOf(request("a"), request("b"))

        assertEquals(listOf("a", "b"), viewModel().uiState.value.requests?.map { it.user.id })
    }

    @Test
    fun `an empty list is empty, not loading`() = runTest {
        assertEquals(emptyList(), viewModel().uiState.value.requests)
    }

    @Test
    fun `accepting removes the request and tells the server`() = runTest {
        repository.requestList = listOf(request("a"), request("b"))
        val viewModel = viewModel()

        viewModel.accept("a")

        assertEquals(listOf("accept:a"), repository.actions)
        assertEquals(listOf("b"), viewModel.uiState.value.requests?.map { it.user.id })
        assertTrue(viewModel.uiState.value.busyIds.isEmpty())
    }

    @Test
    fun `declining removes the request and tells the server`() = runTest {
        repository.requestList = listOf(request("a"))
        val viewModel = viewModel()

        viewModel.decline("a")

        assertEquals(listOf("reject:a"), repository.actions)
        assertEquals(emptyList(), viewModel.uiState.value.requests)
    }

    @Test
    fun `a failed answer keeps the request and reports the error`() = runTest {
        repository.requestList = listOf(request("a"))
        val viewModel = viewModel()
        repository.error = SocialError.RateLimited

        viewModel.accept("a")

        assertEquals(listOf("a"), viewModel.uiState.value.requests?.map { it.user.id })
        assertEquals(SocialError.RateLimited, viewModel.uiState.value.actionError)
        viewModel.onActionErrorShown()
        assertNull(viewModel.uiState.value.actionError)
    }

    @Test
    fun `a failed load shows the error, and refresh recovers`() = runTest {
        repository.error = SocialError.Network
        val viewModel = viewModel()
        assertNull(viewModel.uiState.value.requests)
        assertEquals(SocialError.Network, viewModel.uiState.value.error)

        repository.error = null
        repository.requestList = listOf(request("a"))
        viewModel.refresh()

        assertEquals(listOf("a"), viewModel.uiState.value.requests?.map { it.user.id })
        assertNull(viewModel.uiState.value.error)
    }
}
