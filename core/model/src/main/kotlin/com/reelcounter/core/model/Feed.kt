package com.reelcounter.core.model

/** One photo or video of a post, with URLs already usable for loading (signed, short-lived). */
data class FeedMedia(
    val type: MediaKind,
    val url: String,
    /** A still for videos. */
    val thumbnailUrl: String?,
    val width: Int?,
    val height: Int?,
    val durationMs: Int?,
) {
    /** What to show while the file isn't played: the still for videos, the image itself otherwise. */
    val previewUrl: String get() = thumbnailUrl ?: url

    /** Width over height, clamped so one odd file can't make a very tall or flat card. */
    val aspectRatio: Float
        get() = if (width != null && height != null && width > 0 && height > 0) (width.toFloat() / height).coerceIn(0.8f, 1.91f) else 1f
}

data class FeedPost(
    val id: String,
    val author: UserSummary,
    val kind: PostKind,
    val caption: String,
    val location: String?,
    val engagement: PostEngagement,
    /** ISO timestamp from the server; also the paging cursor. */
    val createdAt: String,
    val media: List<FeedMedia>,
)

data class FeedCursor(val createdAt: String, val id: String)

/** [next] is null at the end of the feed. */
data class FeedPage(val posts: List<FeedPost>, val next: FeedCursor?)
