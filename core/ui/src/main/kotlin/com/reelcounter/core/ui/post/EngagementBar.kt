package com.reelcounter.core.ui.post

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.reelcounter.core.designsystem.icon.RcIcons
import com.reelcounter.core.model.PostEngagement
import com.reelcounter.core.ui.R
import com.reelcounter.core.ui.metric.formatCount

/**
 * Like, comment, (optionally) share and save, with counts. Stateless: the caller applies taps
 * optimistically and reconciles with the server. [onShare] null hides the share button.
 */
@Composable
fun EngagementBar(
    engagement: PostEngagement,
    onLike: () -> Unit,
    onComment: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
    onShare: (() -> Unit)? = null,
) {
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Action(
            icon = if (engagement.likedByMe) RcIcons.Like else RcIcons.LikeOutlined,
            tint = if (engagement.likedByMe) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            description = stringResource(if (engagement.likedByMe) R.string.core_ui_unlike else R.string.core_ui_like),
            count = engagement.likeCount,
            onClick = onLike,
        )
        Action(
            icon = RcIcons.Comment,
            tint = MaterialTheme.colorScheme.onSurface,
            description = stringResource(R.string.core_ui_comment),
            count = engagement.commentCount,
            onClick = onComment,
        )
        if (onShare != null) {
            Action(
                icon = RcIcons.Share,
                tint = MaterialTheme.colorScheme.onSurface,
                description = stringResource(R.string.core_ui_share),
                count = engagement.shareCount,
                onClick = onShare,
            )
        }
        Spacer(Modifier.weight(1f))
        IconButton(onClick = onSave) {
            Icon(
                imageVector = if (engagement.savedByMe) RcIcons.Save else RcIcons.SaveOutlined,
                contentDescription = stringResource(if (engagement.savedByMe) R.string.core_ui_unsave else R.string.core_ui_save),
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun Action(icon: ImageVector, tint: androidx.compose.ui.graphics.Color, description: String, count: Int, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(0.dp)) {
        IconButton(onClick = onClick) {
            Icon(imageVector = icon, contentDescription = description, tint = tint, modifier = Modifier.size(26.dp))
        }
        Text(
            text = formatCount(count),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(end = 8.dp).heightIn(min = 20.dp),
        )
    }
}
