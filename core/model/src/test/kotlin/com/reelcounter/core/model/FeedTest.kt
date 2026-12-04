package com.reelcounter.core.model

import kotlin.test.Test
import kotlin.test.assertEquals

class FeedTest {
    private fun media(w: Int?, h: Int?, thumb: String? = null) = FeedMedia(MediaKind.Image, "url", thumb, w, h, null)

    @Test
    fun `a video previews with its still, a photo with itself`() {
        assertEquals("thumb", media(1, 1, thumb = "thumb").previewUrl)
        assertEquals("url", media(1, 1).previewUrl)
    }

    @Test
    fun `aspect ratio follows the file`() {
        assertEquals(1f, media(1000, 1000).aspectRatio)
        assertEquals(1.5f, media(1500, 1000).aspectRatio)
    }

    @Test
    fun `extreme shapes are clamped`() {
        assertEquals(0.8f, media(100, 1000).aspectRatio)
        assertEquals(1.91f, media(5000, 100).aspectRatio)
    }

    @Test
    fun `unknown size is square`() {
        assertEquals(1f, media(null, null).aspectRatio)
        assertEquals(1f, media(0, 100).aspectRatio)
    }
}
