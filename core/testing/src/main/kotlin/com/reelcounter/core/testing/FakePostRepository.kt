package com.reelcounter.core.testing

import com.reelcounter.core.domain.social.PostRepository
import com.reelcounter.core.domain.social.PublishState
import com.reelcounter.core.model.PostDraft
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

class FakePostRepository : PostRepository {
    /** What each publish emits, in order. */
    var states: List<PublishState> = listOf(PublishState.Done("post-1"))

    /** When set, publish emits [states] and then never finishes (an upload in progress). */
    var hang = false

    /** Every draft that was published. */
    val published = mutableListOf<PostDraft>()

    /** Set to true when a hanging publish was cancelled. */
    var cancelled = false

    override fun publish(draft: PostDraft): Flow<PublishState> {
        published += draft
        if (!hang) return flowOf(*states.toTypedArray())
        return flow {
            states.forEach { emit(it) }
            try {
                kotlinx.coroutines.awaitCancellation()
            } finally {
                cancelled = true
            }
        }
    }
}
