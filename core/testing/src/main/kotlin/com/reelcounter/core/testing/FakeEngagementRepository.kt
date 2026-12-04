package com.reelcounter.core.testing

import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.domain.social.EngagementError
import com.reelcounter.core.domain.social.EngagementRepository
import com.reelcounter.core.model.Comment
import com.reelcounter.core.model.CommentCursor
import com.reelcounter.core.model.CommentPage
import com.reelcounter.core.model.PostEngagement

class FakeEngagementRepository : EngagementRepository {
    var likeCounts = mutableMapOf<String, Int>()
    var shareCounts = mutableMapOf<String, Int>()
    var engagementByPost = mutableMapOf<String, PostEngagement>()
    var commentPages = mutableMapOf<String?, CommentPage>()

    /** Pages after a cursor, keyed by the cursor's comment id. */
    var commentPagesAfter = mutableMapOf<String, CommentPage>()
    var newCommentId = "new-comment"

    /** When set, every call fails with it. */
    var error: EngagementError? = null

    /** Each action as "name:id", in order. */
    val actions = mutableListOf<String>()

    private fun <T> result(value: T): Outcome<T, EngagementError> = error?.let { Outcome.Failure(it) } ?: Outcome.Success(value)

    override suspend fun like(postId: String): Outcome<Int, EngagementError> {
        actions += "like:$postId"
        return result((likeCounts[postId] ?: 0) + 1).also { if (error == null) likeCounts[postId] = (likeCounts[postId] ?: 0) + 1 }
    }

    override suspend fun unlike(postId: String): Outcome<Int, EngagementError> {
        actions += "unlike:$postId"
        return result(((likeCounts[postId] ?: 1) - 1).coerceAtLeast(0)).also { if (error == null) likeCounts[postId] = ((likeCounts[postId] ?: 1) - 1).coerceAtLeast(0) }
    }

    override suspend fun save(postId: String): Outcome<Unit, EngagementError> {
        actions += "save:$postId"
        return result(Unit)
    }

    override suspend fun unsave(postId: String): Outcome<Unit, EngagementError> {
        actions += "unsave:$postId"
        return result(Unit)
    }

    override suspend fun share(postId: String): Outcome<Int, EngagementError> {
        actions += "share:$postId"
        val next = (shareCounts[postId] ?: 0) + 1
        return result(next).also { if (error == null) shareCounts[postId] = next }
    }

    override suspend fun engagement(postIds: Collection<String>): Outcome<Map<String, PostEngagement>, EngagementError> =
        result(engagementByPost.filterKeys { it in postIds })

    override suspend fun comments(postId: String, parentId: String?, after: CommentCursor?): Outcome<CommentPage, EngagementError> {
        actions += "comments:${parentId ?: postId}:${after?.id.orEmpty()}"
        val page = if (after != null) commentPagesAfter[after.id] else commentPages[parentId]
        return result(page ?: CommentPage(emptyList(), null))
    }

    override suspend fun addComment(postId: String, body: String, parentId: String?): Outcome<String, EngagementError> {
        actions += "add:$postId:${parentId.orEmpty()}:$body"
        return result(newCommentId)
    }

    override suspend fun deleteComment(commentId: String): Outcome<Unit, EngagementError> {
        actions += "delete:$commentId"
        return result(Unit)
    }

    override suspend fun likeComment(commentId: String): Outcome<Int, EngagementError> {
        actions += "likeComment:$commentId"
        return result(1)
    }

    override suspend fun unlikeComment(commentId: String): Outcome<Int, EngagementError> {
        actions += "unlikeComment:$commentId"
        return result(0)
    }

    fun comment(id: String, postId: String = "p1", parentId: String? = null, likes: Int = 0, replies: Int = 0, liked: Boolean = false) =
        Comment(
            id, postId, com.reelcounter.core.model.UserSummary("u-$id", "user_$id", null, null), parentId,
            "body $id", likes, replies, liked, "2026-12-04T10:00:0${id.length % 10}Z",
        )
}
