package com.reelcounter.core.data.social

import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.domain.auth.AuthRepository
import com.reelcounter.core.domain.auth.AuthState
import com.reelcounter.core.domain.map
import com.reelcounter.core.domain.social.FollowRepository
import com.reelcounter.core.domain.social.FollowResult
import com.reelcounter.core.domain.social.SocialError
import com.reelcounter.core.model.FollowCursor
import com.reelcounter.core.model.FollowEntry
import com.reelcounter.core.model.FollowPage
import com.reelcounter.core.model.FollowRelationship
import com.reelcounter.core.model.FollowRequest
import com.reelcounter.core.model.FollowState
import com.reelcounter.core.model.UserSummary
import com.reelcounter.core.network.RemoteException
import com.reelcounter.core.network.SupabaseConfig
import com.reelcounter.core.network.social.FollowRemoteDataSource
import com.reelcounter.core.network.social.NetworkFollowEntry
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
internal class DefaultFollowRepository @Inject constructor(
    private val remote: FollowRemoteDataSource,
    private val config: SupabaseConfig,
    private val auth: AuthRepository,
) : FollowRepository {

    override suspend fun relationship(userId: String): Outcome<FollowRelationship, SocialError> =
        call { remote.relationship(userId) }.map {
            if (it == null) FollowRelationship(FollowState.None, followsMe = false, blockedByMe = false)
            else FollowRelationship(it.iFollow.toFollowState(), it.followsMe, it.blockedByMe)
        }

    override suspend fun follow(userId: String): Outcome<FollowResult, SocialError> =
        call { remote.follow(userId) }.map {
            when (it) {
                "following" -> FollowResult.Following
                "requested" -> FollowResult.Requested
                else -> FollowResult.NotFound
            }
        }

    override suspend fun unfollow(userId: String) = call { remote.unfollow(userId) }.map { }

    override suspend fun respond(requesterId: String, accept: Boolean) = call { remote.respond(requesterId, accept) }.map { }

    override suspend fun removeFollower(userId: String) = call { remote.removeFollower(userId) }.map { }

    override suspend fun requests(): Outcome<List<FollowRequest>, SocialError> =
        call { remote.requests() }.map { rows ->
            rows.map { FollowRequest(UserSummary(it.userId, it.username, it.displayName, it.avatarPath?.let(remote::avatarUrl)), it.requestedAt) }
        }

    override suspend fun followers(userId: String, after: FollowCursor?) =
        call { remote.followers(userId, PAGE_SIZE, after?.followedAt, after?.userId) }.map { it.toPage() }

    override suspend fun following(userId: String, after: FollowCursor?) =
        call { remote.following(userId, PAGE_SIZE, after?.followedAt, after?.userId) }.map { it.toPage() }

    override suspend fun isAccountPrivate(): Outcome<Boolean, SocialError> =
        withUser { call { remote.isAccountPrivate(it) } }

    override suspend fun setAccountPrivate(private: Boolean): Outcome<Unit, SocialError> =
        withUser { id -> call { remote.setAccountPrivate(id, private) } }

    private suspend fun <T> withUser(block: suspend (String) -> Outcome<T, SocialError>): Outcome<T, SocialError> {
        val id = (auth.authState.value as? AuthState.SignedIn)?.userId ?: return Outcome.Failure(SocialError.NotSignedIn)
        return block(id)
    }

    private suspend fun <T> call(block: suspend () -> T): Outcome<T, SocialError> {
        if (!config.isConfigured) return Outcome.Failure(SocialError.Unknown("not_configured"))
        return try {
            Outcome.Success(block())
        } catch (e: RemoteException) {
            Outcome.Failure(e.toSocialError())
        }
    }

    private fun List<NetworkFollowEntry>.toPage(): FollowPage {
        val entries = map {
            FollowEntry(
                user = UserSummary(it.userId, it.username, it.displayName, it.avatarPath?.let(remote::avatarUrl)),
                followedAt = it.followedAt,
                state = it.iFollow.toFollowState(),
                followsMe = it.followsMe,
            )
        }
        // A full page may have more behind it; a short one is the end.
        val next = if (size >= PAGE_SIZE) entries.last().let { FollowCursor(it.followedAt, it.user.id) } else null
        return FollowPage(entries, next)
    }

    private companion object {
        const val PAGE_SIZE = 30
    }
}

internal fun String.toFollowState(): FollowState = when (this) {
    "following" -> FollowState.Following
    "requested" -> FollowState.Requested
    else -> FollowState.None
}
