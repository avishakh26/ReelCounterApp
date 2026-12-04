package com.reelcounter.core.model

/** How the signed-in user stands with another account (mirrors `follows.status`). */
enum class FollowState { None, Requested, Following }

/** The signed-in user's connection with one other account. */
data class FollowRelationship(
    val state: FollowState,
    val followsMe: Boolean,
    val blockedByMe: Boolean,
) {
    /** Both follow each other: the new meaning of "friends". */
    val isMutual: Boolean get() = state == FollowState.Following && followsMe
}

/** One row of a followers / following list. [followedAt] and the user id are the paging cursor. */
data class FollowEntry(
    val user: UserSummary,
    val followedAt: String,
    val state: FollowState,
    val followsMe: Boolean,
)

/** Where the next page of a follow list starts (keyset paging, newest first). */
data class FollowCursor(val followedAt: String, val userId: String)

data class FollowPage(val entries: List<FollowEntry>, val next: FollowCursor?)

/** Someone waiting for the signed-in user (a private account) to accept them. */
data class FollowRequest(val user: UserSummary, val requestedAt: String)
