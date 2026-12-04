package com.reelcounter.feature.friends.follow

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.domain.auth.AuthRepository
import com.reelcounter.core.domain.auth.AuthState
import com.reelcounter.core.domain.social.FollowRepository
import com.reelcounter.core.domain.social.FollowResult
import com.reelcounter.core.domain.social.SocialError
import com.reelcounter.core.model.FollowCursor
import com.reelcounter.core.model.FollowEntry
import com.reelcounter.core.model.FollowState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class FollowTab { Followers, Following }

/** One tab's list. [entries] is null until the first page arrives. */
data class FollowListState(
    val entries: List<FollowEntry>? = null,
    val next: FollowCursor? = null,
    val loadingMore: Boolean = false,
    val error: SocialError? = null,
)

data class FollowListUiState(
    val tab: FollowTab = FollowTab.Followers,
    val followers: FollowListState = FollowListState(),
    val following: FollowListState = FollowListState(),
    /** Whose lists these are the signed-in user's own? Hides the follow button on their own row. */
    val viewerId: String? = null,
    /** Users with a follow/unfollow in flight. */
    val busyIds: Set<String> = emptySet(),
    /** One-off failure of a follow action, shown as a snackbar. */
    val actionError: SocialError? = null,
    /** The server said the account doesn't exist or is blocked. */
    val actionNotFound: Boolean = false,
) {
    val current: FollowListState get() = if (tab == FollowTab.Followers) followers else following
}

@HiltViewModel
class FollowListViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: FollowRepository,
    authRepository: AuthRepository,
) : ViewModel() {

    private val viewerId = (authRepository.authState.value as? AuthState.SignedIn)?.userId

    // Navigation stores route fields under their property names. No userId means the signed-in user.
    private val userId: String = savedStateHandle.get<String>("userId") ?: checkNotNull(viewerId)

    private val state = MutableStateFlow(
        FollowListUiState(
            tab = if (savedStateHandle.get<Boolean>("showFollowing") == true) FollowTab.Following else FollowTab.Followers,
            viewerId = viewerId,
        ),
    )
    val uiState: StateFlow<FollowListUiState> = state.asStateFlow()

    init {
        load(FollowTab.Followers)
        load(FollowTab.Following)
    }

    fun onTabSelected(tab: FollowTab) = state.update { it.copy(tab = tab) }

    fun retry() = load(state.value.tab)

    fun loadMore() {
        val tab = state.value.tab
        val list = state.value.listOf(tab)
        val cursor = list.next ?: return
        if (list.loadingMore) return
        update(tab) { it.copy(loadingMore = true) }
        viewModelScope.launch {
            when (val result = fetch(tab, cursor)) {
                is Outcome.Success -> update(tab) {
                    it.copy(
                        entries = it.entries.orEmpty() + result.value.entries.filterNot { e -> it.entries.orEmpty().any { old -> old.user.id == e.user.id } },
                        next = result.value.next,
                        loadingMore = false,
                    )
                }
                // Keep what's shown; the next scroll to the end tries again.
                is Outcome.Failure -> update(tab) { it.copy(loadingMore = false) }
            }
        }
    }

    /** Follow, or unfollow / cancel the request, depending on where things stand. */
    fun toggleFollow(entry: FollowEntry) {
        val id = entry.user.id
        if (id in state.value.busyIds) return
        state.update { it.copy(busyIds = it.busyIds + id) }
        viewModelScope.launch {
            val newState: FollowState? = when (entry.state) {
                FollowState.None -> when (val r = repository.follow(id)) {
                    is Outcome.Success -> when (r.value) {
                        FollowResult.Following -> FollowState.Following
                        FollowResult.Requested -> FollowState.Requested
                        FollowResult.NotFound -> {
                            state.update { it.copy(actionNotFound = true) }
                            null
                        }
                    }
                    is Outcome.Failure -> {
                        state.update { it.copy(actionError = r.error) }
                        null
                    }
                }
                FollowState.Requested, FollowState.Following -> when (val r = repository.unfollow(id)) {
                    is Outcome.Success -> FollowState.None
                    is Outcome.Failure -> {
                        state.update { it.copy(actionError = r.error) }
                        null
                    }
                }
            }
            state.update { current ->
                current.copy(
                    busyIds = current.busyIds - id,
                    followers = current.followers.withState(id, newState),
                    following = current.following.withState(id, newState),
                )
            }
        }
    }

    fun onActionMessageShown() = state.update { it.copy(actionError = null, actionNotFound = false) }

    private fun load(tab: FollowTab) {
        update(tab) { it.copy(error = null) }
        viewModelScope.launch {
            when (val result = fetch(tab, null)) {
                is Outcome.Success -> update(tab) { FollowListState(entries = result.value.entries, next = result.value.next) }
                is Outcome.Failure -> update(tab) { it.copy(error = result.error) }
            }
        }
    }

    private suspend fun fetch(tab: FollowTab, after: FollowCursor?) =
        if (tab == FollowTab.Followers) repository.followers(userId, after) else repository.following(userId, after)

    private fun update(tab: FollowTab, transform: (FollowListState) -> FollowListState) = state.update {
        if (tab == FollowTab.Followers) it.copy(followers = transform(it.followers)) else it.copy(following = transform(it.following))
    }

    private fun FollowListUiState.listOf(tab: FollowTab) = if (tab == FollowTab.Followers) followers else following

    private fun FollowListState.withState(id: String, newState: FollowState?): FollowListState =
        if (newState == null || entries == null) this
        else copy(entries = entries.map { if (it.user.id == id) it.copy(state = newState) else it })
}
