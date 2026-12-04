package com.reelcounter.feature.create

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.reelcounter.core.designsystem.component.RcAlertDialog
import com.reelcounter.core.designsystem.component.RcBanner
import com.reelcounter.core.designsystem.component.RcButton
import com.reelcounter.core.designsystem.component.RcCard
import com.reelcounter.core.designsystem.component.RcProgressBar
import com.reelcounter.core.designsystem.component.RcSegmentedControl
import com.reelcounter.core.designsystem.component.RcTextButton
import com.reelcounter.core.designsystem.component.RcTextField
import com.reelcounter.core.designsystem.component.RcTone
import com.reelcounter.core.designsystem.component.RcTonalButton
import com.reelcounter.core.designsystem.component.RcTopAppBar
import com.reelcounter.core.designsystem.icon.RcIcons
import com.reelcounter.core.designsystem.theme.Spacing
import com.reelcounter.core.domain.social.PostError
import com.reelcounter.core.domain.social.PublishState
import com.reelcounter.core.model.MediaKind
import com.reelcounter.core.model.PickedMedia
import com.reelcounter.core.model.PostKind
import com.reelcounter.core.model.PostLimits
import kotlin.math.roundToInt

@Composable
internal fun CreatePostScreen(
    onClose: () -> Unit,
    onViewPost: (postId: String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: CreatePostViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    CreatePostScreen(
        uiState = uiState,
        actions = CreatePostActions(
            onClose = onClose,
            onViewPost = onViewPost,
            onKindSelected = viewModel::onKindSelected,
            onMediaPicked = viewModel::onMediaPicked,
            onRemove = viewModel::removeMedia,
            onMove = viewModel::moveMedia,
            onCaptionChange = viewModel::onCaptionChange,
            onLocationChange = viewModel::onLocationChange,
            onPublish = viewModel::publish,
            onCancel = viewModel::cancel,
            onDismissError = viewModel::dismissError,
        ),
        modifier = modifier,
    )
}

internal class CreatePostActions(
    val onClose: () -> Unit = {},
    val onViewPost: (String) -> Unit = {},
    val onKindSelected: (PostKind) -> Unit = {},
    val onMediaPicked: (List<PickedMedia>) -> Unit = {},
    val onRemove: (Int) -> Unit = {},
    val onMove: (index: Int, delta: Int) -> Unit = { _, _ -> },
    val onCaptionChange: (String) -> Unit = {},
    val onLocationChange: (String) -> Unit = {},
    val onPublish: () -> Unit = {},
    val onCancel: () -> Unit = {},
    val onDismissError: () -> Unit = {},
)

@Composable
internal fun CreatePostScreen(uiState: CreatePostUiState, actions: CreatePostActions, modifier: Modifier = Modifier) {
    var confirmDiscard by remember { mutableStateOf(false) }
    val requestClose = { if (uiState.hasUnsavedWork) confirmDiscard = true else actions.onClose() }
    // While uploading, back doesn't silently abandon the post: Cancel is the explicit way out.
    BackHandler(enabled = !uiState.isWorking) { requestClose() }

    Scaffold(
        modifier = modifier,
        topBar = {
            RcTopAppBar(
                title = stringResource(R.string.feature_create_title),
                navigationIcon = RcIcons.Close,
                navigationIconContentDescription = stringResource(R.string.feature_create_close),
                onNavigationClick = { if (!uiState.isWorking) requestClose() },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.screen)
                .padding(bottom = Spacing.xxl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            val width = Modifier.widthIn(max = Spacing.formMaxWidth).fillMaxWidth()
            val publish = uiState.publish
            if (publish is PublishUi.Done) {
                DoneCard(onDone = actions.onClose, onView = { actions.onViewPost(publish.postId) }, modifier = width)
                return@Column
            }
            val enabled = !uiState.isWorking

            RcSegmentedControl(
                options = listOf(
                    stringResource(R.string.feature_create_kind_photo),
                    stringResource(R.string.feature_create_kind_video),
                    stringResource(R.string.feature_create_kind_reel),
                ),
                selectedIndex = uiState.draft.kind.ordinal,
                onSelect = { actions.onKindSelected(PostKind.entries[it]) },
                modifier = width,
            )
            MediaSection(uiState, enabled, actions, width)

            RcTextField(
                value = uiState.draft.caption,
                onValueChange = actions.onCaptionChange,
                label = stringResource(R.string.feature_create_caption),
                modifier = width,
                singleLine = false,
                minLines = 3,
                enabled = enabled,
                supportingText = stringResource(R.string.feature_create_caption_count, uiState.draft.caption.length, PostLimits.MAX_CAPTION),
            )
            if (uiState.hashtags.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.feature_create_hashtags, uiState.hashtags.joinToString(" ") { "#$it" }),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = width,
                )
            }
            RcTextField(
                value = uiState.draft.location,
                onValueChange = actions.onLocationChange,
                label = stringResource(R.string.feature_create_location),
                modifier = width,
                enabled = enabled,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            )

            when (publish) {
                is PublishUi.Working -> ProgressCard(publish.state, actions.onCancel, width)
                is PublishUi.Failed -> RcBanner(
                    message = stringResource(errorText(publish.error)),
                    icon = RcIcons.Error,
                    tone = RcTone.Critical,
                    actionLabel = stringResource(R.string.feature_create_try_again),
                    onAction = actions.onPublish,
                    modifier = width,
                )
                else -> Unit
            }
            RcButton(
                text = stringResource(R.string.feature_create_publish),
                onClick = actions.onPublish,
                enabled = uiState.canPublish,
                loading = uiState.isWorking,
                modifier = width,
            )
        }
    }

    if (confirmDiscard) {
        RcAlertDialog(
            title = stringResource(R.string.feature_create_discard_title),
            text = stringResource(R.string.feature_create_discard_message),
            confirmText = stringResource(R.string.feature_create_discard),
            dismissText = stringResource(R.string.feature_create_keep_editing),
            isDestructive = true,
            onConfirm = {
                confirmDiscard = false
                actions.onClose()
            },
            onDismiss = { confirmDiscard = false },
        )
    }
}

@Composable
private fun MediaSection(uiState: CreatePostUiState, enabled: Boolean, actions: CreatePostActions, modifier: Modifier) {
    val kind = uiState.draft.kind
    val media = uiState.draft.media

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(PostLimits.MAX_MEDIA)) { uris ->
        if (uris.isNotEmpty()) actions.onMediaPicked(uris.map { PickedMedia(it.toString(), MediaKind.Image) })
    }
    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) actions.onMediaPicked(listOf(PickedMedia(uri.toString(), MediaKind.Video)))
    }
    val choose = {
        if (kind == PostKind.Photo) {
            photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } else {
            videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
        }
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        if (media.isEmpty()) {
            RcCard(modifier = Modifier.fillMaxWidth(), mergeSemantics = false) {
                RcTonalButton(
                    text = stringResource(
                        when (kind) {
                            PostKind.Photo -> R.string.feature_create_choose_photos
                            PostKind.Video -> R.string.feature_create_choose_video
                            PostKind.Reel -> R.string.feature_create_choose_reel
                        },
                    ),
                    onClick = choose,
                    enabled = enabled,
                    leadingIcon = if (kind == PostKind.Photo) RcIcons.Photo else RcIcons.Video,
                )
            }
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                itemsIndexed(media, key = { _, item -> item.uri }) { index, item ->
                    MediaTile(
                        item = item,
                        canMoveEarlier = enabled && kind == PostKind.Photo && index > 0,
                        canMoveLater = enabled && kind == PostKind.Photo && index < media.lastIndex,
                        enabled = enabled,
                        onRemove = { actions.onRemove(index) },
                        onMove = { delta -> actions.onMove(index, delta) },
                    )
                }
                if (kind == PostKind.Photo && media.size < PostLimits.MAX_MEDIA) {
                    item(key = "add-more") {
                        Box(modifier = Modifier.size(TileSize), contentAlignment = Alignment.Center) {
                            RcTextButton(text = stringResource(R.string.feature_create_add_more), onClick = choose, enabled = enabled)
                        }
                    }
                }
            }
        }
        Text(
            text = stringResource(
                when (kind) {
                    PostKind.Photo -> R.string.feature_create_media_hint_photo
                    PostKind.Video -> R.string.feature_create_media_hint_video
                    PostKind.Reel -> R.string.feature_create_media_hint_reel
                },
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private val TileSize = 120.dp

@Composable
private fun MediaTile(
    item: PickedMedia,
    canMoveEarlier: Boolean,
    canMoveLater: Boolean,
    enabled: Boolean,
    onRemove: () -> Unit,
    onMove: (Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(TileSize)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.surfaceContainer),
        ) {
            if (item.kind == MediaKind.Image) {
                AsyncImage(
                    model = item.uri,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(imageVector = RcIcons.Video, contentDescription = null, tint = colors.onSurfaceVariant)
                    Text(stringResource(R.string.feature_create_video_label), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                }
            }
            val removeLabel = stringResource(R.string.feature_create_remove)
            IconButton(
                onClick = onRemove,
                enabled = enabled,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(36.dp)
                    .semantics { contentDescription = removeLabel },
            ) {
                Box(
                    modifier = Modifier.size(24.dp).background(colors.scrim.copy(alpha = 0.55f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(imageVector = RcIcons.Close, contentDescription = null, tint = colors.surface, modifier = Modifier.size(16.dp))
                }
            }
        }
        if (canMoveEarlier || canMoveLater) {
            Row {
                IconButton(onClick = { onMove(-1) }, enabled = canMoveEarlier) {
                    Icon(RcIcons.ChevronBack, contentDescription = stringResource(R.string.feature_create_move_earlier))
                }
                IconButton(onClick = { onMove(1) }, enabled = canMoveLater) {
                    Icon(RcIcons.ChevronForward, contentDescription = stringResource(R.string.feature_create_move_later))
                }
            }
        }
    }
}

@Composable
private fun ProgressCard(state: PublishState, onCancel: () -> Unit, modifier: Modifier) {
    RcCard(modifier = modifier, mergeSemantics = false) {
        val (label, fraction) = when (state) {
            is PublishState.Preparing -> stringResource(R.string.feature_create_preparing, state.index + 1, state.total) to null
            is PublishState.Uploading -> stringResource(
                R.string.feature_create_uploading,
                state.index + 1,
                state.total,
                (state.fraction * 100).roundToInt(),
            ) to state.fraction
            PublishState.Publishing -> stringResource(R.string.feature_create_publishing) to 1f
            else -> "" to null
        }
        Text(text = label, style = MaterialTheme.typography.titleSmall)
        if (fraction != null) {
            RcProgressBar(fraction = fraction, modifier = Modifier.padding(top = Spacing.sm))
        }
        if (state !is PublishState.Publishing) {
            RcTextButton(text = stringResource(R.string.feature_create_cancel), onClick = onCancel)
        }
    }
}

@Composable
private fun DoneCard(onDone: () -> Unit, onView: () -> Unit, modifier: Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
        RcBanner(
            title = stringResource(R.string.feature_create_done_title),
            message = stringResource(R.string.feature_create_done_message),
            icon = RcIcons.Success,
            tone = RcTone.Positive,
        )
        RcButton(text = stringResource(R.string.feature_create_view_post), onClick = onView, modifier = Modifier.fillMaxWidth())
        RcTonalButton(text = stringResource(R.string.feature_create_done), onClick = onDone, modifier = Modifier.fillMaxWidth())
    }
}

internal fun errorText(error: PostError): Int = when (error) {
    PostError.Network -> R.string.feature_create_error_network
    PostError.RateLimited -> R.string.feature_create_error_rate_limited
    PostError.NotSignedIn -> R.string.feature_create_error_not_signed_in
    PostError.ServerOutdated -> R.string.feature_create_error_server_outdated
    is PostError.UnreadableMedia -> R.string.feature_create_error_unreadable
    PostError.ReelTooLong -> R.string.feature_create_error_reel_too_long
    PostError.FileTooLarge -> R.string.feature_create_error_too_large
    is PostError.Rejected -> R.string.feature_create_error_rejected
    is PostError.InvalidDraft -> R.string.feature_create_error_invalid
    is PostError.Unknown -> R.string.feature_create_error_unknown
}
