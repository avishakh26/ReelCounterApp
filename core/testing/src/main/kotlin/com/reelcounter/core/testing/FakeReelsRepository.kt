package com.reelcounter.core.testing

import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.domain.social.EngagementError
import com.reelcounter.core.domain.social.ReelsRepository
import com.reelcounter.core.domain.social.SocialError
import com.reelcounter.core.model.PostEngagement
import com.reelcounter.core.model.Reel
import com.reelcounter.core.model.ReelCursor
import com.reelcounter.core.model.ReelPage
import com.reelcounter.core.model.UserSummary

class FakeReelsRepository : ReelsRepository {
    var firstPage = ReelPage(emptyList(), null)

    /** Pages after a cursor, keyed by the cursor's reel id. */
    val pagesAfter = mutableMapOf<String, ReelPage>()
    var error: SocialError? = null
    var viewError: EngagementError? = null

    /** Cursor of each page call (null = first page). */
    val requests = mutableListOf<ReelCursor?>()
    val views = mutableListOf<String>()

    override suspend fun page(after: ReelCursor?): Outcome<ReelPage, SocialError> {
        requests += after
        error?.let { return Outcome.Failure(it) }
        return Outcome.Success(if (after == null) firstPage else pagesAfter[after.id] ?: ReelPage(emptyList(), null))
    }

    override suspend fun recordView(reelId: String): Outcome<Int, EngagementError> {
        views += reelId
        viewError?.let { return Outcome.Failure(it) }
        return Outcome.Success(views.count { it == reelId })
    }

    companion object {
        fun reel(id: String, likes: Int = 0, liked: Boolean = false, saved: Boolean = false, following: Boolean = false, views: Int = 0) = Reel(
            id = id,
            author = UserSummary("author-$id", "user_$id", null, null),
            caption = "caption $id",
            engagement = PostEngagement(id, likes, 0, 0, 0, liked, saved),
            viewCount = views,
            followingAuthor = following,
            createdAt = "2026-12-04T10:00:00Z",
            videoUrl = "https://signed/$id.mp4",
            thumbnailUrl = "https://signed/$id.jpg",
            width = 1080,
            height = 1920,
            durationMs = 15_000,
        )
    }
}
