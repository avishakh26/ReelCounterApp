package com.reelcounter.core.domain.social

import com.reelcounter.core.domain.Outcome
import com.reelcounter.core.model.GridCursor
import com.reelcounter.core.model.GridPage
import com.reelcounter.core.model.ProfileOverview

/** Reads any account's profile page: header with stats, and the post grid. Visibility is the server's call. */
interface ProfilePageRepository {
    /** Success(null) when the account doesn't exist or a block hides it. */
    suspend fun overview(userId: String): Outcome<ProfileOverview?, SocialError>

    /** Empty for an account whose content the viewer may not see. */
    suspend fun posts(userId: String, after: GridCursor? = null): Outcome<GridPage, SocialError>
}
