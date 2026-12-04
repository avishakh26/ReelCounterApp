package com.reelcounter.core.model

/**
 * What a profile page shows about one account. [postCount] and [totalLikes] are null when the
 * viewer may not see the account's content (a private account they don't follow).
 */
data class ProfileOverview(
    val user: UserSummary,
    val bio: String?,
    val followerCount: Int,
    val followingCount: Int,
    val postCount: Int?,
    val totalLikes: Long?,
    val isPrivate: Boolean,
    val canViewContent: Boolean,
)

/** One tile of the post grid. [previewUrl] is null for a post without a usable file. */
data class GridPost(
    val id: String,
    val kind: PostKind,
    val likeCount: Int,
    val commentCount: Int,
    val createdAt: String,
    val mediaCount: Int,
    val previewUrl: String?,
    val isVideo: Boolean,
) {
    /** Several photos in one post get the "stack" badge on the tile. */
    val isCarousel: Boolean get() = mediaCount > 1
}

data class GridCursor(val createdAt: String, val id: String)

/** [next] is null at the end of the grid. */
data class GridPage(val posts: List<GridPost>, val next: GridCursor?)
