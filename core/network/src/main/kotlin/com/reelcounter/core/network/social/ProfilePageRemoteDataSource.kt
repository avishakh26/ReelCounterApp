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

/** The profile RPCs of migration 20261208120000. */
interface ProfilePageRemoteDataSource {
    suspend fun overview(userId: String): NetworkProfileOverview?
    suspend fun posts(userId: String, pageSize: Int, afterAt: String?, afterId: String?): List<NetworkGridPost>
}

@Serializable
data class NetworkProfileOverview(
    val id: String,
    val username: String,
    @SerialName("display_name") val displayName: String? = null,
    val bio: String? = null,
    @SerialName("avatar_path") val avatarPath: String? = null,
    @SerialName("follower_count") val followerCount: Int,
    @SerialName("following_count") val followingCount: Int,
    @SerialName("post_count") val postCount: Int? = null,
    @SerialName("total_likes") val totalLikes: Long? = null,
    @SerialName("is_private") val isPrivate: Boolean,
    @SerialName("can_view_content") val canViewContent: Boolean,
)

@Serializable
data class NetworkGridPost(
    val id: String,
    val kind: String,
    @SerialName("like_count") val likeCount: Int,
    @SerialName("comment_count") val commentCount: Int,
    @SerialName("created_at") val createdAt: String,
    @SerialName("media_count") val mediaCount: Int,
    @SerialName("media_path") val mediaPath: String? = null,
    @SerialName("thumbnail_path") val thumbnailPath: String? = null,
    @SerialName("media_type") val mediaType: String? = null,
    val width: Int? = null,
    val height: Int? = null,
)

internal class SupabaseProfilePageRemoteDataSource @Inject constructor(
    private val client: Lazy<SupabaseClient>,
) : ProfilePageRemoteDataSource {

    override suspend fun overview(userId: String): NetworkProfileOverview? = remoteCall {
        client.get().postgrest.rpc("profile_overview", buildJsonObject { put("target", userId) })
            .decodeList<NetworkProfileOverview>().firstOrNull()
    }

    override suspend fun posts(userId: String, pageSize: Int, afterAt: String?, afterId: String?): List<NetworkGridPost> = remoteCall {
        client.get().postgrest.rpc("profile_posts", buildJsonObject {
            put("target", userId)
            put("page_size", pageSize)
            if (afterAt != null && afterId != null) {
                put("after_at", afterAt)
                put("after_id", afterId)
            }
        }).decodeList<NetworkGridPost>()
    }
}
