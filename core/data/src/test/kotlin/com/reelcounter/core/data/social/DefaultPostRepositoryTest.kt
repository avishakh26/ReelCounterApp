package com.reelcounter.core.data.social

import com.reelcounter.core.domain.auth.AuthState
import com.reelcounter.core.domain.social.MediaProcessor
import com.reelcounter.core.domain.social.PostError
import com.reelcounter.core.domain.social.PreparedMedia
import com.reelcounter.core.domain.social.PublishState
import com.reelcounter.core.model.DraftIssue
import com.reelcounter.core.model.MediaKind
import com.reelcounter.core.model.PickedMedia
import com.reelcounter.core.model.PostDraft
import com.reelcounter.core.model.PostKind
import com.reelcounter.core.network.RemoteException
import com.reelcounter.core.network.SupabaseConfig
import com.reelcounter.core.network.social.NetworkNewMedia
import com.reelcounter.core.network.social.PostRemoteDataSource
import com.reelcounter.core.testing.FakeAuthRepository
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DefaultPostRepositoryTest {

    private val remote = FakePostRemote()
    private val processor = FakeProcessor()
    private val auth = FakeAuthRepository(AuthState.SignedIn("me", "me@example.com"))
    private val configured = SupabaseConfig(url = "https://project.supabase.co", publishableKey = "sb_publishable_x")

    private fun repo(config: SupabaseConfig = configured) =
        DefaultPostRepository(remote, processor, auth, config).also { it.newId = { "post1" } }

    private fun photo(vararg uris: String) =
        PostDraft(PostKind.Photo, "Hi #Sun", " Dhaka ", uris.map { PickedMedia(it, MediaKind.Image) })

    private fun video(kind: PostKind) = PostDraft(kind, "", "", listOf(PickedMedia("v1", MediaKind.Video)))

    private suspend fun PostDraft.run() = repo().publish(this).toList()

    private fun List<PublishState>.last() = this[lastIndex]

    @Test
    fun `a photo post uploads each file under the author's folder and publishes`() = runTest {
        val states = photo("a", "b").run()

        assertEquals(listOf("me/post1/0.jpg", "me/post1/1.jpg"), remote.uploads.map { it.first })
        val created = remote.created.single()
        assertEquals("post1", created.id)
        assertEquals("photo", created.kind)
        assertEquals("Hi #Sun", created.caption)
        assertEquals("Dhaka", created.location)
        assertEquals(listOf("me/post1/0.jpg", "me/post1/1.jpg"), created.media.map { it.path })
        assertEquals(PublishState.Done("remote-post1"), states.last())
        assertTrue(states.any { it is PublishState.Publishing })
        assertTrue(remote.removed.isEmpty())
    }

    @Test
    fun `states go from preparing to uploading with growing progress`() = runTest {
        val states = photo("a", "b").run()

        assertEquals(listOf(PublishState.Preparing(0, 2), PublishState.Preparing(1, 2)), states.filterIsInstance<PublishState.Preparing>())
        val fractions = states.filterIsInstance<PublishState.Uploading>().map { it.fraction }
        assertEquals(fractions.sorted(), fractions)
        assertTrue(fractions.all { it in 0f..1f })
    }

    @Test
    fun `an empty location is sent as null`() = runTest {
        photo("a").copy(location = "   ").run()

        assertEquals(null, remote.created.single().location)
    }

    @Test
    fun `a video uploads its thumbnail and records duration`() = runTest {
        processor.files["v1"] = processor.video(durationMs = 30_000)

        val states = video(PostKind.Video).run()

        assertEquals(listOf("me/post1/0.mp4"), remote.uploads.map { it.first })
        assertEquals(listOf("me/post1/0_thumb.jpg"), remote.byteUploads)
        val media = remote.created.single().media.single()
        assertEquals("video", media.type)
        assertEquals(30_000, media.durationMs)
        assertEquals("me/post1/0_thumb.jpg", media.thumbnailPath)
        assertIs<PublishState.Done>(states.last())
    }

    @Test
    fun `a reel longer than 90 seconds is refused before anything is uploaded`() = runTest {
        processor.files["v1"] = processor.video(durationMs = 91_000)

        val states = video(PostKind.Reel).run()

        assertEquals(PublishState.Failed(PostError.ReelTooLong), states.last())
        assertTrue(remote.uploads.isEmpty())
    }

    @Test
    fun `a file over 100 MB is refused before upload`() = runTest {
        processor.files["a"] = processor.image(size = 101L * 1024 * 1024)

        val states = photo("a").run()

        assertEquals(PublishState.Failed(PostError.FileTooLarge), states.last())
        assertTrue(remote.uploads.isEmpty())
    }

    @Test
    fun `an unreadable file fails with its uri`() = runTest {
        processor.files["bad"] = null

        assertEquals(PublishState.Failed(PostError.UnreadableMedia("bad")), photo("a", "bad").run().last())
        assertTrue(remote.uploads.isEmpty())
    }

    @Test
    fun `local rule breaks are reported without touching the network`() = runTest {
        val states = PostDraft(PostKind.Photo).run()

        assertEquals(PublishState.Failed(PostError.InvalidDraft(listOf(DraftIssue.NoMedia))), states.last())
        assertTrue(remote.uploads.isEmpty())
    }

    @Test
    fun `signed-out users cannot publish`() = runTest {
        auth.state.value = AuthState.SignedOut

        assertEquals(PublishState.Failed(PostError.NotSignedIn), photo("a").run().last())
    }

    @Test
    fun `an unconfigured backend fails without calls`() = runTest {
        val states = repo(SupabaseConfig(url = "https://unconfigured.invalid", publishableKey = "unconfigured"))
            .publish(photo("a")).toList()

        assertIs<PublishState.Failed>(states.last())
        assertTrue(remote.uploads.isEmpty())
    }

    @Test
    fun `a failed upload removes the files already uploaded and the one in flight`() = runTest {
        remote.failUploadAt = 1
        remote.failure = RemoteException(RemoteException.Kind.Network)

        val states = photo("a", "b").run()

        assertEquals(PublishState.Failed(PostError.Network), states.last())
        // The second file may have reached the server even though the call failed, so it is removed too.
        assertEquals(listOf("me/post1/0.jpg", "me/post1/1.jpg"), remote.removed)
        assertTrue(remote.created.isEmpty())
    }

    @Test
    fun `a rejected post removes every uploaded file and reports the reason`() = runTest {
        remote.createFailure = RemoteException(RemoteException.Kind.Database, "RC003", details = listOf("invalid_media"))

        val states = photo("a", "b").run()

        assertEquals(PublishState.Failed(PostError.Rejected("invalid_media")), states.last())
        assertEquals(listOf("me/post1/0.jpg", "me/post1/1.jpg"), remote.removed)
    }

    @Test
    fun `server errors map to post errors`() = runTest {
        for ((failure, expected) in listOf(
            RemoteException(RemoteException.Kind.Database, "RC002") to PostError.RateLimited,
            RemoteException(RemoteException.Kind.Database, "42501") to PostError.NotSignedIn,
            RemoteException(RemoteException.Kind.Database, "42883") to PostError.ServerOutdated,
            RemoteException(RemoteException.Kind.Database, "23505") to PostError.Unknown("23505"),
            RemoteException(RemoteException.Kind.Server, "Payload too large") to PostError.Rejected("Payload too large"),
            RemoteException(RemoteException.Kind.Timeout) to PostError.Network,
        )) {
            remote.createFailure = failure
            assertEquals(PublishState.Failed(expected), photo("a").run().last(), failure.toString())
        }
    }
}

private class FakeProcessor : MediaProcessor {
    val files = mutableMapOf<String, PreparedMedia?>()

    fun image(size: Long = 1000) = PreparedMedia(MediaKind.Image, "image/jpeg", "jpg", 1080, 1350, null, size, { ByteArrayInputStream(ByteArray(0)) })

    fun video(durationMs: Int) = PreparedMedia(
        MediaKind.Video, "video/mp4", "mp4", 1080, 1920, durationMs, 5000, { ByteArrayInputStream(ByteArray(0)) }, thumbnail = ByteArray(10),
    )

    override suspend fun prepare(media: com.reelcounter.core.model.PickedMedia): PreparedMedia? =
        if (files.containsKey(media.uri)) files[media.uri] else if (media.kind == MediaKind.Video) video(10_000) else image()
}

private class Created(val id: String, val kind: String, val caption: String, val location: String?, val media: List<NetworkNewMedia>)

private class FakePostRemote : PostRemoteDataSource {
    val uploads = mutableListOf<Pair<String, Long>>()
    val byteUploads = mutableListOf<String>()
    val created = mutableListOf<Created>()
    val removed = mutableListOf<String>()
    var failUploadAt: Int? = null
    var failure: RemoteException? = null
    var createFailure: RemoteException? = null

    override suspend fun upload(path: String, size: Long, mimeType: String, open: () -> InputStream, onBytes: (Long) -> Unit) {
        if (failUploadAt == uploads.size) throw checkNotNull(failure)
        onBytes(size / 2)
        onBytes(size)
        uploads += path to size
    }

    override suspend fun uploadBytes(path: String, bytes: ByteArray, mimeType: String) {
        byteUploads += path
    }

    override suspend fun createPost(id: String, kind: String, caption: String, location: String?, media: List<NetworkNewMedia>): String {
        createFailure?.let { throw it }
        created += Created(id, kind, caption, location, media)
        return "remote-$id"
    }

    override suspend fun removeFiles(paths: List<String>) {
        removed += paths
    }
}
