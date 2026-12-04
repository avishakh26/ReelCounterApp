package com.reelcounter.core.model

/** One reel ready to play: [videoUrl] and [thumbnailUrl] are signed, short-lived URLs. */
data class Reel(
    val id: String,
    val author: UserSummary,
    val caption: String,
    val engagement: PostEngagement,
    val viewCount: Int,
    val followingAuthor: Boolean,
    val createdAt: String,
    val videoUrl: String,
    val thumbnailUrl: String?,
    val width: Int?,
    val height: Int?,
    val durationMs: Int?,
)

data class ReelCursor(val createdAt: String, val id: String)

/** [next] is null at the end. */
data class ReelPage(val reels: List<Reel>, val next: ReelCursor?)
