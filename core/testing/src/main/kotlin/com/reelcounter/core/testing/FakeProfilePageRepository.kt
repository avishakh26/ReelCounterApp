package com.reelcounter.core.testing

import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.domain.social.ProfilePageRepository
import com.reelcounter.core.domain.social.SocialError
import com.reelcounter.core.model.GridCursor
import com.reelcounter.core.model.GridPage
import com.reelcounter.core.model.GridPost
import com.reelcounter.core.model.PostKind
import com.reelcounter.core.model.ProfileOverview
import com.reelcounter.core.model.UserSummary

class FakeProfilePageRepository : ProfilePageRepository {
    val overviews = mutableMapOf<String, ProfileOverview?>()
    var firstPage = GridPage(emptyList(), null)

    /** Pages after a cursor, keyed by the cursor's post id. */
    val pagesAfter = mutableMapOf<String, GridPage>()
    var overviewError: SocialError? = null
    var postsError: SocialError? = null

    /** "overview:id" and "posts:id:cursor" in call order. */
    val calls = mutableListOf<String>()

    override suspend fun overview(userId: String): Outcome<ProfileOverview?, SocialError> {
        calls += "overview:$userId"
        overviewError?.let { return Outcome.Failure(it) }
        return Outcome.Success(overviews[userId])
    }

    override suspend fun posts(userId: String, after: GridCursor?): Outcome<GridPage, SocialError> {
        calls += "posts:$userId:${after?.id.orEmpty()}"
        postsError?.let { return Outcome.Failure(it) }
        return Outcome.Success(if (after == null) firstPage else pagesAfter[after.id] ?: GridPage(emptyList(), null))
    }

    companion object {
        fun overview(id: String, posts: Int? = 3, canView: Boolean = true, isPrivate: Boolean = false) = ProfileOverview(
            user = UserSummary(id, "user_$id", "User $id", null),
            bio = "bio $id",
            followerCount = 5,
            followingCount = 7,
            postCount = posts,
            totalLikes = posts?.let { it * 10L },
            isPrivate = isPrivate,
            canViewContent = canView,
        )

        fun tile(id: String, media: Int = 1, video: Boolean = false) = GridPost(
            id = id,
            kind = if (video) PostKind.Video else PostKind.Photo,
            likeCount = 1,
            commentCount = 2,
            createdAt = "2026-12-04T10:00:00Z",
            mediaCount = media,
            previewUrl = "https://signed/$id",
            isVideo = video,
        )
    }
}
