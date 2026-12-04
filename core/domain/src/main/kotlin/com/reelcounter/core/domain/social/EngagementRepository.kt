package com.reelcounter.core.domain.social

import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.model.CommentCursor
import com.reelcounter.core.model.CommentPage
import com.reelcounter.core.model.PostEngagement

/**
 * Likes, saves, shares and comments. The server decides what the user may react to; a post or
 * comment that is gone, private or blocked all look the same ([EngagementError.NotFound]).
 */
interface EngagementRepository {
    /** Each returns the new count from the server so the screen can settle on the true value. */
    suspend fun like(postId: String): Outcome<Int, EngagementError>
    suspend fun unlike(postId: String): Outcome<Int, EngagementError>
    suspend fun save(postId: String): Outcome<Unit, EngagementError>
    suspend fun unsave(postId: String): Outcome<Unit, EngagementError>
    suspend fun share(postId: String): Outcome<Int, EngagementError>

    /** Counts and own state for up to 100 posts; posts the user can't see are missing from the map. */
    suspend fun engagement(postIds: Collection<String>): Outcome<Map<String, PostEngagement>, EngagementError>

    /** Top-level comments (newest first) or, with [parentId], that comment's replies (oldest first). */
    suspend fun comments(postId: String, parentId: String? = null, after: CommentCursor? = null): Outcome<CommentPage, EngagementError>

    /** Returns the new comment's id. [body] must pass `normalizeComment`. */
    suspend fun addComment(postId: String, body: String, parentId: String? = null): Outcome<String, EngagementError>
    suspend fun deleteComment(commentId: String): Outcome<Unit, EngagementError>
    suspend fun likeComment(commentId: String): Outcome<Int, EngagementError>
    suspend fun unlikeComment(commentId: String): Outcome<Int, EngagementError>
}

sealed interface EngagementError {
    data object Network : EngagementError
    data object RateLimited : EngagementError
    data object NotSignedIn : EngagementError
    data object ServerOutdated : EngagementError

    /** The post or comment doesn't exist or can't be seen. */
    data object NotFound : EngagementError

    /** The comment text is empty or too long. */
    data object InvalidComment : EngagementError
    data class Unknown(val code: String?) : EngagementError
}
