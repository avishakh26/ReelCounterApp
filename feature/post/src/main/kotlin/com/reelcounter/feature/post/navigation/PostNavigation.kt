package com.reelcounter.feature.post.navigation

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.reelcounter.feature.post.PostDetailScreen
import kotlinx.serialization.Serializable

@Serializable
data class PostDetailRoute(val postId: String)

fun NavController.navigateToPostDetail(postId: String) = navigate(route = PostDetailRoute(postId))

fun NavGraphBuilder.postDetailScreen(onBack: () -> Unit) {
    composable<PostDetailRoute> {
        PostDetailScreen(onBack = onBack)
    }
}
