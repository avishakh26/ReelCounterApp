package com.reelcounter.core.data.social

import com.reelcounter.core.data.error.isServerOutdated
import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.domain.map
import com.reelcounter.core.domain.social.EngagementError
import com.reelcounter.core.domain.social.EngagementRepository
import com.reelcounter.core.model.Comment
import com.reelcounter.core.model.CommentCursor
import com.reelcounter.core.model.CommentPage
import com.reelcounter.core.model.PostEngagement
import com.reelcounter.core.model.UserSummary
import com.reelcounter.core.model.normalizeComment
import com.reelcounter.core.network.RemoteException
import com.reelcounter.core.network.SupabaseConfig
import com.reelcounter.core.network.social.EngagementRemoteDataSource
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
internal class DefaultEngagementRepository @Inject constructor(
    private val remote: EngagementRemoteDataSource,
    private val config: SupabaseConfig,
) : EngagementRepository {

    override suspend fun like(postId: String) = call { remote.likePost(postId) }
    override suspend fun unlike(postId: String) = call { remote.unlikePost(postId) }
    override suspend fun save(postId: String) = call { remote.savePost(postId) }
    override suspend fun unsave(postId: String) = call { remote.unsavePost(postId) }
    override suspend fun share(postId: String) = call { remote.sharePost(postId) }

    override suspend fun engagement(postIds: Collection<String>): Outcome<Map<String, PostEngagement>, EngagementError> {
        val ids = postIds.distinct().take(MAX_BATCH)
        if (ids.isEmpty()) return Outcome.Success(emptyMap())
        return call { remote.engagement(ids) }.map { rows ->
            rows.associate {
                it.postId to PostEngagement(it.postId, it.likeCount, it.commentCount, it.shareCount, it.saveCount, it.likedByMe, it.savedByMe)
            }
        }
    }

    override suspend fun comments(postId: String, parentId: String?, after: CommentCursor?): Outcome<CommentPage, EngagementError> =
        call { remote.comments(postId, parentId, PAGE_SIZE, after?.createdAt, after?.id) }.map { rows ->
            val comments = rows.map {
                Comment(
                    id = it.id,
                    postId = it.postId,
                    author = UserSummary(it.authorId, it.username, it.displayName, it.avatarPath?.let(remote::avatarUrl)),
                    parentId = it.parentId,
                    body = it.body,
                    likeCount = it.likeCount,
                    replyCount = it.replyCount,
                    likedByMe = it.likedByMe,
                    createdAt = it.createdAt,
                )
            }
            // A full page may have more behind it; a short one is the end.
            CommentPage(comments, if (comments.size >= PAGE_SIZE) comments.last().let { CommentCursor(it.createdAt, it.id) } else null)
        }

    override suspend fun addComment(postId: String, body: String, parentId: String?): Outcome<String, EngagementError> {
        // Checked here too so an obviously bad comment never costs a round trip.
        val text = normalizeComment(body) ?: return Outcome.Failure(EngagementError.InvalidComment)
        return call { remote.addComment(postId, text, parentId) }
    }

    override suspend fun deleteComment(commentId: String) = call { remote.deleteComment(commentId) }
    override suspend fun likeComment(commentId: String) = call { remote.likeComment(commentId) }
    override suspend fun unlikeComment(commentId: String) = call { remote.unlikeComment(commentId) }

    private suspend fun <T> call(block: suspend () -> T): Outcome<T, EngagementError> {
        if (!config.isConfigured) return Outcome.Failure(EngagementError.Unknown("not_configured"))
        return try {
            Outcome.Success(block())
        } catch (e: RemoteException) {
            Outcome.Failure(e.toEngagementError())
        }
    }

    private companion object {
        const val PAGE_SIZE = 20
        const val MAX_BATCH = 100
    }
}

internal fun RemoteException.toEngagementError(): EngagementError = when (kind) {
    RemoteException.Kind.Network, RemoteException.Kind.Timeout -> EngagementError.Network
    RemoteException.Kind.Database -> when (code) {
        "RC002" -> EngagementError.RateLimited
        "42501" -> EngagementError.NotSignedIn
        "RC003" -> when (details.firstOrNull()) {
            "invalid_body" -> EngagementError.InvalidComment
            // post_not_found, comment_not_found and invalid_parent all mean "that is gone or off limits".
            else -> EngagementError.NotFound
        }
        else -> if (isServerOutdated()) EngagementError.ServerOutdated else EngagementError.Unknown(code)
    }
    RemoteException.Kind.Auth, RemoteException.Kind.Server, RemoteException.Kind.Unknown -> EngagementError.Unknown(code)
}
