package com.reelcounter.feature.feed

import com.reelcounter.core.domain.social.EngagementError
import com.reelcounter.core.domain.social.SocialError
import com.reelcounter.core.model.FeedCursor
import com.reelcounter.core.model.FeedPage
import com.reelcounter.core.testing.FakeEngagementRepository
import com.reelcounter.core.testing.FakeFeedRepository
import com.reelcounter.core.testing.FakeFeedRepository.Companion.post
import com.reelcounter.core.testing.MainDispatcherRule
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FeedViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val feed = FakeFeedRepository().apply {
        firstPage = FeedPage(listOf(post("p1", likes = 2), post("p2", saved = true)), FeedCursor("t", "p2"))
        pagesAfter["p2"] = FeedPage(listOf(post("p2"), post("p3")), null)
    }
    private val engagement = FakeEngagementRepository().apply { likeCounts["p1"] = 2 }

    private fun viewModel() = FeedViewModel(feed, engagement)
    private val FeedViewModel.state get() = uiState.value
    private fun FeedViewModel.post(id: String) = state.posts!!.first { it.id == id }

    @Test
    fun `loads the first page on start`() {
        val state = viewModel().state
        assertEquals(listOf("p1", "p2"), state.posts?.map { it.id })
        assertEquals("p2", state.next?.id)
        assertFalse(state.refreshing)
        assertNull(state.error)
    }

    @Test
    fun `a failed first load shows the error and a retry works`() {
        feed.error = SocialError.Network
        val vm = viewModel()
        assertNull(vm.state.posts)
        assertEquals(SocialError.Network, vm.state.error)

        feed.error = null
        vm.refresh()
        assertEquals(2, vm.state.posts?.size)
        assertNull(vm.state.error)
    }

    @Test
    fun `a failed refresh keeps the posts on screen`() {
        val vm = viewModel()
        feed.error = SocialError.Network
        vm.refresh()
        assertEquals(2, vm.state.posts?.size)
        assertEquals(SocialError.Network, vm.state.error)
    }

    @Test
    fun `an empty feed is an empty list, not null`() {
        feed.firstPage = FeedPage(emptyList(), null)
        assertEquals(emptyList(), viewModel().state.posts)
    }

    @Test
    fun `load more appends without repeating posts`() {
        val vm = viewModel()
        vm.loadMore()
        assertEquals(listOf("p1", "p2", "p3"), vm.state.posts?.map { it.id })
        assertNull(vm.state.next)
        assertFalse(vm.state.loadingMore)
    }

    @Test
    fun `load more does nothing at the end of the feed`() {
        val vm = viewModel()
        vm.loadMore()
        val requests = feed.requests.size
        vm.loadMore()
        assertEquals(requests, feed.requests.size)
    }

    @Test
    fun `a failed load more reports once and keeps the cursor`() {
        val vm = viewModel()
        feed.error = SocialError.Network
        vm.loadMore()
        assertEquals(EngagementError.Network, vm.state.actionError)
        assertEquals("p2", vm.state.next?.id)
        assertFalse(vm.state.loadingMore)
        vm.dismissActionError()
        assertNull(vm.state.actionError)
    }

    @Test
    fun `resume refreshes only once posts are loaded`() {
        feed.error = SocialError.Network
        val vm = viewModel()
        val failed = feed.requests.size
        vm.onResume()
        assertEquals(failed, feed.requests.size)

        feed.error = null
        vm.refresh()
        val loaded = feed.requests.size
        vm.onResume()
        assertEquals(loaded + 1, feed.requests.size)
    }

    @Test
    fun `liking updates the count from the server`() {
        val vm = viewModel()
        vm.onLike("p1")
        assertTrue(vm.post("p1").engagement.likedByMe)
        assertEquals(3, vm.post("p1").engagement.likeCount)
        assertEquals(listOf("like:p1"), engagement.actions)
    }

    @Test
    fun `liking again unlikes`() {
        val vm = viewModel()
        vm.onLike("p1")
        vm.onLike("p1")
        assertFalse(vm.post("p1").engagement.likedByMe)
        assertEquals(2, vm.post("p1").engagement.likeCount)
        assertEquals(listOf("like:p1", "unlike:p1"), engagement.actions)
    }

    @Test
    fun `a failed like is reverted and reported`() {
        val vm = viewModel()
        engagement.error = EngagementError.RateLimited
        vm.onLike("p1")
        assertFalse(vm.post("p1").engagement.likedByMe)
        assertEquals(2, vm.post("p1").engagement.likeCount)
        assertEquals(EngagementError.RateLimited, vm.state.actionError)
    }

    @Test
    fun `saving and unsaving toggle the flag`() {
        val vm = viewModel()
        vm.onSave("p1")
        assertTrue(vm.post("p1").engagement.savedByMe)
        vm.onSave("p2")
        assertFalse(vm.post("p2").engagement.savedByMe)
        assertEquals(listOf("save:p1", "unsave:p2"), engagement.actions)
    }

    @Test
    fun `a failed save is reverted`() {
        val vm = viewModel()
        engagement.error = EngagementError.Network
        vm.onSave("p1")
        assertFalse(vm.post("p1").engagement.savedByMe)
        assertEquals(EngagementError.Network, vm.state.actionError)
    }

    @Test
    fun `actions on unknown posts are ignored`() {
        val vm = viewModel()
        vm.onLike("nope")
        vm.onSave("nope")
        assertTrue(engagement.actions.isEmpty())
    }
}
