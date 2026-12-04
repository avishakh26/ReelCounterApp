package com.reelcounter.core.testing

import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.domain.social.FollowRepository
import com.reelcounter.core.domain.social.FollowResult
import com.reelcounter.core.domain.social.SocialError
import com.reelcounter.core.model.FollowCursor
import com.reelcounter.core.model.FollowPage
import com.reelcounter.core.model.FollowRelationship
import com.reelcounter.core.model.FollowRequest
import com.reelcounter.core.model.FollowState

class FakeFollowRepository : FollowRepository {
    var relationships = mutableMapOf<String, FollowRelationship>()
    var followResult: FollowResult = FollowResult.Following
    var requestList: List<FollowRequest> = emptyList()
    var followerPages = mutableMapOf<String, FollowPage>()
    var followingPages = mutableMapOf<String, FollowPage>()
    /** Pages after a cursor, keyed by the cursor's user id (used for both lists). */
    var pagesAfter = mutableMapOf<String, FollowPage>()
    var accountPrivate = false

    /** When set, every call fails with it. */
    var error: SocialError? = null

    /** Each action as "name:userId", in order. */
    val actions = mutableListOf<String>()

    private fun <T> result(value: T): Outcome<T, SocialError> = error?.let { Outcome.Failure(it) } ?: Outcome.Success(value)

    override suspend fun relationship(userId: String) =
        result(relationships[userId] ?: FollowRelationship(FollowState.None, followsMe = false, blockedByMe = false))

    override suspend fun follow(userId: String): Outcome<FollowResult, SocialError> {
        actions += "follow:$userId"
        val r = result(followResult)
        if (r is Outcome.Success) {
            val state = if (followResult == FollowResult.Requested) FollowState.Requested else FollowState.Following
            if (followResult != FollowResult.NotFound) {
                val old = relationships[userId]
                relationships[userId] = FollowRelationship(state, old?.followsMe ?: false, false)
            }
        }
        return r
    }

    override suspend fun unfollow(userId: String): Outcome<Unit, SocialError> {
        actions += "unfollow:$userId"
        if (error == null) relationships[userId] = (relationships[userId] ?: FollowRelationship(FollowState.None, false, false)).copy(state = FollowState.None)
        return result(Unit)
    }

    override suspend fun respond(requesterId: String, accept: Boolean): Outcome<Unit, SocialError> {
        actions += "${if (accept) "accept" else "reject"}:$requesterId"
        if (error == null) requestList = requestList.filterNot { it.user.id == requesterId }
        return result(Unit)
    }

    override suspend fun removeFollower(userId: String): Outcome<Unit, SocialError> {
        actions += "remove:$userId"
        return result(Unit)
    }

    override suspend fun requests() = result(requestList)

    override suspend fun followers(userId: String, after: FollowCursor?) =
        result(if (after == null) followerPages[userId] ?: FollowPage(emptyList(), null) else pagesAfter[after.userId] ?: FollowPage(emptyList(), null))

    override suspend fun following(userId: String, after: FollowCursor?) =
        result(if (after == null) followingPages[userId] ?: FollowPage(emptyList(), null) else pagesAfter[after.userId] ?: FollowPage(emptyList(), null))

    override suspend fun isAccountPrivate() = result(accountPrivate)

    override suspend fun setAccountPrivate(private: Boolean): Outcome<Unit, SocialError> {
        actions += "private:$private"
        if (error == null) accountPrivate = private
        return result(Unit)
    }
}
