package com.reelcounter.core.data.social

import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.domain.social.SocialError
import com.reelcounter.core.model.FeedCursor
import com.reelcounter.core.model.MediaKind
import com.reelcounter.core.model.PostKind
import com.reelcounter.core.network.RemoteException
import com.reelcounter.core.network.SupabaseConfig
import com.reelcounter.core.network.social.FeedRemoteDataSource
import com.reelcounter.core.network.social.NetworkFeedMedia
import com.reelcounter.core.network.social.NetworkFeedPost
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class DefaultFeedRepositoryTest {

    private val remote = FakeFeedRemote()
    private val configured = SupabaseConfig(url = "https://project.supabase.co", publishableKey = "sb_publishable_x")

    private fun repo(config: SupabaseConfig = configured) = DefaultFeedRepository(remote, config)

    private fun row(id: String, kind: String = "photo", media: List<NetworkFeedMedia> = emptyList()) = NetworkFeedPost(
        id = id, authorId = "a-$id", username = "user_$id", displayName = "User $id", avatarPath = "av/$id.jpg", kind = kind,
        caption = "cap $id", location = "Paris", likeCount = 3, commentCount = 2, shareCount = 1, saveCount = 4,
        likedByMe = true, savedByMe = false, createdAt = "2026-12-04T10:00:0${id.length % 10}Z", media = media,
    )

    private fun img(path: String) = NetworkFeedMedia(path, null, "image", 1080, 1350)
    private fun vid(path: String, thumb: String) = NetworkFeedMedia(path, thumb, "video", 1080, 1920, 15000)

    @Test
    fun `rows become posts with author, counts and signed media in order`() = runTest {
        remote.rows = listOf(row("p1", media = listOf(img("a.jpg"), img("b.jpg"))))
        val page = (repo().page() as Outcome.Success).value
        val post = page.posts.single()
        assertEquals("user_p1", post.author.username)
        assertEquals("https://project.supabase.co/storage/v1/object/public/avatars/av/p1.jpg", post.author.avatarUrl)
        assertEquals(3, post.engagement.likeCount)
        assertEquals(4, post.engagement.saveCount)
        assertEquals(true, post.engagement.likedByMe)
        assertEquals("Paris", post.location)
        assertEquals(listOf("signed:a.jpg", "signed:b.jpg"), post.media.map { it.url })
        assertEquals(PostKind.Photo, post.kind)
    }

    @Test
    fun `every file on the page is signed in one call, thumbnails included`() = runTest {
        remote.rows = listOf(row("p1", "video", listOf(vid("v.mp4", "v.jpg"))), row("p2", media = listOf(img("a.jpg"))))
        repo().page()
        assertEquals(1, remote.signCalls.size)
        assertEquals(setOf("v.mp4", "v.jpg", "a.jpg"), remote.signCalls.single().toSet())
    }

    @Test
    fun `a video keeps its still and duration`() = runTest {
        remote.rows = listOf(row("p1", "video", listOf(vid("v.mp4", "v.jpg"))))
        val media = (repo().page() as Outcome.Success).value.posts.single().media.single()
        assertEquals(MediaKind.Video, media.type)
        assertEquals("signed:v.jpg", media.thumbnailUrl)
        assertEquals(15000, media.durationMs)
    }

    @Test
    fun `a file that could not be signed is left out`() = runTest {
        remote.rows = listOf(row("p1", media = listOf(img("a.jpg"), img("missing.jpg"))))
        remote.unsignable = setOf("missing.jpg")
        assertEquals(listOf("signed:a.jpg"), (repo().page() as Outcome.Success).value.posts.single().media.map { it.url })
    }

    @Test
    fun `kinds are mapped`() {
        assertEquals(PostKind.Video, "video".toPostKind())
        assertEquals(PostKind.Reel, "reel".toPostKind())
        assertEquals(PostKind.Photo, "photo".toPostKind())
        assertEquals(PostKind.Photo, "something_new".toPostKind())
    }

    @Test
    fun `a full page points at its last post and a short one ends the feed`() = runTest {
        remote.rows = (1..10).map { row("p$it") }
        assertEquals(FeedCursor("2026-12-04T10:00:03Z", "p10"), (repo().page() as Outcome.Success).value.next)

        remote.rows = (1..3).map { row("p$it") }
        assertNull((repo().page() as Outcome.Success).value.next)
    }

    @Test
    fun `the cursor is passed on and the first page has none`() = runTest {
        repo().page()
        repo().page(FeedCursor("t", "id9"))
        assertEquals(listOf(null, "t" to "id9"), remote.cursors)
    }

    @Test
    fun `an empty feed is an empty page, not an error`() = runTest {
        val page = (repo().page() as Outcome.Success).value
        assertEquals(emptyList(), page.posts)
        assertNull(page.next)
    }

    @Test
    fun `failures are translated`() = runTest {
        remote.failure = RemoteException(RemoteException.Kind.Network)
        assertEquals(Outcome.Failure(SocialError.Network), repo().page())
        remote.failure = RemoteException(RemoteException.Kind.Database, "PGRST202")
        assertEquals(Outcome.Failure(SocialError.ServerOutdated), repo().page())
    }

    @Test
    fun `an unconfigured backend fails cleanly`() = runTest {
        val result = repo(SupabaseConfig(url = "https://unconfigured.invalid", publishableKey = "unconfigured")).page()
        assertIs<SocialError.Unknown>((result as Outcome.Failure).error)
    }
}

private class FakeFeedRemote : FeedRemoteDataSource {
    var rows = emptyList<NetworkFeedPost>()
    var failure: RemoteException? = null
    var unsignable = emptySet<String>()
    val signCalls = mutableListOf<List<String>>()
    val cursors = mutableListOf<Pair<String, String>?>()

    override suspend fun homeFeed(pageSize: Int, afterAt: String?, afterId: String?): List<NetworkFeedPost> {
        failure?.let { throw it }
        cursors += if (afterAt != null && afterId != null) afterAt to afterId else null
        return rows
    }

    override suspend fun signedUrls(paths: Collection<String>): Map<String, String> {
        signCalls += paths.toList()
        return paths.filter { it !in unsignable }.associateWith { "signed:$it" }
    }

    override fun avatarUrl(path: String) = "https://project.supabase.co/storage/v1/object/public/avatars/$path"
}
