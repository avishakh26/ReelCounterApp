package com.reelcounter.core.domain.social

import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.model.FollowCursor
import com.reelcounter.core.model.FollowPage
import com.reelcounter.core.model.FollowRelationship
import com.reelcounter.core.model.FollowRequest

/**
 * Following other accounts. Public accounts accept at once; private accounts keep a request until
 * their owner answers. Every rule is enforced on the server; this only calls it.
 */
interface FollowRepository {
    suspend fun relationship(userId: String): Outcome<FollowRelationship, SocialError>

    suspend fun follow(userId: String): Outcome<FollowResult, SocialError>

    /** Also cancels a pending request. */
    suspend fun unfollow(userId: String): Outcome<Unit, SocialError>

    /** For the owner of a private account. */
    suspend fun respond(requesterId: String, accept: Boolean): Outcome<Unit, SocialError>
    suspend fun removeFollower(userId: String): Outcome<Unit, SocialError>

    suspend fun requests(): Outcome<List<FollowRequest>, SocialError>
    suspend fun followers(userId: String, after: FollowCursor? = null): Outcome<FollowPage, SocialError>
    suspend fun following(userId: String, after: FollowCursor? = null): Outcome<FollowPage, SocialError>

    /** Whether the signed-in user's account is private (followers must be approved). */
    suspend fun isAccountPrivate(): Outcome<Boolean, SocialError>
    suspend fun setAccountPrivate(private: Boolean): Outcome<Unit, SocialError>
}

enum class FollowResult {
    Following,

    /** The account is private; the owner has to accept. */
    Requested,

    /** No such account, yourself, or a block either way (deliberately indistinguishable). */
    NotFound,
}
