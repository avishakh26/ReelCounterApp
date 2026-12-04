package com.reelcounter.feature.post

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.reelcounter.core.designsystem.component.EmptyState
import com.reelcounter.core.designsystem.component.ErrorState
import com.reelcounter.core.designsystem.component.RcButton
import com.reelcounter.core.designsystem.component.RcTextButton
import com.reelcounter.core.designsystem.component.RcTextField
import com.reelcounter.core.designsystem.component.RcTopAppBar
import com.reelcounter.core.designsystem.icon.RcIcons
import com.reelcounter.core.designsystem.theme.Spacing
import com.reelcounter.core.domain.social.EngagementError
import com.reelcounter.core.model.Comment
import com.reelcounter.core.model.CommentLimits
import com.reelcounter.core.ui.metric.formatCount
import com.reelcounter.core.ui.post.EngagementBar
import com.reelcounter.core.ui.profile.Avatar

@Composable
internal fun PostDetailScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PostDetailViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    PostDetailScreen(
        uiState = uiState,
        actions = PostDetailActions(
            onBack = onBack,
            onRetry = viewModel::load,
            onLike = viewModel::onLikeClick,
            onSave = viewModel::onSaveClick,
            onDraftChange = viewModel::onDraftChange,
            onSend = viewModel::send,
            onReplyTo = viewModel::onReplyTo,
            onCancelReply = viewModel::cancelReply,
            onCommentLike = viewModel::onCommentLike,
            onDelete = viewModel::onDelete,
            onToggleReplies = viewModel::onToggleReplies,
            onLoadMore = viewModel::loadMore,
            onLoadMoreReplies = viewModel::onLoadMoreReplies,
            onErrorShown = viewModel::dismissActionError,
        ),
        modifier = modifier,
    )
}

internal class PostDetailActions(
    val onBack: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onLike: () -> Unit = {},
    val onSave: () -> Unit = {},
    val onDraftChange: (String) -> Unit = {},
    val onSend: () -> Unit = {},
    val onReplyTo: (Comment) -> Unit = {},
    val onCancelReply: () -> Unit = {},
    val onCommentLike: (Comment) -> Unit = {},
    val onDelete: (Comment) -> Unit = {},
    val onToggleReplies: (Comment) -> Unit = {},
    val onLoadMore: () -> Unit = {},
    val onLoadMoreReplies: (Comment) -> Unit = {},
    val onErrorShown: () -> Unit = {},
)

@Composable
internal fun PostDetailScreen(uiState: PostDetailUiState, actions: PostDetailActions, modifier: Modifier = Modifier) {
    val snackbar = remember { SnackbarHostState() }
    val errorMessage = uiState.actionError?.let { stringResource(errorText(it)) }
    LaunchedEffect(uiState.actionError) {
        if (errorMessage != null) {
            snackbar.showSnackbar(errorMessage)
            actions.onErrorShown()
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            RcTopAppBar(
                title = stringResource(R.string.feature_post_title),
                navigationIcon = RcIcons.Back,
                navigationIconContentDescription = stringResource(R.string.feature_post_back),
                onNavigationClick = actions.onBack,
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (uiState.engagement != null) CommentComposer(uiState, actions)
        },
    ) { innerPadding ->
        Box(Modifier.padding(innerPadding).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            when {
                uiState.notFound -> EmptyState(
                    title = stringResource(R.string.feature_post_not_found_title),
                    message = stringResource(R.string.feature_post_not_found_message),
                )
                uiState.engagement == null && uiState.loadError != null -> ErrorState(
                    title = stringResource(R.string.feature_post_load_failed_title),
                    message = stringResource(errorText(uiState.loadError)),
                    retryLabel = stringResource(com.reelcounter.core.ui.R.string.core_ui_state_retry),
                    onRetry = actions.onRetry,
                )
                uiState.engagement == null -> CircularProgressIndicator(Modifier.padding(top = Spacing.xxl))
                else -> Content(uiState, actions)
            }
        }
    }
}

@Composable
private fun Content(uiState: PostDetailUiState, actions: PostDetailActions) {
    val engagement = checkNotNull(uiState.engagement)
    LazyColumn(
        modifier = Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = Spacing.screen, vertical = Spacing.md),
    ) {
        item(key = "bar") {
            EngagementBar(engagement, onLike = actions.onLike, onComment = {}, onSave = actions.onSave)
            HorizontalDivider(Modifier.padding(vertical = Spacing.sm))
            Text(stringResource(R.string.feature_post_comments_title), style = MaterialTheme.typography.titleMedium)
        }
        val comments = uiState.comments
        when {
            comments == null -> item(key = "loading") {
                Box(Modifier.fillMaxWidth().padding(Spacing.xl), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
            comments.isEmpty() -> item(key = "empty") {
                EmptyState(
                    title = stringResource(R.string.feature_post_no_comments_title),
                    message = stringResource(R.string.feature_post_no_comments_message),
                    icon = RcIcons.Comment,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            else -> {
                items(comments, key = { it.id }) { comment ->
                    CommentRow(comment, uiState.viewerId, isReply = false, actions)
                    val replies = uiState.replies[comment.id]
                    if (comment.replyCount > 0) {
                        RcTextButton(
                            text = when {
                                replies?.expanded == true -> stringResource(R.string.feature_post_hide_replies)
                                comment.replyCount == 1 -> stringResource(R.string.feature_post_view_reply)
                                else -> stringResource(R.string.feature_post_view_replies, comment.replyCount)
                            },
                            onClick = { actions.onToggleReplies(comment) },
                            modifier = Modifier.padding(start = 48.dp),
                        )
                    }
                    if (replies?.expanded == true) {
                        replies.replies.forEach { reply ->
                            Box(Modifier.padding(start = 48.dp)) { CommentRow(reply, uiState.viewerId, isReply = true, actions) }
                        }
                        if (replies.loading) {
                            CircularProgressIndicator(Modifier.padding(start = 48.dp).size(20.dp), strokeWidth = 2.dp)
                        } else if (replies.next != null) {
                            RcTextButton(
                                text = stringResource(R.string.feature_post_more_replies),
                                onClick = { actions.onLoadMoreReplies(comment) },
                                modifier = Modifier.padding(start = 48.dp),
                            )
                        }
                    }
                }
                if (uiState.next != null) {
                    item(key = "more") {
                        RcTextButton(
                            text = stringResource(R.string.feature_post_load_more),
                            onClick = actions.onLoadMore,
                            enabled = !uiState.loadingMore,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentRow(comment: Comment, viewerId: String?, isReply: Boolean, actions: PostDetailActions) {
    Row(Modifier.fillMaxWidth().padding(vertical = Spacing.sm), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
        Avatar(image = comment.author.avatarUrl, name = comment.author.nameForDisplay, size = if (isReply) 28.dp else 36.dp)
        Column(Modifier.weight(1f)) {
            Text(comment.author.username, style = MaterialTheme.typography.labelLarge)
            Text(comment.body, style = MaterialTheme.typography.bodyMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                RcTextButton(text = stringResource(R.string.feature_post_reply), onClick = { actions.onReplyTo(comment) })
                if (comment.author.id == viewerId) {
                    RcTextButton(text = stringResource(R.string.feature_post_delete), onClick = { actions.onDelete(comment) }, isDestructive = true)
                }
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            IconButton(onClick = { actions.onCommentLike(comment) }, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = if (comment.likedByMe) RcIcons.Like else RcIcons.LikeOutlined,
                    contentDescription = stringResource(if (comment.likedByMe) R.string.feature_post_unlike_comment else R.string.feature_post_like_comment),
                    tint = if (comment.likedByMe) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            if (comment.likeCount > 0) {
                Text(formatCount(comment.likeCount), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun CommentComposer(uiState: PostDetailUiState, actions: PostDetailActions) {
    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp, modifier = Modifier.imePadding()) {
        Column(Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm)) {
            uiState.replyingTo?.let { target ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.feature_post_replying_to, target.author.username),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = actions.onCancelReply, modifier = Modifier.size(32.dp)) {
                        Icon(RcIcons.Close, contentDescription = stringResource(R.string.feature_post_cancel_reply), modifier = Modifier.size(18.dp))
                    }
                }
            }
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                RcTextField(
                    value = uiState.draft,
                    onValueChange = actions.onDraftChange,
                    label = stringResource(if (uiState.replyingTo != null) R.string.feature_post_reply_hint else R.string.feature_post_comment_hint),
                    modifier = Modifier.weight(1f),
                    errorText = if (uiState.draftTooLong) stringResource(R.string.feature_post_too_long, CommentLimits.MAX_BODY) else null,
                    enabled = !uiState.sending,
                )
                RcButton(
                    text = stringResource(R.string.feature_post_send),
                    onClick = actions.onSend,
                    enabled = uiState.canSend,
                    loading = uiState.sending,
                    modifier = Modifier.padding(top = Spacing.xs),
                )
            }
        }
    }
}

internal fun errorText(error: EngagementError): Int = when (error) {
    EngagementError.Network -> R.string.feature_post_error_network
    EngagementError.RateLimited -> R.string.feature_post_error_rate_limited
    EngagementError.NotSignedIn -> R.string.feature_post_error_not_signed_in
    EngagementError.ServerOutdated -> R.string.feature_post_error_server_outdated
    EngagementError.NotFound -> R.string.feature_post_error_not_found
    EngagementError.InvalidComment -> R.string.feature_post_error_invalid
    is EngagementError.Unknown -> R.string.feature_post_error_unknown
}
