package com.reelcounter.feature.feed

import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.reelcounter.core.designsystem.component.EmptyState
import com.reelcounter.core.designsystem.component.ErrorState
import com.reelcounter.core.designsystem.component.RcButton
import com.reelcounter.core.designsystem.component.RcScreenHeader
import com.reelcounter.core.designsystem.component.SkeletonBlock
import com.reelcounter.core.designsystem.icon.RcIcons
import com.reelcounter.core.designsystem.theme.Spacing
import com.reelcounter.core.domain.social.EngagementError
import com.reelcounter.core.domain.social.SocialError
import com.reelcounter.core.model.FeedMedia
import com.reelcounter.core.model.FeedPost
import com.reelcounter.core.model.MediaKind
import com.reelcounter.core.ui.post.EngagementBar
import com.reelcounter.core.ui.profile.Avatar
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
internal fun FeedScreen(
    onOpenPost: (String) -> Unit,
    onFindPeople: () -> Unit,
    onOpenProfile: (String?) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: FeedViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResume() }
    FeedScreen(
        uiState = uiState,
        actions = FeedActions(
            onRefresh = viewModel::refresh,
            onLoadMore = viewModel::loadMore,
            onLike = viewModel::onLike,
            onSave = viewModel::onSave,
            onOpenPost = onOpenPost,
            onFindPeople = onFindPeople,
            onOpenProfile = onOpenProfile,
            onErrorShown = viewModel::dismissActionError,
        ),
        modifier = modifier,
    )
}

internal class FeedActions(
    val onRefresh: () -> Unit = {},
    val onLoadMore: () -> Unit = {},
    val onLike: (String) -> Unit = {},
    val onSave: (String) -> Unit = {},
    val onOpenPost: (String) -> Unit = {},
    val onFindPeople: () -> Unit = {},
    val onOpenProfile: (String?) -> Unit = {},
    val onErrorShown: () -> Unit = {},
)

@Composable
internal fun FeedScreen(uiState: FeedUiState, actions: FeedActions, modifier: Modifier = Modifier) {
    val snackbar = remember { SnackbarHostState() }
    val actionMessage = uiState.actionError?.let { stringResource(actionErrorText(it)) }
    LaunchedEffect(uiState.actionError) {
        if (actionMessage != null) {
            snackbar.showSnackbar(actionMessage)
            actions.onErrorShown()
        }
    }
    val refreshFailed = stringResource(R.string.feature_feed_refresh_failed)
    LaunchedEffect(uiState.error, uiState.posts) {
        // With posts on screen, a failed refresh is a quiet note rather than a blank error page.
        if (uiState.error != null && uiState.posts != null) snackbar.showSnackbar(refreshFailed)
    }

    Scaffold(modifier = modifier, snackbarHost = { SnackbarHost(snackbar) }, containerColor = MaterialTheme.colorScheme.background) { padding ->
        Column(Modifier.padding(padding).fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            RcScreenHeader(
                title = stringResource(R.string.feature_feed_title),
                modifier = Modifier.widthIn(max = Spacing.contentMaxWidth).padding(horizontal = Spacing.screen),
                trailing = {
                    IconButton(onClick = { actions.onOpenProfile(null) }) {
                        Icon(RcIcons.Profile, contentDescription = stringResource(R.string.feature_feed_my_profile))
                    }
                },
            )
            val posts = uiState.posts
            when {
                posts == null && uiState.error != null -> ErrorState(
                    title = stringResource(R.string.feature_feed_error_title),
                    message = stringResource(feedErrorText(uiState.error)),
                    retryLabel = stringResource(com.reelcounter.core.ui.R.string.core_ui_state_retry),
                    onRetry = actions.onRefresh,
                )
                posts == null -> FeedSkeleton()
                posts.isEmpty() -> PullToRefreshBox(isRefreshing = uiState.refreshing, onRefresh = actions.onRefresh) {
                    EmptyState(
                        title = stringResource(R.string.feature_feed_empty_title),
                        message = stringResource(R.string.feature_feed_empty_message),
                        icon = RcIcons.Reels,
                        modifier = Modifier.fillMaxSize(),
                        action = { RcButton(text = stringResource(R.string.feature_feed_find_people), onClick = actions.onFindPeople) },
                    )
                }
                else -> PullToRefreshBox(isRefreshing = uiState.refreshing, onRefresh = actions.onRefresh) {
                    FeedList(posts, uiState, actions)
                }
            }
        }
    }
}

@Composable
private fun FeedList(posts: List<FeedPost>, uiState: FeedUiState, actions: FeedActions) {
    val listState = rememberLazyListState()
    // Ask for the next page when the last few posts come into view.
    LaunchedEffect(listState, posts.size, uiState.next) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { last ->
            if (uiState.next != null && last >= posts.size - 3) actions.onLoadMore()
        }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 88.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        itemsIndexed(posts, key = { _, post -> post.id }) { _, post ->
            PostCard(
                post = post,
                onLike = { actions.onLike(post.id) },
                onSave = { actions.onSave(post.id) },
                onOpen = { actions.onOpenPost(post.id) },
                onOpenAuthor = { actions.onOpenProfile(post.author.id) },
                modifier = Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxWidth(),
            )
        }
        if (uiState.loadingMore) {
            item(key = "more") {
                Box(Modifier.fillMaxWidth().padding(Spacing.lg), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            }
        }
    }
}

@Composable
private fun FeedSkeleton() {
    Column(Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxWidth().padding(Spacing.screen), verticalArrangement = Arrangement.spacedBy(Spacing.lg)) {
        repeat(2) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.md), verticalAlignment = Alignment.CenterVertically) {
                SkeletonBlock(Modifier.size(36.dp), shape = androidx.compose.foundation.shape.CircleShape)
                SkeletonBlock(Modifier.fillMaxWidth(0.4f).size(width = 120.dp, height = 16.dp))
            }
            SkeletonBlock(Modifier.fillMaxWidth().aspectRatio(1f))
        }
    }
}

@Composable
private fun PostCard(post: FeedPost, onLike: () -> Unit, onSave: () -> Unit, onOpen: () -> Unit, onOpenAuthor: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier = modifier.padding(vertical = Spacing.sm)) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onOpenAuthor).padding(horizontal = Spacing.screen, vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Avatar(image = post.author.avatarUrl, name = post.author.nameForDisplay, size = 36.dp)
            Column(Modifier.weight(1f)) {
                Text(post.author.username, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                post.location?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Text(timeAgoText(post.createdAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        MediaPager(post.media, onOpen)
        EngagementBar(
            engagement = post.engagement,
            onLike = onLike,
            onComment = onOpen,
            onSave = onSave,
            modifier = Modifier.padding(horizontal = Spacing.sm),
        )
        Column(Modifier.padding(horizontal = Spacing.screen), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            if (post.caption.isNotBlank()) Caption(post.author.username, post.caption)
            val comments = post.engagement.commentCount
            Text(
                text = when {
                    comments == 0 -> stringResource(R.string.feature_feed_add_comment)
                    else -> pluralStringResource(R.plurals.feature_feed_view_comments, comments, comments)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clickable(onClick = onOpen).padding(vertical = Spacing.xs),
            )
        }
    }
}

@Composable
private fun Caption(username: String, caption: String) {
    var expanded by remember(caption) { mutableStateOf(false) }
    Text(
        text = androidx.compose.ui.text.buildAnnotatedString {
            pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold))
            append(username)
            pop()
            append("  ")
            append(caption)
        },
        style = MaterialTheme.typography.bodyMedium,
        maxLines = if (expanded) Int.MAX_VALUE else 3,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { /* truncation is visible; tapping expands */ },
        modifier = Modifier.clickable { expanded = !expanded },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaPager(media: List<FeedMedia>, onOpen: () -> Unit) {
    if (media.isEmpty()) return
    // One shape for the whole post, from its first file, like the grid on a profile.
    val ratio = media.first().aspectRatio
    val pager = rememberPagerState(pageCount = { media.size })
    Box(Modifier.fillMaxWidth().aspectRatio(ratio)) {
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
            val item = media[page]
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable(onClick = onOpen)) {
                AsyncImage(
                    model = item.previewUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                if (item.type == MediaKind.Video) VideoBadge(item.durationMs, Modifier.align(Alignment.Center))
            }
        }
        if (media.size > 1) {
            Surface(
                color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.align(Alignment.TopEnd).padding(Spacing.sm),
            ) {
                Text(
                    text = "${pager.currentPage + 1}/${media.size}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs),
                )
            }
        }
    }
}

@Composable
private fun VideoBadge(durationMs: Int?, modifier: Modifier) {
    Surface(color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f), shape = RoundedCornerShape(24.dp), modifier = modifier) {
        Row(Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Icon(RcIcons.Video, contentDescription = stringResource(R.string.feature_feed_video), tint = MaterialTheme.colorScheme.surface)
            if (durationMs != null) {
                val seconds = (durationMs / 1000).coerceAtLeast(1)
                Text("%d:%02d".format(seconds / 60, seconds % 60), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.surface)
            }
        }
    }
}

@Composable
private fun timeAgoText(createdAt: String): String {
    val created = parseInstant(createdAt) ?: return ""
    return when (val ago = timeAgo(created, Instant.now())) {
        TimeAgo.JustNow -> stringResource(R.string.feature_feed_time_now)
        is TimeAgo.Minutes -> stringResource(R.string.feature_feed_time_minutes, ago.value)
        is TimeAgo.Hours -> stringResource(R.string.feature_feed_time_hours, ago.value)
        is TimeAgo.Days -> stringResource(R.string.feature_feed_time_days, ago.value)
        is TimeAgo.Weeks -> stringResource(R.string.feature_feed_time_weeks, ago.value)
        TimeAgo.Older -> {
            val locale = LocalConfiguration.current.locales[0]
            DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
                .format(created.atZone(ZoneId.systemDefault()).toLocalDate())
        }
    }
}

internal fun feedErrorText(error: SocialError?): Int = when (error) {
    SocialError.Network -> R.string.feature_feed_error_network
    SocialError.ServerOutdated -> R.string.feature_feed_error_server_outdated
    else -> R.string.feature_feed_error_unknown
}

internal fun actionErrorText(error: EngagementError): Int = when (error) {
    EngagementError.Network -> R.string.feature_feed_action_offline
    EngagementError.RateLimited -> R.string.feature_feed_action_rate_limited
    EngagementError.NotFound -> R.string.feature_feed_action_unavailable
    else -> R.string.feature_feed_action_failed
}
