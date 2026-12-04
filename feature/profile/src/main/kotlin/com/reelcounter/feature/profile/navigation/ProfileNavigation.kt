package com.reelcounter.feature.profile.navigation

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavOptions
import androidx.navigation.compose.composable
import com.reelcounter.feature.profile.ProfileEditorMode
import com.reelcounter.feature.profile.ProfileEditorScreen
import com.reelcounter.feature.profile.page.ProfilePageScreen
import kotlinx.serialization.Serializable

@Serializable
data object EditProfileRoute

fun NavController.navigateToEditProfile(navOptions: NavOptions? = null) =
    navigate(route = EditProfileRoute, navOptions = navOptions)

fun NavGraphBuilder.editProfileScreen(onBackClick: () -> Unit) {
    composable<EditProfileRoute> {
        ProfileEditorScreen(mode = ProfileEditorMode.Edit, onBack = onBackClick)
    }
}

/** A profile page. [userId] null = the signed-in user's own. */
@Serializable
data class ProfilePageRoute(val userId: String? = null)

fun NavController.navigateToProfilePage(userId: String? = null) = navigate(route = ProfilePageRoute(userId))

fun NavGraphBuilder.profilePageScreen(
    onBack: () -> Unit,
    onEditProfile: () -> Unit,
    onOpenPost: (postId: String) -> Unit,
    onOpenFollowList: (userId: String, showFollowing: Boolean) -> Unit,
) {
    composable<ProfilePageRoute> {
        ProfilePageScreen(onBack = onBack, onEditProfile = onEditProfile, onOpenPost = onOpenPost, onOpenFollowList = onOpenFollowList)
    }
}
