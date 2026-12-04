package com.reelcounter.core.network.social

import com.reelcounter.core.network.remoteCall
import dagger.Lazy
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject

/** The reels RPCs of migration 20261209120000. */
interface ReelsRemoteDataSource {
    suspend fun reelsFeed(pageSize: Int, afterAt: String?, afterId: String?): List<NetworkReel>
    suspend fun recordView(postId: String): Int
}

@Serializable
data class NetworkReel(
    val id: String,
    @SerialName("author_id") val authorId: String,
    val username: String,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("avatar_path") val avatarPath: String? = null,
    val caption: String = "",
    @SerialName("like_count") val likeCount: Int,
    @SerialName("comment_count") val commentCount: Int,
    @SerialName("share_count") val shareCount: Int,
    @SerialName("save_count") val saveCount: Int,
    @SerialName("view_count") val viewCount: Int,
    @SerialName("liked_by_me") val likedByMe: Boolean,
    @SerialName("saved_by_me") val savedByMe: Boolean,
    @SerialName("following_author") val followingAuthor: Boolean,
    @SerialName("created_at") val createdAt: String,
    @SerialName("video_path") val videoPath: String,
    @SerialName("thumbnail_path") val thumbnailPath: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    @SerialName("duration_ms") val durationMs: Int? = null,
)

internal class SupabaseReelsRemoteDataSource @Inject constructor(
    private val client: Lazy<SupabaseClient>,
) : ReelsRemoteDataSource {

    override suspend fun reelsFeed(pageSize: Int, afterAt: String?, afterId: String?): List<NetworkReel> = remoteCall {
        client.get().postgrest.rpc("reels_feed", buildJsonObject {
            put("page_size", pageSize)
            if (afterAt != null && afterId != null) {
                put("after_at", afterAt)
                put("after_id", afterId)
            }
        }).decodeList<NetworkReel>()
    }

    override suspend fun recordView(postId: String): Int = remoteCall {
        client.get().postgrest.rpc("record_view", buildJsonObject { put("target", postId) }).decodeAs<Int>()
    }
}
