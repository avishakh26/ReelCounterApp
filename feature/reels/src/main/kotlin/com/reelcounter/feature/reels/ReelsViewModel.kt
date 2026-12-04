package com.reelcounter.feature.reels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.domain.auth.AuthRepository
import com.reelcounter.core.domain.auth.AuthState
import com.reelcounter.core.domain.social.EngagementError
import com.reelcounter.core.domain.social.EngagementRepository
import com.reelcounter.core.domain.social.FollowRepository
import com.reelcounter.core.domain.social.FollowResult
import com.reelcounter.core.domain.social.ReelsRepository
import com.reelcounter.core.domain.social.SocialError
import com.reelcounter.core.model.PostEngagement
import com.reelcounter.core.model.Reel
import com.reelcounter.core.model.ReelCursor
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ReelsUiState(
    /** Null until the first page arrives. */
    val reels: List<Reel>? = null,
    val next: ReelCursor? = null,
    val loadingMore: Boolean = false,
    val refreshing: Boolean = false,
    /** The feed couldn't load and there is nothing to show. */
    val error: SocialError? = null,
    val muted: Boolean = false,
    /** Authors the user asked to follow from a reel (followed or requested): the button goes away. */
    val followedAuthors: Set<String> = emptySet(),
    val myId: String? = null,
    /** A failed action, shown once. */
    val actionError: EngagementError? = null,
) {
    fun showFollow(reel: Reel): Boolean = !reel.followingAuthor && reel.author.id != myId && reel.author.id !in followedAuthors
}

@HiltViewModel
class ReelsViewModel @Inject constructor(
    private val reelsRepository: ReelsRepository,
    private val engagement: EngagementRepository,
    private val follows: FollowRepository,
    auth: AuthRepository,
) : ViewModel() {

    private val state = MutableStateFlow(ReelsUiState(myId = (auth.authState.value as? AuthState.SignedIn)?.userId))
    val uiState: StateFlow<ReelsUiState> = state.asStateFlow()

    /** Reels already counted as seen in this session; the server counts a viewer once anyway. */
    private val viewed = mutableSetOf<String>()
    private val busy = mutableSetOf<String>()

    init {
        refresh()
    }

    fun refresh() {
        if (state.value.refreshing) return
        state.update { it.copy(refreshing = true, error = null) }
        viewModelScope.launch {
            when (val result = reelsRepository.page()) {
                is Outcome.Success -> state.update { it.copy(reels = result.value.reels, next = result.value.next, refreshing = false) }
                is Outcome.Failure -> state.update {
                    if (it.reels == null) it.copy(refreshing = false, error = result.error)
                    else it.copy(refreshing = false, actionError = result.error.asEngagement())
                }
            }
        }
    }

    /** The reel at [index] is now the one on screen: count the view and fetch more when near the end. */
    fun onReelShown(index: Int) {
        val reels = state.value.reels ?: return
        val reel = reels.getOrNull(index) ?: return
        if (viewed.add(reel.id)) {
            viewModelScope.launch {
                val result = reelsRepository.recordView(reel.id)
                if (result is Outcome.Success) updateReel(reel.id) { it.copy(viewCount = result.value) }
                // A failed view count is not worth bothering the user with.
            }
        }
        if (index >= reels.size - 3) loadMore()
    }

    fun loadMore() {
        val current = state.value
        val cursor = current.next ?: return
        if (current.loadingMore || current.refreshing) return
        state.update { it.copy(loadingMore = true) }
        viewModelScope.launch {
            when (val result = reelsRepository.page(cursor)) {
                is Outcome.Success -> state.update {
                    val seen = it.reels.orEmpty().map(Reel::id).toSet()
                    it.copy(reels = it.reels.orEmpty() + result.value.reels.filter { r -> r.id !in seen }, next = result.value.next, loadingMore = false)
                }
                is Outcome.Failure -> state.update { it.copy(loadingMore = false, actionError = result.error.asEngagement()) }
            }
        }
    }

    fun toggleMute() = state.update { it.copy(muted = !it.muted) }

    fun onLike(reelId: String) {
        val before = find(reelId)?.engagement ?: return
        if (!busy.add("like:$reelId")) return
        val liking = !before.likedByMe
        updateEngagement(reelId) { it.copy(likedByMe = liking, likeCount = (it.likeCount + if (liking) 1 else -1).coerceAtLeast(0)) }
        viewModelScope.launch {
            when (val result = if (liking) engagement.like(reelId) else engagement.unlike(reelId)) {
                is Outcome.Success -> updateEngagement(reelId) { it.copy(likeCount = result.value) }
                is Outcome.Failure -> {
                    updateEngagement(reelId) { it.copy(likedByMe = before.likedByMe, likeCount = before.likeCount) }
                    state.update { it.copy(actionError = result.error) }
                }
            }
            busy.remove("like:$reelId")
        }
    }

    /** A double tap only ever likes, never unlikes. */
    fun onDoubleTap(reelId: String) {
        if (find(reelId)?.engagement?.likedByMe == false) onLike(reelId)
    }

    fun onSave(reelId: String) {
        val before = find(reelId)?.engagement ?: return
        if (!busy.add("save:$reelId")) return
        val saving = !before.savedByMe
        updateEngagement(reelId) { it.copy(savedByMe = saving, saveCount = (it.saveCount + if (saving) 1 else -1).coerceAtLeast(0)) }
        viewModelScope.launch {
            val result = if (saving) engagement.save(reelId) else engagement.unsave(reelId)
            if (result is Outcome.Failure) {
                updateEngagement(reelId) { it.copy(savedByMe = before.savedByMe, saveCount = before.saveCount) }
                state.update { it.copy(actionError = result.error) }
            }
            busy.remove("save:$reelId")
        }
    }

    fun onFollow(authorId: String) {
        if (authorId in state.value.followedAuthors || !busy.add("follow:$authorId")) return
        state.update { it.copy(followedAuthors = it.followedAuthors + authorId) }
        viewModelScope.launch {
            val result = follows.follow(authorId)
            val failed = result is Outcome.Failure || (result as? Outcome.Success)?.value == FollowResult.NotFound
            if (failed) {
                state.update {
                    it.copy(
                        followedAuthors = it.followedAuthors - authorId,
                        actionError = (result as? Outcome.Failure)?.error?.asEngagement() ?: EngagementError.NotFound,
                    )
                }
            }
            busy.remove("follow:$authorId")
        }
    }

    fun dismissActionError() = state.update { it.copy(actionError = null) }

    private fun find(id: String) = state.value.reels?.firstOrNull { it.id == id }

    private fun updateReel(id: String, transform: (Reel) -> Reel) =
        state.update { s -> s.copy(reels = s.reels?.map { if (it.id == id) transform(it) else it }) }

    private fun updateEngagement(id: String, transform: (PostEngagement) -> PostEngagement) =
        updateReel(id) { it.copy(engagement = transform(it.engagement)) }

    private fun SocialError.asEngagement(): EngagementError = when (this) {
        SocialError.Network -> EngagementError.Network
        SocialError.RateLimited -> EngagementError.RateLimited
        SocialError.NotSignedIn -> EngagementError.NotSignedIn
        SocialError.ServerOutdated -> EngagementError.ServerOutdated
        is SocialError.Unknown -> EngagementError.Unknown(code)
    }
}
