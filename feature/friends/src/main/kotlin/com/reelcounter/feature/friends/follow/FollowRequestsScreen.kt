package com.reelcounter.feature.friends.follow

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.reelcounter.core.designsystem.component.EmptyState
import com.reelcounter.core.designsystem.component.ErrorState
import com.reelcounter.core.designsystem.component.RcButton
import com.reelcounter.core.designsystem.component.RcButtonSize
import com.reelcounter.core.designsystem.component.RcListCard
import com.reelcounter.core.designsystem.component.RcOutlinedButton
import com.reelcounter.core.designsystem.component.RcTopAppBar
import com.reelcounter.core.designsystem.icon.RcIcons
import com.reelcounter.core.designsystem.theme.Spacing
import com.reelcounter.feature.friends.R

@Composable
internal fun FollowRequestsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: FollowRequestsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    FollowRequestsScreen(
        uiState = uiState,
        onBack = onBack,
        onRetry = viewModel::refresh,
        onAccept = viewModel::accept,
        onDecline = viewModel::decline,
        onActionErrorShown = viewModel::onActionErrorShown,
        modifier = modifier,
    )
}

@Composable
internal fun FollowRequestsScreen(
    uiState: FollowRequestsUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onAccept: (String) -> Unit,
    onDecline: (String) -> Unit,
    onActionErrorShown: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbar = remember { SnackbarHostState() }
    val message = uiState.actionError?.let { stringResource(followErrorText(it)) }
    LaunchedEffect(message) {
        if (message != null) {
            snackbar.showSnackbar(message)
            onActionErrorShown()
        }
    }
    Scaffold(
        modifier = modifier,
        topBar = {
            RcTopAppBar(
                title = stringResource(R.string.feature_friends_follow_requests_title),
                navigationIcon = RcIcons.Back,
                navigationIconContentDescription = stringResource(R.string.feature_friends_follow_back),
                onNavigationClick = onBack,
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { innerPadding ->
        val requests = uiState.requests
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.screen),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when {
                requests == null && uiState.error != null -> ErrorState(
                    title = stringResource(R.string.feature_friends_follow_requests_title),
                    message = stringResource(followErrorText(uiState.error)),
                    retryLabel = stringResource(R.string.feature_friends_retry),
                    onRetry = onRetry,
                )
                requests == null -> Box(Modifier.fillMaxWidth().padding(Spacing.xxl), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                requests.isEmpty() -> EmptyState(
                    title = stringResource(R.string.feature_friends_follow_requests_empty_title),
                    message = stringResource(R.string.feature_friends_follow_requests_empty_message),
                )
                else -> RcListCard(modifier = Modifier.widthIn(max = Spacing.contentMaxWidth)) {
                    requests.forEach { request ->
                        val busy = request.user.id in uiState.busyIds
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = Spacing.lg, end = Spacing.md, top = Spacing.md, bottom = Spacing.md),
                            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            UserBlock(request.user, Modifier.weight(1f))
                            RcButton(
                                text = stringResource(R.string.feature_friends_follow_accept),
                                onClick = { onAccept(request.user.id) },
                                enabled = !busy,
                                size = RcButtonSize.Small,
                            )
                            RcOutlinedButton(
                                text = stringResource(R.string.feature_friends_follow_decline),
                                onClick = { onDecline(request.user.id) },
                                enabled = !busy,
                                size = RcButtonSize.Small,
                            )
                        }
                    }
                }
            }
        }
    }
}
