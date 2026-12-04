package com.reelcounter.feature.reels.navigation

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavOptions
import androidx.navigation.compose.composable
import com.reelcounter.feature.reels.ReelsScreen
import kotlinx.serialization.Serializable

@Serializable
data object ReelsRoute

fun NavController.navigateToReels(navOptions: NavOptions? = null) = navigate(route = ReelsRoute, navOptions = navOptions)

fun NavGraphBuilder.reelsScreen(onOpenComments: (postId: String) -> Unit, onOpenProfile: (userId: String) -> Unit) {
    composable<ReelsRoute> {
        ReelsScreen(onOpenComments = onOpenComments, onOpenProfile = onOpenProfile)
    }
}
