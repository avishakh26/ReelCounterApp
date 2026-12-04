package com.reelcounter.feature.profile.page

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.domain.auth.AuthRepository
import com.reelcounter.core.domain.auth.AuthState
import com.reelcounter.core.domain.social.FollowRepository
import com.reelcounter.core.domain.social.FollowResult
import com.reelcounter.core.domain.social.ProfilePageRepository
import com.reelcounter.core.domain.social.SocialError
import com.reelcounter.core.model.FollowRelationship
import com.reelcounter.core.model.FollowState
import com.reelcounter.core.model.GridCursor
import com.reelcounter.core.model.GridPost
import com.reelcounter.core.model.ProfileOverview
import com.reelcounter.feature.profile.navigation.ProfilePageRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ProfilePageUiState(
    val loading: Boolean = true,
    val overview: ProfileOverview? = null,
    /** The account doesn't exist or a block hides it. */
    val notFound: Boolean = false,
    /** The profile couldn't load (nothing to show yet). */
    val error: SocialError? = null,
    val isSelf: Boolean = false,
    val relationship: FollowRelationship? = null,
    val followBusy: Boolean = false,
    /** Null until the first grid page arrives (or when the content is hidden). */
    val posts: List<GridPost>? = null,
    val next: GridCursor? = null,
    val loadingMore: Boolean = false,
    val refreshing: Boolean = false,
    /** A failed follow or grid page, shown once as a message. */
    val actionError: SocialError? = null,
)

/** One account's profile page: header with stats, follow button, and the post grid. [userId] null = me. */
@HiltViewModel
class ProfilePageViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val profiles: ProfilePageRepository,
    private val follows: FollowRepository,
    private val auth: AuthRepository,
) : ViewModel() {

    private val requested: String? = savedStateHandle.get<String?>(ProfilePageRoute::userId.name)

    private val state = MutableStateFlow(ProfilePageUiState())
    val uiState: StateFlow<ProfilePageUiState> = state.asStateFlow()

    init {
        load()
    }

    private val targetId: String? get() = requested ?: (auth.authState.value as? AuthState.SignedIn)?.userId

    fun refresh() = load()

    /** Coming back from a post or a follow list picks up changed counts. */
    fun onResume() {
        val s = state.value
        if (!s.loading && !s.refreshing && s.overview != null) load()
    }

    private fun load() {
        val id = targetId
        if (id == null) {
            state.update { it.copy(loading = false, error = SocialError.NotSignedIn) }
            return
        }
        if (state.value.refreshing) return
        val self = requested == null || id == (auth.authState.value as? AuthState.SignedIn)?.userId
        state.update { it.copy(refreshing = true, isSelf = self, error = null, notFound = false) }
        viewModelScope.launch {
            when (val result = profiles.overview(id)) {
                is Outcome.Failure -> state.update {
                    it.copy(loading = false, refreshing = false, error = if (it.overview == null) result.error else null,
                        actionError = if (it.overview != null) result.error else null)
                }
                is Outcome.Success -> {
                    val overview = result.value
                    if (overview == null) {
                        state.update { it.copy(loading = false, refreshing = false, overview = null, notFound = true, posts = null) }
                        return@launch
                    }
                    val relationship = if (self) null else (follows.relationship(id) as? Outcome.Success)?.value
                    state.update { it.copy(overview = overview, relationship = if (self) null else relationship ?: it.relationship) }
                    loadGrid(id, overview)
                }
            }
        }
    }

    private suspend fun loadGrid(id: String, overview: ProfileOverview) {
        if (!overview.canViewContent) {
            state.update { it.copy(loading = false, refreshing = false, posts = null, next = null) }
            return
        }
        when (val page = profiles.posts(id)) {
            is Outcome.Success -> state.update {
                it.copy(loading = false, refreshing = false, posts = page.value.posts, next = page.value.next, loadingMore = false)
            }
            is Outcome.Failure -> state.update {
                it.copy(loading = false, refreshing = false, actionError = page.error, posts = it.posts ?: emptyList())
            }
        }
    }

    fun loadMore() {
        val current = state.value
        val cursor = current.next ?: return
        val id = current.overview?.user?.id ?: return
        if (current.loadingMore || current.refreshing) return
        state.update { it.copy(loadingMore = true) }
        viewModelScope.launch {
            when (val page = profiles.posts(id, cursor)) {
                is Outcome.Success -> state.update {
                    val seen = it.posts.orEmpty().map(GridPost::id).toSet()
                    it.copy(posts = it.posts.orEmpty() + page.value.posts.filter { p -> p.id !in seen }, next = page.value.next, loadingMore = false)
                }
                is Outcome.Failure -> state.update { it.copy(loadingMore = false, actionError = page.error) }
            }
        }
    }

    /** Follow, request, unfollow or cancel a request, depending on where things stand. */
    fun onFollowClick() {
        val current = state.value
        val overview = current.overview ?: return
        val relationship = current.relationship ?: return
        if (current.isSelf || current.followBusy) return
        state.update { it.copy(followBusy = true) }
        viewModelScope.launch {
            val done: Boolean = if (relationship.state == FollowState.None) {
                when (val result = follows.follow(overview.user.id)) {
                    is Outcome.Failure -> fail(result.error)
                    is Outcome.Success -> if (result.value == FollowResult.NotFound) {
                        state.update { it.copy(notFound = true, overview = null, posts = null) }
                        false
                    } else {
                        true
                    }
                }
            } else {
                when (val result = follows.unfollow(overview.user.id)) {
                    is Outcome.Failure -> fail(result.error)
                    is Outcome.Success -> true
                }
            }
            state.update { it.copy(followBusy = false) }
            // Counts and, for a private account, whether its posts opened up all changed.
            if (done) load()
        }
    }

    private fun fail(error: SocialError): Boolean {
        state.update { it.copy(actionError = error) }
        return false
    }

    fun dismissActionError() = state.update { it.copy(actionError = null) }
}
