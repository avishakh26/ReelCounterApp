package com.reelcounter.core.network.social

import com.reelcounter.core.network.remoteCall
import dagger.Lazy
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.storage.UploadData
import io.github.jan.supabase.storage.storage
import io.ktor.utils.io.jvm.javaio.toByteReadChannel
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.FilterInputStream
import java.io.InputStream
import javax.inject.Inject

/** Media files and the post RPCs (migration 20261205120000). Methods throw RemoteException. */
interface PostRemoteDataSource {
    /** Uploads to the private `posts` bucket. [onBytes] gets the running total of bytes sent. */
    suspend fun upload(path: String, size: Long, mimeType: String, open: () -> InputStream, onBytes: (Long) -> Unit)
    suspend fun uploadBytes(path: String, bytes: ByteArray, mimeType: String)

    /** Returns the new post's id. */
    suspend fun createPost(id: String, kind: String, caption: String, location: String?, media: List<NetworkNewMedia>): String

    suspend fun removeFiles(paths: List<String>)
}

data class NetworkNewMedia(
    val path: String,
    val type: String,
    val width: Int?,
    val height: Int?,
    val durationMs: Int?,
    val sizeBytes: Long,
    val thumbnailPath: String?,
)

internal class SupabasePostRemoteDataSource @Inject constructor(
    private val client: Lazy<SupabaseClient>,
) : PostRemoteDataSource {

    private val bucket get() = client.get().storage.from(BUCKET)

    override suspend fun upload(path: String, size: Long, mimeType: String, open: () -> InputStream, onBytes: (Long) -> Unit) =
        remoteCall {
            val counting = CountingInputStream(open(), onBytes)
            try {
                bucket.upload(path, UploadData(counting.toByteReadChannel(), size)) {
                    contentType = io.ktor.http.ContentType.parse(mimeType)
                    upsert = false
                }
            } finally {
                counting.close()
            }
            Unit
        }

    override suspend fun uploadBytes(path: String, bytes: ByteArray, mimeType: String) = remoteCall {
        bucket.upload(path, bytes) {
            contentType = io.ktor.http.ContentType.parse(mimeType)
            upsert = false
        }
        Unit
    }

    override suspend fun createPost(id: String, kind: String, caption: String, location: String?, media: List<NetworkNewMedia>): String =
        remoteCall {
            client.get().postgrest.rpc(
                "create_post",
                buildJsonObject {
                    put("new_id", id)
                    put("kind", kind)
                    put("caption", caption)
                    if (location != null) put("location", location) else put("location", JsonNull)
                    put("media", JsonArray(media.map { it.toJson() }))
                },
            ).decodeAs<String>()
        }

    override suspend fun removeFiles(paths: List<String>) {
        if (paths.isEmpty()) return
        remoteCall { bucket.delete(paths) }
    }

    private fun NetworkNewMedia.toJson(): JsonObject = buildJsonObject {
        put("path", path)
        put("type", type)
        width?.let { put("width", it) }
        height?.let { put("height", it) }
        durationMs?.let { put("duration_ms", it) }
        put("size_bytes", sizeBytes)
        thumbnailPath?.let { put("thumbnail_path", it) }
    }

    private companion object {
        const val BUCKET = "posts"
    }
}

/** Counts bytes as the upload reads them, which is how much has gone out. */
internal class CountingInputStream(source: InputStream, private val onBytes: (Long) -> Unit) : FilterInputStream(source) {
    private var total = 0L

    override fun read(): Int = super.read().also { if (it >= 0) report(1) }

    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) report(it.toLong()) }

    private fun report(n: Long) {
        total += n
        onBytes(total)
    }
}
