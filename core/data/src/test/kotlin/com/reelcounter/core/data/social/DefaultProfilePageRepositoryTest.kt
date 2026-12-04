package com.reelcounter.core.data.social

import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.domain.social.SocialError
import com.reelcounter.core.model.GridCursor
import com.reelcounter.core.model.PostKind
import com.reelcounter.core.network.RemoteException
import com.reelcounter.core.network.SupabaseConfig
import com.reelcounter.core.network.social.FeedRemoteDataSource
import com.reelcounter.core.network.social.NetworkFeedPost
import com.reelcounter.core.network.social.NetworkGridPost
import com.reelcounter.core.network.social.NetworkProfileOverview
import com.reelcounter.core.network.social.ProfilePageRemoteDataSource
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DefaultProfilePageRepositoryTest {

    private val remote = FakeProfileRemote()
    private val media = FakeSigner()
    private val configured = SupabaseConfig(url = "https://project.supabase.co", publishableKey = "sb_publishable_x")

    private fun repo(config: SupabaseConfig = configured) = DefaultProfilePageRepository(remote, media, config)

    private fun tile(id: String, path: String? = "$id.jpg", thumb: String? = null, type: String? = "image", count: Int = 1) =
        NetworkGridPost(id, "photo", 1, 2, "2026-12-04T10:00:00Z", count, path, thumb, type, 10, 10)

    @Test
    fun `an overview maps the card, stats and avatar`() = runTest {
        remote.overview = NetworkProfileOverview("u1", "ann", "Ann", "  ", "av/u1.jpg", 4, 6, 9, 120, false, true)
        val overview = (repo().overview("u1") as Outcome.Success).value!!
        assertEquals("ann", overview.user.username)
        assertEquals("https://project.supabase.co/storage/v1/object/public/avatars/av/u1.jpg", overview.user.avatarUrl)
        assertEquals(4, overview.followerCount)
        assertEquals(9, overview.postCount)
        assertEquals(120L, overview.totalLikes)
        assertNull(overview.bio)
    }

    @Test
    fun `a hidden count stays null, not zero`() = runTest {
        remote.overview = NetworkProfileOverview("u1", "ann", null, "hi", null, 1, 1, null, null, true, false)
        val overview = (repo().overview("u1") as Outcome.Success).value!!
        assertNull(overview.postCount)
        assertNull(overview.totalLikes)
        assertEquals(false, overview.canViewContent)
        assertEquals("hi", overview.bio)
    }

    @Test
    fun `a missing profile is success with null`() = runTest {
        remote.overview = null
        assertEquals(Outcome.Success(null), repo().overview("nobody"))
    }

    @Test
    fun `tiles use the still for videos and sign every file in one call`() = runTest {
        remote.rows = listOf(tile("p1"), tile("p2", "v.mp4", "v.jpg", "video"), tile("p3", count = 3))
        val page = (repo().posts("u1") as Outcome.Success).value
        assertEquals(listOf("signed:p1.jpg", "signed:v.jpg", "signed:p3.jpg"), page.posts.map { it.previewUrl })
        assertTrue(page.posts[1].isVideo)
        assertTrue(page.posts[2].isCarousel)
        assertEquals(PostKind.Photo, page.posts[0].kind)
        assertEquals(1, media.calls.size)
    }

    @Test
    fun `a post without media or an unsigned file has no preview`() = runTest {
        remote.rows = listOf(tile("p1", path = null, type = null, count = 0), tile("p2", path = "gone.jpg"))
        media.unsignable = setOf("gone.jpg")
        val posts = (repo().posts("u1") as Outcome.Success).value.posts
        assertEquals(2, posts.size)
        assertNull(posts[0].previewUrl)
        assertNull(posts[1].previewUrl)
    }

    @Test
    fun `a full page has a cursor and a short one ends the grid`() = runTest {
        remote.rows = List(18) { tile("p$it") }
        val full = (repo().posts("u1") as Outcome.Success).value
        assertEquals(GridCursor("2026-12-04T10:00:00Z", "p17"), full.next)

        remote.rows = List(5) { tile("p$it") }
        assertNull((repo().posts("u1") as Outcome.Success).value.next)
    }

    @Test
    fun `the cursor is passed on`() = runTest {
        repo().posts("u1", GridCursor("t", "p9"))
        assertEquals(Triple("u1", "t", "p9"), remote.lastPostsCall)
    }

    @Test
    fun `errors map to social errors`() = runTest {
        remote.failure = RemoteException(RemoteException.Kind.Network)
        assertEquals(Outcome.Failure(SocialError.Network), repo().overview("u1"))
        assertEquals(Outcome.Failure(SocialError.Network), repo().posts("u1"))
        remote.failure = RemoteException(RemoteException.Kind.Database, "42883")
        assertEquals(Outcome.Failure(SocialError.ServerOutdated), repo().overview("u1"))
    }

    @Test
    fun `an unconfigured backend fails without calls`() = runTest {
        val unconfigured = SupabaseConfig("https://unconfigured.invalid", "unconfigured")
        assertIs<Outcome.Failure<*>>(repo(unconfigured).overview("u1"))
        assertIs<Outcome.Failure<*>>(repo(unconfigured).posts("u1"))
        assertTrue(remote.calls.isEmpty())
    }
}

private class FakeProfileRemote : ProfilePageRemoteDataSource {
    var overview: NetworkProfileOverview? = null
    var rows: List<NetworkGridPost> = emptyList()
    var failure: RemoteException? = null
    val calls = mutableListOf<String>()
    var lastPostsCall: Triple<String, String?, String?>? = null

    override suspend fun overview(userId: String): NetworkProfileOverview? {
        calls += "overview"
        failure?.let { throw it }
        return overview
    }

    override suspend fun posts(userId: String, pageSize: Int, afterAt: String?, afterId: String?): List<NetworkGridPost> {
        calls += "posts"
        failure?.let { throw it }
        lastPostsCall = Triple(userId, afterAt, afterId)
        return rows
    }
}

private class FakeSigner : FeedRemoteDataSource {
    var unsignable: Set<String> = emptySet()
    val calls = mutableListOf<Collection<String>>()

    override suspend fun homeFeed(pageSize: Int, afterAt: String?, afterId: String?): List<NetworkFeedPost> = emptyList()

    override suspend fun signedUrls(paths: Collection<String>): Map<String, String> {
        calls += paths
        return paths.filter { it !in unsignable }.associateWith { "signed:$it" }
    }

    override fun avatarUrl(path: String) = "https://project.supabase.co/storage/v1/object/public/avatars/$path"
}
