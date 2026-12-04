package com.reelcounter.feature.create.navigation

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.reelcounter.feature.create.CreatePostScreen
import kotlinx.serialization.Serializable

@Serializable
data object CreatePostRoute

fun NavController.navigateToCreatePost() = navigate(route = CreatePostRoute)

fun NavGraphBuilder.createPostScreen(onClose: () -> Unit, onViewPost: (postId: String) -> Unit) {
    composable<CreatePostRoute> {
        CreatePostScreen(onClose = onClose, onViewPost = onViewPost)
    }
}
