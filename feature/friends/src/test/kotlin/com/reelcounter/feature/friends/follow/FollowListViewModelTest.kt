package com.reelcounter.feature.friends.follow

import androidx.lifecycle.SavedStateHandle
import com.reelcounter.core.domain.social.FollowResult
import com.reelcounter.core.domain.social.SocialError
import com.reelcounter.core.domain.auth.AuthState
import com.reelcounter.core.model.FollowCursor
import com.reelcounter.core.model.FollowEntry
import com.reelcounter.core.model.FollowPage
import com.reelcounter.core.model.FollowState
import com.reelcounter.core.model.UserSummary
import com.reelcounter.core.testing.FakeAuthRepository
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
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FollowListViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = FakeFollowRepository()
    private val auth = FakeAuthRepository(AuthState.SignedIn("me", "me@example.com"))

    private fun entry(id: String, state: FollowState = FollowState.None, followsMe: Boolean = false) = FollowEntry(
        user = UserSummary(id, "user_$id", null, null),
        followedAt = "2026-12-04T10:00:00Z",
        state = state,
        followsMe = followsMe,
    )

    private fun TestScope.viewModel(args: Map<String, Any?> = mapOf("userId" to "creator")): FollowListViewModel {
        val viewModel = FollowListViewModel(SavedStateHandle(args), repository, auth)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }
        return viewModel
    }

    @Test
    fun `loads both lists and opens on followers by default`() = runTest {
        repository.followerPages["creator"] = FollowPage(listOf(entry("a")), null)
        repository.followingPages["creator"] = FollowPage(listOf(entry("b"), entry("c")), null)

        val state = viewModel().uiState.value

        assertEquals(FollowTab.Followers, state.tab)
        assertEquals(listOf("a"), state.followers.entries?.map { it.user.id })
        assertEquals(listOf("b", "c"), state.following.entries?.map { it.user.id })
        assertEquals("me", state.viewerId)
    }

    @Test
    fun `showFollowing opens the following tab, and tabs can be switched`() = runTest {
        val viewModel = viewModel(mapOf("userId" to "creator", "showFollowing" to true))
        assertEquals(FollowTab.Following, viewModel.uiState.value.tab)

        viewModel.onTabSelected(FollowTab.Followers)
        assertEquals(FollowTab.Followers, viewModel.uiState.value.tab)
    }

    @Test
    fun `without a user id the signed-in user's lists are shown`() = runTest {
        repository.followerPages["me"] = FollowPage(listOf(entry("a")), null)

        val state = viewModel(emptyMap()).uiState.value

        assertEquals(listOf("a"), state.followers.entries?.map { it.user.id })
    }

    @Test
    fun `following someone updates their row in both lists`() = runTest {
        repository.followerPages["creator"] = FollowPage(listOf(entry("a", followsMe = true)), null)
        repository.followingPages["creator"] = FollowPage(listOf(entry("a", followsMe = true)), null)
        val viewModel = viewModel()

        viewModel.toggleFollow(viewModel.uiState.value.followers.entries!!.single())

        val state = viewModel.uiState.value
        assertEquals(listOf("follow:a"), repository.actions)
        assertEquals(FollowState.Following, state.followers.entries!!.single().state)
        assertEquals(FollowState.Following, state.following.entries!!.single().state)
        assertTrue(state.busyIds.isEmpty())
    }

    @Test
    fun `following a private account shows requested`() = runTest {
        repository.followerPages["creator"] = FollowPage(listOf(entry("a")), null)
        repository.followResult = FollowResult.Requested
        val viewModel = viewModel()

        viewModel.toggleFollow(viewModel.uiState.value.followers.entries!!.single())

        assertEquals(FollowState.Requested, viewModel.uiState.value.followers.entries!!.single().state)
    }

    @Test
    fun `tapping following or requested unfollows or cancels`() = runTest {
        repository.followerPages["creator"] = FollowPage(listOf(entry("a", FollowState.Following), entry("b", FollowState.Requested)), null)
        val viewModel = viewModel()

        viewModel.uiState.value.followers.entries!!.forEach { viewModel.toggleFollow(it) }

        assertEquals(listOf("unfollow:a", "unfollow:b"), repository.actions)
        assertEquals(listOf(FollowState.None, FollowState.None), viewModel.uiState.value.followers.entries!!.map { it.state })
    }

    @Test
    fun `a failed follow keeps the row and reports the error once`() = runTest {
        repository.followerPages["creator"] = FollowPage(listOf(entry("a")), null)
        val viewModel = viewModel()
        repository.error = SocialError.Network

        viewModel.toggleFollow(viewModel.uiState.value.followers.entries!!.single())

        assertEquals(FollowState.None, viewModel.uiState.value.followers.entries!!.single().state)
        assertEquals(SocialError.Network, viewModel.uiState.value.actionError)
        viewModel.onActionMessageShown()
        assertNull(viewModel.uiState.value.actionError)
    }

    @Test
    fun `following a missing or blocked account says it is unavailable`() = runTest {
        repository.followerPages["creator"] = FollowPage(listOf(entry("a")), null)
        repository.followResult = FollowResult.NotFound
        val viewModel = viewModel()

        viewModel.toggleFollow(viewModel.uiState.value.followers.entries!!.single())

        assertTrue(viewModel.uiState.value.actionNotFound)
        assertEquals(FollowState.None, viewModel.uiState.value.followers.entries!!.single().state)
        viewModel.onActionMessageShown()
        assertFalse(viewModel.uiState.value.actionNotFound)
    }

    @Test
    fun `loading more appends the next page without duplicates and ends at no cursor`() = runTest {
        val first = entry("a")
        repository.followerPages["creator"] = FollowPage(listOf(first), FollowCursor(first.followedAt, "a"))
        repository.pagesAfter["a"] = FollowPage(listOf(first, entry("b")), null)
        val viewModel = viewModel()

        viewModel.loadMore()

        val list = viewModel.uiState.value.followers
        assertEquals(listOf("a", "b"), list.entries?.map { it.user.id })
        assertNull(list.next)
        assertFalse(list.loadingMore)
    }

    @Test
    fun `loading more with no cursor does nothing`() = runTest {
        repository.followerPages["creator"] = FollowPage(listOf(entry("a")), null)
        val viewModel = viewModel()

        viewModel.loadMore()

        assertEquals(listOf("a"), viewModel.uiState.value.followers.entries?.map { it.user.id })
    }

    @Test
    fun `a failed load shows the error and retry fixes it`() = runTest {
        repository.error = SocialError.Network
        val viewModel = viewModel()
        assertNull(viewModel.uiState.value.followers.entries)
        assertEquals(SocialError.Network, viewModel.uiState.value.followers.error)

        repository.error = null
        repository.followerPages["creator"] = FollowPage(listOf(entry("a")), null)
        viewModel.retry()

        assertEquals(listOf("a"), viewModel.uiState.value.followers.entries?.map { it.user.id })
        assertNull(viewModel.uiState.value.followers.error)
    }
}
