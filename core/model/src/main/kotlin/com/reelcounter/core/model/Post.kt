package com.reelcounter.core.model

/** Mirrors the `post_kind` enum in Postgres. */
enum class PostKind { Photo, Video, Reel }

enum class MediaKind { Image, Video }

/** A photo or video the user chose, before anything is read or uploaded. [uri] is a content URI. */
data class PickedMedia(val uri: String, val kind: MediaKind)

/** What the user is composing. */
data class PostDraft(
    val kind: PostKind,
    val caption: String = "",
    val location: String = "",
    val media: List<PickedMedia> = emptyList(),
)

/** The same limits the server enforces (migration 20261205120000); checking early avoids a wasted upload. */
object PostLimits {
    const val MAX_MEDIA = 10
    const val MAX_CAPTION = 2200
    const val MAX_LOCATION = 100
    const val MAX_REEL_MS = 90_000
    const val MAX_FILE_BYTES = 100L * 1024 * 1024
    const val MAX_HASHTAGS = 30

    /** Photos are scaled so their longest edge is at most this many pixels. */
    const val MAX_IMAGE_EDGE = 2048
}

enum class DraftIssue {
    NoMedia,
    TooManyMedia,

    /** A photo post can't hold videos; video posts and Reels can't hold images or several files. */
    KindMismatch,
    CaptionTooLong,
    LocationTooLong,
}

/** Everything wrong with the draft right now; empty means it can be published. */
fun PostDraft.issues(): List<DraftIssue> = buildList {
    if (media.isEmpty()) add(DraftIssue.NoMedia)
    if (media.size > PostLimits.MAX_MEDIA) add(DraftIssue.TooManyMedia)
    val images = media.count { it.kind == MediaKind.Image }
    val videos = media.size - images
    val fits = when (kind) {
        PostKind.Photo -> videos == 0
        PostKind.Video, PostKind.Reel -> images == 0 && videos <= 1
    }
    if (media.isNotEmpty() && !fits) add(DraftIssue.KindMismatch)
    if (caption.length > PostLimits.MAX_CAPTION) add(DraftIssue.CaptionTooLong)
    if (location.trim().length > PostLimits.MAX_LOCATION) add(DraftIssue.LocationTooLong)
}

private val HASHTAG = Regex("#([A-Za-z0-9_]{1,50})")

/** The hashtags the server will store for [caption]: lower-case, distinct, in order, at most 30. */
fun extractHashtags(caption: String): List<String> =
    HASHTAG.findAll(caption).map { it.groupValues[1].lowercase() }.distinct().take(PostLimits.MAX_HASHTAGS).toList()
