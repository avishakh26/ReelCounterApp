package com.reelcounter.core.designsystem.theme

import androidx.compose.ui.graphics.Color

/**
 * Colors for content drawn over photos and video (the Reels player, media badges). They stay the
 * same in light and dark themes because the backdrop is the media itself, not the theme.
 */
object MediaColors {
    val background = Color(0xFF000000)
    val content = Color(0xFFFFFFFF)
    val contentMuted = Color(0xCCFFFFFF)
    val scrim = Color(0x8C000000)
    val like = Color(0xFFFF3B5C)
}
