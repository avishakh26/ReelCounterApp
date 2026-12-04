package com.reelcounter.core.data.social

import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.domain.social.EngagementError
import com.reelcounter.core.domain.social.ReelsRepository
import com.reelcounter.core.domain.social.SocialError
import com.reelcounter.core.model.PostEngagement
import com.reelcounter.core.model.Reel
import com.reelcounter.core.model.ReelCursor
import com.reelcounter.core.model.ReelPage
import com.reelcounter.core.model.UserSummary
import com.reelcounter.core.network.RemoteException
import com.reelcounter.core.network.SupabaseConfig
import com.reelcounter.core.network.social.FeedRemoteDataSource
import com.reelcounter.core.network.social.ReelsRemoteDataSource
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
internal class DefaultReelsRepository @Inject constructor(
    private val remote: ReelsRemoteDataSource,
    private val media: FeedRemoteDataSource,
    private val config: SupabaseConfig,
) : ReelsRepository {

    override suspend fun page(after: ReelCursor?): Outcome<ReelPage, SocialError> {
        if (!config.isConfigured) return Outcome.Failure(SocialError.Unknown("not_configured"))
        return try {
            val rows = remote.reelsFeed(PAGE_SIZE, after?.createdAt, after?.id)
            val urls = media.signedUrls(rows.flatMap { listOfNotNull(it.videoPath, it.thumbnailPath) })
            val reels = rows.mapNotNull { row ->
                // A video that couldn't be signed can't play: leave the reel out.
                val video = urls[row.videoPath] ?: return@mapNotNull null
                Reel(
                    id = row.id,
                    author = UserSummary(row.authorId, row.username, row.displayName, row.avatarPath?.let(media::avatarUrl)),
                    caption = row.caption,
                    engagement = PostEngagement(row.id, row.likeCount, row.commentCount, row.shareCount, row.saveCount, row.likedByMe, row.savedByMe),
                    viewCount = row.viewCount,
                    followingAuthor = row.followingAuthor,
                    createdAt = row.createdAt,
                    videoUrl = video,
                    thumbnailUrl = row.thumbnailPath?.let(urls::get),
                    width = row.width,
                    height = row.height,
                    durationMs = row.durationMs,
                )
            }
            val next = if (rows.size >= PAGE_SIZE) rows.last().let { ReelCursor(it.createdAt, it.id) } else null
            Outcome.Success(ReelPage(reels, next))
        } catch (e: RemoteException) {
            Outcome.Failure(e.toSocialError())
        }
    }

    override suspend fun recordView(reelId: String): Outcome<Int, EngagementError> {
        if (!config.isConfigured) return Outcome.Failure(EngagementError.Unknown("not_configured"))
        return try {
            Outcome.Success(remote.recordView(reelId))
        } catch (e: RemoteException) {
            Outcome.Failure(e.toEngagementError())
        }
    }

    private companion object {
        const val PAGE_SIZE = 8
    }
}
