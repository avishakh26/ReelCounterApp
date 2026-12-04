package com.reelcounter.core.domain.social

import com.reelcounter.core.model.MediaKind
import com.reelcounter.core.model.PickedMedia
import com.reelcounter.core.model.PostDraft
import kotlinx.coroutines.flow.Flow
import java.io.InputStream

/** Publishes posts: prepares the media, uploads it, then creates the post on the server. */
interface PostRepository {
    /**
     * Runs the whole publish and reports progress. Ends with [PublishState.Done] or
     * [PublishState.Failed]; on failure nothing stays uploaded, so the same draft can be retried.
     */
    fun publish(draft: PostDraft): Flow<PublishState>
}

sealed interface PublishState {
    /** Resizing photos and reading video details. [index] is the file being prepared. */
    data class Preparing(val index: Int, val total: Int) : PublishState

    /** [fraction] covers all files together, 0..1. */
    data class Uploading(val index: Int, val total: Int, val fraction: Float) : PublishState
    data object Publishing : PublishState
    data class Done(val postId: String) : PublishState
    data class Failed(val error: PostError) : PublishState
}

sealed interface PostError {
    data object Network : PostError
    data object RateLimited : PostError
    data object NotSignedIn : PostError
    data object ServerOutdated : PostError

    /** The draft broke a rule that can be checked locally. */
    data class InvalidDraft(val issues: List<com.reelcounter.core.model.DraftIssue>) : PostError

    /** A file couldn't be opened or decoded. */
    data class UnreadableMedia(val uri: String) : PostError
    data object ReelTooLong : PostError
    data object FileTooLarge : PostError

    /** The server refused a file or the post (see [reason], e.g. invalid_media). */
    data class Rejected(val reason: String?) : PostError
    data class Unknown(val code: String?) : PostError
}

/** A file ready to upload. Photos are already resized; [open] can be called more than once. */
class PreparedMedia(
    val kind: MediaKind,
    val mimeType: String,
    val extension: String,
    val width: Int?,
    val height: Int?,
    val durationMs: Int?,
    val sizeBytes: Long,
    val open: () -> InputStream,
    /** A JPEG still for videos. */
    val thumbnail: ByteArray? = null,
)

/** Reads and prepares picked media (Android: content resolver, bitmaps, media metadata). */
interface MediaProcessor {
    /** Returns null if the file can't be read or decoded. */
    suspend fun prepare(media: PickedMedia): PreparedMedia?
}
