package com.reelcounter.core.data.social

import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.domain.social.ProfilePageRepository
import com.reelcounter.core.domain.social.SocialError
import com.reelcounter.core.model.GridCursor
import com.reelcounter.core.model.GridPage
import com.reelcounter.core.model.GridPost
import com.reelcounter.core.model.ProfileOverview
import com.reelcounter.core.model.UserSummary
import com.reelcounter.core.network.RemoteException
import com.reelcounter.core.network.SupabaseConfig
import com.reelcounter.core.network.social.FeedRemoteDataSource
import com.reelcounter.core.network.social.NetworkGridPost
import com.reelcounter.core.network.social.ProfilePageRemoteDataSource
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
internal class DefaultProfilePageRepository @Inject constructor(
    private val remote: ProfilePageRemoteDataSource,
    private val media: FeedRemoteDataSource,
    private val config: SupabaseConfig,
) : ProfilePageRepository {

    override suspend fun overview(userId: String): Outcome<ProfileOverview?, SocialError> {
        if (!config.isConfigured) return Outcome.Failure(SocialError.Unknown("not_configured"))
        return try {
            val row = remote.overview(userId)
            Outcome.Success(
                row?.let {
                    ProfileOverview(
                        user = UserSummary(it.id, it.username, it.displayName, it.avatarPath?.let(media::avatarUrl)),
                        bio = it.bio?.takeIf(String::isNotBlank),
                        followerCount = it.followerCount,
                        followingCount = it.followingCount,
                        postCount = it.postCount,
                        totalLikes = it.totalLikes,
                        isPrivate = it.isPrivate,
                        canViewContent = it.canViewContent,
                    )
                },
            )
        } catch (e: RemoteException) {
            Outcome.Failure(e.toSocialError())
        }
    }

    override suspend fun posts(userId: String, after: GridCursor?): Outcome<GridPage, SocialError> {
        if (!config.isConfigured) return Outcome.Failure(SocialError.Unknown("not_configured"))
        return try {
            val rows = remote.posts(userId, PAGE_SIZE, after?.createdAt, after?.id)
            val urls = media.signedUrls(rows.mapNotNull { it.thumbnailPath ?: it.mediaPath })
            val next = if (rows.size >= PAGE_SIZE) rows.last().let { GridCursor(it.createdAt, it.id) } else null
            Outcome.Success(GridPage(rows.map { it.toTile(urls) }, next))
        } catch (e: RemoteException) {
            Outcome.Failure(e.toSocialError())
        }
    }

    private fun NetworkGridPost.toTile(urls: Map<String, String>) = GridPost(
        id = id,
        kind = kind.toPostKind(),
        likeCount = likeCount,
        commentCount = commentCount,
        createdAt = createdAt,
        mediaCount = mediaCount,
        // A video tile shows its still; a photo shows the photo itself. Unsigned files leave a blank tile.
        previewUrl = (thumbnailPath ?: mediaPath)?.let(urls::get),
        isVideo = mediaType == "video",
    )

    private companion object {
        const val PAGE_SIZE = 18
    }
}
