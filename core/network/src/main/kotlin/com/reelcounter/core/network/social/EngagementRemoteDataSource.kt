package com.reelcounter.core.network.social

import com.reelcounter.core.network.SupabaseConfig
import com.reelcounter.core.network.remoteCall
import dagger.Lazy
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject

/** The engagement RPCs (migration 20261206120000). Methods throw RemoteException. */
interface EngagementRemoteDataSource {
    suspend fun likePost(post: String): Int
    suspend fun unlikePost(post: String): Int
    suspend fun savePost(post: String)
    suspend fun unsavePost(post: String)
    suspend fun sharePost(post: String): Int
    suspend fun engagement(posts: List<String>): List<NetworkEngagement>
    suspend fun comments(post: String, parent: String?, pageSize: Int, afterAt: String?, afterId: String?): List<NetworkComment>
    suspend fun addComment(post: String, body: String, parent: String?): String
    suspend fun deleteComment(comment: String)
    suspend fun likeComment(comment: String): Int
    suspend fun unlikeComment(comment: String): Int

    fun avatarUrl(path: String): String
}

@Serializable
data class NetworkEngagement(
    @SerialName("post_id") val postId: String,
    @SerialName("like_count") val likeCount: Int,
    @SerialName("comment_count") val commentCount: Int,
    @SerialName("share_count") val shareCount: Int,
    @SerialName("save_count") val saveCount: Int,
    @SerialName("liked_by_me") val likedByMe: Boolean,
    @SerialName("saved_by_me") val savedByMe: Boolean,
)

@Serializable
data class NetworkComment(
    val id: String,
    @SerialName("post_id") val postId: String,
    @SerialName("author_id") val authorId: String,
    val username: String,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("avatar_path") val avatarPath: String? = null,
    @SerialName("parent_id") val parentId: String? = null,
    val body: String,
    @SerialName("like_count") val likeCount: Int,
    @SerialName("reply_count") val replyCount: Int,
    @SerialName("liked_by_me") val likedByMe: Boolean,
    @SerialName("created_at") val createdAt: String,
)

internal class SupabaseEngagementRemoteDataSource @Inject constructor(
    private val client: Lazy<SupabaseClient>,
    private val config: SupabaseConfig,
) : EngagementRemoteDataSource {

    private val postgrest get() = client.get().postgrest

    override suspend fun likePost(post: String) = count("like_post", target(post))
    override suspend fun unlikePost(post: String) = count("unlike_post", target(post))
    override suspend fun sharePost(post: String) = count("share_post", target(post))
    override suspend fun likeComment(comment: String) = count("like_comment", target(comment))
    override suspend fun unlikeComment(comment: String) = count("unlike_comment", target(comment))

    override suspend fun savePost(post: String) = run("save_post", target(post))
    override suspend fun unsavePost(post: String) = run("unsave_post", target(post))
    override suspend fun deleteComment(comment: String) = run("delete_comment", target(comment))

    override suspend fun engagement(posts: List<String>): List<NetworkEngagement> = remoteCall {
        postgrest.rpc("post_engagement", buildJsonObject {
            put("post_ids", JsonArray(posts.map(::JsonPrimitive)))
        }).decodeList()
    }

    override suspend fun comments(post: String, parent: String?, pageSize: Int, afterAt: String?, afterId: String?) =
        remoteCall {
            postgrest.rpc("list_comments", buildJsonObject {
                put("target", post)
                if (parent != null) put("parent", parent)
                put("page_size", pageSize)
                if (afterAt != null && afterId != null) {
                    put("after_at", afterAt)
                    put("after_id", afterId)
                }
            }).decodeList<NetworkComment>()
        }

    override suspend fun addComment(post: String, body: String, parent: String?): String = remoteCall {
        postgrest.rpc("add_comment", buildJsonObject {
            put("target", post)
            put("body", body)
            if (parent != null) put("parent", parent)
        }).decodeAs<String>()
    }

    override fun avatarUrl(path: String): String = config.publicObjectUrl("avatars", path)

    private fun target(id: String) = buildJsonObject { put("target", id) }

    private suspend fun count(function: String, parameters: JsonObject): Int = remoteCall {
        postgrest.rpc(function, parameters).decodeAs<Int>()
    }

    private suspend fun run(function: String, parameters: JsonObject) {
        remoteCall { postgrest.rpc(function, parameters) }
    }
}
