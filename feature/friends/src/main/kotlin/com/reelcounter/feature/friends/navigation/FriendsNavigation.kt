package com.reelcounter.feature.friends.navigation

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavOptions
import androidx.navigation.compose.composable
import androidx.navigation.navigation
import com.reelcounter.feature.friends.FriendsScreen
import com.reelcounter.feature.friends.detail.FriendDetailScreen
import com.reelcounter.feature.friends.follow.FollowListScreen
import com.reelcounter.feature.friends.follow.FollowRequestsScreen
import kotlinx.serialization.Serializable

/** The Friends tab is a nested graph, so a friend's dashboard opened from it keeps the tab selected. */
@Serializable
data object FriendsGraph

@Serializable
data object FriendsRoute

@Serializable
data class FriendDetailRoute(val userId: String)

/** Followers and following of [userId] (null = the signed-in user); opens on Following if [showFollowing]. */
@Serializable
data class FollowListRoute(val userId: String? = null, val showFollowing: Boolean = false)

@Serializable
data object FollowRequestsRoute

fun NavController.navigateToFriends(navOptions: NavOptions? = null) =
    navigate(route = FriendsGraph, navOptions = navOptions)

fun NavController.navigateToFriendDetail(userId: String) = navigate(route = FriendDetailRoute(userId))

fun NavController.navigateToFollowList(userId: String? = null, showFollowing: Boolean = false) =
    navigate(route = FollowListRoute(userId, showFollowing))

fun NavController.navigateToFollowRequests() = navigate(route = FollowRequestsRoute)

fun NavGraphBuilder.friendsGraph(
    onOpenPrivacy: () -> Unit,
    onOpenFriend: (userId: String) -> Unit,
    onOpenFollowList: (showFollowing: Boolean) -> Unit,
    onOpenFollowRequests: () -> Unit,
    onBack: () -> Unit,
) {
    navigation<FriendsGraph>(startDestination = FriendsRoute) {
        composable<FriendsRoute> {
            FriendsScreen(
                onOpenPrivacy = onOpenPrivacy,
                onOpenFriend = onOpenFriend,
                onOpenFollowList = onOpenFollowList,
                onOpenFollowRequests = onOpenFollowRequests,
            )
        }
        composable<FollowListRoute> {
            FollowListScreen(onBack = onBack)
        }
        composable<FollowRequestsRoute> {
            FollowRequestsScreen(onBack = onBack)
        }
        composable<FriendDetailRoute> {
            FriendDetailScreen(onBack = onBack)
        }
    }
}
