package com.reelcounter.feature.friends.follow

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.reelcounter.core.designsystem.component.EmptyState
import com.reelcounter.core.designsystem.component.ErrorState
import com.reelcounter.core.designsystem.component.RcButton
import com.reelcounter.core.designsystem.component.RcButtonSize
import com.reelcounter.core.designsystem.component.RcListCard
import com.reelcounter.core.designsystem.component.RcOutlinedButton
import com.reelcounter.core.designsystem.component.RcSegmentedControl
import com.reelcounter.core.designsystem.component.RcTopAppBar
import com.reelcounter.core.designsystem.icon.RcIcons
import com.reelcounter.core.designsystem.theme.Spacing
import com.reelcounter.core.domain.social.SocialError
import com.reelcounter.core.model.FollowEntry
import com.reelcounter.core.model.FollowState
import com.reelcounter.core.model.UserSummary
import com.reelcounter.core.ui.profile.Avatar
import com.reelcounter.feature.friends.R

@Composable
internal fun FollowListScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: FollowListViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    FollowListScreen(
        uiState = uiState,
        onBack = onBack,
        onTabSelected = viewModel::onTabSelected,
        onRetry = viewModel::retry,
        onLoadMore = viewModel::loadMore,
        onToggleFollow = viewModel::toggleFollow,
        onActionMessageShown = viewModel::onActionMessageShown,
        modifier = modifier,
    )
}

@Composable
internal fun FollowListScreen(
    uiState: FollowListUiState,
    onBack: () -> Unit,
    onTabSelected: (FollowTab) -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onToggleFollow: (FollowEntry) -> Unit,
    onActionMessageShown: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbar = remember { SnackbarHostState() }
    val message = when {
        uiState.actionNotFound -> stringResource(R.string.feature_friends_follow_not_found)
        uiState.actionError != null -> stringResource(followErrorText(uiState.actionError))
        else -> null
    }
    LaunchedEffect(message) {
        if (message != null) {
            snackbar.showSnackbar(message)
            onActionMessageShown()
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            RcTopAppBar(
                title = stringResource(R.string.feature_friends_follow_title),
                navigationIcon = RcIcons.Back,
                navigationIconContentDescription = stringResource(R.string.feature_friends_follow_back),
                onNavigationClick = onBack,
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .padding(horizontal = Spacing.screen),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            RcSegmentedControl(
                options = listOf(
                    stringResource(R.string.feature_friends_follow_tab_followers),
                    stringResource(R.string.feature_friends_follow_tab_following),
                ),
                selectedIndex = uiState.tab.ordinal,
                onSelect = { onTabSelected(FollowTab.entries[it]) },
                modifier = Modifier.widthIn(max = Spacing.contentMaxWidth),
            )
            FollowListBody(uiState, onRetry, onLoadMore, onToggleFollow)
        }
    }
}

@Composable
private fun FollowListBody(
    uiState: FollowListUiState,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onToggleFollow: (FollowEntry) -> Unit,
) {
    val list = uiState.current
    val entries = list.entries
    when {
        entries == null && list.error != null -> ErrorState(
            title = stringResource(R.string.feature_friends_follow_title),
            message = stringResource(followErrorText(list.error)),
            retryLabel = stringResource(R.string.feature_friends_retry),
            onRetry = onRetry,
        )
        entries == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        entries.isEmpty() -> {
            val followers = uiState.tab == FollowTab.Followers
            EmptyState(
                title = stringResource(
                    if (followers) R.string.feature_friends_follow_followers_empty_title else R.string.feature_friends_follow_following_empty_title,
                ),
                message = stringResource(
                    if (followers) R.string.feature_friends_follow_followers_empty_message else R.string.feature_friends_follow_following_empty_message,
                ),
            )
        }
        else -> LazyColumn(
            modifier = Modifier.widthIn(max = Spacing.contentMaxWidth),
            contentPadding = PaddingValues(bottom = Spacing.xxl),
        ) {
            item(key = "list") {
                RcListCard {
                    entries.forEach { entry ->
                        FollowRow(
                            entry = entry,
                            isSelf = entry.user.id == uiState.viewerId,
                            busy = entry.user.id in uiState.busyIds,
                            onToggle = { onToggleFollow(entry) },
                        )
                    }
                }
            }
            if (list.next != null) {
                item(key = "more-${list.next.userId}") {
                    // Reaching the end of the list asks for the next page.
                    LaunchedEffect(list.next) { onLoadMore() }
                    Box(Modifier.fillMaxWidth().padding(Spacing.lg), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.padding(Spacing.xs))
                    }
                }
            }
        }
    }
}

@Composable
private fun FollowRow(entry: FollowEntry, isSelf: Boolean, busy: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = Spacing.lg, end = Spacing.md, top = Spacing.md, bottom = Spacing.md),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        UserBlock(entry.user, Modifier.weight(1f))
        if (!isSelf) {
            when (entry.state) {
                FollowState.None -> RcButton(
                    text = stringResource(
                        if (entry.followsMe) R.string.feature_friends_follow_back_action else R.string.feature_friends_follow_action,
                    ),
                    onClick = onToggle,
                    enabled = !busy,
                    size = RcButtonSize.Small,
                )
                FollowState.Requested -> RcOutlinedButton(
                    text = stringResource(R.string.feature_friends_follow_requested),
                    onClick = onToggle,
                    enabled = !busy,
                    size = RcButtonSize.Small,
                )
                FollowState.Following -> RcOutlinedButton(
                    text = stringResource(R.string.feature_friends_follow_following),
                    onClick = onToggle,
                    enabled = !busy,
                    size = RcButtonSize.Small,
                )
            }
        }
    }
}

@Composable
internal fun UserBlock(user: UserSummary, modifier: Modifier = Modifier) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(Spacing.md), verticalAlignment = Alignment.CenterVertically) {
        Avatar(image = user.avatarUrl, name = user.nameForDisplay, size = 44.dp)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = user.nameForDisplay,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "@${user.username}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal fun followErrorText(error: SocialError?): Int = when (error) {
    SocialError.Network -> R.string.feature_friends_error_network
    SocialError.RateLimited -> R.string.feature_friends_error_rate_limited
    SocialError.ServerOutdated -> R.string.feature_friends_error_server_outdated
    else -> R.string.feature_friends_error_unknown
}
