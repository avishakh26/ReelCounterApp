package com.reelcounter.core.network.social

import com.reelcounter.core.network.SupabaseConfig
import com.reelcounter.core.network.remoteCall
import dagger.Lazy
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject

/** The follow-graph RPCs (migration 20261204120000). Methods throw RemoteException. */
interface FollowRemoteDataSource {
    suspend fun relationship(target: String): NetworkRelationship?

    /** Each returns the RPC's status word, e.g. "following", "requested" or "not_found". */
    suspend fun follow(target: String): String
    suspend fun unfollow(target: String): String
    suspend fun respond(requester: String, accept: Boolean): String
    suspend fun removeFollower(follower: String): String

    suspend fun requests(): List<NetworkFollowRequest>
    suspend fun followers(target: String, pageSize: Int, afterAt: String?, afterId: String?): List<NetworkFollowEntry>
    suspend fun following(target: String, pageSize: Int, afterAt: String?, afterId: String?): List<NetworkFollowEntry>

    suspend fun isAccountPrivate(userId: String): Boolean
    suspend fun setAccountPrivate(userId: String, private: Boolean)

    fun avatarUrl(path: String): String
}

@Serializable
data class NetworkRelationship(
    @SerialName("i_follow") val iFollow: String,
    @SerialName("follows_me") val followsMe: Boolean,
    @SerialName("blocked_by_me") val blockedByMe: Boolean,
)

@Serializable
data class NetworkFollowEntry(
    @SerialName("user_id") val userId: String,
    val username: String,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("avatar_path") val avatarPath: String? = null,
    @SerialName("followed_at") val followedAt: String,
    @SerialName("i_follow") val iFollow: String,
    @SerialName("follows_me") val followsMe: Boolean,
)

@Serializable
data class NetworkFollowRequest(
    @SerialName("user_id") val userId: String,
    val username: String,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("avatar_path") val avatarPath: String? = null,
    @SerialName("requested_at") val requestedAt: String,
)

@Serializable
private data class AccountPrivateRow(@SerialName("account_private") val accountPrivate: Boolean)

internal class SupabaseFollowRemoteDataSource @Inject constructor(
    private val client: Lazy<SupabaseClient>,
    private val config: SupabaseConfig,
) : FollowRemoteDataSource {

    private val postgrest get() = client.get().postgrest

    override suspend fun relationship(target: String): NetworkRelationship? = remoteCall {
        postgrest.rpc("relationship", buildJsonObject { put("target", target) }).decodeList<NetworkRelationship>().firstOrNull()
    }

    override suspend fun follow(target: String) = status("follow_user", buildJsonObject { put("target", target) })

    override suspend fun unfollow(target: String) = status("unfollow_user", buildJsonObject { put("target", target) })

    override suspend fun respond(requester: String, accept: Boolean) =
        status("respond_follow_request", buildJsonObject {
            put("requester", requester)
            put("accept", accept)
        })

    override suspend fun removeFollower(follower: String) = status("remove_follower", buildJsonObject { put("follower", follower) })

    override suspend fun requests(): List<NetworkFollowRequest> = remoteCall {
        postgrest.rpc("my_follow_requests").decodeList()
    }

    override suspend fun followers(target: String, pageSize: Int, afterAt: String?, afterId: String?) =
        page("list_followers", target, pageSize, afterAt, afterId)

    override suspend fun following(target: String, pageSize: Int, afterAt: String?, afterId: String?) =
        page("list_following", target, pageSize, afterAt, afterId)

    override suspend fun isAccountPrivate(userId: String): Boolean = remoteCall {
        postgrest.from("user_privacy_settings")
            .select(Columns.list("account_private")) { filter { eq("user_id", userId) } }
            .decodeSingleOrNull<AccountPrivateRow>()?.accountPrivate ?: false
    }

    override suspend fun setAccountPrivate(userId: String, private: Boolean) {
        remoteCall {
            postgrest.from("user_privacy_settings").update(buildJsonObject { put("account_private", private) }) {
                filter { eq("user_id", userId) }
            }
        }
    }

    override fun avatarUrl(path: String): String = config.publicObjectUrl("avatars", path)

    private suspend fun page(function: String, target: String, pageSize: Int, afterAt: String?, afterId: String?) =
        remoteCall {
            postgrest.rpc(function, buildJsonObject {
                put("target", target)
                put("page_size", pageSize)
                if (afterAt != null && afterId != null) {
                    put("after_at", afterAt)
                    put("after_id", afterId)
                }
            }).decodeList<NetworkFollowEntry>()
        }

    private suspend fun status(function: String, parameters: JsonObject): String = remoteCall {
        postgrest.rpc(function, parameters).decodeAs<String>()
    }
}
