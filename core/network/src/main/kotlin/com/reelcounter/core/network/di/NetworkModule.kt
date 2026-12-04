package com.reelcounter.core.network.di

import com.reelcounter.core.network.BuildConfig
import com.reelcounter.core.network.SupabaseConfig
import com.reelcounter.core.network.activity.ActivityRemoteDataSource
import com.reelcounter.core.network.activity.SupabaseActivityRemoteDataSource
import com.reelcounter.core.network.auth.AuthRemoteDataSource
import com.reelcounter.core.network.auth.SupabaseAuthRemoteDataSource
import com.reelcounter.core.network.profile.ProfileRemoteDataSource
import com.reelcounter.core.network.profile.SupabaseProfileRemoteDataSource
import com.reelcounter.core.network.realtime.RealtimeRemoteDataSource
import com.reelcounter.core.network.realtime.SupabaseRealtimeRemoteDataSource
import com.reelcounter.core.network.session.EncryptedAuthStorage
import com.reelcounter.core.network.social.EngagementRemoteDataSource
import com.reelcounter.core.network.social.FeedRemoteDataSource
import com.reelcounter.core.network.social.ProfilePageRemoteDataSource
import com.reelcounter.core.network.social.ReelsRemoteDataSource
import com.reelcounter.core.network.social.SupabaseReelsRemoteDataSource
import com.reelcounter.core.network.social.SupabaseProfilePageRemoteDataSource
import com.reelcounter.core.network.social.FollowRemoteDataSource
import com.reelcounter.core.network.social.FriendActivityRemoteDataSource
import com.reelcounter.core.network.social.PostRemoteDataSource
import com.reelcounter.core.network.social.SocialRemoteDataSource
import com.reelcounter.core.network.social.SupabaseEngagementRemoteDataSource
import com.reelcounter.core.network.social.SupabaseFeedRemoteDataSource
import com.reelcounter.core.network.social.SupabaseFollowRemoteDataSource
import com.reelcounter.core.network.social.SupabaseFriendActivityRemoteDataSource
import com.reelcounter.core.network.social.SupabasePostRemoteDataSource
import com.reelcounter.core.network.social.SupabaseSocialRemoteDataSource
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.FlowType
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.storage.Storage
import javax.inject.Singleton
import kotlin.time.Duration.Companion.minutes

@Module
@InstallIn(SingletonComponent::class)
internal abstract class NetworkModule {

    @Binds
    abstract fun bindAuthRemoteDataSource(impl: SupabaseAuthRemoteDataSource): AuthRemoteDataSource

    @Binds
    abstract fun bindProfileRemoteDataSource(impl: SupabaseProfileRemoteDataSource): ProfileRemoteDataSource

    @Binds
    abstract fun bindActivityRemoteDataSource(impl: SupabaseActivityRemoteDataSource): ActivityRemoteDataSource

    @Binds
    abstract fun bindSocialRemoteDataSource(impl: SupabaseSocialRemoteDataSource): SocialRemoteDataSource

    @Binds
    abstract fun bindFollowRemoteDataSource(impl: SupabaseFollowRemoteDataSource): FollowRemoteDataSource

    @Binds
    abstract fun bindEngagementRemoteDataSource(impl: SupabaseEngagementRemoteDataSource): EngagementRemoteDataSource

    @Binds
    abstract fun bindFeedRemoteDataSource(impl: SupabaseFeedRemoteDataSource): FeedRemoteDataSource

    @Binds
    abstract fun bindProfilePageRemoteDataSource(impl: SupabaseProfilePageRemoteDataSource): ProfilePageRemoteDataSource

    @Binds
    abstract fun bindReelsRemoteDataSource(impl: SupabaseReelsRemoteDataSource): ReelsRemoteDataSource

    @Binds
    abstract fun bindPostRemoteDataSource(impl: SupabasePostRemoteDataSource): PostRemoteDataSource

    @Binds
    abstract fun bindFriendActivityRemoteDataSource(impl: SupabaseFriendActivityRemoteDataSource): FriendActivityRemoteDataSource

    @Binds
    abstract fun bindRealtimeRemoteDataSource(impl: SupabaseRealtimeRemoteDataSource): RealtimeRemoteDataSource

    companion object {
        @Provides
        @Singleton
        fun provideSupabaseConfig(): SupabaseConfig = SupabaseConfig(
            url = BuildConfig.SUPABASE_URL,
            publishableKey = BuildConfig.SUPABASE_PUBLISHABLE_KEY,
        )

        @Provides
        @Singleton
        fun provideSupabaseClient(config: SupabaseConfig, storage: EncryptedAuthStorage): SupabaseClient {
            check(config.isConfigured) { "Supabase is not configured; set it in secrets.properties." }
            return createSupabaseClient(supabaseUrl = config.url, supabaseKey = config.publishableKey) {
                install(Auth) {
                    // Email codes don't need it, but PKCE is the safe default for any redirect flow added later.
                    flowType = FlowType.PKCE
                    sessionManager = storage
                    codeVerifierCache = storage
                    autoLoadFromStorage = true
                    autoSaveToStorage = true
                    alwaysAutoRefresh = true
                }
                install(Postgrest)
                install(Realtime)
                install(Storage) {
                    // Videos can be 100 MB; the default 2 minutes is too short on a slow connection.
                    transferTimeout = 15.minutes
                }
            }
        }
    }
}
