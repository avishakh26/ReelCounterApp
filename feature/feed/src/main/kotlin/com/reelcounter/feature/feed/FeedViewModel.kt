package com.reelcounter.feature.feed

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.domain.social.EngagementError
import com.reelcounter.core.domain.social.EngagementRepository
import com.reelcounter.core.domain.social.FeedRepository
import com.reelcounter.core.domain.social.SocialError
import com.reelcounter.core.model.FeedCursor
import com.reelcounter.core.model.FeedPost
import com.reelcounter.core.model.PostEngagement
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class FeedUiState(
    /** Null until the first page arrives. */
    val posts: List<FeedPost>? = null,
    val next: FeedCursor? = null,
    val loadingMore: Boolean = false,
    val refreshing: Boolean = false,
    /** The feed couldn't load. Shown full-screen only when there is nothing to show yet. */
    val error: SocialError? = null,
    /** A failed like or save, shown once as a snackbar. */
    val actionError: EngagementError? = null,
)

@HiltViewModel
class FeedViewModel @Inject constructor(
    private val feed: FeedRepository,
    private val engagement: EngagementRepository,
) : ViewModel() {

    private val state = MutableStateFlow(FeedUiState())
    val uiState: StateFlow<FeedUiState> = state.asStateFlow()

    /** Taps being processed, so a double tap can't send two requests. */
    private val busy = mutableSetOf<String>()

    init {
        refresh()
    }

    /** Loads the newest posts. The current list stays visible if this fails. */
    fun refresh() {
        if (state.value.refreshing) return
        state.update { it.copy(refreshing = true, error = null) }
        viewModelScope.launch {
            when (val result = feed.page()) {
                is Outcome.Success -> state.update {
                    it.copy(posts = result.value.posts, next = result.value.next, refreshing = false, loadingMore = false)
                }
                is Outcome.Failure -> state.update { it.copy(refreshing = false, error = result.error) }
            }
        }
    }

    /** Coming back to the feed (e.g. from a post) picks up likes and comments made meanwhile. */
    fun onResume() {
        val current = state.value
        if (current.posts != null && !current.refreshing && !current.loadingMore) refresh()
    }

    fun loadMore() {
        val current = state.value
        val cursor = current.next ?: return
        if (current.loadingMore || current.refreshing) return
        state.update { it.copy(loadingMore = true) }
        viewModelScope.launch {
            when (val result = feed.page(cursor)) {
                is Outcome.Success -> state.update {
                    val seen = it.posts.orEmpty().map(FeedPost::id).toSet()
                    it.copy(
                        posts = it.posts.orEmpty() + result.value.posts.filter { p -> p.id !in seen },
                        next = result.value.next,
                        loadingMore = false,
                    )
                }
                is Outcome.Failure -> state.update { it.copy(loadingMore = false, actionError = result.error.asEngagement()) }
            }
        }
    }

    fun onLike(postId: String) {
        val before = find(postId)?.engagement ?: return
        if (!busy.add("like:$postId")) return
        val liking = !before.likedByMe
        update(postId) { it.copy(likedByMe = liking, likeCount = (it.likeCount + if (liking) 1 else -1).coerceAtLeast(0)) }
        viewModelScope.launch {
            when (val result = if (liking) engagement.like(postId) else engagement.unlike(postId)) {
                is Outcome.Success -> update(postId) { it.copy(likeCount = result.value) }
                is Outcome.Failure -> {
                    update(postId) { it.copy(likedByMe = before.likedByMe, likeCount = before.likeCount) }
                    state.update { it.copy(actionError = result.error) }
                }
            }
            busy.remove("like:$postId")
        }
    }

    fun onSave(postId: String) {
        val before = find(postId)?.engagement ?: return
        if (!busy.add("save:$postId")) return
        val saving = !before.savedByMe
        update(postId) { it.copy(savedByMe = saving, saveCount = (it.saveCount + if (saving) 1 else -1).coerceAtLeast(0)) }
        viewModelScope.launch {
            val result = if (saving) engagement.save(postId) else engagement.unsave(postId)
            if (result is Outcome.Failure) {
                update(postId) { it.copy(savedByMe = before.savedByMe, saveCount = before.saveCount) }
                state.update { it.copy(actionError = result.error) }
            }
            busy.remove("save:$postId")
        }
    }

    fun dismissActionError() = state.update { it.copy(actionError = null) }

    private fun find(postId: String) = state.value.posts?.firstOrNull { it.id == postId }

    private fun update(postId: String, transform: (PostEngagement) -> PostEngagement) = state.update { s ->
        s.copy(posts = s.posts?.map { if (it.id == postId) it.copy(engagement = transform(it.engagement)) else it })
    }

    private fun SocialError.asEngagement(): EngagementError = when (this) {
        SocialError.Network -> EngagementError.Network
        SocialError.RateLimited -> EngagementError.RateLimited
        SocialError.NotSignedIn -> EngagementError.NotSignedIn
        SocialError.ServerOutdated -> EngagementError.ServerOutdated
        is SocialError.Unknown -> EngagementError.Unknown(code)
    }
}
