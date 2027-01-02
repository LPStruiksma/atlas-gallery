package nl.atlas.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleHelpQueues
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurepeopleui.ReviewReferenceKey
import nl.atlas.gallery.featurepeopleui.SamePersonQueueCursor
import nl.atlas.gallery.featurepeopleui.needsSplittingLists

/**
 * How many questions "Same person?" has open, for its place on People (#1221): the number in the
 * header of its own page, skipped questions included, since Show skipped is on that page.
 *
 * It reads the list the page itself asks from ([PeopleClusterReviewState.questions]), so nothing is
 * scored twice: the largest groups first, and the rest once the people stand still for a moment.
 * Only while People is on the screen; what was read by then stays read.
 */
internal class SamePersonCount {
    /**
     * The number, and the photo access it was counted under ([PeopleDiscoveryHost.photoAccess]): one value,
     * so that a page that has neither yet hears of both.
     */
    private var shown by mutableStateOf<Pair<String, Int?>?>(null)

    /**
     * Null: there are questions, their number is not known yet. 0 until the first one is found.
     * Without [state], the people of a changed library are still being read: the last number stays.
     */
    fun of(state: PeopleClusterReviewState?, access: String?): Int? {
        val last = shown
        val before = if (access != null && last?.first == access) last.second else 0
        return when {
            state == null -> before
            state.clusters.unknownClusters.isEmpty() -> 0
            else -> samePersonCount(state.questions, before)
        }
    }

    suspend fun follow(state: PeopleClusterReviewState, access: String) {
        fun show() {
            shown = access to of(state, access)
        }
        if (state.clusters.unknownClusters.isEmpty()) return show()
        val questions = state.questions ?: SamePersonQueueCursor(state).also { state.questions = it }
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

/** [rememberPeopleHelpQueues] of the people [host] has, for the People page. */
@Composable
internal fun rememberPeopleHelpQueues(
    host: PeopleDiscoveryHost, people: PeopleHomeSummary?, galleryGrant: String?,
    onSamePerson: () -> Unit, onMixedUpGroups: () -> Unit
): PeopleHelpQueues {
    val version by host.changes.collectAsState()
    val access = remember(version, galleryGrant) {
        if (host.retainsPeopleDisplay()) host.photoAccess(galleryGrant) else null
    }
    val state = rememberReviewState(host, version, people)?.takeIf { host.scopeCurrent(it.permissionEpoch) }
    return rememberPeopleHelpQueues(host.samePersonCount, state, access, onSamePerson, onMixedUpGroups)
}

/**
 * The rows of the card "Help Atlas get people right" that come from the groups themselves (#580 Same
 * person?, #212 Mixed-up groups; Show skipped lives inside the first one's queue), counted while this is
 * on the screen. Every change of the library is a new list of people, and [state] is null until its groups
 * are read. The rows stay until then, for the same photo [access]: they used to go away and come back,
 * and everything below them moved up and down (#2676).
 */
@Composable
internal fun rememberPeopleHelpQueues(
    samePerson: SamePersonCount, state: PeopleClusterReviewState?, access: String?,
    onSamePerson: () -> Unit, onMixedUpGroups: () -> Unit
): PeopleHelpQueues {
    LaunchedEffect(ReviewReferenceKey(state), access) {
        if (state != null && access != null) samePerson.follow(state, access)
    }
    val lastMixedUp = remember(access) { IntArray(1) }
    val mixedUp = remember(ReviewReferenceKey(state)) { state?.let { needsSplittingLists(it).visible.size } }
    SideEffect { if (mixedUp != null) lastMixedUp[0] = mixedUp }
    return PeopleHelpQueues(
        samePersonCount = samePerson.of(state, access), onSamePerson = onSamePerson,
        mixedUpGroups = mixedUp ?: if (access != null) lastMixedUp[0] else 0, onMixedUpGroups = onMixedUpGroups)
}

private const val SAME_PERSON_COUNT_SETTLE_MS = 1_000L
