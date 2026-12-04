package com.reelcounter.feature.friends.follow

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.domain.social.FollowRepository
import com.reelcounter.core.domain.social.SocialError
import com.reelcounter.core.model.FollowRequest
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class FollowRequestsUiState(
    /** null until the first load finishes. */
    val requests: List<FollowRequest>? = null,
    val error: SocialError? = null,
    val busyIds: Set<String> = emptySet(),
    val actionError: SocialError? = null,
)

@HiltViewModel
class FollowRequestsViewModel @Inject constructor(
    private val repository: FollowRepository,
) : ViewModel() {

    private val state = MutableStateFlow(FollowRequestsUiState())
    val uiState: StateFlow<FollowRequestsUiState> = state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        state.update { it.copy(error = null) }
        viewModelScope.launch {
            when (val result = repository.requests()) {
                is Outcome.Success -> state.update { it.copy(requests = result.value) }
                is Outcome.Failure -> state.update { it.copy(error = result.error) }
            }
        }
    }

    fun accept(userId: String) = respond(userId, accept = true)

    fun decline(userId: String) = respond(userId, accept = false)

    fun onActionErrorShown() = state.update { it.copy(actionError = null) }

    private fun respond(userId: String, accept: Boolean) {
        if (userId in state.value.busyIds) return
        state.update { it.copy(busyIds = it.busyIds + userId) }
        viewModelScope.launch {
            val result = repository.respond(userId, accept)
            state.update { current ->
                current.copy(
                    busyIds = current.busyIds - userId,
                    // Answered (or already gone): either way the request leaves the list.
                    requests = if (result is Outcome.Success) current.requests?.filterNot { it.user.id == userId } else current.requests,
                    actionError = (result as? Outcome.Failure)?.error,
                )
            }
        }
    }
}
