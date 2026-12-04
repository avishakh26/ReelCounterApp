package com.reelcounter.core.data.social

import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.domain.auth.AuthState
import com.reelcounter.core.domain.social.FollowResult
import com.reelcounter.core.domain.social.SocialError
import com.reelcounter.core.model.FollowCursor
import com.reelcounter.core.model.FollowState
import com.reelcounter.core.network.RemoteException
import com.reelcounter.core.network.SupabaseConfig
import com.reelcounter.core.network.social.FollowRemoteDataSource
import com.reelcounter.core.network.social.NetworkFollowEntry
import com.reelcounter.core.network.social.NetworkFollowRequest
import com.reelcounter.core.network.social.NetworkRelationship
import com.reelcounter.core.testing.FakeAuthRepository
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class DefaultFollowRepositoryTest {

    private val remote = FakeFollowRemote()
    private val auth = FakeAuthRepository(AuthState.SignedIn("me", "me@example.com"))
    private val configured = SupabaseConfig(url = "https://project.supabase.co", publishableKey = "sb_publishable_x")

    private fun repo(config: SupabaseConfig = configured) = DefaultFollowRepository(remote, config, auth)

    @Test
    fun `follow maps the server word to a result`() = runTest {
        for ((word, expected) in listOf(
            "following" to FollowResult.Following,
            "requested" to FollowResult.Requested,
            "not_found" to FollowResult.NotFound,
            "something_new" to FollowResult.NotFound,
        )) {
            remote.followResponse = word
            assertEquals(Outcome.Success(expected), repo().follow("u1"), word)
        }
        assertEquals(listOf("u1", "u1", "u1", "u1"), remote.followed)
    }

    @Test
    fun `relationship maps follow state and mutual flag`() = runTest {
        remote.relationship = NetworkRelationship("following", followsMe = true, blockedByMe = false)
        val rel = (repo().relationship("u1") as Outcome.Success).value
        assertEquals(FollowState.Following, rel.state)
        assertEquals(true, rel.isMutual)

        remote.relationship = NetworkRelationship("requested", followsMe = true, blockedByMe = false)
        assertEquals(false, (repo().relationship("u1") as Outcome.Success).value.isMutual)

        remote.relationship = null
        assertEquals(FollowState.None, (repo().relationship("u1") as Outcome.Success).value.state)
    }

    @Test
    fun `respond and removal pass the right arguments`() = runTest {
        repo().respond("req", accept = true)
        repo().respond("req2", accept = false)
        repo().removeFollower("f1")
        repo().unfollow("u9")
        assertEquals(listOf("respond:req:true", "respond:req2:false", "remove:f1", "unfollow:u9"), remote.calls)
    }

    @Test
    fun `requests carry the avatar url`() = runTest {
        remote.requestRows = listOf(NetworkFollowRequest("a", "amy", "Amy", "a/1.webp", "2026-12-04T10:00:00Z"))
        val list = (repo().requests() as Outcome.Success).value
        assertEquals("https://cdn.test/a/1.webp", list.single().user.avatarUrl)
        assertEquals("2026-12-04T10:00:00Z", list.single().requestedAt)
    }

    @Test
    fun `a full page has a cursor and a short page is the end`() = runTest {
        remote.entries = List(30) { NetworkFollowEntry("u$it", "user$it", null, null, "2026-12-04T10:00:%02dZ".format(it), "none", false) }
        val full = (repo().followers("t") as Outcome.Success).value
        assertEquals(FollowCursor("2026-12-04T10:00:29Z", "u29"), full.next)

        remote.entries = remote.entries.take(5)
        assertNull((repo().followers("t", FollowCursor("x", "y")) as Outcome.Success).value.next)
        assertEquals(listOf("t:30:x:y"), remote.pageCalls.takeLast(1))
    }

    @Test
    fun `list entries keep state and mutual flag`() = runTest {
        remote.entries = listOf(NetworkFollowEntry("a", "amy", null, null, "t1", "requested", true))
        val entry = (repo().following("t") as Outcome.Success).value.entries.single()
        assertEquals(FollowState.Requested, entry.state)
        assertEquals(true, entry.followsMe)
    }

    @Test
    fun `account privacy reads and writes for the signed-in user`() = runTest {
        remote.accountPrivate = true
        assertEquals(Outcome.Success(true), repo().isAccountPrivate())
        repo().setAccountPrivate(false)
        assertEquals(listOf("private:me:false"), remote.calls)
        assertEquals(false, remote.accountPrivate)
    }

    @Test
    fun `account privacy needs a signed-in user`() = runTest {
        auth.state.value = AuthState.SignedOut
        assertEquals(Outcome.Failure(SocialError.NotSignedIn), repo().isAccountPrivate())
        assertEquals(Outcome.Failure(SocialError.NotSignedIn), repo().setAccountPrivate(true))
    }

    @Test
    fun `failures map to social errors`() = runTest {
        remote.failure = RemoteException(RemoteException.Kind.Network)
        assertEquals(Outcome.Failure(SocialError.Network), repo().follow("u"))
        remote.failure = RemoteException(RemoteException.Kind.Database, code = "RC002")
        assertEquals(Outcome.Failure(SocialError.RateLimited), repo().follow("u"))
        remote.failure = RemoteException(RemoteException.Kind.Database, code = "42883")
        assertEquals(Outcome.Failure(SocialError.ServerOutdated), repo().followers("t"))
    }

    @Test
    fun `an unconfigured backend fails without calling it`() = runTest {
        val result = repo(SupabaseConfig(url = "https://unconfigured.invalid", publishableKey = "unconfigured")).follow("u")
        assertIs<Outcome.Failure<SocialError>>(result)
        assertEquals(emptyList(), remote.followed)
    }
}

private class FakeFollowRemote : FollowRemoteDataSource {
    var followResponse = "following"
    var relationship: NetworkRelationship? = NetworkRelationship("none", followsMe = false, blockedByMe = false)
    var requestRows = emptyList<NetworkFollowRequest>()
    var entries = emptyList<NetworkFollowEntry>()
    var accountPrivate = false
    var failure: RemoteException? = null

    val followed = mutableListOf<String>()
    val calls = mutableListOf<String>()
    val pageCalls = mutableListOf<String>()

    private fun check() { failure?.let { throw it } }

    override suspend fun relationship(target: String): NetworkRelationship? { check(); return relationship }
    override suspend fun follow(target: String): String { check(); followed += target; return followResponse }
    override suspend fun unfollow(target: String): String { check(); calls += "unfollow:$target"; return "unfollowed" }
    override suspend fun respond(requester: String, accept: Boolean): String { check(); calls += "respond:$requester:$accept"; return "ok" }
    override suspend fun removeFollower(follower: String): String { check(); calls += "remove:$follower"; return "removed" }
    override suspend fun requests(): List<NetworkFollowRequest> { check(); return requestRows }
    override suspend fun followers(target: String, pageSize: Int, afterAt: String?, afterId: String?): List<NetworkFollowEntry> {
        check(); pageCalls += "$target:$pageSize:$afterAt:$afterId"; return entries
    }
    override suspend fun following(target: String, pageSize: Int, afterAt: String?, afterId: String?): List<NetworkFollowEntry> {
        check(); pageCalls += "$target:$pageSize:$afterAt:$afterId"; return entries
    }
    override suspend fun isAccountPrivate(userId: String): Boolean { check(); return accountPrivate }
    override suspend fun setAccountPrivate(userId: String, private: Boolean) { check(); calls += "private:$userId:$private"; accountPrivate = private }
    override fun avatarUrl(path: String) = "https://cdn.test/$path"
}
