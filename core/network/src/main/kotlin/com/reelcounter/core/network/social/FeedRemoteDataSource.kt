package com.reelcounter.core.network.social

import com.reelcounter.core.network.remoteCall
import dagger.Lazy
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.storage.storage
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject
import kotlin.time.Duration.Companion.hours

/** The home feed RPC (migration 20261207120000) and signed URLs for the private media bucket. */
interface FeedRemoteDataSource {
    suspend fun homeFeed(pageSize: Int, afterAt: String?, afterId: String?): List<NetworkFeedPost>

    /** Short-lived URLs for files in the `posts` bucket. A path the user may not read is missing from the map. */
    suspend fun signedUrls(paths: Collection<String>): Map<String, String>

    fun avatarUrl(path: String): String
}

@Serializable
data class NetworkFeedMedia(
    val path: String,
    @SerialName("thumbnail_path") val thumbnailPath: String? = null,
    val type: String,
    val width: Int? = null,
    val height: Int? = null,
    @SerialName("duration_ms") val durationMs: Int? = null,
)

@Serializable
data class NetworkFeedPost(
    val id: String,
    @SerialName("author_id") val authorId: String,
    val username: String,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("avatar_path") val avatarPath: String? = null,
    val kind: String,
    val caption: String = "",
    val location: String? = null,
    @SerialName("like_count") val likeCount: Int,
    @SerialName("comment_count") val commentCount: Int,
    @SerialName("share_count") val shareCount: Int,
    @SerialName("save_count") val saveCount: Int,
    @SerialName("liked_by_me") val likedByMe: Boolean,
    @SerialName("saved_by_me") val savedByMe: Boolean,
    @SerialName("created_at") val createdAt: String,
    val media: List<NetworkFeedMedia> = emptyList(),
)

internal class SupabaseFeedRemoteDataSource @Inject constructor(
    private val client: Lazy<SupabaseClient>,
    private val config: com.reelcounter.core.network.SupabaseConfig,
) : FeedRemoteDataSource {

    /** path -> (url, valid until). Signed URLs last [URL_LIFETIME]; reuse them until shortly before that. */
    private val cache = HashMap<String, Pair<String, Long>>()

    override suspend fun homeFeed(pageSize: Int, afterAt: String?, afterId: String?): List<NetworkFeedPost> = remoteCall {
        client.get().postgrest.rpc("home_feed", buildJsonObject {
            put("page_size", pageSize)
            if (afterAt != null && afterId != null) {
                put("after_at", afterAt)
                put("after_id", afterId)
            }
        }).decodeList<NetworkFeedPost>()
    }

    override suspend fun signedUrls(paths: Collection<String>): Map<String, String> {
        val wanted = paths.distinct()
        if (wanted.isEmpty()) return emptyMap()
        val now = System.currentTimeMillis()
        val result = HashMap<String, String>()
        val missing = ArrayList<String>()
        synchronized(cache) {
            for (path in wanted) {
                val hit = cache[path]
                if (hit != null && hit.second > now) result[path] = hit.first else missing += path
            }
        }
        if (missing.isNotEmpty()) {
            val fresh = remoteCall { client.get().storage.from("posts").createSignedUrls(URL_LIFETIME, missing) }
            val validUntil = now + (URL_LIFETIME.inWholeMilliseconds * 9 / 10)
            synchronized(cache) {
                for (signed in fresh) {
                    if (signed.error != null || signed.signedURL.isBlank()) continue
                    val url = absolute(signed.signedURL)
                    cache[signed.path] = url to validUntil
                    result[signed.path] = url
                }
            }
        }
        return result
    }

    override fun avatarUrl(path: String): String = config.publicObjectUrl("avatars", path)

    /** Storage may answer with a path relative to its own API root; images need the whole address. */
    private fun absolute(signed: String): String = when {
        signed.startsWith("http") -> signed
        signed.startsWith("/storage/v1") -> config.url.trimEnd('/') + signed
        else -> config.url.trimEnd('/') + "/storage/v1" + (if (signed.startsWith("/")) signed else "/$signed")
    }

    private companion object {
        val URL_LIFETIME = 1.hours
    }
}
