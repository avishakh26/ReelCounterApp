package com.reelcounter.core.testing

import com.reelcounter.core.domain.Outcome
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

class FakeFeedRepository : FeedRepository {
    var firstPage = FeedPage(emptyList(), null)

    /** Pages after a cursor, keyed by the cursor's post id. */
    var pagesAfter = mutableMapOf<String, FeedPage>()

    /** When set, every call fails with it. */
    var error: SocialError? = null

    /** The cursor of each call, in order (null = first page). */
    val requests = mutableListOf<FeedCursor?>()

    override suspend fun page(after: FeedCursor?): Outcome<FeedPage, SocialError> {
        requests += after
        error?.let { return Outcome.Failure(it) }
        return Outcome.Success(if (after == null) firstPage else pagesAfter[after.id] ?: FeedPage(emptyList(), null))
    }

    companion object {
        fun post(id: String, likes: Int = 0, liked: Boolean = false, saved: Boolean = false, comments: Int = 0, media: Int = 1) = FeedPost(
            id = id,
            author = UserSummary("author-$id", "user_$id", null, null),
            kind = PostKind.Photo,
            caption = "caption $id",
            location = null,
            engagement = PostEngagement(id, likes, comments, 0, 0, liked, saved),
            createdAt = "2026-12-04T10:00:00Z",
            media = List(media) { FeedMedia(MediaKind.Image, "https://signed/$id/$it", null, 1080, 1350, null) },
        )
    }
}
