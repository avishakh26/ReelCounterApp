package com.reelcounter.core.data.social

import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.domain.social.EngagementError
import com.reelcounter.core.model.CommentCursor
import com.reelcounter.core.network.RemoteException
import com.reelcounter.core.network.SupabaseConfig
import com.reelcounter.core.network.social.EngagementRemoteDataSource
import com.reelcounter.core.network.social.NetworkComment
import com.reelcounter.core.network.social.NetworkEngagement
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DefaultEngagementRepositoryTest {

    private val remote = FakeEngagementRemote()
    private val configured = SupabaseConfig(url = "https://project.supabase.co", publishableKey = "sb_publishable_x")

    private fun repo(config: SupabaseConfig = configured) = DefaultEngagementRepository(remote, config)

    private fun netComment(id: String, parent: String? = null) = NetworkComment(
        id = id, postId = "p1", authorId = "a-$id", username = "user_$id", displayName = null, avatarPath = "a/$id.jpg",
        parentId = parent, body = "hi $id", likeCount = 2, replyCount = 1, likedByMe = true, createdAt = "2026-12-04T10:00:00Z",
    )

    @Test
    fun `like and unlike return the server count`() = runTest {
        remote.count = 7
        assertEquals(Outcome.Success(7), repo().like("p1"))
        remote.count = 6
        assertEquals(Outcome.Success(6), repo().unlike("p1"))
        assertEquals(listOf("like:p1", "unlike:p1"), remote.calls)
    }

    @Test
    fun `save, unsave and share reach the server`() = runTest {
        assertEquals(Outcome.Success(Unit), repo().save("p1"))
        assertEquals(Outcome.Success(Unit), repo().unsave("p1"))
        remote.count = 3
        assertEquals(Outcome.Success(3), repo().share("p1"))
        assertEquals(listOf("save:p1", "unsave:p1", "share:p1"), remote.calls)
    }

    @Test
    fun `engagement maps rows by post and skips the call for no ids`() = runTest {
        assertEquals(Outcome.Success(emptyMap()), repo().engagement(emptyList()))
        assertTrue(remote.calls.isEmpty())

        remote.engagementRows = listOf(NetworkEngagement("p1", 5, 2, 1, 3, likedByMe = true, savedByMe = false))
        val map = (repo().engagement(listOf("p1", "p1", "p2")) as Outcome.Success).value
        assertEquals(setOf("p1"), map.keys)
        assertEquals(5, map.getValue("p1").likeCount)
        assertEquals(true, map.getValue("p1").likedByMe)
        assertEquals(listOf("p1", "p2"), remote.engagementAsked)
    }

    @Test
    fun `engagement asks for at most 100 posts`() = runTest {
        repo().engagement((1..150).map { "p$it" })
        assertEquals(100, remote.engagementAsked.size)
    }

    @Test
    fun `a short page of comments has no next cursor and maps the author`() = runTest {
        remote.commentRows = listOf(netComment("c1"), netComment("c2"))
        val page = (repo().comments("p1") as Outcome.Success).value
        assertNull(page.next)
        assertEquals(listOf("c1", "c2"), page.comments.map { it.id })
        val first = page.comments.first()
        assertEquals("user_c1", first.author.username)
        assertEquals("https://project.supabase.co/storage/v1/object/public/avatars/a/c1.jpg", first.author.avatarUrl)
        assertEquals(2, first.likeCount)
        assertEquals(true, first.likedByMe)
    }

    @Test
    fun `a full page of comments points at the last one`() = runTest {
        remote.commentRows = (1..20).map { netComment("c$it") }
        val page = (repo().comments("p1") as Outcome.Success).value
        assertEquals(CommentCursor("2026-12-04T10:00:00Z", "c20"), page.next)
    }

    @Test
    fun `comment paging and replies pass their arguments`() = runTest {
        repo().comments("p1", parentId = "c1", after = CommentCursor("t", "c9"))
        assertEquals(Triple("p1", "c1", "t" to "c9"), remote.lastCommentQuery)
        repo().comments("p1")
        assertEquals(Triple("p1", null, null as Pair<String, String>?), remote.lastCommentQuery)
    }

    @Test
    fun `a blank comment never reaches the server`() = runTest {
        assertEquals(Outcome.Failure(EngagementError.InvalidComment), repo().addComment("p1", "   "))
        assertEquals(Outcome.Failure(EngagementError.InvalidComment), repo().addComment("p1", "x".repeat(1001)))
        assertTrue(remote.calls.isEmpty())
    }

    @Test
    fun `a comment is trimmed before it is sent and returns its id`() = runTest {
        remote.newCommentId = "c42"
        assertEquals(Outcome.Success("c42"), repo().addComment("p1", "  Great  ", parentId = "c1"))
        assertEquals(listOf("add:p1:c1:Great"), remote.calls)
    }

    @Test
    fun `comment likes and deletion reach the server`() = runTest {
        remote.count = 4
        assertEquals(Outcome.Success(4), repo().likeComment("c1"))
        assertEquals(Outcome.Success(4), repo().unlikeComment("c1"))
        assertEquals(Outcome.Success(Unit), repo().deleteComment("c1"))
        assertEquals(listOf("likeComment:c1", "unlikeComment:c1", "delete:c1"), remote.calls)
    }

    @Test
    fun `server errors are translated`() = runTest {
        val cases = listOf(
            RemoteException(RemoteException.Kind.Network) to EngagementError.Network,
            RemoteException(RemoteException.Kind.Timeout) to EngagementError.Network,
            RemoteException(RemoteException.Kind.Database, "RC002") to EngagementError.RateLimited,
            RemoteException(RemoteException.Kind.Database, "42501") to EngagementError.NotSignedIn,
            RemoteException(RemoteException.Kind.Database, "RC003", details = listOf("post_not_found")) to EngagementError.NotFound,
            RemoteException(RemoteException.Kind.Database, "RC003", details = listOf("comment_not_found")) to EngagementError.NotFound,
            RemoteException(RemoteException.Kind.Database, "RC003", details = listOf("invalid_parent")) to EngagementError.NotFound,
            RemoteException(RemoteException.Kind.Database, "RC003", details = listOf("invalid_body")) to EngagementError.InvalidComment,
            RemoteException(RemoteException.Kind.Database, "PGRST202") to EngagementError.ServerOutdated,
            RemoteException(RemoteException.Kind.Database, "XX000") to EngagementError.Unknown("XX000"),
        )
        for ((failure, expected) in cases) {
            remote.failure = failure
            assertEquals(Outcome.Failure(expected), repo().like("p1"), failure.toString())
        }
    }

    @Test
    fun `an unconfigured backend fails cleanly`() = runTest {
        val result = repo(SupabaseConfig(url = "https://unconfigured.invalid", publishableKey = "unconfigured")).like("p1")
        assertIs<EngagementError.Unknown>((result as Outcome.Failure).error)
    }
}

private class FakeEngagementRemote : EngagementRemoteDataSource {
    var count = 1
    var newCommentId = "new"
    var failure: RemoteException? = null
    var engagementRows = emptyList<NetworkEngagement>()
    var commentRows = emptyList<NetworkComment>()
    val calls = mutableListOf<String>()
    var engagementAsked = emptyList<String>()
    var lastCommentQuery: Triple<String, String?, Pair<String, String>?>? = null

    private fun <T> run(call: String, value: T): T {
        failure?.let { throw it }
        calls += call
        return value
    }

    override suspend fun likePost(post: String) = run("like:$post", count)
    override suspend fun unlikePost(post: String) = run("unlike:$post", count)
    override suspend fun savePost(post: String) = run("save:$post", Unit)
    override suspend fun unsavePost(post: String) = run("unsave:$post", Unit)
    override suspend fun sharePost(post: String) = run("share:$post", count)
    override suspend fun engagement(posts: List<String>): List<NetworkEngagement> {
        failure?.let { throw it }
        engagementAsked = posts
        return engagementRows
    }

    override suspend fun comments(post: String, parent: String?, pageSize: Int, afterAt: String?, afterId: String?): List<NetworkComment> {
        failure?.let { throw it }
        lastCommentQuery = Triple(post, parent, if (afterAt != null && afterId != null) afterAt to afterId else null)
        return commentRows
    }

    override suspend fun addComment(post: String, body: String, parent: String?) = run("add:$post:${parent.orEmpty()}:$body", newCommentId)
    override suspend fun deleteComment(comment: String) = run("delete:$comment", Unit)
    override suspend fun likeComment(comment: String) = run("likeComment:$comment", count)
    override suspend fun unlikeComment(comment: String) = run("unlikeComment:$comment", count)
    override fun avatarUrl(path: String) = "https://project.supabase.co/storage/v1/object/public/avatars/$path"
}
