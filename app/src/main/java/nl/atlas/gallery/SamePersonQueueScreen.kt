package nl.atlas.gallery

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nl.atlas.gallery.featuredesign.AtlasEmptyState
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasLoadingArc
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.cluster.FaceClusterId
import nl.atlas.gallery.featurepeople.splitpreview.REVIEW_SETTLE_MS
import nl.atlas.gallery.featurepeople.splitpreview.REVIEW_WIDE_DP
import nl.atlas.gallery.featurepeople.splitpreview.ReviewAction
import nl.atlas.gallery.featurepeople.splitpreview.ReviewButton
import nl.atlas.gallery.featurepeople.splitpreview.ReviewButtonKind
import nl.atlas.gallery.featurepeople.splitpreview.ReviewChoiceMark
import nl.atlas.gallery.featurepeople.splitpreview.ReviewFacePair
import nl.atlas.gallery.featurepeople.splitpreview.ReviewFaceTile
import nl.atlas.gallery.featurepeople.splitpreview.ReviewFoldedLine
import nl.atlas.gallery.featurepeople.splitpreview.ReviewLink
import nl.atlas.gallery.featurepeople.splitpreview.ReviewRail
import nl.atlas.gallery.featurepeople.splitpreview.reviewFaceCount
import nl.atlas.gallery.featurepeople.splitpreview.reviewFoldedLine
import nl.atlas.gallery.featurepeople.splitpreview.reviewSideBarPadding
import nl.atlas.gallery.featurepeople.splitpreview.reviewStacked
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.QueueNameRequest
import nl.atlas.gallery.featurepeopleui.NativePersonAlbum
import nl.atlas.gallery.featurepeopleui.PersonNaming
import nl.atlas.gallery.featurepeopleui.captureQueueName
import nl.atlas.gallery.featurepeopleui.matchesNamingPair
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.samePersonQueueMixedSides
import nl.atlas.gallery.featurepeopleui.samePersonRemove
import nl.atlas.gallery.featurepeopleui.samePersonSideFaces
import nl.atlas.gallery.featurepeopleui.reviewRefusedLine
import nl.atlas.gallery.featurepeopleui.SamePersonSkipTokens
import nl.atlas.gallery.featurepeopleui.samePersonSkipFingerprint
import nl.atlas.gallery.featurepeopleui.SamePersonSkipPreferences
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurepeopleui.PersonPageTarget
import nl.atlas.gallery.featurepeopleui.REVIEW_LOG_TAG
import nl.atlas.gallery.featurepeopleui.ReviewReferenceKey
import nl.atlas.gallery.featurepeopleui.SamePersonQueueCursor
import nl.atlas.gallery.featurepeopleui.SamePersonQueueItem
import nl.atlas.gallery.featurepeopleui.samePersonQueueAnswer
import nl.atlas.gallery.featurepeopleui.samePersonQueueStillAsks

/**
 * ONE-14A (#1898): one round of Same person? questions, from opening the page to leaving it.
 * It outlives the Activity when the phone turns ([RotationRoutes.samePerson]), so the question,
 * Undo, an answer on its way and a name being typed are still there. In memory only: what it
 * holds is shown only while the same people may still be seen, as before.
 */
@Stable
internal class SamePersonQueueSession {
    var cursor by mutableStateOf<SamePersonQueueCursor?>(null)
    /** How many of this round's answers [cursor]'s snapshot already holds. */
    var cursorSeq by mutableIntStateOf(0)
    var found by mutableStateOf(emptyList<SamePersonQueueItem>())
    var listDone by mutableStateOf(false)
    var mixedBusy by mutableStateOf(false)
    var undoBusy by mutableStateOf(false)
    var nameRequest by mutableStateOf<QueueNameRequest?>(null)
    var nameDraft by mutableStateOf("")
    var nameExpanded by mutableStateOf(false)
    var nameCandidate by mutableStateOf<NativePersonAlbum?>(null)
    var nameBusy by mutableStateOf(false)
    var nameError by mutableStateOf<String?>(null)
    var queueNameError by mutableStateOf<String?>(null)
    var refreshFrom by mutableStateOf<String?>(null)
    var preferredPair by mutableStateOf<Set<PersonPageTarget>?>(null)
    var undoNamePair by mutableStateOf<Set<PersonPageTarget>?>(null)
    var lastMixedGeneration by mutableStateOf<String?>(null)
    var lastMixedQuestion by mutableStateOf<String?>(null)
    /** #1199: the last Yes or No, until the next answer. Undo takes back this one and nothing else. */
    var undoAnswer by mutableStateOf<SamePersonUndo?>(null)
    /** Every answer of this round in tap order; the first [resolved] are committed (or refused). */
    var answers by mutableStateOf(emptyList<SamePersonQueueAnswer>())
    var resolved by mutableIntStateOf(0)
    /** The groups marked as not one person, of the one question they belong to. */
    var marks by mutableStateOf<SamePersonMarks?>(null)
    /** The clear faces chosen for the question on screen and the next one (#170). */
    var clear by mutableStateOf(emptyMap<SamePersonQueueItem, SamePersonQueueItem>())
    /** The last finished count, and how many answers were given then. */
    var counted by mutableStateOf<Pair<Int, Int>?>(null)
    /** The opened side; the page on screen owns it, an answer that comes back later finds it here. */
    var sides = SamePersonSides()
    private var started = false

    /** The list another visit already read, so the first question shows at once. */
    fun startFrom(questions: SamePersonQueueCursor?): SamePersonQueueSession {
        if (started) return this
        started = true
        cursor = questions
        found = questions?.items.orEmpty()
        listDone = questions?.done == true
        return this
    }
}

internal data class SamePersonMarks(val question: String, val subject: Boolean, val other: Boolean)

/**
 * #580 People ⋮ → Same person?: every open question of the library, one at a
 * time, the one that would move the most faces first. Yes and No are the
 * answers a person's page sends (same reducer, same atomic commit through
 * [PeopleDiscoveryHost.review]); Skip is stored as a grant-scoped opaque
 * membership fingerprint preference and survives closing or relaunching the
 * screen until a membership change or Show skipped reset. Nothing is joined
 * without an answer. Undo takes back the last Yes or No until the next one (#1199).
 *
 * PERF: the list is read through a [SamePersonQueueCursor], so the first
 * question shows once the largest groups are scored, and the rest of the
 * list (and the open count) follows in the background. An answer moves on
 * at once: it is committed in tap order off the screen
 * ([SamePersonQueueCommits]), and the list on screen keeps
 * serving the next questions (leaving out any about a group a pending Yes
 * changes) until the answers settle and the list is read again from the
 * new snapshot. The next question's faces are cropped before it shows.
 */
@Composable
internal fun SamePersonQueueRoute(
    host: PeopleDiscoveryHost,
    people: PeopleHomeSummary?,
    /** Kept by the app while the phone turns, so the round goes on where it was. */
    session: SamePersonQueueSession = remember { SamePersonQueueSession() },
    /** True while the people are still being read: then nothing says yet that no question is open. */
    restoring: Boolean = false,
    onClose: () -> Unit
) {
    val version by host.changes.collectAsState()
    val state = rememberReviewState(host, version, people)
    val epoch = state?.permissionEpoch
    val skipScope = epoch?.let(host::stableSamePersonSkipScope)
    val context = LocalContext.current
    val skipPreferences = remember(context) { SamePersonSkipPreferences.forApp(context) }
    remember(session) { session.startFrom(state?.questions) }
    var cursor by session::cursor
    var cursorSeq by session::cursorSeq
    var found by session::found
    var listDone by session::listDone
    // Restored for the currently authorized grant before rendering questions.
    var skipped by remember(skipScope) {
        mutableStateOf(skipScope?.let(skipPreferences::read).orEmpty())
    }
    var mixedBusy by session::mixedBusy
    var undoBusy by session::undoBusy
    var nameRequest by session::nameRequest
    var nameDraft by session::nameDraft
    var nameExpanded by session::nameExpanded
    var nameCandidate by session::nameCandidate
    var nameBusy by session::nameBusy
    var nameError by session::nameError
    var queueNameError by session::queueNameError
    var refreshFrom by session::refreshFrom
    var preferredPair by session::preferredPair
    var undoNamePair by session::undoNamePair
    var lastMixedGeneration by session::lastMixedGeneration
    var lastMixedQuestion by session::lastMixedQuestion
    var undoAnswer by session::undoAnswer
    var answers by session::answers
    var resolved by session::resolved
    val skipSnapshot = cursor?.state?.takeIf {
        it.permissionEpoch == epoch && skipScope != null && host.scopeCurrent(it.permissionEpoch)
    }
    val skipTokens = remember(ReviewReferenceKey(skipSnapshot), skipScope) {
        if (skipSnapshot != null && skipScope != null) SamePersonSkipTokens(skipSnapshot, skipScope) else null
    }
    val skipTokenFor: (SamePersonQueueItem) -> String? = { skipTokens?.of(it) }
    val visible = remember(found, skipped, answers, cursorSeq, lastMixedQuestion, skipSnapshot, skipScope) {
        val notInList = answers.drop(cursorSeq)
        found.filter { item ->
            val token = skipTokenFor(item)
            token != null && token !in skipped && item.key != lastMixedQuestion &&
                notInList.none { it.hides(item) }
        }
    }
    // Do not offer a question from the pre-naming snapshot. Prefer the
    // transformed pair, if it still asks, rather than jumping to a different
    // question just because its ranking changed.
    val refreshing = refreshFrom != null &&
        (cursor?.state?.sourceGeneration == refreshFrom || cursor?.state !== state)
    val item = if (refreshing) null else preferredPair?.let { pair ->
        visible.firstOrNull { it.matchesNamingPair(pair) }
            ?: if (listDone) visible.firstOrNull() else null
    } ?: if (preferredPair == null && !refreshing) visible.firstOrNull() else null
    val marks = session.marks?.takeIf { it.question == item?.key }
    val markSubject = marks?.subject == true
    val markOther = marks?.other == true
    fun mark(subject: Boolean, other: Boolean) {
        if (!mixedBusy && !undoBusy && nameRequest == null && !nameBusy)
            session.marks = item?.let { SamePersonMarks(it.key, subject, other) }
    }
    val ahead by rememberUpdatedState(visible.size)

    // A new snapshot (after answers, or a new publication) is read again once
    // the answers settle; the list on screen keeps serving meanwhile and is
    // replaced only when the new list has its first questions.
    LaunchedEffect(ReviewReferenceKey(state)) {
        val snapshot = state ?: return@LaunchedEffect
        if (cursor?.state === snapshot) return@LaunchedEffect
        if (answers.isEmpty()) snapshot.questions?.let {
            cursor = it; cursorSeq = 0; found = it.items; listDone = it.done
            return@LaunchedEffect
        }
        // A new snapshot arrives a moment before the answer that made it reports back. Counted
        // too early, that answer is taken off the new list once more, and the open count is gone.
        val given = answers.size
        snapshotFlow { resolved }.first { it >= given }
        if (cursor != null) {
            while (resolved < answers.size && ahead >= SAME_PERSON_QUEUE_AHEAD) delay(100)
            // After Undo or a name nothing is shown until the new list is there, so it is read at once.
            if (ahead >= SAME_PERSON_QUEUE_AHEAD) withTimeoutOrNull(SAME_PERSON_QUEUE_SETTLE_MS) {
                snapshotFlow { refreshFrom }.first { it != null }
            }
        }
        val seq = resolved
        val next = SamePersonQueueCursor(host.liveReview(snapshot.permissionEpoch) ?: snapshot)
        withContext(Dispatchers.Default) {
            val worker = currentCoroutineContext()
            while (!next.done && next.items.isEmpty()) next.step { worker.ensureActive() }
        }
        if (seq == answers.size) next.state.questions = next
        cursor = next
        cursorSeq = seq
        found = next.items
        listDone = next.done
    }
    LaunchedEffect(refreshFrom, cursor, ReviewReferenceKey(state)) {
        if (refreshFrom != null && cursor?.state === state &&
            cursor?.state?.sourceGeneration != refreshFrom) refreshFrom = null
    }
    // Read the rest of the list in the background, publishing as it grows.
    LaunchedEffect(cursor) {
        val reading = cursor ?: return@LaunchedEffect
        var published = SystemClock.uptimeMillis()
        while (!reading.done) {
            withContext(Dispatchers.Default) {
                val worker = currentCoroutineContext()
                reading.step { worker.ensureActive() }
            }
            val now = SystemClock.uptimeMillis()
            if (found.isEmpty() || now - published >= 250) {
                found = reading.items
                published = now
            }
        }
        found = reading.items
        listDone = true
    }
    // #170: the clear faces of the question on screen and of the next one, whose pictures are cut
    // before it shows. Until they are chosen no face is drawn, so none is swapped for another.
    val upcoming = visible.getOrNull(1)
    var clear by session::clear
    LaunchedEffect(item, upcoming, epoch) {
        val from = cursor?.state ?: return@LaunchedEffect
        for (question in listOfNotNull(item, upcoming)) if (question !in clear) {
            val chosen = withContext(Dispatchers.IO) { host.shownFaces.question(from.permissionEpoch, from, question) }
            clear = clear.filterKeys { it == item || it == upcoming } + (question to chosen)
        }
        val next = clear[upcoming] ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            for (face in next.subjectSamples + next.otherSamples) host.faceCrop(epoch, face.localHex)
        }
    }
    val drawn = item?.let { clear[it] }
    // #170: all faces of the side the owner opened, in the order of the clear ones.
    val sides = rememberSaveable(saver = SamePersonSides.Saver) { session.sides }
    SideEffect { session.sides = sides }
    val opened = item?.let(sides::opened)
    var sideFaces by remember {
        mutableStateOf<Triple<SamePersonQueueItem, Boolean, List<NativeFaceObservationId>>?>(null)
    }
    LaunchedEffect(item, opened) {
        val asked = item ?: return@LaunchedEffect
        val subject = opened ?: return@LaunchedEffect
        val from = cursor?.state ?: return@LaunchedEffect
        if (sideFaces?.let { it.first == asked && it.second == subject } == true) return@LaunchedEffect
        val faces = withContext(Dispatchers.IO) {
            samePersonSideFaces(from, asked)?.let { (first, second) ->
                host.shownFaces.all(from.permissionEpoch, if (subject) first else second)
            }
        }
        if (faces != null) sideFaces = Triple(asked, subject, faces)
    }
    // The last finished count, less the answers since: shown while a new list is read.
    var counted by session::counted
    LaunchedEffect(listDone, cursor, refreshFrom) {
        if (listDone && !refreshing) counted = (found.size - answers.drop(cursorSeq).size) to answers.size
    }
    val pendingMarked = lastMixedQuestion != null && found.any { it.key == lastMixedQuestion }
    val open = if (skipSnapshot == null || refreshing) 0 else counted?.let { (n, at) ->
        maxOf(0, n - (answers.size - at) - if (pendingMarked) 1 else 0)
    } ?: 0
    val canUndoMixed = skipSnapshot != null && lastMixedGeneration != null &&
        state?.sourceGeneration == lastMixedGeneration && (state?.undoHistory?.isNotEmpty() == true) &&
        !mixedBusy && !undoBusy && resolved == answers.size
    // Also after somebody else changed the people: the tap then says so.
    val canUndoAnswer = skipSnapshot != null && undoAnswer != null &&
        !mixedBusy && !undoBusy && resolved == answers.size
    fun undoLastAnswer(undo: SamePersonUndo) {
        undoBusy = true
        queueNameError = null
        SamePersonQueueCommits.undoAnswer(host, undo) { result ->
            undoBusy = false
            when (result) {
                SamePersonUndoResult.Done -> {
                    undoAnswer = null
                    lastMixedQuestion = null
                    counted = null
                    refreshFrom = undo.generation
                    preferredPair = setOf(undo.item.subject, PersonPageTarget.Unnamed(undo.item.other))
                }
                SamePersonUndoResult.Changed -> {
                    undoAnswer = null
                    queueNameError = "The people changed in the meantime. Please answer again."
                }
                // The answer still stands and Undo stays: it can be tapped again.
                SamePersonUndoResult.Refused -> queueNameError = "Couldn’t undo. Try again."
            }
        }
    }
    fun closeName() {
        if (!nameBusy) {
            nameRequest = null
            nameCandidate = null
            nameError = null
        }
    }
    fun openName(subject: Boolean) {
        val asked = item ?: return
        val scope = skipScope ?: return
        if (mixedBusy || undoBusy || nameBusy || nameRequest != null ||
            resolved != answers.size || cursor?.state !== state) return
        val live = epoch?.let(host::liveReview)
        val captured = captureQueueName(live, clear[asked] ?: asked, subject,
            epoch?.let(host::stableSamePersonSkipScope)?.takeIf { it == scope })
        if (captured == null || live !== state) {
            queueNameError = "Group changed. Try again."
            return
        }
        queueNameError = null
        nameRequest = captured
        nameDraft = captured.facts.name.orEmpty()
        nameExpanded = false
        nameCandidate = null
        nameError = null
    }
    fun saveName(typed: String, into: NativePersonAlbum? = null) {
        val request = nameRequest ?: return
        if (nameBusy) return
        if (into == null) nameDraft = typed
        nameError = null
        nameBusy = true
        SamePersonQueueCommits.name(host, request, typed, into) { result ->
            nameBusy = false
            when (result) {
                is QueueNameResult.Offer -> nameCandidate = result.person
                is QueueNameResult.Saved -> {
                    undoAnswer = null
                    lastMixedGeneration = result.generation
                    undoNamePair = setOf(request.question.subject,
                        PersonPageTarget.Unnamed(request.question.other))
                    preferredPair = request.pairAfter(result.action).takeIf { pair ->
                        pair.size == 2 && pair.any { it is PersonPageTarget.Unnamed }
                    }
                    counted = null
                    refreshFrom = request.generation
                    closeName()
                }
                QueueNameResult.Refused -> nameError = "Couldn’t save name. Try again."
                QueueNameResult.Stale -> nameError = "Group changed. Return to the question."
            }
        }
    }
    fun removeFaces(subject: Boolean, faces: Set<NativeFaceObservationId>) {
        val asked = item ?: return
        val scope = skipScope ?: return
        val fingerprint = skipTokenFor(asked) ?: return
        val from = cursor?.state ?: return
        if (mixedBusy || undoBusy || nameBusy || nameRequest != null ||
            resolved != answers.size || from !== state) return
        queueNameError = null
        mixedBusy = true
        SamePersonQueueCommits.remove(host, from.permissionEpoch, asked, subject, faces, scope, fingerprint) { removed ->
            mixedBusy = false
            if (removed == null) queueNameError = "Couldn’t remove these faces. Try again."
            else {
                // The same two groups are asked about again, without these faces.
                val other = if (subject) PersonPageTarget.Unnamed(asked.other) else asked.subject
                undoAnswer = null
                lastMixedQuestion = null
                lastMixedGeneration = removed.generation
                undoNamePair = setOf(asked.subject, PersonPageTarget.Unnamed(asked.other))
                preferredPair = setOf(removed.side, other)
                session.sides.moved(removed.side, other)
                counted = null
                refreshFrom = from.sourceGeneration
            }
        }
    }
    // The preview and candidates are no longer displayed when the grant or captured snapshot
    // changes: then the page says so, and the only way is back to the question. Until the people
    // are read again (the phone was turned) nothing says that they changed: the name waits.
    val naming = nameRequest
    val namingCurrent = naming != null && naming.current(state, skipScope) &&
        host.scopeCurrent(naming.epoch) &&
        naming.current(host.liveReview(naming.epoch), host.stableSamePersonSkipScope(naming.epoch))
    val namingWaits = naming != null && !namingCurrent && when {
        people == null -> restoring
        people.permissionEpoch != naming.epoch || !host.scopeCurrent(naming.epoch) -> false
        else -> state == null || host.liveReview(naming.epoch) == null
    }
    val notice = when {
        naming == null || namingCurrent -> null
        !nameBusy -> if (namingWaits) SamePersonNotice.Reading(::closeName) else SamePersonNotice.Changed(::closeName)
        // A write is in flight; don't expose captured labels or pixels.
        nameCandidate != null -> SamePersonNotice.Saving
        else -> null
    }
    PageBack(preview = naming == null && opened == null) {
        if (notice?.onReturn != null) closeName()
        else if (naming == null && !nameBusy && !sides.back(item)) onClose()
    }
    SamePersonQueueScreen(
        item = drawn ?: item,
        open = open,
        loaded = people == null && !restoring || people != null &&
            (!refreshing && listDone && resolved == answers.size && cursor?.state === state),
        skippedSome = found.any { question ->
            val token = skipTokenFor(question)
            token != null && token in skipped
        },
        onShowSkipped = {
            if (nameRequest == null && !nameBusy && epoch != null && skipScope != null &&
                host.stableSamePersonSkipScope(epoch) == skipScope) {
                skipPreferences.clear(skipScope)
                skipped = emptySet()
            }
        },
        markSubject = markSubject,
        markOther = markOther,
        actionBusy = mixedBusy || undoBusy || nameBusy || nameRequest != null,
        nameEnabled = resolved == answers.size && cursor?.state === state,
        onNameSubject = { openName(true) },
        onNameOther = { openName(false) },
        nameError = queueNameError,
        canUndoMixed = (canUndoMixed || canUndoAnswer) && nameRequest == null && !nameBusy,
        onToggleSubject = { mark(!markSubject, markOther) },
        onToggleOther = { mark(markSubject, !markOther) },
        onMarkMixed = {
            val asked = item
            val liveEpoch = epoch
            val fingerprint = asked?.let { skipTokenFor(it) }
            if (asked != null && liveEpoch != null && skipScope != null &&
                fingerprint != null &&
                (markSubject || markOther) && !mixedBusy && !undoBusy &&
                nameRequest == null && !nameBusy && resolved == answers.size) {
                mixedBusy = true
                SamePersonQueueCommits.mark(host, liveEpoch, asked, markSubject, markOther,
                    skipScope, fingerprint) { generation ->
                    mixedBusy = false
                    if (generation != null) {
                        session.marks = null
                        undoAnswer = null
                        undoNamePair = null
                        preferredPair = null
                        lastMixedGeneration = generation
                        lastMixedQuestion = asked.key
                    }
                }
            }
        },
        onUndoMixed = {
            val answered = undoAnswer
            val generation = lastMixedGeneration
            val liveEpoch = epoch
            if (answered != null) {
                if (canUndoAnswer && nameRequest == null && !nameBusy) undoLastAnswer(answered)
            } else if (generation != null && liveEpoch != null && canUndoMixed &&
                nameRequest == null && !nameBusy) {
                undoBusy = true
                SamePersonQueueCommits.undoMixed(host, liveEpoch, generation) { success ->
                    undoBusy = false
                    if (success && undoNamePair != null) {
                        counted = null
                        refreshFrom = generation
                        preferredPair = undoNamePair
                        session.sides.movedBack()
                    }
                    if (!success && undoNamePair != null)
                        queueNameError = "Couldn’t undo. Refresh and try again."
                    undoNamePair = null
                    // Even a refused Undo must not leave a queue question hidden.
                    lastMixedGeneration = null
                    lastMixedQuestion = null
                }
            }
        },
        face = { if (drawn != null) PersonFaceImage(host, epoch, it) },
        onAnswer = { same ->
            val asked = item
            if (asked != null && epoch != null && !mixedBusy && !undoBusy &&
                nameRequest == null && !nameBusy) {
                preferredPair = null
                queueNameError = null
                val answer = SamePersonQueueAnswer(epoch, asked, same)
                answers = answers + answer
                session.marks = null
                undoAnswer = null
                lastMixedGeneration = null
                undoNamePair = null
                SamePersonQueueCommits.submit(host, answer) { undo ->
                    resolved++
                    if (answers.lastOrNull() === answer) undoAnswer = undo
                }
            }
        },
        onSkip = {
            val asked = item
            val token = asked?.let { skipTokenFor(it) }
            if (epoch != null && skipScope != null && token != null &&
                host.stableSamePersonSkipScope(epoch) == skipScope &&
                !mixedBusy && !undoBusy && nameRequest == null && !nameBusy) {
                preferredPair = null
                queueNameError = null
                skipped = skipPreferences.add(skipScope, token)
                session.marks = null
            }
        },
        onClose = onClose,
        opening = SamePersonOpening(sides,
            sideFaces?.takeIf { it.first == item && it.second == opened }?.third, ::removeFaces),
        notice = notice
    )
    nameRequest?.let { request ->
        val current = namingCurrent
        val candidate = nameCandidate
        if (notice != null) return@let
        if (candidate == null) {
            key(request) {
                var sourceReady by remember { mutableStateOf(false) }
                var sourceFailed by remember { mutableStateOf(false) }
                var sourceAttempt by remember { mutableIntStateOf(0) }
                LaunchedEffect(request, current, sourceAttempt) {
                    sourceReady = false
                    sourceFailed = false
                    if (current) {
                        sourceReady = withContext(Dispatchers.IO) {
                            request.samples.firstOrNull()?.let {
                                host.faceCrop(request.epoch, it.localHex) != null
                            } == true
                        } && host.scopeCurrent(request.epoch)
                        sourceFailed = !sourceReady
                    }
                }
                PersonNameDialog(initial = nameDraft,
                    originalName = request.facts.name.orEmpty(),
                    suggestions = { typed ->
                        if (current) request.suggestions(state, skipScope, typed) else emptyList()
                    },
                    suggestionPortrait = { album ->
                        PersonFaceImage(host, request.epoch.takeIf { current }, people.coverOf(album))
                    },
                    onDismiss = { closeName() },
                    onSave = { saveName(it) },
                    onPick = { picked ->
                        if (!nameBusy && current && picked in
                            request.suggestions(state, skipScope, picked.name)) {
                            nameCandidate = picked
                            nameError = null
                        }
                    },
                    expandedMatches = nameExpanded,
                    onExpandedChange = { nameExpanded = it },
                    onQueryChange = { nameDraft = it },
                    sourcePreview = { compact ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.fillMaxWidth().testTag("atlas-same-queue-name-sources"),
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                                request.samples.take(if (compact) 1 else 2).forEach { sample ->
                                    ReviewFaceTile(Modifier.size(if (compact) 64.dp else 72.dp)
                                        .testTag("atlas-same-queue-name-source")) {
                                        if (current) PersonFaceImage(host, request.epoch, sample)
                                    }
                                }
                            }
                            if (current) Text(request.facts.name ?: "Unnamed group",
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium)
                        }
                    },
                    busy = nameBusy, valid = current, editing = request.facts.name != null,
                    loading = !sourceReady && !sourceFailed,
                    error = nameError ?: if (sourceFailed) "Face unavailable. Try again." else null,
                    onRetry = { typed ->
                        if (sourceFailed) sourceAttempt++ else saveName(typed)
                    })
            }
        } else if (current) {
            var portraitAttempt by remember(request, candidate) { mutableIntStateOf(0) }
            // Reset on identity, authorization version or retry. Readiness is
            // derived from exactly the bitmaps drawn below, not a second decode.
            key(request, candidate, version, portraitAttempt) {
                var sourcePortrait by remember { mutableStateOf<ImageBitmap?>(null) }
                var candidatePortrait by remember { mutableStateOf<ImageBitmap?>(null) }
                var portraitFailed by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    suspend fun load(face: NativeFaceObservationId?): ImageBitmap? {
                        val image = withContext(Dispatchers.IO) {
                            face?.let { host.faceCrop(request.epoch, it.localHex) }?.asImageBitmap()
                        }
                        return image?.takeIf { host.scopeCurrent(request.epoch) }
                    }
                    sourcePortrait = load(request.samples.firstOrNull())
                    candidatePortrait = load(people.coverOf(candidate))
                    portraitFailed = sourcePortrait == null || candidatePortrait == null
                }
                val portraitsReady = sourcePortrait != null && candidatePortrait != null
                PersonMergeConfirm(request.facts.name, candidate,
                    onDismiss = { if (!nameBusy) { nameCandidate = null; nameError = null } },
                    onMerge = { if (portraitsReady) saveName(candidate.name, candidate) },
                    portraits = {
                        SamePersonMergeFaces(
                            sourcePortrait to (request.facts.name ?: "Unnamed group"),
                            candidatePortrait to candidate.name)
                    }, enabled = portraitsReady || portraitFailed, busy = nameBusy,
                    loading = !portraitsReady && !portraitFailed,
                    error = nameError ?: if (portraitFailed) "Face unavailable. Try again." else null,
                    onRetry = {
                        if (portraitFailed) portraitAttempt++ else if (portraitsReady) saveName(candidate.name, candidate)
                    })
            }
        }
    }
}

/** Both sides of the merge question; a portrait that is not there yet shows the placeholder. */
@Composable
internal fun SamePersonMergeFaces(vararg sides: Pair<ImageBitmap?, String>) =
    ReviewFacePair(sides.map { it.second }, "atlas-same-queue-merge-face") { index ->
        val image = sides[index].first
        if (image != null) Image(image, "Face", Modifier.fillMaxSize()
            .testTag("atlas-same-queue-merge-image-$index"), contentScale = ContentScale.Crop)
        else PersonPortraitFallback()
    }

/** One answer of the queue screen, waiting for or past its commit. */
internal class SamePersonQueueAnswer(
    val epoch: String,
    val item: SamePersonQueueItem,
    val same: Boolean
) {
    // A yes changes both groups it joins: questions about them wait for the new snapshot.
    private val changed: Set<FaceClusterId> = if (!same) emptySet() else buildSet {
        add(item.other)
        (item.subject as? PersonPageTarget.Unnamed)?.let { add(it.cluster) }
    }

    /** True when [question] may not be asked from a snapshot without this answer. */
    fun hides(question: SamePersonQueueItem): Boolean =
        question.key == item.key || question.other in changed ||
            (question.subject as? PersonPageTarget.Unnamed)?.cluster in changed
}

/** The answer Undo takes back: the write it made ([generation]) and the question it answered. */
internal class SamePersonUndo(val epoch: String, val generation: String, val item: SamePersonQueueItem)

/** [Changed]: something else changed the people after the answer. [Refused]: nothing did, and it still was not saved. */
internal enum class SamePersonUndoResult { Done, Changed, Refused }

/**
 * The queue's answers, committed one at a time in tap order on one
 * background thread that outlives the screen, so closing the list right
 * after a tap never drops the answer. Each answer is sent only while the
 * live snapshot still asks its question unchanged ([samePersonQueueStillAsks]);
 * [PeopleDiscoveryHost.review] then applies it atomically or refuses it.
 */
internal sealed interface QueueNameResult {
    data class Offer(val person: NativePersonAlbum) : QueueNameResult
    data class Saved(val generation: String?, val action: PeopleReviewAction) : QueueNameResult
    data object Refused : QueueNameResult
    data object Stale : QueueNameResult
}

/** Faces taken out of one side: what Undo needs (null after somebody else's write) and what is left of that side. */
internal class SamePersonRemoval(val generation: String?, val side: PersonPageTarget)

internal object SamePersonQueueCommits {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "atlas-same-person").apply { isDaemon = true }
    }

    /** Name, rename or assign via the same reducer and atomic host commit.
     * A suggestion only offers a merge; the second explicit tap confirms it.
     */
    fun name(host: PeopleDiscoveryHost, request: QueueNameRequest, typed: String,
             into: NativePersonAlbum?, done: (QueueNameResult) -> Unit) {
        worker.execute {
            val result = try {
                val live = host.liveReview(request.epoch)
                val scope = host.stableSamePersonSkipScope(request.epoch)
                if (live == null || !host.scopeCurrent(request.epoch) ||
                    !request.current(live, scope)) QueueNameResult.Stale
                else if (request.samples.firstOrNull()?.let {
                        host.faceCrop(request.epoch, it.localHex) != null
                    } != true) QueueNameResult.Refused
                else {
                    val naming = request.naming(live, scope, typed)
                    val action = if (into == null) (naming as? PersonNaming.Apply)?.action
                        else request.confirmedAction(live, scope, typed, into)?.takeIf {
                            into.observations.firstOrNull()?.let { face ->
                                host.faceCrop(request.epoch, face.localHex) != null
                            } == true
                        }
                    if (into == null && naming is PersonNaming.OfferMerge)
                        QueueNameResult.Offer(naming.into)
                    else if (action != null && host.review(PeopleClusterReviewCommand(live, action))) {
                        QueueNameResult.Saved(ownGeneration(live, host.liveReview(request.epoch)), action)
                    } else QueueNameResult.Refused
                }
            } catch (e: RuntimeException) {
                // Keep the full original failure (type, message, stack) in logcat.
                android.util.Log.e("ATLAS_PEOPLE", "event=same_person_queue_naming_failed", e)
                QueueNameResult.Refused
            }
            main.post { done(result) }
        }
    }

    /** Serialized with Yes/No to prevent races with earlier questions. */
    fun mark(
        host: PeopleDiscoveryHost, epoch: String, item: SamePersonQueueItem,
        subject: Boolean, other: Boolean, expectedScope: String,
        expectedFingerprint: String, done: (String?) -> Unit
    ) {
        worker.execute {
            val generation = try {
                val live = host.liveReview(epoch)
                    ?: host.reviewState(epoch)?.let { host.liveReview(epoch) }
                val action = samePersonQueueMixedSides(item, subject, other)
                if (live != null && action != null && samePersonQueueStillAsks(live, item) &&
                    host.stableSamePersonSkipScope(epoch) == expectedScope &&
                    samePersonSkipFingerprint(live, item, expectedScope) == expectedFingerprint &&
                    host.review(PeopleClusterReviewCommand(live, action))) {
                    host.liveReview(epoch)?.sourceGeneration
                } else null
            } catch (_: RuntimeException) { null }
            main.post { done(generation) }
        }
    }

    /** #170: takes [faces] out of one side, only while the question is still the one on screen. */
    fun remove(
        host: PeopleDiscoveryHost, epoch: String, item: SamePersonQueueItem, subject: Boolean,
        faces: Set<NativeFaceObservationId>, expectedScope: String, expectedFingerprint: String,
        done: (SamePersonRemoval?) -> Unit
    ) {
        worker.execute {
            fun refused(why: String): SamePersonRemoval? {
                android.util.Log.w(REVIEW_LOG_TAG, reviewRefusedLine("split", why, "same_person_queue"))
                return null
            }
            val removal = try {
                val live = host.liveReview(epoch)
                val action = live?.let { samePersonRemove(it, item, subject, faces) }
                when {
                    live == null -> refused("no_live_review")
                    action == null -> refused("question_changed")
                    host.stableSamePersonSkipScope(epoch) != expectedScope -> refused("scope_changed")
                    samePersonSkipFingerprint(live, item, expectedScope) != expectedFingerprint ->
                        refused("members_changed")
                    !host.review(PeopleClusterReviewCommand(live, action)) -> refused("review_not_saved")
                    else -> {
                        val after = host.liveReview(epoch)
                        SamePersonRemoval(ownGeneration(live, after), when (action) {
                            is PeopleReviewAction.SplitUnknownCluster -> {
                                // The group is named by its smallest face, which may be one of those taken out.
                                val left = checkNotNull(live.clusters.unknownClusters
                                    .firstOrNull { it.id == action.cluster }).members.filter { it !in faces }
                                PersonPageTarget.Unnamed(after?.clusters?.unknownClusters
                                    ?.firstOrNull { left.first() in it.members }?.id
                                    ?: FaceClusterId(left.minBy { it.localHex }))
                            }
                            else -> item.subject
                        })
                    }
                }
            } catch (e: RuntimeException) {
                android.util.Log.e("ATLAS_PEOPLE", "event=same_person_queue_remove_failed", e)
                null
            }
            main.post { done(removal) }
        }
    }

    /** Only Undo the latest acknowledged change of this queue session. */
    fun undoMixed(
        host: PeopleDiscoveryHost, epoch: String, generation: String,
        done: (Boolean) -> Unit
    ) {
        worker.execute {
            val success = try {
                val live = host.liveReview(epoch)
                live != null && live.sourceGeneration == generation &&
                    live.undoHistory.isNotEmpty() &&
                    host.review(PeopleClusterReviewCommand(live, PeopleReviewAction.Undo))
            } catch (_: RuntimeException) { false }
            main.post { done(success) }
        }
    }

    /**
     * The generation of the write just made on [before], or null when [after] is somebody else's
     * later one: Undo must not be attached to that. The just-appended checkpoint must be ours.
     */
    private fun ownGeneration(before: PeopleClusterReviewState, after: PeopleClusterReviewState?): String? {
        val checkpoint = after?.undoHistory?.lastOrNull() ?: return null
        return after.sourceGeneration.takeIf {
            checkpoint !== before.undoHistory.lastOrNull() && checkpoint.clusters === before.clusters &&
                checkpoint.names == before.names && checkpoint.hidden == before.hidden
        }
    }

    /** Takes back one Yes or No, only while nothing has changed the people since. */
    fun undoAnswer(host: PeopleDiscoveryHost, undo: SamePersonUndo, done: (SamePersonUndoResult) -> Unit) {
        worker.execute {
            fun changed() = host.liveReview(undo.epoch)?.sourceGeneration != undo.generation
            val result = try {
                val live = host.liveReview(undo.epoch)
                when {
                    live == null || live.sourceGeneration != undo.generation -> SamePersonUndoResult.Changed
                    host.review(PeopleClusterReviewCommand(live, PeopleReviewAction.Undo)) -> SamePersonUndoResult.Done
                    changed() -> SamePersonUndoResult.Changed
                    else -> SamePersonUndoResult.Refused
                }
            } catch (e: RuntimeException) {
                android.util.Log.e("ATLAS_PEOPLE", "event=same_person_queue_undo_failed", e)
                SamePersonUndoResult.Refused
            }
            main.post { done(result) }
        }
    }

    /** [done] gets what Undo needs, or null when the answer was refused or somebody else wrote after it. */
    fun submit(host: PeopleDiscoveryHost, answer: SamePersonQueueAnswer, done: (SamePersonUndo?) -> Unit) {
        worker.execute {
            var undo: SamePersonUndo? = null
            try {
                val live = host.liveReview(answer.epoch)
                    ?: host.reviewState(answer.epoch)?.let { host.liveReview(answer.epoch) }
                if (live != null && samePersonQueueStillAsks(live, answer.item) &&
                    host.review(PeopleClusterReviewCommand(live,
                        samePersonQueueAnswer(answer.item, answer.same)))) {
                    undo = ownGeneration(live, host.liveReview(answer.epoch))
                        ?.let { SamePersonUndo(answer.epoch, it, answer.item) }
                }
            } catch (e: RuntimeException) {
                // Refused like a stale snapshot: the question is asked again.
                android.util.Log.e("ATLAS_PEOPLE", "event=same_person_queue_answer_failed", e)
            } finally {
                // Screen state is only written on the main thread.
                val written = undo
                main.post { done(written) }
            }
        }
    }
}

/** Questions kept ready beyond the one on screen before the list is read again. */
private const val SAME_PERSON_QUEUE_AHEAD = 3
/** Quiet time after the last answer before the list is read again. */
private const val SAME_PERSON_QUEUE_SETTLE_MS = 1_500L

@Composable
internal fun SamePersonQueueScreen(
    item: SamePersonQueueItem?,
    open: Int,
    loaded: Boolean,
    skippedSome: Boolean,
    onShowSkipped: () -> Unit,
    markSubject: Boolean,
    markOther: Boolean,
    actionBusy: Boolean,
    canUndoMixed: Boolean,
    onToggleSubject: () -> Unit,
    onToggleOther: () -> Unit,
    onMarkMixed: () -> Unit,
    onUndoMixed: () -> Unit,
    face: @Composable (NativeFaceObservationId) -> Unit,
    onAnswer: (Boolean) -> Unit,
    onSkip: () -> Unit,
    onClose: () -> Unit,
    nameEnabled: Boolean = true,
    onNameSubject: (() -> Unit)? = null,
    onNameOther: (() -> Unit)? = null,
    nameError: String? = null,
    opening: SamePersonOpening? = null,
    /** Takes the place of the question until it is over. */
    notice: SamePersonNotice? = null
) {
    // A slow double tap on one question must not also answer the next: Undo then
    // only takes back that second answer. The buttons stay enabled, so TalkBack notices nothing.
    var settled by remember { mutableStateOf(item?.key) }
    LaunchedEffect(item?.key) {
        val asked = item?.key ?: return@LaunchedEffect
        if (settled != null && settled != asked) delay(REVIEW_SETTLE_MS)
        settled = asked
    }
    fun whenSettled(answer: () -> Unit) { if (settled == item?.key) answer() }
    val count = when (open) {
        0 -> null
        1 -> "1 open question"
        else -> "%,d open questions".format(Locale.US, open)
    }
    val opened = if (item == null || notice != null) null else opening?.sides?.opened(item)
    Surface(color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize().testTag("atlas-same-queue")) {
        BoxWithConstraints(Modifier.fillMaxSize().reviewSideBarPadding().statusBarsPadding()) {
            val wide = maxWidth >= REVIEW_WIDE_DP.dp
            Column(Modifier.fillMaxSize()) {
                AtlasGalleryHeader(
                    title = "Same person?",
                    subtitle = count,
                    // ONE-14A (#1898): a page of People, so an arrow; from all faces of a side it
                    // leads back to the question.
                    onBack = {
                        if (notice?.onReturn != null) notice.onReturn?.invoke()
                        else if (opening?.sides?.back(item) != true) onClose()
                    },
                    backEnabled = !actionBusy || notice?.onReturn != null,
                    backDescription = if (opened == null && notice == null) "Back" else "Back to the question",
                    backTag = "atlas-same-queue-close", headline = AtlasHeadline.Sub
                ) {
                    if (canUndoMixed) TextButton(onClick = onUndoMixed,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-same-queue-undo")) {
                        Text("Undo")
                    }
                }
                if (nameError != null) Text(nameError,
                    Modifier.padding(horizontal = AtlasTokens.Spacing.Gutter, vertical = 8.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error)
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    when {
                        notice != null -> SamePersonNoticeText(notice)
                        // Keyed, so the next question starts at its top with empty ticks.
                        item != null && opened != null -> SamePersonOpenedQuestion(
                            item, opened, opening!!, wide, !actionBusy, face)
                        item != null -> key(item.key) {
                            SamePersonQuestion(item, opening?.sides, reviewFoldedLine(count), wide, face,
                                markSubject, markOther, onToggleSubject, onToggleOther, actionBusy,
                                nameEnabled, onNameSubject, onNameOther)
                        }
                        !loaded -> AtlasLoadingArc(null, tag = "atlas-same-queue-loading")
                        else -> Column(horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            AtlasEmptyState(
                                if (skippedSome) "Only skipped questions left." else "No open questions.",
                                titleTag = "atlas-same-queue-empty", compact = true, bottomInset = 0.dp)
                            if (skippedSome) ReviewButton("Show skipped", onShowSkipped,
                                Modifier.testTag("atlas-same-queue-show-skipped"))
                        }
                    }
                }
                val chosen = if (opened == null) null else opening?.sides?.chosen
                if (notice != null) {
                    if (notice is SamePersonNotice.Changed) ReviewRail(listOf(ReviewAction("Return",
                        "atlas-same-queue-return", ReviewButtonKind.Filled, onClick = notice.onReturn)), wide = wide)
                } else if (item != null && opened != null && chosen != null) {
                    val faces = if (opened) item.subjectFaces else item.otherFaces
                    ReviewRail(listOf(
                        ReviewAction("Cancel", "atlas-same-queue-faces-cancel",
                            enabled = !actionBusy) { opening?.sides?.choose(null) },
                        ReviewAction("Not this person", "atlas-same-queue-faces-remove", ReviewButtonKind.Filled,
                            !actionBusy && nameEnabled && chosen.isNotEmpty() && chosen.size < faces) {
                            opening?.onRemove?.invoke(opened, chosen)
                        }), wide = wide)
                } else if (item != null) {
                    // Marking a group is the choice in hand, so it takes the lapis from Yes.
                    val marking = markSubject || markOther
                    ReviewRail(
                        listOf(
                            ReviewAction("No", "atlas-same-queue-no", enabled = !actionBusy) {
                                whenSettled { onAnswer(false) }
                            },
                            ReviewAction("Skip", "atlas-same-queue-skip", ReviewButtonKind.Text,
                                !actionBusy) { whenSettled(onSkip) },
                            ReviewAction("Yes", "atlas-same-queue-yes",
                                if (marking) ReviewButtonKind.Outlined else ReviewButtonKind.Filled,
                                !actionBusy) { whenSettled { onAnswer(true) } }
                        ),
                        lead = if (!marking) null else ReviewAction(
                            if (markSubject && markOther) "Mark both groups" else "Mark this group",
                            "atlas-same-queue-confirm-mixed", ReviewButtonKind.Filled,
                            !actionBusy, onMarkMixed),
                        wide = wide
                    )
                }
            }
        }
    }
}

/** What the page says instead of a question while a name is being given. */
internal sealed interface SamePersonNotice {
    /** Leaves the name for the question; null while there is no way back. */
    val onReturn: (() -> Unit)?
    /** The people changed under the name: nothing was saved. */
    class Changed(override val onReturn: () -> Unit) : SamePersonNotice
    /** The people are being read; the name goes on when they turn out to be the same. */
    class Reading(override val onReturn: () -> Unit) : SamePersonNotice
    /** The joined group is being written and may not be shown any more. */
    data object Saving : SamePersonNotice { override val onReturn = null }
}

@Composable
private fun BoxScope.SamePersonNoticeText(notice: SamePersonNotice) = when (notice) {
    is SamePersonNotice.Changed -> Column(
        Modifier.align(Alignment.TopStart).fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(AtlasTokens.Spacing.Gutter)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Group changed", style = MaterialTheme.typography.titleLarge)
        Text("Return to the question and try again.", style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    is SamePersonNotice.Reading -> AtlasLoadingArc(null, tag = "atlas-same-queue-loading")
    SamePersonNotice.Saving -> Column(horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        AtlasLoadingArc(null, tag = "atlas-same-queue-saving")
        Text("Saving name…", style = MaterialTheme.typography.bodyLarge)
    }
}

/** Both groups side by side, so the faces are compared, not remembered. */
@Composable
private fun SamePersonQuestion(
    item: SamePersonQueueItem,
    /** Null where the sides cannot be opened. */
    sides: SamePersonSides?,
    /** The open count, in a window too short to have it in the header. */
    count: String?,
    wide: Boolean,
    face: @Composable (NativeFaceObservationId) -> Unit,
    markSubject: Boolean,
    markOther: Boolean,
    onToggleSubject: () -> Unit,
    onToggleOther: () -> Unit,
    actionBusy: Boolean,
    nameEnabled: Boolean,
    onNameSubject: (() -> Unit)?,
    onNameOther: (() -> Unit)?
) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val gutter = AtlasTokens.Spacing.Gutter
    val side = (maxWidth - gutter * 3) / 2
    // Portrait: as wide as the column, a little taller than wide, like the face
    // crops. Side by side with its words: as tall as the page allows.
    val above = if (count == null) gutter else 8.dp +
        with(LocalDensity.current) { MaterialTheme.typography.bodyMedium.lineHeight.toDp() }
    val hero = if (wide) {
        val width = minOf((maxHeight - above - gutter).coerceIn(120.dp, 320.dp) * HERO_ASPECT,
            side * 0.38f)
        DpSize(width, width / HERO_ASPECT)
    } else DpSize(side, side / if (reviewStacked()) 1f else HERO_ASPECT)
    val strip = item.subjectSamples.size > 1 || item.otherSamples.size > 1
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxWidth().verticalScroll(scroll)
        .padding(start = gutter, end = gutter, top = if (count == null) gutter else 0.dp,
            bottom = gutter)) {
        if (count != null) ReviewFoldedLine(count,
            Modifier.padding(bottom = 8.dp).testTag("atlas-same-queue-open"))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gutter)) {
            SamePersonSide(
                title = item.subjectName ?: "Unnamed person", count = reviewFaceCount(item.subjectFaces),
                samples = sides?.samples(item, true) ?: item.subjectSamples,
                faces = item.subjectFaces, openDescription = "all ${reviewFaceCount(item.subjectFaces)}, first group",
                onOpen = sides?.let { { face -> if (!actionBusy) it.open(item, true, face) } },
                hero = hero, strip = strip, wide = wide, face = face,
                tag = "atlas-same-queue-subject", nameTag = "atlas-same-queue-subject-name",
                markTag = "atlas-same-queue-subject-mixed",
                nameLabel = if (item.subjectName == null) "Name first group" else "Edit name",
                nameDescription = if (item.subjectName == null) "Name first group"
                    else "Edit name ${item.subjectName}",
                nameEnabled = nameEnabled && !actionBusy, onName = onNameSubject,
                marked = markSubject, markDescription = "Not one person, first group",
                markEnabled = !actionBusy, onToggle = onToggleSubject, modifier = Modifier.weight(1f))
            SamePersonSide(
                title = "Unnamed group", count = reviewFaceCount(item.otherFaces),
                samples = sides?.samples(item, false) ?: item.otherSamples,
                faces = item.otherFaces, openDescription = "all ${reviewFaceCount(item.otherFaces)}, second group",
                onOpen = sides?.let { { face -> if (!actionBusy) it.open(item, false, face) } },
                hero = hero, strip = strip, wide = wide, face = face,
                tag = "atlas-same-queue-other", nameTag = "atlas-same-queue-other-name",
                markTag = "atlas-same-queue-other-mixed",
                nameLabel = "Name second group", nameDescription = "Name second group",
                nameEnabled = nameEnabled && !actionBusy, onName = onNameOther,
                marked = markOther, markDescription = "Not one person, second group",
                markEnabled = !actionBusy, onToggle = onToggleOther, modifier = Modifier.weight(1f))
        }
    }
    // More below: the last line fades into the page, above the answers.
    val page = MaterialTheme.colorScheme.background
    if (scroll.canScrollForward) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(28.dp)
        .background(Brush.verticalGradient(listOf(page.copy(alpha = 0f), page))))
}

/** Width over height of the large face: close to a face crop's own shape. */
private const val HERO_ASPECT = 0.78f

/** One side of the question: its faces, who, how many, and what can be said about it. */
@Composable
private fun SamePersonSide(
    title: String,
    count: String,
    samples: List<NativeFaceObservationId>,
    faces: Int,
    openDescription: String,
    onOpen: ((NativeFaceObservationId?) -> Unit)?,
    hero: DpSize,
    strip: Boolean,
    wide: Boolean,
    face: @Composable (NativeFaceObservationId) -> Unit,
    tag: String,
    nameTag: String,
    markTag: String,
    nameLabel: String,
    nameDescription: String,
    nameEnabled: Boolean,
    onName: (() -> Unit)?,
    marked: Boolean,
    markDescription: String,
    markEnabled: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val words: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth()) {
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
                Text(count, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (onName != null) ReviewLink(nameLabel, onName,
                Modifier.testTag(nameTag).semantics { contentDescription = nameDescription },
                nameEnabled)
            Box(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(marked, enabled = markEnabled, role = Role.Checkbox) { onToggle() }
                    .semantics { contentDescription = markDescription }
                    .testTag(markTag),
                contentAlignment = Alignment.CenterStart
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Beside the first line, also when large text wraps the label.
                    val style = MaterialTheme.typography.labelLarge
                    val halfLine = with(LocalDensity.current) { (style.lineHeight.toPx() / 2).roundToInt() }
                    ReviewChoiceMark(marked, Modifier.alignBy { it.measuredHeight / 2 })
                    Text("Not one person", Modifier.alignBy { halfLine }, style = style)
                }
            }
        }
    }
    // Its own TalkBack group: all of one side is read before the other.
    val group = modifier.testTag(tag).semantics { isTraversalGroup = true }
    if (wide) Row(group, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SamePersonFaces(samples, faces, openDescription, onOpen, "$tag-more", hero, strip, wide, face)
        words()
    } else Column(group, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SamePersonFaces(samples, faces, openDescription, onOpen, "$tag-more", hero, strip, wide, face)
        words()
    }
}

/** One large face, the group's other samples in a strip along it. #170: a tap on any opens all of them. */
@Composable
private fun SamePersonFaces(
    samples: List<NativeFaceObservationId>,
    faces: Int,
    openDescription: String,
    onOpen: ((NativeFaceObservationId?) -> Unit)?,
    moreTag: String,
    hero: DpSize,
    strip: Boolean,
    wide: Boolean,
    face: @Composable (NativeFaceObservationId) -> Unit
) {
    val gap = 4.dp
    val slot = ((if (wide) hero.height else hero.width) - gap * 2) / 3
    // The last place in the strip says how many more there are.
    val more = if (onOpen != null && faces > samples.size && samples.size > 2) faces - samples.size + 1 else 0
    val rest = samples.drop(1).dropLast(if (more > 0) 1 else 0)
    fun open(face: NativeFaceObservationId) = if (onOpen == null) Modifier
        else Modifier.clickable(onClickLabel = "Show $openDescription") { onOpen(face) }
    // Keyed by face, so a slot never shows the previous question's crop.
    val large: @Composable () -> Unit = {
        samples.firstOrNull()?.let { first ->
            // A lone face beside a group with a strip takes that room too, so both sides end level.
            val spare = if (strip && rest.isEmpty()) gap + slot else 0.dp
            key(first) {
                ReviewFaceTile((if (wide) Modifier.size(hero.width + spare, hero.height)
                    else Modifier.size(hero.width, hero.height + spare)).then(open(first))) { face(first) }
            }
        }
    }
    val small: @Composable () -> Unit = {
        for (sample in rest) key(sample) { ReviewFaceTile(Modifier.size(slot).then(open(sample))) { face(sample) } }
        if (more > 0) SamePersonMoreTile(more, "Show $openDescription", { onOpen?.invoke(null) },
            Modifier.size(slot).testTag(moreTag))
    }
    if (wide) Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
        large()
        if (rest.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(gap)) { small() }
    } else Column(verticalArrangement = Arrangement.spacedBy(gap)) {
        large()
        if (rest.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(gap)) { small() }
    }
}
