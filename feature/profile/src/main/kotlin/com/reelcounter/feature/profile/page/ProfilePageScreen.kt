package com.reelcounter.feature.profile.page

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.reelcounter.core.designsystem.component.EmptyState
import com.reelcounter.core.designsystem.component.ErrorState
import com.reelcounter.core.designsystem.component.RcButton
import com.reelcounter.core.designsystem.component.RcOutlinedButton
import com.reelcounter.core.designsystem.component.RcTopAppBar
import com.reelcounter.core.designsystem.component.SkeletonBlock
import com.reelcounter.core.designsystem.icon.RcIcons
import com.reelcounter.core.designsystem.theme.Spacing
import com.reelcounter.core.domain.social.SocialError
import com.reelcounter.core.model.FollowState
import com.reelcounter.core.model.GridPost
import com.reelcounter.core.model.ProfileOverview
import com.reelcounter.core.ui.metric.formatCount
import com.reelcounter.core.ui.profile.Avatar
import com.reelcounter.feature.profile.R

@Composable
internal fun ProfilePageScreen(
    onBack: () -> Unit,
    onEditProfile: () -> Unit,
    onOpenPost: (String) -> Unit,
    onOpenFollowList: (userId: String, showFollowing: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ProfilePageViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResume() }
    ProfilePageScreen(
        uiState = uiState,
        actions = ProfilePageActions(
            onBack = onBack,
            onRefresh = viewModel::refresh,
            onLoadMore = viewModel::loadMore,
            onFollowClick = viewModel::onFollowClick,
            onEditProfile = onEditProfile,
            onOpenPost = onOpenPost,
            onOpenFollowList = onOpenFollowList,
            onErrorShown = viewModel::dismissActionError,
        ),
        modifier = modifier,
    )
}

internal class ProfilePageActions(
    val onBack: () -> Unit = {},
    val onRefresh: () -> Unit = {},
    val onLoadMore: () -> Unit = {},
    val onFollowClick: () -> Unit = {},
    val onEditProfile: () -> Unit = {},
    val onOpenPost: (String) -> Unit = {},
    val onOpenFollowList: (String, Boolean) -> Unit = { _, _ -> },
    val onErrorShown: () -> Unit = {},
)

@Composable
internal fun ProfilePageScreen(uiState: ProfilePageUiState, actions: ProfilePageActions, modifier: Modifier = Modifier) {
    val snackbar = remember { SnackbarHostState() }
    val message = uiState.actionError?.let { stringResource(R.string.feature_profile_page_action_failed) }
    LaunchedEffect(uiState.actionError) {
        if (message != null) {
            snackbar.showSnackbar(message)
            actions.onErrorShown()
        }
    }
    val overview = uiState.overview
    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            RcTopAppBar(
                title = overview?.user?.username.orEmpty(),
                navigationIcon = RcIcons.Back,
                navigationIconContentDescription = stringResource(R.string.feature_profile_page_back),
                onNavigationClick = actions.onBack,
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            when {
                uiState.notFound -> EmptyState(
                    title = stringResource(R.string.feature_profile_page_not_found_title),
                    message = stringResource(R.string.feature_profile_page_not_found_message),
                    icon = RcIcons.Block,
                    modifier = Modifier.fillMaxSize(),
                )
                uiState.error != null -> ErrorState(
                    title = stringResource(R.string.feature_profile_page_error_title),
                    message = stringResource(errorText(uiState.error)),
                    retryLabel = stringResource(com.reelcounter.core.ui.R.string.core_ui_state_retry),
                    onRetry = actions.onRefresh,
                )
                overview == null -> ProfileSkeleton()
                else -> PullToRefreshBox(isRefreshing = uiState.refreshing, onRefresh = actions.onRefresh) {
                    ProfileContent(overview, uiState, actions)
                }
            }
        }
    }
}

@Composable
private fun ProfileContent(overview: ProfileOverview, uiState: ProfilePageUiState, actions: ProfilePageActions) {
    val gridState = rememberLazyGridState()
    val posts = uiState.posts
    LaunchedEffect(gridState, posts?.size, uiState.next) {
        snapshotFlow { gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { last ->
            // The header is item 0; ask for more when the last rows come into view.
            if (uiState.next != null && last >= (posts?.size ?: 0) - 3) actions.onLoadMore()
        }
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        state = gridState,
        modifier = Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxSize(),
        contentPadding = PaddingValues(bottom = 88.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) { Header(overview, uiState, actions) }
        when {
            !overview.canViewContent -> item(span = { GridItemSpan(maxLineSpan) }) {
                EmptyState(
                    title = stringResource(R.string.feature_profile_page_private_title),
                    message = stringResource(R.string.feature_profile_page_private_message),
                    icon = RcIcons.Lock,
                    modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.xl),
                )
            }
            posts == null -> item(span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.fillMaxWidth().padding(Spacing.xl), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            }
            posts.isEmpty() -> item(span = { GridItemSpan(maxLineSpan) }) {
                EmptyState(
                    title = stringResource(R.string.feature_profile_page_no_posts_title),
                    message = stringResource(if (uiState.isSelf) R.string.feature_profile_page_no_posts_self else R.string.feature_profile_page_no_posts_other),
                    icon = RcIcons.Photo,
                    modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.xl),
                )
            }
            else -> {
                items(posts, key = { it.id }) { Tile(it, onClick = { actions.onOpenPost(it.id) }) }
                if (uiState.loadingMore) item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().padding(Spacing.lg), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(overview: ProfileOverview, uiState: ProfilePageUiState, actions: ProfilePageActions) {
    val dash = stringResource(R.string.feature_profile_page_hidden_count)
    Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.screen, vertical = Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.lg)) {
            Avatar(image = overview.user.avatarUrl, name = overview.user.nameForDisplay, size = 80.dp)
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceEvenly) {
                Stat(overview.postCount?.let { formatCount(it) } ?: dash, stringResource(R.string.feature_profile_page_posts))
                Stat(
                    formatCount(overview.followerCount), stringResource(R.string.feature_profile_page_followers),
                    onClick = { actions.onOpenFollowList(overview.user.id, false) }.takeIf { overview.canViewContent },
                )
                Stat(
                    formatCount(overview.followingCount), stringResource(R.string.feature_profile_page_following),
                    onClick = { actions.onOpenFollowList(overview.user.id, true) }.takeIf { overview.canViewContent },
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(overview.user.nameForDisplay, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            overview.bio?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            overview.totalLikes?.let {
                val likes = it.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                Text(
                    pluralStringResource(R.plurals.feature_profile_page_likes, likes, formatCount(likes)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (uiState.isSelf) {
            RcOutlinedButton(text = stringResource(R.string.feature_profile_page_edit), onClick = actions.onEditProfile, modifier = Modifier.fillMaxWidth())
        } else {
            uiState.relationship?.let { relationship ->
                val label = when {
                    relationship.state == FollowState.Following -> R.string.feature_profile_page_following_button
                    relationship.state == FollowState.Requested -> R.string.feature_profile_page_requested
                    relationship.followsMe -> R.string.feature_profile_page_follow_back
                    else -> R.string.feature_profile_page_follow
                }
                if (relationship.state == FollowState.None) {
                    RcButton(text = stringResource(label), onClick = actions.onFollowClick, enabled = !uiState.followBusy, modifier = Modifier.fillMaxWidth())
                } else {
                    RcOutlinedButton(text = stringResource(label), onClick = actions.onFollowClick, enabled = !uiState.followBusy, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun Stat(value: String, label: String, onClick: (() -> Unit)? = null) {
    Column(
        modifier = Modifier.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = Spacing.sm, vertical = Spacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Tile(post: GridPost, onClick: () -> Unit) {
    Box(
        Modifier.aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable(onClick = onClick),
    ) {
        if (post.previewUrl != null) {
            AsyncImage(model = post.previewUrl, contentDescription = stringResource(R.string.feature_profile_page_post_tile), contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        val badge = when {
            post.isVideo -> RcIcons.Play to R.string.feature_profile_page_video
            post.isCarousel -> RcIcons.Carousel to R.string.feature_profile_page_several_photos
            else -> null
        }
        if (badge != null) {
            Icon(
                imageVector = badge.first,
                contentDescription = stringResource(badge.second),
                tint = MaterialTheme.colorScheme.surface,
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(20.dp),
            )
        }
    }
}

@Composable
private fun ProfileSkeleton() {
    Column(Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxWidth().padding(Spacing.screen), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.lg)) {
            SkeletonBlock(Modifier.size(80.dp), shape = CircleShape)
            SkeletonBlock(Modifier.fillMaxWidth().size(width = 200.dp, height = 40.dp))
        }
        SkeletonBlock(Modifier.size(width = 160.dp, height = 16.dp))
        SkeletonBlock(Modifier.fillMaxWidth().size(width = 120.dp, height = 40.dp))
    }
}

private fun errorText(error: SocialError?): Int = when (error) {
    SocialError.Network -> R.string.feature_profile_page_error_network
    SocialError.ServerOutdated -> R.string.feature_profile_page_error_outdated
    else -> R.string.feature_profile_page_error_unknown
}
