package nl.atlas.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.ReviewReferenceKey
import nl.atlas.gallery.featurepeopleui.SamePersonQueueCursor

/**
 * How many questions "Same person?" has open, for its place on People (#1221): the number in the
 * header of its own page, skipped questions included, since Show skipped is on that page.
 *
 * It reads the list the page itself asks from ([PeopleClusterReviewState.questions]), so nothing is
 * scored twice: the largest groups first, and the rest once the people stand still for a moment.
 * Only while People is on the screen; what was read by then stays read.
 */
internal class SamePersonCount {
    /** The number, and the grant it was counted under: one value, so that a page that has neither yet hears of both. */
    private var shown by mutableStateOf<Pair<String, Int?>?>(null)

    /** Null: there are questions, their number is not known yet. 0 until the first one is found. */
    fun of(state: PeopleClusterReviewState?): Int? = when {
        state == null || state.clusters.unknownClusters.isEmpty() -> 0
        else -> shown.let { samePersonCount(state.questions, if (it?.first == state.permissionEpoch) it.second else 0) }
    }

    suspend fun follow(state: PeopleClusterReviewState) {
        val questions = state.questions ?: SamePersonQueueCursor(state).also { state.questions = it }
        fun show() {
            shown = state.permissionEpoch to of(state)
        }
        withContext(Dispatchers.Default) {
            val worker = currentCoroutineContext()
            while (!questions.done && questions.items.isEmpty()) questions.step { worker.ensureActive() }
        }
        show()
        if (questions.done) return
        delay(SAME_PERSON_COUNT_SETTLE_MS)
        withContext(Dispatchers.Default) {
            val worker = currentCoroutineContext()
            while (!questions.done) questions.step { worker.ensureActive() }
        }
        show()
    }
}

/**
 * What to show while [questions] may still be read. [before] was shown for the people as they were:
 * a number stays until the new one is known, so an answer doesn't make it come and go.
 */
internal fun samePersonCount(questions: SamePersonQueueCursor?, before: Int?): Int? = when {
    questions?.done == true -> questions.items.size
    before != 0 -> before
    questions?.items.isNullOrEmpty() -> 0
    else -> null
}

/** [SamePersonCount.of] the people [state] holds, read on while this is on the screen. */
@Composable
internal fun rememberSamePersonCount(host: PeopleDiscoveryHost, state: PeopleClusterReviewState?): Int? {
    LaunchedEffect(ReviewReferenceKey(state)) {
        if (state != null && state.clusters.unknownClusters.isNotEmpty()) host.samePersonCount.follow(state)
    }
    return host.samePersonCount.of(state)
}

private const val SAME_PERSON_COUNT_SETTLE_MS = 1_000L
