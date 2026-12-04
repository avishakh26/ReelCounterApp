package com.reelcounter.feature.feed.navigation

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavOptions
import androidx.navigation.compose.composable
import com.reelcounter.feature.feed.FeedScreen
import kotlinx.serialization.Serializable

@Serializable
data object FeedRoute

fun NavController.navigateToFeed(navOptions: NavOptions? = null) = navigate(route = FeedRoute, navOptions = navOptions)

/**
 * @param onOpenPost opens a post (comments, full view).
 * @param onFindPeople for an empty feed: the place to follow people.
 * @param onOpenProfile an author's profile; null = the signed-in user's own.
 */
fun NavGraphBuilder.feedScreen(
    onOpenPost: (postId: String) -> Unit,
    onFindPeople: () -> Unit,
    onOpenProfile: (userId: String?) -> Unit,
) {
    composable<FeedRoute> {
        FeedScreen(onOpenPost = onOpenPost, onFindPeople = onFindPeople, onOpenProfile = onOpenProfile)
    }
}
