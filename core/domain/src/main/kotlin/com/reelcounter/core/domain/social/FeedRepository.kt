package com.reelcounter.core.domain.social

import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.model.FeedCursor
import com.reelcounter.core.model.FeedPage

/** The home feed: the user's own posts and those of the accounts they follow, newest first. */
interface FeedRepository {
    /** The first page, or the one after [after]. Posts come with ready-to-load media URLs. */
    suspend fun page(after: FeedCursor? = null): Outcome<FeedPage, SocialError>
}
