package com.reelcounter.feature.post

import androidx.lifecycle.SavedStateHandle
import com.reelcounter.core.domain.auth.AuthState
import com.reelcounter.core.domain.social.EngagementError
import com.reelcounter.core.model.CommentCursor
import com.reelcounter.core.model.CommentLimits
import com.reelcounter.core.model.CommentPage
import com.reelcounter.core.model.PostEngagement
import com.reelcounter.core.testing.FakeAuthRepository
import com.reelcounter.core.testing.FakeEngagementRepository
import com.reelcounter.core.testing.MainDispatcherRule
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PostDetailViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = FakeEngagementRepository().apply {
        engagementByPost["p1"] = PostEngagement("p1", likeCount = 5, commentCount = 2, shareCount = 0, saveCount = 1, likedByMe = false, savedByMe = false)
        commentPages[null] = CommentPage(listOf(comment("c1", replies = 2), comment("c2")), null)
    }
    private val auth = FakeAuthRepository(AuthState.SignedIn("u-c1", "me@example.com"))

    private fun viewModel() = PostDetailViewModel(SavedStateHandle(mapOf("postId" to "p1")), repository, auth)

    private val PostDetailViewModel.state get() = uiState.value

    @Test
    fun `loads the counts and the first comments`() {
        val state = viewModel().state
        assertEquals(5, state.engagement?.likeCount)
        assertEquals(listOf("c1", "c2"), state.comments?.map { it.id })
        assertFalse(state.notFound)
    }

    @Test
    fun `a post that cannot be seen shows as not found`() {
        repository.engagementByPost.clear()
        val state = viewModel().state
        assertTrue(state.notFound)
        assertNull(state.engagement)
    }

    @Test
    fun `a failed load is reported and can be retried`() {
        repository.error = EngagementError.Network
        val vm = viewModel()
        assertEquals(EngagementError.Network, vm.state.loadError)
        assertNull(vm.state.engagement)

        repository.error = null
        vm.load()
        assertNull(vm.state.loadError)
        assertEquals(5, vm.state.engagement?.likeCount)
    }

    @Test
    fun `liking updates at once and settles on the server count`() {
        repository.likeCounts["p1"] = 9 // someone else liked meanwhile
        val vm = viewModel()
        vm.onLikeClick()

        assertTrue(vm.state.engagement!!.likedByMe)
        assertEquals(10, vm.state.engagement!!.likeCount)
        assertEquals(listOf("like:p1"), repository.actions.filter { it.startsWith("like") })
    }

    @Test
    fun `unliking goes back down`() {
        repository.engagementByPost["p1"] = repository.engagementByPost.getValue("p1").copy(likedByMe = true)
        repository.likeCounts["p1"] = 5
        val vm = viewModel()
        vm.onLikeClick()

        assertFalse(vm.state.engagement!!.likedByMe)
        assertEquals(4, vm.state.engagement!!.likeCount)
        assertTrue("unlike:p1" in repository.actions)
    }

    @Test
    fun `a failed like is undone and reported`() {
        val vm = viewModel()
        repository.error = EngagementError.RateLimited
        vm.onLikeClick()

        assertFalse(vm.state.engagement!!.likedByMe)
        assertEquals(5, vm.state.engagement!!.likeCount)
        assertEquals(EngagementError.RateLimited, vm.state.actionError)
        vm.dismissActionError()
        assertNull(vm.state.actionError)
    }

    @Test
    fun `saving and unsaving flip the bookmark and its count`() {
        val vm = viewModel()
        vm.onSaveClick()
        assertTrue(vm.state.engagement!!.savedByMe)
        assertEquals(2, vm.state.engagement!!.saveCount)

        vm.onSaveClick()
        assertFalse(vm.state.engagement!!.savedByMe)
        assertEquals(listOf("save:p1", "unsave:p1"), repository.actions.filter { it.contains("save") })
    }

    @Test
    fun `a failed save is undone`() {
        val vm = viewModel()
        repository.error = EngagementError.Network
        vm.onSaveClick()
        assertFalse(vm.state.engagement!!.savedByMe)
        assertEquals(1, vm.state.engagement!!.saveCount)
        assertEquals(EngagementError.Network, vm.state.actionError)
    }

    @Test
    fun `posting a comment clears the draft and reloads`() {
        val vm = viewModel()
        vm.onDraftChange("  Love it  ")
        assertTrue(vm.state.canSend)
        vm.send()

        assertEquals("", vm.state.draft)
        assertFalse(vm.state.sending)
        assertTrue("add:p1::Love it" in repository.actions)
    }

    @Test
    fun `blank and oversized drafts cannot be sent`() {
        val vm = viewModel()
        vm.onDraftChange("   ")
        assertFalse(vm.state.canSend)
        vm.send()
        assertTrue(repository.actions.none { it.startsWith("add") })

        vm.onDraftChange("x".repeat(CommentLimits.MAX_BODY + 1))
        assertTrue(vm.state.draftTooLong)
        assertFalse(vm.state.canSend)
    }

    @Test
    fun `a failed comment keeps the draft`() {
        val vm = viewModel()
        vm.onDraftChange("hello")
        repository.error = EngagementError.NotFound
        vm.send()

        assertEquals("hello", vm.state.draft)
        assertFalse(vm.state.sending)
        assertEquals(EngagementError.NotFound, vm.state.actionError)
    }

    @Test
    fun `replying to a reply targets its top-level comment`() {
        val vm = viewModel()
        val reply = repository.comment("r1", parentId = "c1")
        vm.onReplyTo(reply)
        assertEquals("c1", vm.state.replyingTo?.id)
        vm.cancelReply()
        assertNull(vm.state.replyingTo)
    }

    @Test
    fun `sending a reply goes under the parent and opens its replies`() {
        repository.commentPages["c1"] = CommentPage(listOf(repository.comment("r1", parentId = "c1")), null)
        val vm = viewModel()
        vm.onReplyTo(vm.state.comments!!.first())
        vm.onDraftChange("thanks")
        vm.send()

        assertTrue("add:p1:c1:thanks" in repository.actions)
        assertNull(vm.state.replyingTo)
        assertTrue(vm.state.replies.getValue("c1").expanded)
        assertEquals(listOf("r1"), vm.state.replies.getValue("c1").replies.map { it.id })
    }

    @Test
    fun `replies load once, hide and show again without reloading`() {
        repository.commentPages["c1"] = CommentPage(listOf(repository.comment("r1", parentId = "c1")), null)
        val vm = viewModel()
        val parent = vm.state.comments!!.first()

        vm.onToggleReplies(parent)
        assertTrue(vm.state.replies.getValue("c1").expanded)
        vm.onToggleReplies(parent)
        assertFalse(vm.state.replies.getValue("c1").expanded)
        vm.onToggleReplies(parent)

        assertTrue(vm.state.replies.getValue("c1").expanded)
        assertEquals(1, repository.actions.count { it == "comments:c1:" })
    }

    @Test
    fun `more comments are appended without duplicates`() {
        repository.commentPages[null] = CommentPage(listOf(repository.comment("c1"), repository.comment("c2")), CommentCursor("t", "c2"))
        repository.commentPagesAfter["c2"] = CommentPage(listOf(repository.comment("c2"), repository.comment("c3")), null)
        val vm = viewModel()
        vm.loadMore()

        assertEquals(listOf("c1", "c2", "c3"), vm.state.comments?.map { it.id })
        assertNull(vm.state.next)
        assertFalse(vm.state.loadingMore)
    }

    @Test
    fun `liking a comment is optimistic and reverts on failure`() {
        val vm = viewModel()
        val c2 = vm.state.comments!!.last()
        vm.onCommentLike(c2)
        assertTrue(vm.state.comments!!.last().likedByMe)
        assertEquals(1, vm.state.comments!!.last().likeCount)

        val liked = vm.state.comments!!.last()
        repository.error = EngagementError.Network
        vm.onCommentLike(liked)
        assertTrue(vm.state.comments!!.last().likedByMe)
        assertEquals(1, vm.state.comments!!.last().likeCount)
        assertEquals(EngagementError.Network, vm.state.actionError)
    }

    @Test
    fun `a reply can be liked too`() {
        repository.commentPages["c1"] = CommentPage(listOf(repository.comment("r1", parentId = "c1")), null)
        val vm = viewModel()
        vm.onToggleReplies(vm.state.comments!!.first())
        vm.onCommentLike(vm.state.replies.getValue("c1").replies.first())

        assertTrue(vm.state.replies.getValue("c1").replies.first().likedByMe)
    }

    @Test
    fun `deleting a comment removes it and its replies and refreshes the counts`() {
        repository.commentPages["c1"] = CommentPage(listOf(repository.comment("r1", parentId = "c1")), null)
        val vm = viewModel()
        vm.onToggleReplies(vm.state.comments!!.first())
        vm.onDelete(vm.state.comments!!.first())

        assertEquals(listOf("c2"), vm.state.comments?.map { it.id })
        assertFalse("c1" in vm.state.replies)
        assertTrue("delete:c1" in repository.actions)
    }

    @Test
    fun `a failed delete leaves the comment and reports`() {
        val vm = viewModel()
        repository.error = EngagementError.Network
        vm.onDelete(vm.state.comments!!.first())

        // The failure also clears nothing: the list is still the one loaded at the start.
        assertEquals(listOf("c1", "c2"), vm.state.comments?.map { it.id })
        assertEquals(EngagementError.Network, vm.state.actionError)
    }

    @Test
    fun `the viewer id comes from the signed-in user`() {
        assertEquals("u-c1", viewModel().state.viewerId)
    }
}
