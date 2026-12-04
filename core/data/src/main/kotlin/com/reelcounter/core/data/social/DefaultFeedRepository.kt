package com.reelcounter.core.data.social

import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.domain.map
import com.reelcounter.core.domain.social.FeedRepository
import com.reelcounter.core.domain.social.SocialError
import com.reelcounter.core.model.FeedCursor
import com.reelcounter.core.model.FeedMedia
import com.reelcounter.core.model.FeedPage
import com.reelcounter.core.model.FeedPost
import com.reelcounter.core.model.MediaKind
import com.reelcounter.core.model.PostEngagement
import com.reelcounter.core.model.PostKind
import com.reelcounter.core.model.UserSummary
import com.reelcounter.core.network.RemoteException
import com.reelcounter.core.network.SupabaseConfig
import com.reelcounter.core.network.social.FeedRemoteDataSource
import com.reelcounter.core.network.social.NetworkFeedPost
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
internal class DefaultFeedRepository @Inject constructor(
    private val remote: FeedRemoteDataSource,
    private val config: SupabaseConfig,
) : FeedRepository {

    override suspend fun page(after: FeedCursor?): Outcome<FeedPage, SocialError> {
        if (!config.isConfigured) return Outcome.Failure(SocialError.Unknown("not_configured"))
        return try {
            val rows = remote.homeFeed(PAGE_SIZE, after?.createdAt, after?.id)
            // One round trip signs every file on the page.
            val urls = remote.signedUrls(rows.flatMap { row -> row.media.flatMap { listOfNotNull(it.path, it.thumbnailPath) } })
            val posts = rows.map { it.toPost(urls) }
            // A full page may have more behind it; a short one is the end.
            val next = if (rows.size >= PAGE_SIZE) rows.last().let { FeedCursor(it.createdAt, it.id) } else null
            Outcome.Success(FeedPage(posts, next))
        } catch (e: RemoteException) {
            Outcome.Failure(e.toSocialError())
        }
    }

    private fun NetworkFeedPost.toPost(urls: Map<String, String>): FeedPost = FeedPost(
        id = id,
        author = UserSummary(authorId, username, displayName, avatarPath?.let(remote::avatarUrl)),
        kind = kind.toPostKind(),
        caption = caption,
        location = location,
        engagement = PostEngagement(id, likeCount, commentCount, shareCount, saveCount, likedByMe, savedByMe),
        createdAt = createdAt,
        // A file that couldn't be signed is left out rather than shown broken.
        media = media.mapNotNull { m ->
            val url = urls[m.path] ?: return@mapNotNull null
            FeedMedia(
                type = if (m.type == "video") MediaKind.Video else MediaKind.Image,
                url = url,
                thumbnailUrl = m.thumbnailPath?.let(urls::get),
                width = m.width,
                height = m.height,
                durationMs = m.durationMs,
            )
        },
    )

    private companion object {
        const val PAGE_SIZE = 10
    }
}

internal fun String.toPostKind(): PostKind = when (this) {
    "video" -> PostKind.Video
    "reel" -> PostKind.Reel
    else -> PostKind.Photo
}
