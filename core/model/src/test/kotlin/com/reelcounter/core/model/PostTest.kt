package com.reelcounter.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PostTest {

    private fun images(n: Int) = List(n) { PickedMedia("i$it", MediaKind.Image) }
    private val video = PickedMedia("v", MediaKind.Video)

    @Test
    fun `a draft without media has no media`() {
        assertEquals(listOf(DraftIssue.NoMedia), PostDraft(PostKind.Photo).issues())
    }

    @Test
    fun `valid drafts have no issues`() {
        assertTrue(PostDraft(PostKind.Photo, media = images(10)).issues().isEmpty())
        assertTrue(PostDraft(PostKind.Video, media = listOf(video)).issues().isEmpty())
        assertTrue(PostDraft(PostKind.Reel, media = listOf(video)).issues().isEmpty())
    }

    @Test
    fun `more than ten files is too many`() {
        assertEquals(listOf(DraftIssue.TooManyMedia), PostDraft(PostKind.Photo, media = images(11)).issues())
    }

    @Test
    fun `photo posts cannot hold videos and video posts cannot hold images or several files`() {
        assertEquals(listOf(DraftIssue.KindMismatch), PostDraft(PostKind.Photo, media = images(1) + video).issues())
        assertEquals(listOf(DraftIssue.KindMismatch), PostDraft(PostKind.Video, media = images(1)).issues())
        assertEquals(listOf(DraftIssue.KindMismatch), PostDraft(PostKind.Reel, media = listOf(video, video)).issues())
    }

    @Test
    fun `caption and location have length limits`() {
        val draft = PostDraft(PostKind.Photo, caption = "a".repeat(2201), location = "b".repeat(101), media = images(1))
        assertEquals(listOf(DraftIssue.CaptionTooLong, DraftIssue.LocationTooLong), draft.issues())
        assertTrue(draft.copy(caption = "a".repeat(2200), location = "b".repeat(100)).issues().isEmpty())
    }

    @Test
    fun `hashtags are lower-cased, distinct and ordered like the server stores them`() {
        assertEquals(listOf("sunset", "beach"), extractHashtags("Evening #Sunset at the #beach #sunset"))
        assertEquals(emptyList(), extractHashtags("no tags here, just # and #!"))
        assertEquals(listOf("a_b1"), extractHashtags("#a_b1,"))
    }

    @Test
    fun `no more than thirty hashtags are kept`() {
        val caption = (1..40).joinToString(" ") { "#t$it" }
        assertEquals(30, extractHashtags(caption).size)
    }
}
