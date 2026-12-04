package com.reelcounter.core.data.social

import com.reelcounter.core.data.error.isServerOutdated
import com.reelcounter.core.domain.auth.AuthRepository
import com.reelcounter.core.domain.auth.AuthState
import com.reelcounter.core.domain.social.MediaProcessor
import com.reelcounter.core.domain.social.PostError
import com.reelcounter.core.domain.social.PostRepository
import com.reelcounter.core.domain.social.PreparedMedia
import com.reelcounter.core.domain.social.PublishState
import com.reelcounter.core.model.MediaKind
import com.reelcounter.core.model.PostDraft
import com.reelcounter.core.model.PostKind
import com.reelcounter.core.model.PostLimits
import com.reelcounter.core.model.issues
import com.reelcounter.core.network.RemoteException
import com.reelcounter.core.network.SupabaseConfig
import com.reelcounter.core.network.social.NetworkNewMedia
import com.reelcounter.core.network.social.PostRemoteDataSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.withContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
internal class DefaultPostRepository @Inject constructor(
    private val remote: PostRemoteDataSource,
    private val processor: MediaProcessor,
    private val auth: AuthRepository,
    private val config: SupabaseConfig,
) : PostRepository {

    /** Overridable so tests get predictable file paths. */
    internal var newId: () -> String = { UUID.randomUUID().toString() }

    override fun publish(draft: PostDraft): Flow<PublishState> = channelFlow {
        if (!config.isConfigured) return@channelFlow fail(PostError.Unknown("not_configured"))
        val issues = draft.issues()
        if (issues.isNotEmpty()) return@channelFlow fail(PostError.InvalidDraft(issues))
        val userId = (auth.authState.value as? AuthState.SignedIn)?.userId ?: return@channelFlow fail(PostError.NotSignedIn)

        val total = draft.media.size
        val prepared = ArrayList<PreparedMedia>(total)
        for ((index, media) in draft.media.withIndex()) {
            send(PublishState.Preparing(index, total))
            val file = processor.prepare(media) ?: return@channelFlow fail(PostError.UnreadableMedia(media.uri))
            if (file.sizeBytes > PostLimits.MAX_FILE_BYTES) return@channelFlow fail(PostError.FileTooLarge)
            if (draft.kind == PostKind.Reel && (file.durationMs ?: 0) > PostLimits.MAX_REEL_MS) {
                return@channelFlow fail(PostError.ReelTooLong)
            }
            prepared += file
        }

        val id = newId()
        val uploaded = mutableListOf<String>()
        try {
            val totalBytes = prepared.sumOf { it.sizeBytes + (it.thumbnail?.size ?: 0) }.coerceAtLeast(1L)
            var finished = 0L
            val media = prepared.mapIndexed { index, file ->
                send(PublishState.Uploading(index, total, finished.toFloat() / totalBytes))
                val path = "$userId/$id/$index.${file.extension}"
                // Registered first: if the connection drops after the server stored the file but before we
                // hear back, the clean-up must still remove it.
                uploaded += path
                var lastReported = -1f
                remote.upload(path, file.sizeBytes, file.mimeType, file.open) { sent ->
                    val fraction = (finished + sent).toFloat() / totalBytes
                    // Progress is best-effort; skip updates smaller than one percent.
                    if (fraction - lastReported >= 0.01f) {
                        lastReported = fraction
                        trySend(PublishState.Uploading(index, total, fraction.coerceAtMost(1f)))
                    }
                }
                finished += file.sizeBytes

                val thumbPath = file.thumbnail?.let { bytes ->
                    "$userId/$id/${index}_thumb.jpg".also {
                        uploaded += it
                        remote.uploadBytes(it, bytes, "image/jpeg")
                        finished += bytes.size
                    }
                }
                NetworkNewMedia(
                    path = path,
                    type = if (file.kind == MediaKind.Video) "video" else "image",
                    width = file.width,
                    height = file.height,
                    durationMs = file.durationMs,
                    sizeBytes = file.sizeBytes,
                    thumbnailPath = thumbPath,
                )
            }

            send(PublishState.Publishing)
            val postId = remote.createPost(
                id = id,
                kind = draft.kind.wire,
                caption = draft.caption,
                location = draft.location.trim().ifEmpty { null },
                media = media,
            )
            send(PublishState.Done(postId))
        } catch (e: CancellationException) {
            cleanUp(uploaded)
            throw e
        } catch (e: RemoteException) {
            cleanUp(uploaded)
            send(PublishState.Failed(e.toPostError()))
        }
    }

    /** Nothing from a failed publish may stay in Storage; errors here are ignored (best effort). */
    private suspend fun cleanUp(paths: List<String>) = withContext(NonCancellable) {
        runCatching { remote.removeFiles(paths) }
    }

    private suspend fun ProducerScope<PublishState>.fail(error: PostError) = send(PublishState.Failed(error))

    private val PostKind.wire: String get() = name.lowercase()
}

internal fun RemoteException.toPostError(): PostError = when (kind) {
    RemoteException.Kind.Network, RemoteException.Kind.Timeout -> PostError.Network
    RemoteException.Kind.Database -> when (code) {
        "RC002" -> PostError.RateLimited
        "42501" -> PostError.NotSignedIn
        "RC003" -> PostError.Rejected(details.firstOrNull())
        else -> if (isServerOutdated()) PostError.ServerOutdated else PostError.Unknown(code)
    }
    // Storage refused the file (too big, wrong type, not allowed).
    RemoteException.Kind.Server -> PostError.Rejected(code)
    RemoteException.Kind.Auth, RemoteException.Kind.Unknown -> PostError.Unknown(code)
}
