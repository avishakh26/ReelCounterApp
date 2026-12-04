package com.reelcounter.feature.reels

import com.reelcounter.core.domain.auth.AuthState
import com.reelcounter.core.domain.social.EngagementError
import com.reelcounter.core.domain.social.FollowResult
import com.reelcounter.core.domain.social.SocialError
import com.reelcounter.core.model.ReelCursor
import com.reelcounter.core.model.ReelPage
import com.reelcounter.core.testing.FakeAuthRepository
import com.reelcounter.core.testing.FakeEngagementRepository
import com.reelcounter.core.testing.FakeFollowRepository
import com.reelcounter.core.testing.FakeReelsRepository
import com.reelcounter.core.testing.FakeReelsRepository.Companion.reel
import com.reelcounter.core.testing.MainDispatcherRule
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReelsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val reels = FakeReelsRepository().apply {
        firstPage = ReelPage(listOf(reel("r1", likes = 2), reel("r2"), reel("r3"), reel("r4")), ReelCursor("t", "r4"))
        pagesAfter["r4"] = ReelPage(listOf(reel("r4"), reel("r5")), null)
    }
    private val engagement = FakeEngagementRepository().apply { likeCounts["r1"] = 2 }
    private val follows = FakeFollowRepository()
    private val auth = FakeAuthRepository(AuthState.SignedIn("me", "me@example.com"))

    private fun viewModel() = ReelsViewModel(reels, engagement, follows, auth)
    private val ReelsViewModel.state get() = uiState.value
    private fun ReelsViewModel.reel(id: String) = state.reels!!.first { it.id == id }

    @Test
    fun `loads the first page`() {
        val state = viewModel().state
        assertEquals(listOf("r1", "r2", "r3", "r4"), state.reels?.map { it.id })
        assertNull(state.error)
        assertFalse(state.muted)
    }

    @Test
    fun `a failed first load shows the error, a retry recovers`() {
        reels.error = SocialError.Network
        val vm = viewModel()
        assertEquals(SocialError.Network, vm.state.error)
        reels.error = null
        vm.refresh()
        assertEquals(4, vm.state.reels?.size)
        assertNull(vm.state.error)
    }

    @Test
    fun `a failed refresh keeps the reels and reports once`() {
        val vm = viewModel()
        reels.error = SocialError.Network
        vm.refresh()
        assertEquals(4, vm.state.reels?.size)
        assertNull(vm.state.error)
        assertEquals(EngagementError.Network, vm.state.actionError)
    }

    @Test
    fun `showing a reel records one view and updates its count`() {
        val vm = viewModel()
        vm.onReelShown(0)
        vm.onReelShown(0)
        assertEquals(listOf("r1"), reels.views)
        assertEquals(1, vm.reel("r1").viewCount)
    }

    @Test
    fun `a failed view count is silent`() {
        reels.viewError = EngagementError.Network
        val vm = viewModel()
        vm.onReelShown(1)
        assertNull(vm.state.actionError)
    }

    @Test
    fun `nearing the end loads more without repeats`() {
        val vm = viewModel()
        vm.onReelShown(0)
        assertEquals(1, reels.requests.size)
        vm.onReelShown(1)
        assertEquals(listOf("r1", "r2", "r3", "r4", "r5"), vm.state.reels?.map { it.id })
        assertNull(vm.state.next)
    }

    @Test
    fun `liking and unliking use the server count`() {
        val vm = viewModel()
        vm.onLike("r1")
        assertTrue(vm.reel("r1").engagement.likedByMe)
        assertEquals(3, vm.reel("r1").engagement.likeCount)
        vm.onLike("r1")
        assertFalse(vm.reel("r1").engagement.likedByMe)
        assertEquals(2, vm.reel("r1").engagement.likeCount)
    }

    @Test
    fun `double tap only likes`() {
        val vm = viewModel()
        vm.onDoubleTap("r1")
        vm.onDoubleTap("r1")
        assertEquals(listOf("like:r1"), engagement.actions)
        assertTrue(vm.reel("r1").engagement.likedByMe)
    }

    @Test
    fun `a failed like is reverted and reported`() {
        val vm = viewModel()
        engagement.error = EngagementError.RateLimited
        vm.onLike("r1")
        assertFalse(vm.reel("r1").engagement.likedByMe)
        assertEquals(2, vm.reel("r1").engagement.likeCount)
        assertEquals(EngagementError.RateLimited, vm.state.actionError)
    }

    @Test
    fun `saving toggles and a failure reverts`() {
        val vm = viewModel()
        vm.onSave("r2")
        assertTrue(vm.reel("r2").engagement.savedByMe)
        engagement.error = EngagementError.Network
        vm.onSave("r2")
        assertTrue(vm.reel("r2").engagement.savedByMe)
        assertEquals(EngagementError.Network, vm.state.actionError)
    }

    @Test
    fun `mute toggles`() {
        val vm = viewModel()
        vm.toggleMute()
        assertTrue(vm.state.muted)
        vm.toggleMute()
        assertFalse(vm.state.muted)
    }

    @Test
    fun `following hides the button for that author everywhere`() {
        val vm = viewModel()
        val r = vm.reel("r1")
        assertTrue(vm.state.showFollow(r))
        vm.onFollow(r.author.id)
        assertEquals(listOf("follow:${r.author.id}"), follows.actions)
        assertFalse(vm.state.showFollow(r))
        vm.onFollow(r.author.id)
        assertEquals(1, follows.actions.size)
    }

    @Test
    fun `a failed follow brings the button back`() {
        follows.error = SocialError.Network
        val vm = viewModel()
        val r = vm.reel("r1")
        vm.onFollow(r.author.id)
        assertTrue(vm.state.showFollow(r))
        assertEquals(EngagementError.Network, vm.state.actionError)
    }

    @Test
    fun `following an account that is gone brings the button back`() {
        follows.followResult = FollowResult.NotFound
        val vm = viewModel()
        val r = vm.reel("r1")
        vm.onFollow(r.author.id)
        assertTrue(vm.state.showFollow(r))
        assertEquals(EngagementError.NotFound, vm.state.actionError)
    }

    @Test
    fun `no follow button on my own reels or authors I follow`() {
        reels.firstPage = ReelPage(listOf(reel("r1", following = true), reel("me").copy(author = reel("x").author.copy(id = "me"))), null)
        val vm = viewModel()
        assertFalse(vm.state.showFollow(vm.state.reels!![0]))
        assertFalse(vm.state.showFollow(vm.state.reels!![1]))
    }
}
