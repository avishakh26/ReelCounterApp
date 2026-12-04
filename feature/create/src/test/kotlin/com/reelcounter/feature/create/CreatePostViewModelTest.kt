package com.reelcounter.feature.create

import com.reelcounter.core.domain.social.PostError
import com.reelcounter.core.domain.social.PublishState
import com.reelcounter.core.model.DraftIssue
import com.reelcounter.core.model.MediaKind
import com.reelcounter.core.model.PickedMedia
import com.reelcounter.core.model.PostKind
import com.reelcounter.core.model.PostLimits
import com.reelcounter.core.testing.FakePostRepository
import com.reelcounter.core.testing.MainDispatcherRule
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CreatePostViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = FakePostRepository()
    private val viewModel = CreatePostViewModel(repository)
    private val state get() = viewModel.uiState.value

    private fun photo(n: Int) = PickedMedia("content://photo/$n", MediaKind.Image)
    private fun video(n: Int) = PickedMedia("content://video/$n", MediaKind.Video)

    @Test
    fun `starts empty and cannot publish`() {
        assertEquals(PostKind.Photo, state.draft.kind)
        assertEquals(listOf(DraftIssue.NoMedia), state.issues)
        assertFalse(state.canPublish)
        assertFalse(state.hasUnsavedWork)
    }

    @Test
    fun `picked photos are appended without duplicates`() {
        viewModel.onMediaPicked(listOf(photo(1), photo(2)))
        viewModel.onMediaPicked(listOf(photo(2), photo(3)))

        assertEquals(listOf(1, 2, 3).map { photo(it) }, state.draft.media)
        assertTrue(state.canPublish)
    }

    @Test
    fun `photos stop at the limit`() {
        viewModel.onMediaPicked((1..15).map { photo(it) })

        assertEquals(PostLimits.MAX_MEDIA, state.draft.media.size)
    }

    @Test
    fun `a video replaces what was picked and keeps only the first`() {
        viewModel.onKindSelected(PostKind.Video)
        viewModel.onMediaPicked(listOf(video(1), video(2)))
        viewModel.onMediaPicked(listOf(video(3)))

        assertEquals(listOf(video(3)), state.draft.media)
    }

    @Test
    fun `changing the kind clears the files but keeps the caption`() {
        viewModel.onCaptionChange("hello")
        viewModel.onMediaPicked(listOf(photo(1)))
        viewModel.onKindSelected(PostKind.Reel)

        assertTrue(state.draft.media.isEmpty())
        assertEquals("hello", state.draft.caption)
    }

    @Test
    fun `selecting the same kind keeps the files`() {
        viewModel.onMediaPicked(listOf(photo(1)))
        viewModel.onKindSelected(PostKind.Photo)

        assertEquals(1, state.draft.media.size)
    }

    @Test
    fun `media can be removed and reordered`() {
        viewModel.onMediaPicked(listOf(photo(1), photo(2), photo(3)))
        viewModel.moveMedia(0, 1)
        assertEquals(listOf(2, 1, 3).map { photo(it) }, state.draft.media)

        viewModel.removeMedia(1)
        assertEquals(listOf(2, 3).map { photo(it) }, state.draft.media)
    }

    @Test
    fun `moving or removing out of range changes nothing`() {
        viewModel.onMediaPicked(listOf(photo(1), photo(2)))
        viewModel.moveMedia(0, -1)
        viewModel.moveMedia(1, 1)
        viewModel.removeMedia(5)

        assertEquals(listOf(1, 2).map { photo(it) }, state.draft.media)
    }

    @Test
    fun `caption and location are cut at their limits and hashtags are found`() {
        viewModel.onCaptionChange("Sunset #Beach #beach #fun " + "x".repeat(3000))
        viewModel.onLocationChange("y".repeat(300))

        assertEquals(PostLimits.MAX_CAPTION, state.draft.caption.length)
        assertEquals(PostLimits.MAX_LOCATION, state.draft.location.length)
        assertEquals(listOf("beach", "fun"), state.hashtags)
    }

    @Test
    fun `publishing sends the draft and ends done`() {
        viewModel.onMediaPicked(listOf(photo(1)))
        viewModel.onCaptionChange("hi")
        viewModel.publish()

        assertEquals(1, repository.published.size)
        assertEquals("hi", repository.published.single().caption)
        assertEquals(PublishUi.Done("post-1"), state.publish)
        assertFalse(state.canPublish)
        assertFalse(state.hasUnsavedWork)
    }

    @Test
    fun `an invalid draft is not sent`() {
        viewModel.publish()

        assertTrue(repository.published.isEmpty())
        assertEquals(PublishUi.Idle, state.publish)
    }

    @Test
    fun `progress is shown while uploading and the draft is locked`() {
        repository.states = listOf(PublishState.Uploading(0, 1, 0.4f))
        repository.hang = true
        viewModel.onMediaPicked(listOf(photo(1)))
        viewModel.publish()

        assertEquals(PublishUi.Working(PublishState.Uploading(0, 1, 0.4f)), state.publish)
        assertTrue(state.isWorking)
        assertFalse(state.canPublish)

        viewModel.onCaptionChange("changed")
        viewModel.removeMedia(0)
        assertEquals("", state.draft.caption)
        assertEquals(1, state.draft.media.size)
    }

    @Test
    fun `cancel stops the upload and unlocks the draft`() {
        repository.states = listOf(PublishState.Preparing(0, 1))
        repository.hang = true
        viewModel.onMediaPicked(listOf(photo(1)))
        viewModel.publish()
        viewModel.cancel()

        assertTrue(repository.cancelled)
        assertEquals(PublishUi.Idle, state.publish)
        assertTrue(state.canPublish)
    }

    @Test
    fun `a failure is shown, keeps the draft and can be retried`() {
        repository.states = listOf(PublishState.Failed(PostError.Network))
        viewModel.onMediaPicked(listOf(photo(1)))
        viewModel.publish()

        assertEquals(PublishUi.Failed(PostError.Network), state.publish)
        assertTrue(state.canPublish)
        assertEquals(1, state.draft.media.size)

        repository.states = listOf(PublishState.Done("post-2"))
        viewModel.publish()

        assertEquals(2, repository.published.size)
        assertEquals(PublishUi.Done("post-2"), state.publish)
    }

    @Test
    fun `editing after a failure clears the error`() {
        repository.states = listOf(PublishState.Failed(PostError.RateLimited))
        viewModel.onMediaPicked(listOf(photo(1)))
        viewModel.publish()
        viewModel.onCaptionChange("x")

        assertEquals(PublishUi.Idle, state.publish)
    }

    @Test
    fun `dismissing an error returns to idle`() {
        repository.states = listOf(PublishState.Failed(PostError.ReelTooLong))
        viewModel.onMediaPicked(listOf(photo(1)))
        viewModel.publish()
        assertIs<PublishUi.Failed>(state.publish)

        viewModel.dismissError()

        assertEquals(PublishUi.Idle, state.publish)
    }

    @Test
    fun `any content counts as unsaved work`() {
        viewModel.onLocationChange("Paris")
        assertTrue(state.hasUnsavedWork)
    }
}
