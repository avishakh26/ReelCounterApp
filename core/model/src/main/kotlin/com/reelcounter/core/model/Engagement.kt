package com.reelcounter.core.model

/** Counts on a post plus the signed-in user's own likes and saves. */
data class PostEngagement(
    val postId: String,
    val likeCount: Int,
    val commentCount: Int,
    val shareCount: Int,
    val saveCount: Int,
    val likedByMe: Boolean,
    val savedByMe: Boolean,
)

/** A comment, or a reply when [parentId] is set (replies go one level deep). */
data class Comment(
    val id: String,
    val postId: String,
    val author: UserSummary,
    val parentId: String?,
    val body: String,
    val likeCount: Int,
    val replyCount: Int,
    val likedByMe: Boolean,
    /** ISO timestamp from the server; also the paging cursor. */
    val createdAt: String,
)

data class CommentCursor(val createdAt: String, val id: String)

/** [next] is null at the end of the list. */
data class CommentPage(val comments: List<Comment>, val next: CommentCursor?)

object CommentLimits {
    const val MAX_BODY = 1000
}

/** The text that would be posted: trimmed, or null if it is blank or too long. */
fun normalizeComment(body: String): String? = body.trim().takeIf { it.isNotEmpty() && it.length <= CommentLimits.MAX_BODY }
