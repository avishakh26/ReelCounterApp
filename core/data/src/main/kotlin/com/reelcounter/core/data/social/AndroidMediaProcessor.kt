package com.reelcounter.core.data.social

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.core.graphics.scale
import androidx.core.net.toUri
import com.reelcounter.core.common.dispatchers.Dispatcher
import com.reelcounter.core.common.dispatchers.RcDispatchers
import com.reelcounter.core.domain.social.MediaProcessor
import com.reelcounter.core.domain.social.PreparedMedia
import com.reelcounter.core.model.MediaKind
import com.reelcounter.core.model.PickedMedia
import com.reelcounter.core.model.PostLimits
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import kotlin.math.max

/**
 * Photos are decoded downsampled (longest edge at most [PostLimits.MAX_IMAGE_EDGE]) and re-encoded as
 * JPEG, which also drops location metadata. Videos are read as they are; only their details and a
 * still frame are extracted.
 */
internal class AndroidMediaProcessor @Inject constructor(
    @param:ApplicationContext private val context: Context,
    @param:Dispatcher(RcDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : MediaProcessor {

    override suspend fun prepare(media: PickedMedia): PreparedMedia? = withContext(ioDispatcher) {
        try {
            val uri = media.uri.toUri()
            when (media.kind) {
                MediaKind.Image -> prepareImage(uri)
                MediaKind.Video -> prepareVideo(uri)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Unreadable, unsupported or revoked URI: all mean "pick another file".
            null
        }
    }

    private fun prepareImage(uri: Uri): PreparedMedia {
        val bitmap = decode(uri)
        val bytes = ByteArrayOutputStream().use { out ->
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, IMAGE_QUALITY, out)) { "Encoding failed" }
            out.toByteArray()
        }
        return PreparedMedia(
            kind = MediaKind.Image,
            mimeType = "image/jpeg",
            extension = "jpg",
            width = bitmap.width,
            height = bitmap.height,
            durationMs = null,
            sizeBytes = bytes.size.toLong(),
            open = { ByteArrayInputStream(bytes) },
        )
    }

    private fun decode(uri: Uri): Bitmap {
        val edge = PostLimits.MAX_IMAGE_EDGE
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // ImageDecoder also applies EXIF rotation.
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                val longest = max(info.size.width, info.size.height)
                if (longest > edge) {
                    val scale = edge.toFloat() / longest
                    decoder.setTargetSize(
                        max(1, (info.size.width * scale).toInt()),
                        max(1, (info.size.height * scale).toInt()),
                    )
                }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            // Android 8.x: BitmapFactory ignores EXIF rotation; accepted for this small share of devices.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= edge) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            val decoded = context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, options) }
                ?: error("Undecodable image")
            val longest = max(decoded.width, decoded.height)
            if (longest > edge) {
                val scale = edge.toFloat() / longest
                decoded.scale(max(1, (decoded.width * scale).toInt()), max(1, (decoded.height * scale).toInt()))
            } else {
                decoded
            }
        }
    }

    private fun prepareVideo(uri: Uri): PreparedMedia? {
        val mime = context.contentResolver.getType(uri)?.lowercase() ?: "video/mp4"
        val extension = when (mime) {
            "video/mp4" -> "mp4"
            "video/quicktime" -> "mov"
            "video/webm" -> "webm"
            else -> return null // the bucket only accepts these three
        }
        val size = sizeOf(uri) ?: return null
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return null
            var width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
            var height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rotation == 90 || rotation == 270) {
                val w = width
                width = height
                height = w
            }
            val frame = retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            val thumbnail = frame?.let { still ->
                val longest = max(still.width, still.height)
                val scaled = if (longest > THUMBNAIL_EDGE) {
                    val scale = THUMBNAIL_EDGE.toFloat() / longest
                    still.scale(max(1, (still.width * scale).toInt()), max(1, (still.height * scale).toInt()))
                } else {
                    still
                }
                ByteArrayOutputStream().use { out ->
                    scaled.compress(Bitmap.CompressFormat.JPEG, THUMBNAIL_QUALITY, out)
                    out.toByteArray()
                }
            }
            return PreparedMedia(
                kind = MediaKind.Video,
                mimeType = mime,
                extension = extension,
                width = width,
                height = height,
                durationMs = duration.coerceIn(1, Int.MAX_VALUE.toLong()).toInt(),
                sizeBytes = size,
                open = { checkNotNull(context.contentResolver.openInputStream(uri)) { "Cannot open video" } },
                thumbnail = thumbnail,
            )
        } finally {
            retriever.release()
        }
    }

    private fun sizeOf(uri: Uri): Long? {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) return cursor.getLong(0).takeIf { it > 0 }
        }
        return context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length.takeIf { len -> len > 0 } }
    }

    private companion object {
        const val IMAGE_QUALITY = 85
        const val THUMBNAIL_EDGE = 720
        const val THUMBNAIL_QUALITY = 80
    }
}
