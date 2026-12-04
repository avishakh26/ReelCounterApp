package com.reelcounter.feature.reels

import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import com.reelcounter.core.designsystem.component.EmptyState
import com.reelcounter.core.designsystem.component.ErrorState
import com.reelcounter.core.designsystem.icon.RcIcons
import com.reelcounter.core.designsystem.theme.MediaColors
import com.reelcounter.core.designsystem.theme.Spacing
import com.reelcounter.core.domain.social.EngagementError
import com.reelcounter.core.domain.social.SocialError
import com.reelcounter.core.model.Reel
import com.reelcounter.core.ui.metric.formatCount
import com.reelcounter.core.ui.profile.Avatar
import kotlinx.coroutines.delay

@Composable
internal fun ReelsScreen(
    onOpenComments: (String) -> Unit,
    onOpenProfile: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ReelsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val message = uiState.actionError?.let { stringResource(actionErrorText(it)) }
    LaunchedEffect(uiState.actionError) {
        if (message != null) {
            snackbar.showSnackbar(message)
            viewModel.dismissActionError()
        }
    }
    Box(modifier.fillMaxSize().background(MediaColors.background)) {
        val reels = uiState.reels
        when {
            reels == null && uiState.error != null -> Surface(Modifier.fillMaxSize()) {
                ErrorState(
                    title = stringResource(R.string.feature_reels_error_title),
                    message = stringResource(errorText(uiState.error)),
                    retryLabel = stringResource(com.reelcounter.core.ui.R.string.core_ui_state_retry),
                    onRetry = viewModel::refresh,
                )
            }
            reels == null -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = MediaColors.content)
            reels.isEmpty() -> Surface(Modifier.fillMaxSize()) {
                EmptyState(
                    title = stringResource(R.string.feature_reels_empty_title),
                    message = stringResource(R.string.feature_reels_empty_message),
                    icon = RcIcons.Reels,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            else -> ReelsPager(reels, uiState, viewModel, onOpenComments, onOpenProfile)
        }
        Text(
            stringResource(R.string.feature_reels_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = if (reels.isNullOrEmpty()) MaterialTheme.colorScheme.onSurface else MediaColors.content,
            modifier = Modifier.statusBarsPadding().padding(horizontal = Spacing.screen, vertical = Spacing.md),
        )
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun ReelsPager(
    reels: List<Reel>,
    uiState: ReelsUiState,
    viewModel: ReelsViewModel,
    onOpenComments: (String) -> Unit,
    onOpenProfile: (String) -> Unit,
) {
    val context = LocalContext.current
    // One player for the whole screen; only the reel on screen plays.
    val player = remember { ExoPlayer.Builder(context).build().apply { repeatMode = Player.REPEAT_MODE_ONE } }
    DisposableEffect(player) { onDispose { player.release() } }
    var userPaused by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { player.pause() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (!userPaused) player.play() }
    LaunchedEffect(uiState.muted) { player.volume = if (uiState.muted) 0f else 1f }

    val pager = rememberPagerState(pageCount = { reels.size })
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { viewModel.onReelShown(it) }
    }
    val current = reels.getOrNull(pager.settledPage)
    // Keyed on the reel and its URL, so a like (a new list) doesn't restart the video.
    LaunchedEffect(current?.id, current?.videoUrl) {
        if (current == null) return@LaunchedEffect
        player.setMediaItem(MediaItem.fromUri(current.videoUrl))
        player.prepare()
        userPaused = false
        player.play()
    }

    VerticalPager(state = pager, key = { reels[it].id }, modifier = Modifier.fillMaxSize()) { page ->
        val reel = reels[page]
        val isCurrent = page == pager.settledPage
        ReelPage(
            reel = reel,
            player = player.takeIf { isCurrent },
            paused = isCurrent && userPaused,
            muted = uiState.muted,
            showFollow = uiState.showFollow(reel),
            onTap = {
                userPaused = !userPaused
                if (userPaused) player.pause() else player.play()
            },
            onDoubleTap = { viewModel.onDoubleTap(reel.id) },
            onLike = { viewModel.onLike(reel.id) },
            onSave = { viewModel.onSave(reel.id) },
            onComments = { onOpenComments(reel.id) },
            onMute = viewModel::toggleMute,
            onFollow = { viewModel.onFollow(reel.author.id) },
            onAuthor = { onOpenProfile(reel.author.id) },
        )
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun ReelPage(
    reel: Reel,
    player: Player?,
    paused: Boolean,
    muted: Boolean,
    showFollow: Boolean,
    onTap: () -> Unit,
    onDoubleTap: () -> Unit,
    onLike: () -> Unit,
    onSave: () -> Unit,
    onComments: () -> Unit,
    onMute: () -> Unit,
    onFollow: () -> Unit,
    onAuthor: () -> Unit,
) {
    var heart by remember { mutableStateOf(0) }
    Box(
        Modifier.fillMaxSize().pointerInput(reel.id) {
            detectTapGestures(onTap = { onTap() }, onDoubleTap = { heart++; onDoubleTap() })
        },
    ) {
        // The still shows until the first frame is drawn, and on reels that aren't playing.
        AsyncImage(model = reel.thumbnailUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        if (player != null) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                        this.player = player
                    }
                },
                update = { it.player = player },
                onRelease = { it.player = null },
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (paused) {
            Icon(
                RcIcons.Play,
                contentDescription = stringResource(R.string.feature_reels_paused),
                tint = MediaColors.contentMuted,
                modifier = Modifier.align(Alignment.Center).size(72.dp),
            )
        }
        BigHeart(heart, Modifier.align(Alignment.Center))

        // Bottom scrim so white text stays readable on bright video.
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(280.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, MediaColors.scrim))),
        )
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = Spacing.screen, end = Spacing.sm, bottom = Spacing.lg),
            verticalAlignment = Alignment.Bottom,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    Row(Modifier.clickable(onClick = onAuthor), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        Avatar(image = reel.author.avatarUrl, name = reel.author.nameForDisplay, size = 32.dp)
                        Text(reel.author.username, color = MediaColors.content, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (showFollow) {
                        Surface(
                            onClick = onFollow,
                            shape = RoundedCornerShape(8.dp),
                            color = Color.Transparent,
                            border = androidx.compose.foundation.BorderStroke(1.dp, MediaColors.content),
                        ) {
                            Text(
                                stringResource(R.string.feature_reels_follow),
                                color = MediaColors.content,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs),
                            )
                        }
                    }
                }
                if (reel.caption.isNotBlank()) {
                    Text(reel.caption, color = MediaColors.content, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    pluralStringResource(R.plurals.feature_reels_views, reel.viewCount, formatCount(reel.viewCount)),
                    color = MediaColors.contentMuted,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                val e = reel.engagement
                SideAction(
                    icon = if (e.likedByMe) RcIcons.Like else RcIcons.LikeOutlined,
                    label = stringResource(if (e.likedByMe) R.string.feature_reels_unlike else R.string.feature_reels_like),
                    count = formatCount(e.likeCount),
                    tint = if (e.likedByMe) MediaColors.like else MediaColors.content,
                    onClick = onLike,
                )
                SideAction(RcIcons.Comment, stringResource(R.string.feature_reels_comments), formatCount(e.commentCount), onClick = onComments)
                SideAction(
                    icon = if (e.savedByMe) RcIcons.Save else RcIcons.SaveOutlined,
                    label = stringResource(if (e.savedByMe) R.string.feature_reels_unsave else R.string.feature_reels_save),
                    count = null,
                    onClick = onSave,
                )
                SideAction(
                    icon = if (muted) RcIcons.VolumeOff else RcIcons.VolumeOn,
                    label = stringResource(if (muted) R.string.feature_reels_unmute else R.string.feature_reels_mute),
                    count = null,
                    onClick = onMute,
                )
            }
        }
    }
}

@Composable
private fun SideAction(icon: ImageVector, label: String, count: String?, tint: Color = MediaColors.content, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconButton(onClick = onClick) { Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(30.dp)) }
        if (count != null) Text(count, color = MediaColors.content, style = MaterialTheme.typography.labelMedium)
    }
}

/** A heart that pops up for a moment after a double tap. */
@Composable
private fun BigHeart(trigger: Int, modifier: Modifier) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(trigger) {
        if (trigger == 0) return@LaunchedEffect
        visible = true
        delay(650)
        visible = false
    }
    AnimatedVisibility(visible, modifier = modifier, enter = scaleIn() + fadeIn(), exit = fadeOut()) {
        Icon(RcIcons.Like, contentDescription = null, tint = MediaColors.content, modifier = Modifier.size(96.dp))
    }
}

private fun errorText(error: SocialError?): Int = when (error) {
    SocialError.Network -> R.string.feature_reels_error_network
    SocialError.ServerOutdated -> R.string.feature_reels_error_outdated
    else -> R.string.feature_reels_error_unknown
}

internal fun actionErrorText(error: EngagementError): Int = when (error) {
    EngagementError.Network -> R.string.feature_reels_action_offline
    EngagementError.RateLimited -> R.string.feature_reels_action_rate_limited
    EngagementError.NotFound -> R.string.feature_reels_action_unavailable
    else -> R.string.feature_reels_action_failed
}
