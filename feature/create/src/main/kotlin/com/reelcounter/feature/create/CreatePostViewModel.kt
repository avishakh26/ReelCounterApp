package com.reelcounter.feature.create

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reelcounter.core.domain.social.PostError
import com.reelcounter.core.domain.social.PostRepository
import com.reelcounter.core.domain.social.PublishState
import com.reelcounter.core.model.DraftIssue
import com.reelcounter.core.model.PickedMedia
import com.reelcounter.core.model.PostDraft
import com.reelcounter.core.model.PostKind
import com.reelcounter.core.model.PostLimits
import com.reelcounter.core.model.extractHashtags
import com.reelcounter.core.model.issues
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Where publishing stands. While [Working] the draft can't be edited. */
sealed interface PublishUi {
    data object Idle : PublishUi
    data class Working(val state: PublishState) : PublishUi
    data class Failed(val error: PostError) : PublishUi
    data class Done(val postId: String) : PublishUi
}

data class CreatePostUiState(
    val draft: PostDraft = PostDraft(PostKind.Photo),
    val publish: PublishUi = PublishUi.Idle,
) {
    val issues: List<DraftIssue> get() = draft.issues()
    val hashtags: List<String> get() = extractHashtags(draft.caption)
    val isWorking: Boolean get() = publish is PublishUi.Working
    val canPublish: Boolean get() = issues.isEmpty() && publish !is PublishUi.Working && publish !is PublishUi.Done

    /** Something would be lost by leaving. */
    val hasUnsavedWork: Boolean
        get() = publish !is PublishUi.Done && (draft.media.isNotEmpty() || draft.caption.isNotBlank() || draft.location.isNotBlank())
}

@HiltViewModel
class CreatePostViewModel @Inject constructor(
    private val repository: PostRepository,
) : ViewModel() {

    private val state = MutableStateFlow(CreatePostUiState())
    val uiState: StateFlow<CreatePostUiState> = state.asStateFlow()

    private var job: Job? = null

    /** Changing the kind clears the files: photos and videos can't be mixed. */
    fun onKindSelected(kind: PostKind) = editDraft { draft ->
        if (draft.kind == kind) draft else draft.copy(kind = kind, media = emptyList())
    }

    fun onMediaPicked(picked: List<PickedMedia>) = editDraft { draft ->
        val media = when (draft.kind) {
            PostKind.Photo -> (draft.media + picked).distinctBy { it.uri }.take(PostLimits.MAX_MEDIA)
            PostKind.Video, PostKind.Reel -> picked.take(1)
        }
        draft.copy(media = media)
    }

    fun removeMedia(index: Int) = editDraft { draft ->
        if (index !in draft.media.indices) draft else draft.copy(media = draft.media.filterIndexed { i, _ -> i != index })
    }

    /** Moves a photo one place earlier ([delta] = -1) or later (+1). */
    fun moveMedia(index: Int, delta: Int) = editDraft { draft ->
        val target = index + delta
        if (index !in draft.media.indices || target !in draft.media.indices) {
            draft
        } else {
            val list = draft.media.toMutableList()
            list.add(target, list.removeAt(index))
            draft.copy(media = list)
        }
    }

    fun onCaptionChange(text: String) = editDraft { it.copy(caption = text.take(PostLimits.MAX_CAPTION)) }

    fun onLocationChange(text: String) = editDraft { it.copy(location = text.take(PostLimits.MAX_LOCATION)) }

    fun publish() {
        val current = state.value
        if (!current.canPublish) return
        job = viewModelScope.launch {
            repository.publish(current.draft).collect { published ->
                state.update {
                    it.copy(
                        publish = when (published) {
                            is PublishState.Failed -> PublishUi.Failed(published.error)
                            is PublishState.Done -> PublishUi.Done(published.postId)
                            else -> PublishUi.Working(published)
                        },
                    )
                }
            }
        }
    }

    /** Stops an upload in progress; the repository removes what was already uploaded. */
    fun cancel() {
        job?.cancel()
        job = null
        state.update { if (it.publish is PublishUi.Working) it.copy(publish = PublishUi.Idle) else it }
    }

    fun dismissError() = state.update { if (it.publish is PublishUi.Failed) it.copy(publish = PublishUi.Idle) else it }

    private fun editDraft(transform: (PostDraft) -> PostDraft) = state.update {
        // Nothing can change while uploading or once posted.
        if (it.publish is PublishUi.Working || it.publish is PublishUi.Done) it
        else it.copy(draft = transform(it.draft), publish = if (it.publish is PublishUi.Failed) PublishUi.Idle else it.publish)
    }
}
