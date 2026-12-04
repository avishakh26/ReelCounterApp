package com.reelcounter.feature.post

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.domain.auth.AuthRepository
import com.reelcounter.core.domain.auth.AuthState
import com.reelcounter.core.domain.social.EngagementError
import com.reelcounter.core.domain.social.EngagementRepository
import com.reelcounter.core.model.Comment
import com.reelcounter.core.model.CommentCursor
import com.reelcounter.core.model.CommentLimits
import com.reelcounter.core.model.PostEngagement
import com.reelcounter.core.model.normalizeComment
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Replies under one top-level comment. Empty until the user opens them. */
data class RepliesState(
    val replies: List<Comment> = emptyList(),
    val next: CommentCursor? = null,
    val loading: Boolean = false,
    val expanded: Boolean = false,
)

data class PostDetailUiState(
    /** Null until the first answer arrives. */
    val engagement: PostEngagement? = null,
    /** The post is gone, private or blocked: the server answers the same way for all three. */
    val notFound: Boolean = false,
    val loadError: EngagementError? = null,
    /** Null until the first page of comments arrives. */
    val comments: List<Comment>? = null,
    val next: CommentCursor? = null,
    val loadingMore: Boolean = false,
    val replies: Map<String, RepliesState> = emptyMap(),
    val draft: String = "",
    val replyingTo: Comment? = null,
    val sending: Boolean = false,
    val viewerId: String? = null,
    /** A failed action, shown once as a snackbar. */
    val actionError: EngagementError? = null,
) {
    val draftTooLong: Boolean get() = draft.trim().length > CommentLimits.MAX_BODY
    val canSend: Boolean get() = !sending && normalizeComment(draft) != null
}

@HiltViewModel
class PostDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: EngagementRepository,
    authRepository: AuthRepository,
) : ViewModel() {

    // Navigation stores route fields under their property names.
    private val postId: String = checkNotNull(savedStateHandle.get<String>("postId"))

    private val state = MutableStateFlow(
        PostDetailUiState(viewerId = (authRepository.authState.value as? AuthState.SignedIn)?.userId),
    )
    val uiState: StateFlow<PostDetailUiState> = state.asStateFlow()

    /** Taps being processed, so a double tap can't send two requests. */
    private val busy = mutableSetOf<String>()

    init {
        load()
    }

    fun load() {
        state.update { it.copy(loadError = null) }
        viewModelScope.launch { loadEngagement() }
        viewModelScope.launch { loadComments() }
    }

    private suspend fun loadEngagement() {
        when (val result = repository.engagement(listOf(postId))) {
            is Outcome.Success -> {
                val found = result.value[postId]
                state.update { it.copy(engagement = found, notFound = found == null) }
            }
            is Outcome.Failure -> state.update { it.copy(loadError = result.error) }
        }
    }

    private suspend fun loadComments() {
        when (val result = repository.comments(postId)) {
            is Outcome.Success -> state.update { it.copy(comments = result.value.comments, next = result.value.next) }
            is Outcome.Failure -> state.update { it.copy(loadError = it.loadError ?: result.error) }
        }
    }

    fun loadMore() {
        val current = state.value
        val cursor = current.next ?: return
        if (current.loadingMore) return
        state.update { it.copy(loadingMore = true) }
        viewModelScope.launch {
            when (val result = repository.comments(postId, after = cursor)) {
                is Outcome.Success -> state.update {
                    val seen = it.comments.orEmpty().map(Comment::id).toSet()
                    it.copy(
                        comments = it.comments.orEmpty() + result.value.comments.filter { c -> c.id !in seen },
                        next = result.value.next,
                        loadingMore = false,
                    )
                }
                is Outcome.Failure -> state.update { it.copy(loadingMore = false, actionError = result.error) }
            }
        }
    }

    // ── Post actions ────────────────────────────────────────────────

    /** Flips the heart at once and settles on the server's count (or flips back on failure). */
    fun onLikeClick() {
        val before = state.value.engagement ?: return
        if (!busy.add(KEY_LIKE)) return
        val liking = !before.likedByMe
        updateEngagement { it.copy(likedByMe = liking, likeCount = (it.likeCount + if (liking) 1 else -1).coerceAtLeast(0)) }
        viewModelScope.launch {
            when (val result = if (liking) repository.like(postId) else repository.unlike(postId)) {
                is Outcome.Success -> updateEngagement { it.copy(likeCount = result.value) }
                is Outcome.Failure -> {
                    updateEngagement { it.copy(likedByMe = before.likedByMe, likeCount = before.likeCount) }
                    state.update { it.copy(actionError = result.error) }
                }
            }
            busy.remove(KEY_LIKE)
        }
    }

    fun onSaveClick() {
        val before = state.value.engagement ?: return
        if (!busy.add(KEY_SAVE)) return
        val saving = !before.savedByMe
        updateEngagement { it.copy(savedByMe = saving, saveCount = (it.saveCount + if (saving) 1 else -1).coerceAtLeast(0)) }
        viewModelScope.launch {
            val result = if (saving) repository.save(postId) else repository.unsave(postId)
            if (result is Outcome.Failure) {
                updateEngagement { it.copy(savedByMe = before.savedByMe, saveCount = before.saveCount) }
                state.update { it.copy(actionError = result.error) }
            }
            busy.remove(KEY_SAVE)
        }
    }

    // ── Comments ────────────────────────────────────────────────────

    fun onDraftChange(text: String) = state.update { it.copy(draft = text) }

    fun onReplyTo(comment: Comment) {
        // Replies go under a top-level comment, so replying to a reply targets its parent.
        val target = comment.parentId?.let { parent -> state.value.comments?.firstOrNull { it.id == parent } } ?: comment
        state.update { it.copy(replyingTo = target) }
    }

    fun cancelReply() = state.update { it.copy(replyingTo = null) }

    fun send() {
        val current = state.value
        val text = normalizeComment(current.draft) ?: return
        if (current.sending) return
        val parent = current.replyingTo
        state.update { it.copy(sending = true) }
        viewModelScope.launch {
            when (val result = repository.addComment(postId, text, parent?.id)) {
                is Outcome.Success -> {
                    state.update { it.copy(draft = "", replyingTo = null, sending = false) }
                    loadEngagement()
                    loadComments()
                    if (parent != null) loadReplies(parent.id)
                }
                is Outcome.Failure -> state.update { it.copy(sending = false, actionError = result.error) }
            }
        }
    }

    fun onCommentLike(comment: Comment) {
        if (!busy.add("c-${comment.id}")) return
        val liking = !comment.likedByMe
        updateComment(comment.id) { it.copy(likedByMe = liking, likeCount = (it.likeCount + if (liking) 1 else -1).coerceAtLeast(0)) }
        viewModelScope.launch {
            when (val result = if (liking) repository.likeComment(comment.id) else repository.unlikeComment(comment.id)) {
                is Outcome.Success -> updateComment(comment.id) { it.copy(likeCount = result.value) }
                is Outcome.Failure -> {
                    updateComment(comment.id) { it.copy(likedByMe = comment.likedByMe, likeCount = comment.likeCount) }
                    state.update { it.copy(actionError = result.error) }
                }
            }
            busy.remove("c-${comment.id}")
        }
    }

    /** Only the user's own comments offer this in the UI; the server also lets the post's author delete any. */
    fun onDelete(comment: Comment) {
        viewModelScope.launch {
            when (val result = repository.deleteComment(comment.id)) {
                is Outcome.Success -> {
                    state.update { s ->
                        s.copy(
                            comments = s.comments?.filter { it.id != comment.id },
                            replies = s.replies.minus(comment.id).mapValues { (_, r) -> r.copy(replies = r.replies.filter { it.id != comment.id }) },
                            replyingTo = s.replyingTo?.takeIf { it.id != comment.id },
                        )
                    }
                    // Counts include replies, so let the server say what's left.
                    loadEngagement()
                }
                is Outcome.Failure -> state.update { it.copy(actionError = result.error) }
            }
        }
    }

    fun onToggleReplies(comment: Comment) {
        val existing = state.value.replies[comment.id]
        if (existing?.expanded == true) {
            state.update { it.copy(replies = it.replies + (comment.id to existing.copy(expanded = false))) }
        } else if (existing != null && existing.replies.isNotEmpty()) {
            state.update { it.copy(replies = it.replies + (comment.id to existing.copy(expanded = true))) }
        } else {
            viewModelScope.launch { loadReplies(comment.id) }
        }
    }

    fun onLoadMoreReplies(comment: Comment) {
        val cursor = state.value.replies[comment.id]?.next ?: return
        viewModelScope.launch { loadReplies(comment.id, after = cursor) }
    }

    private suspend fun loadReplies(parentId: String, after: CommentCursor? = null) {
        val previous = state.value.replies[parentId] ?: RepliesState()
        if (previous.loading) return
        state.update { it.copy(replies = it.replies + (parentId to previous.copy(loading = true, expanded = true))) }
        when (val result = repository.comments(postId, parentId, after)) {
            is Outcome.Success -> state.update {
                val base = if (after == null) emptyList() else previous.replies
                val seen = base.map(Comment::id).toSet()
                it.copy(
                    replies = it.replies + (parentId to RepliesState(
                        replies = base + result.value.comments.filter { c -> c.id !in seen },
                        next = result.value.next,
                        loading = false,
                        expanded = true,
                    )),
                )
            }
            is Outcome.Failure -> state.update {
                it.copy(replies = it.replies + (parentId to previous.copy(loading = false)), actionError = result.error)
            }
        }
    }

    fun dismissActionError() = state.update { it.copy(actionError = null) }

    private fun updateEngagement(transform: (PostEngagement) -> PostEngagement) =
        state.update { s -> s.copy(engagement = s.engagement?.let(transform)) }

    private fun updateComment(id: String, transform: (Comment) -> Comment) = state.update { s ->
        s.copy(
            comments = s.comments?.map { if (it.id == id) transform(it) else it },
            replies = s.replies.mapValues { (_, r) -> r.copy(replies = r.replies.map { if (it.id == id) transform(it) else it }) },
        )
    }

    private companion object {
        const val KEY_LIKE = "like"
        const val KEY_SAVE = "save"
    }
}
