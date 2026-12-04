package com.reelcounter.core.data.social

import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.domain.social.EngagementError
import com.reelcounter.core.domain.social.SocialError
import com.reelcounter.core.model.ReelCursor
import com.reelcounter.core.network.RemoteException
import com.reelcounter.core.network.SupabaseConfig
import com.reelcounter.core.network.social.FeedRemoteDataSource
import com.reelcounter.core.network.social.NetworkFeedPost
import com.reelcounter.core.network.social.NetworkReel
import com.reelcounter.core.network.social.ReelsRemoteDataSource
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DefaultReelsRepositoryTest {

    private val remote = FakeReelsRemote()
    private val media = FakeReelSigner()
    private val configured = SupabaseConfig(url = "https://project.supabase.co", publishableKey = "sb_publishable_x")

    private fun repo(config: SupabaseConfig = configured) = DefaultReelsRepository(remote, media, config)

    private fun row(id: String, thumb: String? = "$id.jpg") = NetworkReel(
        id = id, authorId = "a-$id", username = "user_$id", avatarPath = "av/$id.jpg", caption = "cap",
        likeCount = 4, commentCount = 2, shareCount = 1, saveCount = 3, viewCount = 9,
        likedByMe = true, savedByMe = false, followingAuthor = true, createdAt = "2026-12-04T10:00:00Z",
        videoPath = "$id.mp4", thumbnailPath = thumb, width = 1080, height = 1920, durationMs = 15000,
    )

    @Test
    fun `rows become reels with signed video and still`() = runTest {
        remote.rows = listOf(row("r1"))
        val reel = (repo().page() as Outcome.Success).value.reels.single()
        assertEquals("signed:r1.mp4", reel.videoUrl)
        assertEquals("signed:r1.jpg", reel.thumbnailUrl)
        assertEquals(9, reel.viewCount)
        assertEquals(4, reel.engagement.likeCount)
        assertTrue(reel.engagement.likedByMe)
        assertTrue(reel.followingAuthor)
        assertEquals("https://project.supabase.co/storage/v1/object/public/avatars/av/r1.jpg", reel.author.avatarUrl)
        assertEquals(15000, reel.durationMs)
    }

    @Test
    fun `the whole page is signed in one call`() = runTest {
        remote.rows = listOf(row("r1"), row("r2", thumb = null))
        repo().page()
        assertEquals(1, media.calls.size)
        assertEquals(setOf("r1.mp4", "r1.jpg", "r2.mp4"), media.calls.single().toSet())
    }

    @Test
    fun `a reel whose video could not be signed is left out`() = runTest {
        remote.rows = listOf(row("r1"), row("r2"))
        media.unsignable = setOf("r2.mp4")
        assertEquals(listOf("r1"), (repo().page() as Outcome.Success).value.reels.map { it.id })
    }

    @Test
    fun `a full page has a cursor even if a reel was dropped, a short one ends`() = runTest {
        remote.rows = List(8) { row("r$it") }
        media.unsignable = setOf("r7.mp4")
        val page = (repo().page() as Outcome.Success).value
        assertEquals(7, page.reels.size)
        assertEquals(ReelCursor("2026-12-04T10:00:00Z", "r7"), page.next)

        remote.rows = List(3) { row("r$it") }
        assertNull((repo().page() as Outcome.Success).value.next)
    }

    @Test
    fun `the cursor is passed on`() = runTest {
        repo().page(ReelCursor("t", "r5"))
        assertEquals("t" to "r5", remote.lastCursor)
    }

    @Test
    fun `recording a view returns the count and maps errors`() = runTest {
        remote.viewCount = 12
        assertEquals(Outcome.Success(12), repo().recordView("r1"))
        assertEquals(listOf("r1"), remote.viewed)

        remote.failure = RemoteException(RemoteException.Kind.Database, "RC003", details = listOf("post_not_found"))
        assertEquals(Outcome.Failure(EngagementError.NotFound), repo().recordView("r1"))
    }

    @Test
    fun `feed errors map to social errors`() = runTest {
        remote.failure = RemoteException(RemoteException.Kind.Network)
        assertEquals(Outcome.Failure(SocialError.Network), repo().page())
        remote.failure = RemoteException(RemoteException.Kind.Database, "PGRST202")
        assertEquals(Outcome.Failure(SocialError.ServerOutdated), repo().page())
    }

    @Test
    fun `an unconfigured backend fails without calls`() = runTest {
        val unconfigured = SupabaseConfig("https://unconfigured.invalid", "unconfigured")
        assertIs<Outcome.Failure<*>>(repo(unconfigured).page())
        assertIs<Outcome.Failure<*>>(repo(unconfigured).recordView("r1"))
        assertTrue(remote.viewed.isEmpty() && remote.lastCursor == null)
    }
}

private class FakeReelsRemote : ReelsRemoteDataSource {
    var rows: List<NetworkReel> = emptyList()
    var failure: RemoteException? = null
    var viewCount = 0
    val viewed = mutableListOf<String>()
    var lastCursor: Pair<String?, String?>? = null

    override suspend fun reelsFeed(pageSize: Int, afterAt: String?, afterId: String?): List<NetworkReel> {
        failure?.let { throw it }
        lastCursor = afterAt to afterId
        return rows
    }

    override suspend fun recordView(postId: String): Int {
        failure?.let { throw it }
        viewed += postId
        return viewCount
    }
}

private class FakeReelSigner : FeedRemoteDataSource {
    var unsignable: Set<String> = emptySet()
    val calls = mutableListOf<Collection<String>>()

    override suspend fun homeFeed(pageSize: Int, afterAt: String?, afterId: String?): List<NetworkFeedPost> = emptyList()

    override suspend fun signedUrls(paths: Collection<String>): Map<String, String> {
        calls += paths
        return paths.filter { it !in unsignable }.associateWith { "signed:$it" }
    }

    override fun avatarUrl(path: String) = "https://project.supabase.co/storage/v1/object/public/avatars/$path"
}
