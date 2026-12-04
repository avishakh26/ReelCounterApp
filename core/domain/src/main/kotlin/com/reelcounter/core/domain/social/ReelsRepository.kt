package com.reelcounter.core.domain.social

import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.model.ReelCursor
import com.reelcounter.core.model.ReelPage

/** The Reels feed: short videos from public accounts and the accounts the user follows. */
interface ReelsRepository {
    suspend fun page(after: ReelCursor? = null): Outcome<ReelPage, SocialError>

    /** Counts the signed-in user as a viewer once; returns the reel's view count. */
    suspend fun recordView(reelId: String): Outcome<Int, EngagementError>
}
