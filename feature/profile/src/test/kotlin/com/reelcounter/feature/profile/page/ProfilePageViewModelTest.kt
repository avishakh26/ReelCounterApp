package com.reelcounter.feature.profile.page

import androidx.lifecycle.SavedStateHandle
import com.reelcounter.core.domain.auth.AuthState
import com.reelcounter.core.domain.social.FollowResult
import com.reelcounter.core.domain.social.SocialError
import com.reelcounter.core.model.FollowRelationship
import com.reelcounter.core.model.FollowState
import com.reelcounter.core.model.GridCursor
import com.reelcounter.core.model.GridPage
import com.reelcounter.core.testing.FakeAuthRepository
import com.reelcounter.core.testing.FakeFollowRepository
import com.reelcounter.core.testing.FakeProfilePageRepository
import com.reelcounter.core.testing.FakeProfilePageRepository.Companion.overview as profileOf
import com.reelcounter.core.testing.FakeProfilePageRepository.Companion.tile
import com.reelcounter.core.testing.MainDispatcherRule
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProfilePageViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val profiles = FakeProfilePageRepository().apply {
        overviews["me"] = profileOf("me")
        overviews["ann"] = profileOf("ann")
        overviews["priv"] = profileOf("priv", posts = null, canView = false, isPrivate = true)
        firstPage = GridPage(listOf(tile("p1"), tile("p2", video = true)), GridCursor("t", "p2"))
        pagesAfter["p2"] = GridPage(listOf(tile("p2"), tile("p3")), null)
    }
    private val follows = FakeFollowRepository()
    private val auth = FakeAuthRepository(AuthState.SignedIn("me", "me@example.com"))

    private fun viewModel(userId: String? = null) =
        ProfilePageViewModel(SavedStateHandle(if (userId == null) emptyMap() else mapOf("userId" to userId)), profiles, follows, auth)

    private val ProfilePageViewModel.state get() = uiState.value

    @Test
    fun `no id opens my own profile with the grid and no follow state`() {
        val state = viewModel().state
        assertTrue(state.isSelf)
        assertEquals("me", state.overview?.user?.id)
        assertNull(state.relationship)
        assertEquals(listOf("p1", "p2"), state.posts?.map { it.id })
        assertFalse(state.loading)
    }

    @Test
    fun `my own id given explicitly is still me`() {
        assertTrue(viewModel("me").state.isSelf)
    }

    @Test
    fun `another account loads its relationship`() {
        follows.relationships["ann"] = FollowRelationship(FollowState.Following, followsMe = true, blockedByMe = false)
        val state = viewModel("ann").state
        assertFalse(state.isSelf)
        assertEquals(FollowState.Following, state.relationship?.state)
        assertEquals("ann", state.overview?.user?.id)
    }

    @Test
    fun `a missing or blocked account is not found`() {
        val state = viewModel("ghost").state
        assertTrue(state.notFound)
        assertNull(state.overview)
        assertNull(state.posts)
    }

    @Test
    fun `a private account the viewer cannot see shows no grid and asks for no posts`() {
        val state = viewModel("priv").state
        assertNull(state.posts)
        assertNull(state.overview?.postCount)
        assertFalse(profiles.calls.any { it.startsWith("posts:priv") })
    }

    @Test
    fun `a failed first load shows the error and retry recovers`() {
        profiles.overviewError = SocialError.Network
        val vm = viewModel("ann")
        assertEquals(SocialError.Network, vm.state.error)
        assertNull(vm.state.overview)

        profiles.overviewError = null
        vm.refresh()
        assertNull(vm.state.error)
        assertEquals("ann", vm.state.overview?.user?.id)
    }

    @Test
    fun `a failed refresh keeps the profile and reports once`() {
        val vm = viewModel("ann")
        profiles.overviewError = SocialError.Network
        vm.refresh()
        assertEquals("ann", vm.state.overview?.user?.id)
        assertNull(vm.state.error)
        assertEquals(SocialError.Network, vm.state.actionError)
        vm.dismissActionError()
        assertNull(vm.state.actionError)
    }

    @Test
    fun `load more appends tiles without repeats and stops at the end`() {
        val vm = viewModel("ann")
        vm.loadMore()
        assertEquals(listOf("p1", "p2", "p3"), vm.state.posts?.map { it.id })
        assertNull(vm.state.next)
        val calls = profiles.calls.size
        vm.loadMore()
        assertEquals(calls, profiles.calls.size)
    }

    @Test
    fun `a failed grid page reports and keeps the cursor`() {
        val vm = viewModel("ann")
        profiles.postsError = SocialError.Network
        vm.loadMore()
        assertEquals(SocialError.Network, vm.state.actionError)
        assertEquals("p2", vm.state.next?.id)
        assertFalse(vm.state.loadingMore)
    }

    @Test
    fun `following a public account updates the state and reloads the profile`() {
        val vm = viewModel("ann")
        vm.onFollowClick()
        assertEquals(listOf("follow:ann"), follows.actions)
        assertEquals(FollowState.Following, vm.state.relationship?.state)
        assertFalse(vm.state.followBusy)
        assertEquals(2, profiles.calls.count { it == "overview:ann" })
    }

    @Test
    fun `following a private account shows requested`() {
        follows.followResult = FollowResult.Requested
        val vm = viewModel("ann")
        vm.onFollowClick()
        assertEquals(FollowState.Requested, vm.state.relationship?.state)
    }

    @Test
    fun `tapping again unfollows or cancels the request`() {
        follows.relationships["ann"] = FollowRelationship(FollowState.Requested, followsMe = false, blockedByMe = false)
        val vm = viewModel("ann")
        vm.onFollowClick()
        assertEquals(listOf("unfollow:ann"), follows.actions)
        assertEquals(FollowState.None, vm.state.relationship?.state)
    }

    @Test
    fun `a failed follow is reported and nothing changes`() {
        val vm = viewModel("ann")
        follows.error = SocialError.RateLimited
        vm.onFollowClick()
        assertEquals(SocialError.RateLimited, vm.state.actionError)
        assertEquals(FollowState.None, vm.state.relationship?.state)
        assertFalse(vm.state.followBusy)
    }

    @Test
    fun `following an account that vanished turns into not found`() {
        follows.followResult = FollowResult.NotFound
        val vm = viewModel("ann")
        vm.onFollowClick()
        assertTrue(vm.state.notFound)
    }

    @Test
    fun `my own profile has no follow action`() {
        val vm = viewModel()
        vm.onFollowClick()
        assertTrue(follows.actions.isEmpty())
    }
}
