package nl.atlas.gallery

import android.content.Context
import android.util.Log
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import nl.atlas.gallery.featuredesign.LocalAtlasResultClearance
import nl.atlas.gallery.featuredesign.rememberAtlasResultClearance
import nl.atlas.gallery.featuredesign.reportsResultCards
import androidx.compose.runtime.CompositionLocalProvider
import nl.atlas.gallery.featureorganization.SelectionResultAction
import nl.atlas.gallery.featureorganization.SelectionResultDuration
import nl.atlas.gallery.featureorganization.SelectionResultMessages
import nl.atlas.gallery.featureorganization.SelectionResultSnackbarHost
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurealbums.HiddenPlace
import nl.atlas.gallery.featurepeopleui.BirthDateDraft
import nl.atlas.gallery.featurepeopleui.BirthDateSheet
import nl.atlas.gallery.featurepeopleui.NativePersonAlbum
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewCommand
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.PersonNaming
import nl.atlas.gallery.featurepeopleui.PersonPageTarget
import nl.atlas.gallery.featurepeopleui.ReviewReferenceKey
import nl.atlas.gallery.featurepeopleui.SamePersonQuestion
import nl.atlas.gallery.featurepeopleui.mergeAction
import nl.atlas.gallery.featurepeopleui.mergeCandidates
import nl.atlas.gallery.featurepeopleui.mergeTarget
import nl.atlas.gallery.featurepeopleui.namingAction
import nl.atlas.gallery.featurepeopleui.needsSplittingLists
import nl.atlas.gallery.featurepeopleui.nameSuggestions
import nl.atlas.gallery.featurepeopleui.peopleAlbumsForGrant
import nl.atlas.gallery.featurepeopleui.personNaming
import nl.atlas.gallery.featurepeopleui.personPageCount
import nl.atlas.gallery.featurepeopleui.personPageFacts
import nl.atlas.gallery.featurepeopleui.removeAction
import nl.atlas.gallery.featurepeopleui.samePersonAnswer
import nl.atlas.gallery.featurepeopleui.samePersonQuestion
import nl.atlas.gallery.featurepeopleui.targetAfter
import nl.atlas.gallery.featurepeople.groups.PersonGroupState
import nl.atlas.gallery.featurepeople.groups.PersonGroups
import nl.atlas.gallery.featurepeople.groups.PersonGroupsEdit
import nl.atlas.gallery.featurepeople.groups.PersonGroupsRead
import nl.atlas.gallery.featurepeopleui.PersonGroupsDraft
import nl.atlas.gallery.featurepeopleui.PersonGroupsSheet
import nl.atlas.gallery.featurepeopleui.SuggestedAssociation
import nl.atlas.gallery.featurepeopleui.personGroupsLine
import nl.atlas.gallery.featurepeopleui.suggestionReason
import nl.atlas.gallery.featuresearch.AtlasSearch
import nl.atlas.gallery.featuresearch.SearchHistoryScope
import nl.atlas.gallery.featuresearch.AtlasSearchScope
import nl.atlas.gallery.featuresearch.ScopedMediaSearchSnapshot
import nl.atlas.gallery.featuresearch.ScopedSearchState
import nl.atlas.gallery.featuresearch.currentScopedMediaSearchOrNull
import nl.atlas.gallery.featuresearch.scopedMediaMatches
import nl.atlas.gallery.featuresearch.ScopedFacetPanel
import nl.atlas.gallery.featurecollections.LivingRulePerson
import nl.atlas.gallery.featuresearch.describedSearch
import nl.atlas.gallery.featuresearch.hasScopedChips
import nl.atlas.gallery.featuresearch.rememberScopedFacetSuggestions
import nl.atlas.gallery.featuresearch.scene.Panel
import nl.atlas.gallery.featuresearch.scene.SceneSearchHost
import nl.atlas.gallery.featuresearch.scene.SceneSearchState
import nl.atlas.gallery.featuresearch.scene.SceneTile
import nl.atlas.gallery.featuresearch.scene.mergeSceneResults
import nl.atlas.gallery.featuresearch.scene.rememberSceneSearchHost
import nl.atlas.gallery.featuresearch.withSuggestion
import nl.atlas.gallery.featuresearch.PageFilter
import nl.atlas.gallery.featuresearch.PeopleStrip
import nl.atlas.gallery.featuresearch.narrowedBy
import nl.atlas.gallery.featuresearch.SearchMediaKind
import nl.atlas.gallery.featurestories.YearsRow
import nl.atlas.gallery.featurestories.YearsStory
import java.time.LocalDate

/**
 * An opened person page: a named person or an unknown group (#551), and the
 * name shown when it was opened.
 */
internal data class NativePersonAlbumRequest(
    val target: PersonPageTarget,
    val name: String,
    /**
     * #584: one opening of the page. A new opening (from People, Hidden or the
     * viewer's People row) starts at the grid; a first name or a merge
     * retargets the same opening ([retargeted]) and keeps its zoom stop, as
     * Samsung Gallery keeps the view when you rename or merge on the page.
     */
    val opening: Long = nextPersonPageOpening()
) {
    constructor(person: PersonKey, name: String) : this(PersonPageTarget.Named(person), name)

    /** The same opening, following the surviving person. */
    fun retargeted(target: PersonPageTarget, name: String) =
        copy(target = target, name = name)

    /** The named person, or null for an unknown group. */
    val person: PersonKey? get() = (target as? PersonPageTarget.Named)?.person

    /**
     * YEARS-1 (#586): the open birth date sheet. It lives as long as this opening of the page, so
     * turning the phone keeps what was typed; like the page itself it is never in saved state.
     */
    var birthDate by mutableStateOf<BirthDateDraft?>(null)

    /** #1756: the open role and association sheet, kept as long as [birthDate] is. */
    var groups by mutableStateOf<PersonGroupsDraft?>(null)

    /**
     * ONE-14A (#1898): the open step (the name, the merge question) and the name as typed so far,
     * kept as long as [birthDate] is. What a step says about other people is read again each time.
     */
    var step by mutableStateOf<PersonPageDialog?>(null)
    var naming by mutableStateOf<PersonNameDraft?>(null)
}

private val personPageOpenings = java.util.concurrent.atomic.AtomicLong()
private val personPageProcess = java.util.UUID.randomUUID().toString()
private fun nextPersonPageOpening(): Long = personPageOpenings.incrementAndGet()

/**
 * SELECT-P1 (#1747): the app hosts the person page's photo selection. The page
 * then uses the SAME selection as Photos (MainActivity's batch selection, its
 * top bar, its bottom pill and every batch action) instead of its own
 * one-action Remove mode. The page reports the exact list it shows, so the
 * shared selection binds to that list by reference, and offers "Remove from
 * this person" for the app's bar to add as one extra action.
 */
internal class PersonPageHostedSelection(
    /** The shared selection's keys on this page, or null when not selecting. */
    val selectedUris: Set<String>?,
    /** Null ends selection; an empty set opens it with nothing chosen ("Select items"). */
    val onSelectionChange: (Set<String>?) -> Unit,
    /** The exact list the page shows (null while it is resolving or once the page leaves). */
    val onShownMedia: (List<MediaRecord>?) -> Unit,
    /** The page's "Remove from this person" for the shared bar (null once the page leaves). */
    val onRemover: (PersonPageRemover?) -> Unit
)

/**
 * The rotation snapshot's scope for a person-page selection. It takes the
 * album-path slot, so a Photos or album selection can never be restored onto
 * a person page (or another opening of one), nor the other way round.
 */
internal fun personSelectionScopePath(opening: Long): String = "atlas-person-page:$opening"

/** "Remove from this person" for a set of selected photo keys, built from one People snapshot. */
internal class PersonPageRemover(
    /** False when nothing or every photo of the person is chosen (see [removeAction]). */
    val canRemove: (Set<String>) -> Boolean,
    /** Commits from the live snapshot at tap time; [onDone] runs only after it committed. */
    val remove: (Set<String>, onDone: () -> Unit) -> Unit
)

/** A bounded pending person selection owned by an Activity-retained ViewModel.
 * The opening key prevents an abandoned page selection from entering another page.
 * The ViewModel is not a SavedStateHandle: process death drops this tuple.
 */
internal data class PersonSelectionRotationSnapshot(val opening: Long, val encoded: List<String>) {
    fun forOpening(currentOpening: Long): List<String> =
        encoded.takeIf { opening == currentOpening }.orEmpty()
}

/** A changed permission, People generation or person identity hides controls now,
 * rather than waiting for the coroutine that discards stale selection state. */
internal fun validatedPersonSelection(
    selected: Set<String>?,
    activeFence: List<String>?,
    currentFence: List<String>?
): Set<String>? = selected?.takeIf { currentFence != null && activeFence == currentFence }

/** Re-admit only visible person-scope keys after the matching identity was validated. */
internal fun eligiblePersonSelection(requested: Set<String>, visible: Set<String>): Set<String>? =
    requested.intersect(visible).takeIf { it.isNotEmpty() }

/**
 * Never keep a previous smaller snapshot when the live selection is too large
 * to encode, malformed, or fenced to another person/grant. In particular a
 * select-all of 501+ keys must not restore the earlier 2-3 keys on rotation.
 */
internal fun encodePersonSelectionForRotation(
    live: Set<String>,
    selectionFence: List<String>?,
    activeSelectionFence: List<String>?
): List<String> = if (live.isNotEmpty() && live.size <= 500 &&
    live.none { it.isBlank() } && selectionFence != null &&
    activeSelectionFence == selectionFence) {
    selectionFence + live.sorted()
} else emptyList()

/**
 * Choose only a currently listed member for a named-person portrait. Both
 * Hidden list and the person header consume this same deterministic fallback.
 */
internal fun personPagePortraitFace(
    faces: List<NativeFaceObservationId>?,
    manualUid: String?,
    currentUid: String?,
    homeCover: NativeFaceObservationId?
): NativeFaceObservationId? =
    manualUid?.let { uid -> faces?.firstOrNull { it.localHex == uid } }
        ?: currentUid?.let { uid -> faces?.firstOrNull { it.localHex == uid } }
        ?: homeCover?.takeIf { faces == null || it in faces }
        ?: faces?.firstOrNull()

/**
 * The person page (#434 album, #551 Samsung page and actions): the photos and
 * videos holding the person's faces, resolved through the live grant on IO
 * and narrowed on Default, newest first. Every action is computed from the
 * host's live review snapshot at tap time and committed through
 * [PeopleDiscoveryHost.review] (FaceIndexStore's one review transaction); a
 * stale snapshot sends nothing. After a merge or a first name the page
 * follows the surviving person through [onRetarget]. It closes itself
 * ([onBack]) once the person is gone or the opt-in is revoked (#438).
 */
@Composable
internal fun NativePersonAlbumRoute(
    host: PeopleDiscoveryHost,
    galleryGrant: String?,
    request: NativePersonAlbumRequest,
    people: PeopleHomeSummary?,
    sorted: List<MediaRecord>,
    gridState: LazyGridState,
    catalogueEpoch: Long,
    // App supplies the retained ViewModel holder; standalone Compose test routes
    // use an ephemeral composition-local holder rather than Android saved state.
    selectionRotationState: androidx.compose.runtime.MutableState<PersonSelectionRotationSnapshot?> =
        remember { mutableStateOf(null) },
    onBack: () -> Unit,
    onOpen: (List<MediaRecord>, MediaRecord) -> Unit,
    facetPeople: List<PersonEntry> = emptyList(),
    /** ORG-LIVE slice 3 (#1788): opens Save as living album with this sheet value. */
    onSaveAsLivingAlbum: ((String) -> Unit)? = null,
    onSearchWholeLibrary: (() -> Unit)? = null,
    onRetarget: (NativePersonAlbumRequest) -> Unit = {},
    /** SELECT-P1 (#1747): set by the app; null keeps the page's own Remove-only selection. */
    hostedSelection: PersonPageHostedSelection? = null,
    /**
     * PERSON-FEEDBACK (#1649): the app's one message line (its Scaffold slot,
     * above the bottom bar), so "Ada is hidden" stays up on People after the
     * page closes. Null: the page draws the same line itself.
     */
    messages: SelectionResultMessages? = null,
    /**
     * KEEP-1 (#2181): the host closes this page itself when the photo grant changes,
     * so a library change on the same grant keeps the page's photos, scroll and search
     * text while the new ones are read. Photos that left [sorted] go once the others are laid out (#2729).
     */
    keepWhileRefreshing: Boolean = false,
    /** The grid's own identity; stable across library changes when the page is kept. */
    gridEpoch: Long = catalogueEpoch,
    /** The person is gone (or People is off); by default the page goes Back. */
    onGone: () -> Unit = onBack,
    /** VIEW-R1 (review on #1840): the viewer closed on a photo opened from this album. */
    returnTarget: NativePersonViewerReturn? = null,
    onReturnApplied: (NativePersonViewerReturn) -> Unit = {},
    /** #2266: this opening's words and chips. The app keeps them ([RotationRoutes.personSearch]). */
    search: ScopedSearchState = remember(request.opening) { ScopedSearchState() },
    /** YEARS-1 (#586): this person's Story, or null without one; opening it leaves this page under it. */
    years: YearsStory? = null,
    onOpenYears: (PersonKey) -> Unit = {},
    /** FIND-1A (#2098): the scene search behind the Search key; called from the first one on. */
    sceneSearch: @Composable () -> SceneSearchHost = { rememberPageSceneSearch(host, galleryGrant, search) }
) {
    val version by host.changes.collectAsState()
    val close by rememberUpdatedState(onGone)
    val retarget by rememberUpdatedState(onRetarget)
    // The host's live snapshot is updated inside review(), before the
    // published People state catches up; read it first so the page never
    // closes on its own rename or merge. People home (#532) is only a
    // summary, so a cold cache loads the full review snapshot on IO.
    val state = rememberReviewState(host, version, people)
    val epoch = state?.permissionEpoch
    val facts = remember(state, request) { personPageFacts(state, request.target) }
    // #1649: Undo of a first name removes the named person this page shows;
    // the page then returns to the unnamed group instead of closing.
    var undoingName by remember(request.opening) { mutableStateOf(false) }
    // #2247: naming, merging or a Same person answer ends the target this page shows a moment
    // before the page follows its new one. Until the edit has reported back, a missing
    // target is this page's own change, not a person who left.
    var ownEdits by remember(request.opening) { mutableIntStateOf(0) }
    // #2577: the page can be drawn once more with the old request after that report, because the
    // host that holds the request hears of it a frame later. The target this page itself left is
    // not a person who left either.
    var left by remember(request.opening) { mutableStateOf<PersonPageTarget?>(null) }
    val current by rememberUpdatedState(request)
    fun follow(next: NativePersonAlbumRequest) {
        left = current.target.takeIf { it != next.target }
        retarget(next)
    }
    val gone = !host.discoveryOptedIn() || (state != null && facts == null && !undoingName &&
        ownEdits == 0 && request.target != left)
    LaunchedEffect(gone, galleryGrant, request) {
        if (!gone) return@LaunchedEffect
        // A People catalogue that is still following the library says nothing about the
        // person, so the page closes on what the live catalogue says now (#2193).
        while (host.discoveryOptedIn()) {
            val seen = host.changes.value
            val live = host.publishedAvatarEpoch(galleryGrant)
                ?.let { withContext(Dispatchers.IO) { host.reviewState(it) } }
            if (live != null && personPageFacts(live, request.target) == null) break
            host.changes.first { it != seen }
        }
        close()
    }

    val faces = facts?.faces
    // VIEW-R1: which published catalogue [resolved] was selected from, so a
    // viewer return waits for this publication's projection, not the last one.
    var resolvedFrom by remember { mutableStateOf<List<MediaRecord>?>(null) }
    val resolved by produceState<PersonPageMedia?>(null, CatalogSourceKey(sorted),
        galleryGrant, request, ReviewReferenceKey(state)) {
        val before = value.takeIf { keepWhileRefreshing && galleryGrant != null }?.let { page ->
            withContext(Dispatchers.Default) {
                val worker = currentCoroutineContext()
                page.stillIn(sorted) { worker.ensureActive() }
            }
        }
        if (before != null) value = before
        if (faces == null) return@produceState
        val source = sorted
        val found = host.readWhenPeopleFollows(keepWaiting = keepWhileRefreshing && galleryGrant != null) {
            host.personPageFaces(galleryGrant, faces)
        }
        value = if (found == null) PersonPageMedia(emptyList(), emptyMap())
        else withContext(Dispatchers.Default) {
            val worker = currentCoroutineContext()
            PersonPageMedia(selectPersonPageMedia(source, found.keys) { worker.ensureActive() }
                .sameOr(before?.items), found)
        }
        resolvedFrom = source
    }
    // PERF (#119): a named person's photos straight from the per-person index
    // (one indexed read, each photo resolved through the live grant, no
    // People snapshot), shown until the full page above is ready. The full
    // snapshot can take long to load on a large library or while a scan is
    // publishing; selection actions still wait for it.
    val quickPerson = request.person
    val quick by produceState<List<MediaRecord>?>(null, CatalogSourceKey(sorted),
        galleryGrant, request) {
        val before = value.takeIf { keepWhileRefreshing && galleryGrant != null }?.let {
            withContext(Dispatchers.Default) {
                val worker = currentCoroutineContext()
                stillInLibrary(it, sorted) { worker.ensureActive() }
            }
        }
        value = before
        if (quickPerson == null) return@produceState
        val uris = host.readWhenPeopleFollows(keepWaiting = keepWhileRefreshing && galleryGrant != null) {
            host.personAlbumUris(galleryGrant, quickPerson)
        } ?: return@produceState
        value = withContext(Dispatchers.Default) {
            val worker = currentCoroutineContext()
            selectPersonPageMedia(sorted, uris) { worker.ensureActive() }.sameOr(before)
        }
    }
    // The portrait People shows for this person, known before the snapshot loads.
    val summaryCover = quickPerson?.let { people?.people?.get(it)?.coverFaceUid }
        ?.let { uid -> runCatching { NativeFaceObservationId(uid) }.getOrNull() }
    val cropEpoch = epoch ?: people?.permissionEpoch
    /** ONE-14A (#1898): the next step, or the end of it; what was typed goes with the end. */
    fun step(next: PersonPageDialog?) {
        if (next == null) request.naming = null
        else if (next == PersonPageDialog.EditName && request.naming == null)
            request.naming = PersonNameDraft(facts?.name ?: request.name.takeIf { request.person != null }.orEmpty())
        request.step = next
    }
    // Save only a bounded tuple. A restored snapshot is never actionable
    // until the current grant, People scope and source have been validated.
    // Configuration changes keep the pending keys in the ViewModel; process
    // death must not deserialize a stale person selection from a Bundle.
    var pendingSelection by remember(request.opening, selectionRotationState) {
        mutableStateOf(selectionRotationState.value?.forOpening(request.opening).orEmpty())
    }
    var selected by remember(request) { mutableStateOf<Set<String>?>(null) }
    // ONE-14A: the Cover photo page stays open when the phone turns. Saved with this opening and
    // this process: Android also hands saved state to a restarted app, where no person page is open.
    var coverPageOf by rememberSaveable { mutableStateOf<String?>(null) }
    // And with this photo access: [galleryGrant] itself moves with every new photo.
    val access = remember(host, version, galleryGrant) { host.photoAccess(galleryGrant) }
    val coverPageHere = "$personPageProcess:${request.opening}:$access"
    LaunchedEffect(coverPageHere) { if (access != null && coverPageOf != coverPageHere) coverPageOf = null }
    val chosenCover = key(request.target, access) {
        produceState<String?>(null, galleryGrant, version, epoch) {
            // People cannot say while it still follows a newer library: what it said stays.
            if (host.publishedAvatarEpoch(galleryGrant) == null && host.retainsPeopleDisplay()) return@produceState
            value = request.person?.let { person ->
                withContext(Dispatchers.IO) { host.currentPersonCover(galleryGrant, person) }
            }
        }.value
    }
    // People home intentionally excludes hidden people. Resolve their current
    // default from the store, with the same grant/model/member fences as home.
    val displayCover by produceState<String?>(null, galleryGrant, request.target, version, epoch) {
        value = null
        value = request.person?.let { person ->
            withContext(Dispatchers.IO) { host.currentPersonDisplayCover(galleryGrant, person) }
        }
    }
    val userEdits = LocalUserEdits.current
    val editFeedback = (androidx.compose.ui.platform.LocalContext.current.applicationContext as? AtlasApplication)?.editFeedback
    val localMessages = remember { SelectionResultMessages() }
    val feedback = messages ?: localMessages
    // The line outlives the page (Hide closes it), so Undo must too.
    val pageActive = remember { java.util.concurrent.atomic.AtomicBoolean(true) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { pageActive.set(false) } }

    /** #1649: one line per outcome; Undo only for the exact durable write. */
    fun post(line: PersonPageFeedback?, onUndo: (PersonPageUndoPlan) -> Unit) {
        when (line) {
            null -> Unit
            is PersonPageFeedback.Refused -> {
                // The full reason stays in the log; the line says it plainly.
                Log.w(PERSON_FEEDBACK_LOG, "refused ${line.code}: ${line.detail}", line.error)
                feedback.show(line.text, SelectionResultDuration.LONG)
            }
            is PersonPageFeedback.Done -> {
                val plan = line.undo
                feedback.show(line.text, SelectionResultDuration.LONG,
                    action = plan?.let {
                        SelectionResultAction("Undo", "atlas-person-undo") { onUndo(it) }
                    })
            }
        }
    }
    fun undo(plan: PersonPageUndoPlan) {
        val back = plan.returnTo?.takeIf { pageActive.get() }
        if (back != null) undoingName = true
        personFeedbackScope.launch {
            val outcome = withContext(Dispatchers.IO) { host.undoReview(plan.token) }
            if (back != null && outcome is PeopleReviewOutcome.Accepted && pageActive.get()) {
                follow(back)
            }
            undoingName = false
            post(personUndoFeedback(outcome, plan)) {}
        }
    }
    fun show(line: PersonPageFeedback?) = post(line, ::undo)
    /**
     * Build the action from the live snapshot now; commit it on IO. [after]
     * runs only once the store accepted it; a refusal leaves the page (and
     * its selection) as it was and says why on the message line.
     */
    fun commit(build: (PeopleClusterReviewState) -> PeopleReviewAction?,
               describe: (PeopleReviewAction) -> PersonPageChange? = { null },
               returnTo: NativePersonAlbumRequest? = null,
               after: (PeopleReviewAction) -> Unit = {}) {
        val live = epoch?.let { host.liveReview(it) }
        if (live == null) {
            show(personPageFeedback(PeopleReviewOutcome.Refused("NOT_LOADED",
                "No live People review snapshot for epoch $epoch"), null))
            return
        }
        val action = build(live)
        if (action == null) {
            show(personPageFeedback(PeopleReviewOutcome.Refused("NO_ACTION",
                "Page action has no review action at ${live.sourceGeneration} for ${request.target}"),
                null))
            return
        }
        val change = describe(action)
        // The write is process-owned (it finishes after Back); route callbacks (retarget,
        // reopen) only run while the page opening that started the edit is still active.
        ownEdits++
        userEdits.submit("People review", {
            host.reviewWithResult(PeopleClusterReviewCommand(live, action))
        }, completed = { outcome ->
            // In one turn: the page moves to its new target and may close again.
            if (outcome is PeopleReviewOutcome.Accepted && pageActive.get()) after(action)
            ownEdits--
            show(personPageFeedback(outcome, change, returnTo))
        }, failed = { ownEdits-- })
    }
    /**
     * YEARS-1 (#586): Ignore, or no longer, by [set]: a person, or (#2343) a group without a name. It
     * stands beside the review facts, so it has its own Undo, which still works after the page closed
     * and after a new photo arrived.
     */
    fun ignore(on: Boolean, change: PersonPageChange, set: (Boolean) -> PeopleReviewOutcome.Refused?) {
        fun done(text: String, undo: (() -> Unit)?) = feedback.show(text, SelectionResultDuration.LONG,
            action = undo?.let { SelectionResultAction("Undo", "atlas-person-undo", it) })
        fun refused(why: PeopleReviewOutcome.Refused) {
            Log.w(PERSON_FEEDBACK_LOG, "refused ${why.code}: ${why.detail}", why.error)
            done(personRefusalText(why.code), null)
        }
        userEdits.submit("Ignore person", { set(on) }, completed = { why ->
            if (why != null) refused(why) else {
                if (on && pageActive.get()) close()
                done(change.done) {
                    personFeedbackScope.launch {
                        val undo = withContext(Dispatchers.IO) { set(!on) }
                        if (undo != null) refused(undo) else done(change.undone, null)
                    }
                }
            }
        })
    }
    // #1756: who this person is to the owner.
    val groupsRead by host.personGroups.state.collectAsState()
    LaunchedEffect(host) { withContext(Dispatchers.IO) { host.personGroups.load() } }
    val knownGroups = (groupsRead as? PersonGroupsRead.Ready)?.groups
    val ownGroups = request.person?.let { knownGroups?.members?.get(it.value) } ?: PersonGroups()
    var declined by remember(request) { mutableStateOf(emptySet<String>()) }
    // PEOPLE-GROUPS-2 (#2548): what else may fit, by whom they are photographed with. Read again when People or the words change.
    val offers by produceState(emptyList<SuggestedAssociation>(), request, knownGroups, state?.sourceGeneration, galleryGrant) {
        val person = request.person
        val names = state?.names
        value = if (person == null || names == null || knownGroups == null) emptyList()
        else withContext(Dispatchers.IO) { host.associationSuggestions(galleryGrant, person) }.mapNotNull { offer ->
            // The days are those of everybody in the reason. Somebody who just left it: the next read comes with that change.
            offer.with.map(::PersonKey).filter { it !in state.hidden && it !in state.ignored }.mapNotNull(names::get).takeIf { it.size == offer.with.size }
                ?.let { SuggestedAssociation(offer.label, suggestionReason(it, offer.days, offer.ofDays)) }
        }
    }
    val suggested = offers.filter { it.label !in declined }
    LaunchedEffect(request.groups, suggested) { request.groups?.suggested = suggested }
    fun saveGroups(person: PersonKey, draft: PersonGroupsDraft, chosen: PersonGroups) {
        fun refused(code: String) {
            if (request.groups === draft) draft.problem = personRefusalText(code)
            else feedback.show(personRefusalText(code), SelectionResultDuration.LONG)
        }
        userEdits.submit("Role and association", { host.setPersonGroups(person, draft.opened, chosen) }, completed = { outcome ->
            when (outcome) {
                is PersonGroupsEdit.Refused -> refused(outcome.code)
                is PersonGroupsEdit.Saved -> {
                    if (request.groups === draft) request.groups = null
                    // Undo works after the page closed too, like that of Ignore.
                    outcome.change?.let { change ->
                        feedback.show("Role and association saved", SelectionResultDuration.LONG,
                            action = SelectionResultAction("Undo", "atlas-person-undo") {
                                personFeedbackScope.launch {
                                    val undone = withContext(Dispatchers.IO) { host.undoPersonGroups(change) }
                                    feedback.show(if (undone is PersonGroupsEdit.Refused) personRefusalText(undone.code)
                                        else "Role and association are as they were", SelectionResultDuration.LONG)
                                }
                            })
                    }
                }
            }
        }, failed = { refused(PersonGroupsEdit.NOT_SAVED) })
    }
    /** Writes [naming], a new name for this page's person, and follows them. */
    fun giveName(naming: PeopleReviewAction, typed: String) {
        step(null)
        val before = facts
        commit({ naming },
            describe = { personPageChange(before, it) },
            // Undo of a first name returns to the unnamed group.
            returnTo = request.takeIf { naming is PeopleReviewAction.NameCluster }) { action ->
            follow(request.retargeted(targetAfter(request.target, action), typed.trim()))
        }
    }
    fun mergeInto(into: NativePersonAlbum) {
        step(null)
        val before = facts
        commit({ mergeAction(request.target, into.person) },
            describe = { personPageChange(before, it, into.name) }) { action ->
            follow(request.retargeted(targetAfter(request.target, action), into.name))
        }
    }

    // #580: the open "Same person?" question, found off the main thread from
    // the same snapshot the page shows; gone as soon as it is answered.
    val question by produceState<SamePersonQuestion?>(null, request, ReviewReferenceKey(state)) {
        value = null
        value = withContext(Dispatchers.Default) { samePersonQuestion(state, request.target) }
    }
    val media = resolved
    // Search only this grant-resolved person's ordered media, never the full catalogue.
    // Discard worker results from a changed grant, source identity or query.
    // The words themselves stay (#2266): they belong to this opening and the photo access.
    var searchText by search.queryState
    // FIND-COMBO (#1757): album/person chips narrow this person's own photos.
    var searchFacets by search.facetsState
    val facetsActive = searchFacets.hasScopedChips()
    // PEOPLE-FILTER-1 (#2528): the faces tapped on the page and photos or videos narrow it first.
    // Everything below works on what is left; [media] stays whole for the page's own actions.
    val filter = search.filter
    val filtered = rememberFilteredPage(host, galleryGrant, media?.items, search, people, request.opening,
        own = request.person, keepWaiting = keepWhileRefreshing && galleryGrant != null)
    val base = when {
        media == null -> null
        !filter.active -> media.items
        else -> filtered?.takeIf { it.source === media.items && it.filter == filter }?.items
    }
    val searchSnapshot by produceState<ScopedMediaSearchSnapshot?>(
        null, base?.let { CatalogSourceKey(it) }, searchText, searchFacets, facetPeople, galleryGrant, catalogueEpoch
    ) {
        value = null
        val source = base
        if (source != null && (searchText.isNotBlank() || facetsActive) && !galleryGrant.isNullOrBlank()) {
            val worker = currentCoroutineContext()
            val matches = withContext(Dispatchers.Default) {
                scopedMediaMatches(source, source, facetPeople, searchText,
                    facets = searchFacets,
                    cancellationCheckpoint = { worker.ensureActive() })
            }
            value = ScopedMediaSearchSnapshot(source, source, facetPeople,
                galleryGrant, searchText, AtlasSearchScope.THIS_SCREEN, matches, searchFacets)
        }
    }
    val visibleMedia = when {
        media == null -> quick?.takeIf { searchText.isBlank() && !facetsActive && !filter.active }
        base == null -> null
        searchText.isBlank() && !facetsActive -> base
        else -> currentScopedMediaSearchOrNull(searchSnapshot, base, base,
            facetPeople, galleryGrant, searchText, AtlasSearchScope.THIS_SCREEN, searchFacets)
    }
    val facetSuggestions by rememberScopedFacetSuggestions(
        base, facetPeople, searchFacets, searchText)
    // SORT-1P (#1796): the person's photos sort like Pictures. Samsung keeps a
    // sort per album; a person keeps their own, Newest first by default.
    val context = LocalContext.current
    val sortPrefs = remember(context) {
        context.applicationContext.getSharedPreferences(MEDIA_SORT_PREFS, Context.MODE_PRIVATE)
    }
    val sortPrefix = personSortPrefPrefix(request.target)
    var personSort by remember(request.opening) { mutableStateOf(sortPrefs.readMediaSort(sortPrefix)) }
    var sortSeed by rememberSaveable(request.opening) { mutableLongStateOf(12345L) }
    // A first name or a merge retargets the same opening: the chosen sort follows.
    LaunchedEffect(sortPrefix) {
        if (sortPrefs.readMediaSort(sortPrefix) != personSort) sortPrefs.writeMediaSort(sortPrefix, personSort)
    }
    // Null (still reading) is another key than an empty list: every empty answer is the same list.
    val orderedSnapshot by produceState<PersonPageOrdered?>(null,
        visibleMedia?.let { CatalogSourceKey(it) }, personSort, sortSeed) {
        val source = visibleMedia ?: return@produceState
        if (personSort == MediaSort.default) return@produceState
        value = withContext(Dispatchers.Default) {
            val worker = currentCoroutineContext()
            PersonPageOrdered(source, personSort, sortSeed,
                personPageOrder(source, personSort, sortSeed) { worker.ensureActive() })
        }
    }
    val orderedWords = visibleMedia?.let { source ->
        if (personSort == MediaSort.default) source
        else orderedSnapshot?.takeIf {
            it.source === source && it.sort == personSort && it.seed == sortSeed
        }?.items
    }
    // FIND-1A (#2098): the Search key also looks for the described scene, as in the
    // Search tab but only inside this person's photos. Its matches follow the word
    // matches; without any, or once the words change, the list is the words' own.
    // A kept page can show this library before People follows it (#2181). Its index answers
    // only then, so the search waits instead of saying that Visual search is off.
    val peopleFollows = remember(host, version, galleryGrant) { host.publishedAvatarEpoch(galleryGrant) != null }
    val scenes = rememberPageScenes(search, base, orderedWords, facetPeople, galleryGrant.orEmpty(),
        nativePersonUris = emptyMap(), sceneSearch = sceneSearch, waiting = !peopleFollows,
        toTop = { gridState.requestScrollToItem(0) })
    val sceneState = scenes?.state ?: SceneSearchState.Idle
    val awaitsScenes = scenes?.awaited == true
    val orderedMedia = if (awaitsScenes) null else scenes?.items ?: orderedWords
    // KEEP-2 (#2266): a changed library is looked through again. Until that is done the same search and
    // order, on the same photo access, keep what they showed; an emptied page would blink with every new photo.
    val place = listOf(request.opening, search, searchText, searchFacets, personSort, sortSeed, scenes?.sorting)
    val onScreen = rememberLastLoaded(
        listOf(place, if (keepWhileRefreshing) galleryGrant != null else galleryGrant to catalogueEpoch),
        orderedMedia?.let { photos ->
            PersonPageList(photos, if (scenes == null) personSort else scenes.sortOf(personSort), scenes?.order,
                noResultsFor = scenes?.nothingFor.takeIf { photos.isEmpty() }, filter = filter)
        })
    // Once the page has shown its sorted photos, new words or a cleared search only
    // empty the grid while the worker sorts again: the header, and the search bar
    // open in it, stay.
    var laidOut by remember(request.opening) { mutableStateOf(false) }
    androidx.compose.runtime.SideEffect { if (orderedMedia != null) laidOut = true }
    val currentGrant = galleryGrant?.takeIf { it == catalogueEpoch.toString() }
    val personIdentity = request.target.toString()
    // An in-memory selection is no safer than a restored one: it must not
    // remain actionable after the grant, People epoch or person identity moves.
    // Capture the fence when selection begins and clear it on any mismatch.
    var activeSelectionFence by remember(request.opening) {
        mutableStateOf<List<String>?>(null)
    }
    val selectionFence = if (currentGrant != null && epoch != null)
        listOf(currentGrant, epoch, personIdentity) else null
    LaunchedEffect(selectionFence, selected) {
        if (selected != null && (selectionFence == null ||
                activeSelectionFence != selectionFence)) {
            selected = null
            pendingSelection = emptyList()
            activeSelectionFence = null
        }
    }
    androidx.compose.runtime.SideEffect {
        val live = selected
        val encoded = if (live != null) {
            encodePersonSelectionForRotation(live, selectionFence, activeSelectionFence)
        } else pendingSelection
        // An over-limit or invalid live selection invalidates the old snapshot,
        // rather than restoring a stale subset after Activity recreation.
        if (pendingSelection != encoded) pendingSelection = encoded
        val snapshot = PersonSelectionRotationSnapshot(request.opening, encoded)
        if (selectionRotationState.value != snapshot) selectionRotationState.value = snapshot
    }
    LaunchedEffect(request.opening, currentGrant, epoch, personIdentity,
        CatalogSourceKey(visibleMedia ?: emptyList<MediaRecord>()), pendingSelection) {
        if (selected != null) return@LaunchedEffect
        val saved = pendingSelection
        if (saved.isEmpty()) return@LaunchedEffect
        val visible = visibleMedia ?: return@LaunchedEffect
        if (state == null || facts == null || currentGrant == null ||
            saved.size < 3 || saved.size > 503 || saved[0] != currentGrant ||
            saved[1] != epoch || saved[2] != personIdentity ||
            saved.drop(3).any { it.isBlank() }) {
            pendingSelection = emptyList()
            return@LaunchedEffect
        }
        val keys = saved.drop(3).toSet()
        if (keys.size != saved.size - 3) {
            pendingSelection = emptyList()
            return@LaunchedEffect
        }
        val matching = withContext(Dispatchers.Default) {
            val worker = currentCoroutineContext()
            visible.mapIndexedNotNull { index, record ->
                if ((index and 511) == 0) worker.ensureActive()
                record.uri.takeIf { it in keys }
            }.toSet()
        }
        if (pendingSelection == saved && selected == null) {
            pendingSelection = emptyList()
            val eligible = eligiblePersonSelection(keys, matching)
            if (eligible != null) {
                activeSelectionFence = selectionFence
                selected = eligible
            }
        }
    }
    val actionableSelected = validatedPersonSelection(selected,
        activeSelectionFence, selectionFence)
    // SELECT-P1 (#1747): report the shown list and the Remove action to the
    // app's shared selection. Both are stable references between changes, so
    // reporting them does not recompose the app on every frame. The shown list
    // is the sorted one (SORT-1P #1796), so All and the viewer match the grid;
    // the sort control is hidden while selecting.
    val hosted = hostedSelection
    val remover = remember(facts, media, epoch, request.target) {
        val current = facts
        val resolvedMedia = media
        if (current == null || resolvedMedia == null) null
        else PersonPageRemover(
            canRemove = { chosen -> removeAction(current, resolvedMedia.facesByUri, chosen) != null },
            remove = { chosen, onDone ->
                commit({ live ->
                    personPageFacts(live, request.target)?.let {
                        removeAction(it, resolvedMedia.facesByUri, chosen)
                    }
                }, describe = {
                    removedChange(current, resolvedMedia.facesByUri, resolvedMedia.items, chosen)
                }) { onDone() }
            }
        )
    }
    if (hosted != null) {
        val report by rememberUpdatedState(hosted)
        androidx.compose.runtime.SideEffect {
            report.onShownMedia(orderedMedia)
            report.onRemover(remover)
        }
        androidx.compose.runtime.DisposableEffect(Unit) {
            onDispose {
                report.onShownMedia(null)
                report.onRemover(null)
            }
        }
    }
    // #2690: the photos of before stay on screen while the next list is being sorted. What is held on them
    // in that moment is selected as soon as that list is reported, right above.
    var early by remember(request.opening) { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(orderedMedia == null, early) {
        val chosen = early ?: return@LaunchedEffect
        val shown = orderedMedia ?: return@LaunchedEffect
        val still = withContext(Dispatchers.Default) {
            shown.mapNotNullTo(HashSet()) { photo -> photo.uri.takeIf { it in chosen } }
        }
        early = null
        if (chosen.isEmpty() || still.isNotEmpty()) hosted?.onSelectionChange?.invoke(still)
    }
    // The app's Settings hold Library status, but open below a Details layer
    // (the page without a way to the Search tab), so that one says where to go.
    val pages = LocalViewModelStoreOwner.current
    val openLibraryStatus = {
        if (pages == null || onSearchWholeLibrary == null) {
            feedback.show("Library status is in Settings. Close this photo to get there.",
                SelectionResultDuration.LONG)
        } else ViewModelProvider(pages)[GalleryViewModel::class.java].editNav { it.copy(settingsOpen = true) }
    }
    val asked = question
    val samePersonCard: (@Composable () -> Unit)? =
        if (asked == null) null
        else ({
            SamePersonCard(asked.otherFaces, { GroupFaceImage(host, epoch, asked.otherCover) }) { same ->
                commit({ samePersonAnswer(request.target, asked, same) }) { done ->
                    // A yes can rename the group (its smallest face): follow it.
                    val next = targetAfter(request.target, done)
                    if (next != request.target) {
                        follow(request.retargeted(next, request.name))
                    }
                }
            }
        })
    val groupAnchor = (request.target as? PersonPageTarget.Unnamed)?.cluster?.anchor
    val coverFace = if (groupAnchor != null) rememberGroupFace(host, cropEpoch, groupAnchor)
        else personPagePortraitFace(faces, chosenCover, displayCover, summaryCover)
    val picture = rememberPersonPicture(host, galleryGrant, cropEpoch, request.opening, coverFace,
        ownCover = chosenCover != null && coverFace?.localHex == chosenCover,
        photos = media?.items ?: quick, expected = quickPerson?.let { people?.people?.get(it)?.photoCount })
    // Back from the large photo leads to the top of the page, not to the same photo far down in the grid.
    var pictureOpened by rememberSaveable(request.opening) { mutableStateOf<String?>(null) }
    val returnsToPicture = returnTarget?.takeIf { it.uri == pictureOpened }
    LaunchedEffect(returnsToPicture) {
        if (returnsToPicture != null) {
            pictureOpened = null
            onReturnApplied(returnsToPicture)
        }
    }
    val portrait: @Composable (NativeFaceObservationId?) -> Unit = { face ->
        PersonFaceImage(host, cropEpoch, face)
    }
    // Reuse the canonical person cover on rename/merge choice cards too.
    // An unnamed group without a canonical summary keeps its stable fallback.
    fun albumPortrait(album: NativePersonAlbum) = people.coverOf(album)
    /** As on People; null for who is not on it (hidden, ignored). */
    fun photosOf(person: PersonKey): String? = people?.people?.get(person)?.takeIf { it.mediaCount > 0 }
        ?.let { personPageCount(it.photoCount, it.videoCount) }
    // A page that shows its own result line keeps its buttons above that line, as the app's pages do.
    val cardRoom = if (messages == null) rememberAtlasResultClearance() else LocalAtlasResultClearance.current
    CompositionLocalProvider(LocalAtlasResultClearance provides cardRoom) { Box(Modifier.fillMaxSize()) {
    PersonPageScreen(
        ui = PersonPageUi(
            name = facts?.name ?: (request.target as? PersonPageTarget.Named)?.let { request.name },
            // Keep the timeline/header composition stable while the worker
            // narrows this person's already-authorized list.
            items = if (media == null || !laidOut && (awaitsScenes || personSort != MediaSort.default)) onScreen?.photos
                else onScreen?.photos.orEmpty(),
            hidden = facts?.hidden == true,
            mayHide = request.target is PersonPageTarget.Named,
            ignored = facts?.ignored == true,
            hasBirthDate = facts?.birthDate != null,
            kind = onScreen?.filter?.kind ?: filter.kind,
            groups = if (request.person == null) "" else if (groupsRead is PersonGroupsRead.Unreadable)
                "Role and association could not be read" else personGroupsLine(ownGroups),
            groupsHint = suggested.firstOrNull()?.takeIf { request.person != null }?.let { "Perhaps ${it.label}?" }.orEmpty()
        ),
        gridState = gridState,
        catalogueEpoch = gridEpoch,
        searching = media != null && onScreen == null,
        narrowed = searchText.isNotBlank() || facetsActive,
        view = PersonPageView(filter.kind, offersKind = filtered?.mixed == true || filter.kind != SearchMediaKind.ALL,
            onKind = {
                // Another list starts at its top, like another order.
                gridState.requestScrollToItem(0)
                search.filter = filter.copy(kind = it)
            }),
        people = if (filtered?.faces.isNullOrEmpty()) null else ({
            // The page stays where it is, so the next face is still under the finger.
            PeopleStrip(filtered?.faces.orEmpty(), filter.people, onToggle = { search.filter = filter.toggled(it) }) { person ->
                PersonFaceImage(host, cropEpoch, stripCover(people, person))
            }
        }),
        place = personPagePlace(place, onScreen?.filter, filter),
        scene = if (scenes == null || sceneState == SceneSearchState.Idle) null else PersonPageScene(
            panel = { scenes.Panel(host, galleryGrant, catalogueEpoch, openLibraryStatus) },
            ranked = onScreen != null && onScreen.sort == null,
            order = onScreen?.order,
            marked = scenes.marked,
            onMark = { scenes.mark(it) },
            noResultsFor = onScreen?.noResultsFor
        ),
        opening = request.opening,
        portrait = { portrait(coverFace) },
        picture = picture,
        onPicture = { photo ->
            // Among the photos in view when it is one of them, else among all of this person.
            (orderedMedia?.takeIf { shown -> shown.any { it.uri == photo.uri } } ?: media?.items ?: quick)?.let {
                pictureOpened = photo.uri
                onOpen(it, photo)
            }
        },
        onBack = onBack,
        onOpen = { record ->
            // The viewer pages through the photos in the order shown; the ones on screen while newer ones are put in it.
            (orderedMedia ?: onScreen?.photos?.takeIf { sorted.any { it.uri == record.uri } })
                ?.takeIf { shown -> shown.any { it.uri == record.uri } }?.let {
                pictureOpened = null
                onOpen(it, record)
            }
        },
        sort = onScreen?.sort ?: personSort,
        onSort = { picked ->
            val chosen = personSortAfter(personSort, picked)
            // #177: another order starts at its top, as in Pictures; the screen does it for the scenes' order.
            if (chosen != personSort) gridState.requestScrollToItem(0)
            personSort = chosen
            sortPrefs.writeMediaSort(sortPrefix, chosen)
        },
        onShuffle = {
            sortSeed++
            gridState.requestScrollToItem(0)
        },
        // VIEW-R1: restore only against the projection of the current publication.
        returnTarget = returnTarget.takeIf { returnsToPicture == null }?.takeIf {
            media != null && resolvedFrom === sorted && orderedMedia != null &&
                // The photo may be one that only its scene found: those are being looked for again.
                (scenes?.answers != true ||
                    sceneState != SceneSearchState.Idle && sceneState !is SceneSearchState.Searching)
        },
        onReturnApplied = onReturnApplied,
        dialog = request.step,
        onDialog = { step(it) },
        nameDialog = {
            request.naming?.let { draft -> PersonNamePage(
                draft = draft,
                face = { portrait(coverFace) },
                suggestions = { typed -> nameSuggestions(state, request.target, typed) },
                portrait = { portrait(albumPortrait(it)) },
                count = { photosOf(it.person) },
                onDismiss = { step(null) },
                onPick = { step(PersonPageDialog.ConfirmMerge(it.person, it.name)) },
                onSave = { typed ->
                    val live = epoch?.let { host.liveReview(it) }
                    when (val naming = personNaming(live, request.target, typed)) {
                        is PersonNaming.OfferMerge ->
                            step(PersonPageDialog.ConfirmMerge(naming.into.person, typed.trim()))
                        is PersonNaming.Apply -> giveName(naming.action, typed)
                        PersonNaming.Invalid -> step(null)
                    }
                }
            ) }
        },
        mergePicker = {
            PersonMergePicker(
                people = mergeCandidates(state, request.target),
                portrait = { portrait(albumPortrait(it)) },
                onDismiss = { step(null) },
                onPick = { step(PersonPageDialog.ConfirmMerge(it.person)) }
            )
        },
        confirmMerge = { question ->
            // The other person as they are now: another name or photo access never leaves an old one here.
            val into = state?.let { mergeTarget(it, request.target, question.into) }
            val typed = question.typed
            val before = if (typed == null) PersonPageDialog.MergePicker else PersonPageDialog.EditName
            val stands = into != null && (typed == null || into.name.equals(typed, ignoreCase = true))
            if (state != null && !stands) LaunchedEffect(question) { step(before) }
            if (into != null && stands) PersonSameNamePage(
                here = PersonSide(facts?.name ?: "Unnamed group", media?.items?.let { shown ->
                    val videos = shown.count { it.isVideo }
                    personPageCount(shown.size - videos, videos)
                }) { portrait(coverFace) },
                named = request.person != null,
                other = PersonSide(into.name, photosOf(into.person)) { portrait(albumPortrait(into)) },
                onBack = { step(before) },
                onMerge = { mergeInto(into) },
                onCancel = { step(null) },
                onKeepBoth = typed?.let { name -> {
                    val live = epoch?.let { host.liveReview(it) }
                    val naming = live?.let { namingAction(it, request.target, name) }
                    if (naming != null) giveName(naming, name) else step(null)
                } }
            )
        },
        onHide = { hide ->
            val person = (request.target as? PersonPageTarget.Named)?.person
            val before = facts
            if (person != null) commit({ PeopleReviewAction.SetPersonHidden(person, hide) },
                describe = { personPageChange(before, it) }) {
                // Samsung returns to People once a person is hidden.
                if (hide) close()
            }
        },
        selectedUris = if (hosted != null) hosted.selectedUris else actionableSelected,
        hostedSelection = hosted != null,
        onSelectionChange = {
            if (hosted != null) {
                early = it.takeIf { orderedMedia == null && hosted.selectedUris == null }
                if (early == null) hosted.onSelectionChange(it)
            } else {
                selected = it
                activeSelectionFence = if (it != null) selectionFence else null
                if (it == null) pendingSelection = emptyList()
            }
        },
        years = years?.let { story -> { YearsRow(story, onOpen = { request.person?.let(onOpenYears) }) } },
        onBirthDate = facts?.takeIf { request.person != null }?.let { now ->
            { request.birthDate = BirthDateDraft(now.birthDate) }
        },
        onGroups = if (request.person == null || groupsRead is PersonGroupsRead.NotYet) null
            else ({ request.groups = PersonGroupsDraft(ownGroups, knownGroups ?: PersonGroupState()) }),
        onIgnore = facts?.let { now -> { on: Boolean ->
            val person = request.person
            val name = if (person == null) "This person" else now.name ?: request.name
            val change = if (on) PersonPageChange.Ignored(name, now.hidden)
                else PersonPageChange.NoLongerIgnored(name, now.hidden)
            if (person != null) ignore(on, change) { host.setPersonIgnored(person, it) }
            else {
                // Undo goes by the faces that changed: some of the group may have been ignored before.
                var faces = now.faces.toSet()
                ignore(on, change) { set ->
                    host.setFacesIgnored(faces, set).also { if (it.refused == null) faces = it.faces }.refused
                }
            }
        } },
        samePerson = samePersonCard,
        onChangePortrait = if (request.person != null && !facts?.faces.isNullOrEmpty())
            ({ coverPageOf = coverPageHere }) else null,
        searchAction = {
            val pageName = facts?.name ?: request.name.takeIf { request.person != null } ?: "This person"
            AtlasSearch(query = searchText, onQueryChange = { searchText = it },
                historyScope = SearchHistoryScope.PERSON,
                // After the Search key the page itself says what the scene search found.
                barNoMatchText = steadyNoMatchText(
                    if (visibleMedia?.isEmpty() == true && sceneState == SceneSearchState.Idle && !awaitsScenes)
                        "No pictures match ${describedSearch(searchText)}" else null,
                    pending = visibleMedia == null, page = search),
                kept = search,
                onScopeChange = { next ->
                    if (next == AtlasSearchScope.LIBRARY) onSearchWholeLibrary?.invoke()
                },
                onClosed = { search.clear() },
                inside = {
                    searchInsidePerson(request.target, facts?.name ?: request.name.takeIf { request.person != null },
                        searchText, searchFacets, personSort, sortSeed, orderedMedia, scenes,
                        filter, filtered?.faces.orEmpty().filter { it.key in filter.people }.map { it.name })
                },
                scopeChip = rememberOverviewScopeChip(pageName, media?.items?.firstOrNull()),
                onSubmitted = {
                    search.submit()
                    // The best matches are at the top of the new list.
                    gridState.requestScrollToItem(0)
                },
                suggestionsTool = {
                    ScopedFacetPanel(searchFacets, facetPeople, facetSuggestions,
                        onFacetsChange = { searchFacets = it },
                        onPick = { searchFacets = searchFacets.withSuggestion(it); searchText = "" },
                        typed = searchText, onTypedChange = { searchText = it },
                        scopeLabel = pageName, preview = SearchPicture,
                        // A named person's page: the person joins the rule, as the page holds only their photos.
                        onSaveAsLivingAlbum = request.person?.let { person ->
                            onSaveAsLivingAlbum?.let { open ->
                                searchFacets.copy(text = searchText).narrowedBy(filter)?.let { shown ->
                                    livingSaveAction(shown, LivingRulePerson(person.value, request.name), open)
                                }
                            }
                        })
                })
        },
        onRemoveSelected = if (hosted != null) null else run {
            val chosen = actionableSelected
            val current = facts
            if (chosen == null || current == null || media == null ||
                removeAction(current, media.facesByUri, chosen) == null) null
            else ({
                commit({ live ->
                    personPageFacts(live, request.target)?.let {
                        removeAction(it, media.facesByUri, chosen)
                    }
                }, describe = { removedChange(current, media.facesByUri, media.items, chosen) }) {
                    selected = null
                    pendingSelection = emptyList()
                }
            })
        }
    )
    if (messages == null) {
        // Standalone page (a Details layer, tests): the same line, above the
        // page's own Remove bar while selecting.
        SelectionResultSnackbarHost(localMessages, Modifier.align(Alignment.BottomCenter)
            .navigationBarsPadding()
            .padding(bottom = if (actionableSelected != null && hosted == null) 64.dp else 0.dp)
            .reportsResultCards(cardRoom))
    }
    } }
    val draft = request.birthDate
    val bornPerson = request.person
    if (draft != null && bornPerson != null) BirthDateSheet(facts?.name ?: request.name, draft, LocalDate.now(),
        onDismiss = { request.birthDate = null },
        onSave = { date ->
            fun settled(why: String?) {
                if (why == null) { if (request.birthDate === draft) request.birthDate = null }
                else if (request.birthDate === draft) draft.problem = why
                else editFeedback?.show(why)
            }
            userEdits.submit("Birth date", { host.setPersonBirthDate(bornPerson, date) },
                completed = { settled(it?.let { why -> personRefusalText(why.code) }) },
                failed = { settled(personRefusalText("COMMIT_EXCEPTION")) })
        })
    val groupsDraft = request.groups
    if (groupsDraft != null && bornPerson != null) PersonGroupsSheet(facts?.name ?: request.name, groupsDraft,
        onDismiss = { request.groups = null }, onSave = { saveGroups(bornPerson, groupsDraft, it) },
        onDecline = { label ->
            declined += label
            personFeedbackScope.launch(Dispatchers.IO) { host.declineAssociation(bornPerson, label) }
        })
    val coverPerson = request.person
    // Why the last cover was not saved. The page covers the message line, so it says it itself.
    var coverProblem by remember(coverPageOf) { mutableStateOf<String?>(null) }
    // A new photo leaves this page without facts until People follows it: an open Cover photo page
    // keeps the faces it shows, and with them the pick. It closes once People says the person is gone.
    val coverFaces = remember(request, access) { CoverFaces() }
    SideEffect { if (faces != null) { coverFaces.shown = faces; coverFaces.epoch = epoch } }
    val coverChoice = faces ?: coverFaces.shown.takeIf { state == null }
    if (coverPageOf == coverPageHere && coverPerson != null && coverChoice != null) {
        val live = host.publishedAvatarEpoch(galleryGrant) ?: epoch ?: coverFaces.epoch
        fun refused(code: String) {
            val why = personRefusalText(code)
            if (pageActive.get() && coverPageOf == coverPageHere) coverProblem = why else editFeedback?.show(why)
        }
        fun settled(refusal: PeopleReviewOutcome.Refused?) {
            if (refusal != null) refused(refusal.code) else if (pageActive.get()) coverPageOf = null
        }
        fun cover(face: NativeFaceObservationId?) =
            host.choosePersonCoverOrRefuse(galleryGrant, coverPerson, face?.localHex)
        PersonFaceCoverChooser(
            faces = coverChoice,
            selectedUid = chosenCover,
            portrait = { PersonFaceImage(host, live, it) },
            onChoose = { face ->
                coverProblem = null
                userEdits.submit("Person cover", { cover(face) }, completed = ::settled,
                    failed = { refused("COMMIT_EXCEPTION") })
            },
            onAutomatic = if (chosenCover != null) ({
                coverProblem = null
                userEdits.submit("Automatic person cover", { cover(null) }, completed = ::settled,
                    failed = { refused("COMMIT_EXCEPTION") })
            }) else null,
            opening = coverPageHere,
            problem = coverProblem,
            onDismiss = { coverPageOf = null },
            personName = request.name
        )
    }
}

/** The faces the Cover photo page last had, and the People epoch they were read in. */
private class CoverFaces {
    var shown: List<NativeFaceObservationId>? = null
    var epoch: String? = null
}

/**
 * FIND-1A (#2098): the scene search of a page with its own [search], on the same visual index, language
 * file, feedback notes and grant as the Search tab's. Built with the first search,
 * not with the page.
 */
@Composable
internal fun rememberPageSceneSearch(
    host: PeopleDiscoveryHost, galleryGrant: String?, search: ScopedSearchState
): SceneSearchHost {
    val grant = rememberUpdatedState(galleryGrant)
    val app = LocalContext.current.applicationContext
    // KEEP-2 (#2266): scenes on screen stay while the library changes, and go with the photo access.
    val faces = remember(host, app) {
        host.faceSearchPort({ readGalleryMediaGrant(app).takeIf { it.hasAny && grant.value != null } }) { grant.value }
    }
    return rememberSceneSearchHost(app, faces, search.sceneFileDeclined, host::visualSearchSource)
}

/**
 * [words] first, in their own order, then the scene [tiles] best first. Only photos
 * [person] still holds are added, as its own current rows: a photo that was removed
 * from the person since the search ran never comes back through a scene.
 */
internal fun personSceneMatches(
    words: List<MediaRecord>,
    tiles: List<SceneTile>,
    person: List<MediaRecord>,
    checkpoint: () -> Unit = {}
): List<MediaRecord> {
    if (tiles.isEmpty()) return words
    val wanted = tiles.mapTo(HashSet()) { it.record.uri }
    val own = HashMap<String, MediaRecord>()
    person.forEachIndexed { index, record ->
        if ((index and 511) == 0) checkpoint()
        val uri = record.uri
        if (uri in wanted) own.putIfAbsent(uri, record)
    }
    val merged = mergeSceneResults(words, tiles.mapNotNull { tile ->
        own[tile.record.uri]?.let { tile.copy(record = it) }
    })
    return if (merged.size == words.size) words else merged
}

/** One resolved person page: its records and the faces each one holds. */
internal class PersonPageMedia(
    val items: List<MediaRecord>,
    val facesByUri: Map<String, Set<NativeFaceObservationId>>
) {
    /** The same photos, less those that left [library]; this very object when none did. */
    fun stillIn(library: List<MediaRecord>, checkpoint: () -> Unit = {}): PersonPageMedia {
        val left = stillInLibrary(items, library, checkpoint)
        return if (left === items) this else PersonPageMedia(left, facesByUri)
    }
}

/**
 * What the shown photos belong to: the [search] with its order, and the faces and the kind they were narrowed to.
 * While a changed library is looked through the page shows none ([shown] is null), but it is still the page of
 * what was [asked]: the photos that come back stand where they were.
 */
internal fun personPagePlace(search: Any, shown: PageFilter?, asked: PageFilter): Any = listOf(search, shown ?: asked)

/** What the page draws, all of one moment. */
private class PersonPageList(
    val photos: List<MediaRecord>,
    /** What [photos] are sorted by; null is Relevance, which is no date order. */
    val sort: MediaSort?,
    /** The order of a list with scenes in it, in place of the page's own; else null. */
    val order: GridSortState?,
    /** The words that found neither photos nor scenes; else null. */
    val noResultsFor: String?,
    /** The faces and the kind [photos] were narrowed to; a tap keeps them until the next are there. */
    val filter: PageFilter = PageFilter()
)

/**
 * #788: the large photo of a person: the one that [cover] was seen on, cut around that face. While
 * People still follows a changed library, and while another cover is looked up, the last one stays.
 */
@Composable
private fun rememberPersonPicture(
    host: PeopleDiscoveryHost,
    galleryGrant: String?,
    epoch: String?,
    opening: Long,
    cover: NativeFaceObservationId?,
    /** [cover] was chosen by the user: no other photo takes its place. */
    ownCover: Boolean,
    /** All photos and videos of this person, newest first; null while they are read. */
    photos: List<MediaRecord>?,
    /** How many photos People counted, before [photos] are there. */
    expected: Int?
): PersonPicture {
    val version by host.changes.collectAsState()
    return key(opening) {
        produceState<PersonPicture>(PersonPicture.Undecided, photos?.let { CatalogSourceKey(it) }, cover, ownCover,
            epoch, version, expected) {
            val before = value as? PersonPicture.Photo
            if (photos == null) {
                if (value == PersonPicture.Undecided && expected != null)
                    value = if (expected >= PERSON_HERO_PHOTOS) PersonPicture.Photo(null) else PersonPicture.Face
                return@produceState
            }
            value = withContext(Dispatchers.IO) {
                if (photos.asSequence().filter { !it.isVideo }.take(PERSON_HERO_PHOTOS).count() < PERSON_HERO_PHOTOS)
                    return@withContext PersonPicture.Face
                val seen = cover?.let { host.identityFaceSource(epoch, it.localHex) }
                seen?.let { (uri, face) ->
                    photos.firstOrNull { it.uri == uri }?.let { return@withContext PersonPicture.Photo(it, face) }
                }
                val kept = before?.takeIf { it.photo != null && photos.any { photo -> photo.uri == it.photo.uri } }
                when {
                    kept != null && (cover == null || host.publishedAvatarEpoch(galleryGrant) == null) -> kept
                    // No photo belongs to this face: it comes from a video.
                    ownCover && seen == null -> PersonPicture.Face
                    else -> PersonPicture.Photo(photos.first { !it.isVideo })
                }
            }
        }.value
    }
}

/** A face crop filling its frame; the neutral icon while none is available. */
@Composable
internal fun PersonFaceImage(host: PeopleDiscoveryHost, epoch: String?, face: NativeFaceObservationId?) {
    val image = rememberFaceCrop(host, epoch, face?.localHex)
    if (image != null) {
        Image(image, "Face", Modifier.fillMaxSize().testTag("atlas-person-face"),
            contentScale = ContentScale.Crop)
    } else PersonPortraitFallback()
}

/** The face that stands for [album]'s person everywhere, or any of theirs when People home has none. */
internal fun PeopleHomeSummary?.coverOf(album: NativePersonAlbum): NativeFaceObservationId? =
    this?.people?.get(album.person)?.coverFaceUid
        ?.let { uid -> album.observations.firstOrNull { it.localHex == uid } }
        ?: album.observations.firstOrNull()

/** Use a current authorized winner only while it is in this person's live face list. */
internal fun hiddenPortraitFace(
    faces: List<NativeFaceObservationId>, selectedUid: String?
): NativeFaceObservationId? =
    personPagePortraitFace(faces, null, selectedUid, null)

/** #1221: the rows Hidden people and Ignored people of Collections → Hidden; only what there is. */
@Composable
internal fun leftOutPeoplePlaces(
    host: PeopleDiscoveryHost, people: PeopleHomeSummary?, onOpen: (ignored: Boolean) -> Unit
): List<HiddenPlace> {
    val version by host.changes.collectAsState()
    val state = rememberReviewState(host, version, people)?.takeIf { host.scopeCurrent(it.permissionEpoch) }
        ?: return emptyList()
    val (hidden, ignored) = remember(state) {
        fun count(ignored: Boolean) = peopleAlbumsForGrant(state, state.permissionEpoch, state.sourceGeneration,
            hiddenOnly = !ignored, ignoredOnly = ignored).size
        count(false) to count(true) + state.ignoredGroups.size
    }
    return buildList {
        if (hidden > 0) add(HiddenPlace("Hidden people", hidden, "atlas-hidden-people-open") { onOpen(false) })
        if (ignored > 0) add(HiddenPlace("Ignored people", ignored, "atlas-ignored-people-open") { onOpen(true) })
    }
}

/**
 * Collections → Hidden → Hidden people: the hidden named people of the live snapshot. Tapping
 * one opens its page through [onOpen]. With [ignored] the same page is
 * Ignored people (#586), hidden or not, and under them the ignored groups without a name (#2343).
 */
@Composable
internal fun HiddenPeopleRoute(
    host: PeopleDiscoveryHost,
    people: PeopleHomeSummary?,
    onBack: () -> Unit,
    onOpen: (NativePersonAlbumRequest) -> Unit,
    onSearchWholeLibrary: (() -> Unit)? = null,
    onOpenNeedsSplitting: (() -> Unit)? = null,
    /** #1646: the scroll place and the search, kept by the host while a person page covers this list. */
    listState: LazyListState = rememberLazyListState(),
    search: ScopedSearchState? = null,
    ignored: Boolean = false
) {
    val version by host.changes.collectAsState()
    val state = rememberReviewState(host, version, people)
    val authorized = state?.takeIf { host.scopeCurrent(it.permissionEpoch) }
    val hidden = remember(authorized, ignored) {
        authorized?.let { peopleAlbumsForGrant(it, it.permissionEpoch, it.sourceGeneration,
            hiddenOnly = !ignored, ignoredOnly = ignored) }.orEmpty()
    }
    // This count stays in the authorized Hidden view; it is never put in People.
    val hiddenSplitCount = remember(authorized, ignored) { if (ignored) 0 else needsSplittingLists(authorized).hidden.size }
    val hiddenCovers by produceState<Map<PersonKey, String>>(emptyMap(), version, authorized, ignored) {
        // Reset on a scope change; never reuse a portrait from an old grant.
        value = emptyMap()
        value = withContext(Dispatchers.IO) {
            host.currentLeftOutPersonCovers(authorized?.permissionEpoch, ignored)
        }
    }
    val groups = remember(authorized, ignored) {
        if (!ignored || authorized == null) emptyList()
        else authorized.clusters.unknownClusters.filter { it.id in authorized.ignoredGroups }
    }
    // The counts of before stay until the new ones are here.
    val groupCounts by produceState<Map<String, String>>(emptyMap(), version, authorized, ignored) {
        val epoch = authorized?.permissionEpoch
        value = if (groups.isEmpty() || epoch == null) emptyMap() else withContext(Dispatchers.IO) {
            host.ignoredGroupMedia(epoch)?.mapValues { (_, it) -> personPageCount(it.photos, it.videos) }
        } ?: value
    }
    HiddenPeopleScreen(
        people = hidden,
        groups = groups.map { IgnoredGroupRow(it.id, groupCounts[it.id.anchor.localHex]) },
        groupPortrait = { PersonFaceImage(host, authorized?.permissionEpoch, it.anchor) },
        known = authorized != null,
        listState = listState,
        search = search,
        ignored = ignored,
        portrait = { album ->
            PersonFaceImage(host, authorized?.permissionEpoch,
                hiddenPortraitFace(album.observations, hiddenCovers[album.person]))
        },
        onBack = onBack,
        onSearchWholeLibrary = onSearchWholeLibrary,
        needsSplittingCount = hiddenSplitCount,
        onOpenNeedsSplitting = onOpenNeedsSplitting?.takeIf { authorized != null && !ignored }?.let { open ->
            {
                val live = authorized?.permissionEpoch?.let(host::liveReview)
                if (live != null && host.scopeCurrent(live.permissionEpoch)) open()
            }
        },
        onOpen = { person ->
            val live = authorized?.permissionEpoch?.let(host::liveReview)
            if (live != null && host.scopeCurrent(live.permissionEpoch) &&
                person.person in if (ignored) live.ignored else live.hidden) {
                onOpen(NativePersonAlbumRequest(person.person, person.name))
            }
        },
        onOpenGroup = { group ->
            val live = authorized?.permissionEpoch?.let(host::liveReview)
            if (live != null && host.scopeCurrent(live.permissionEpoch) && group in live.ignoredGroups)
                onOpen(NativePersonAlbumRequest(PersonPageTarget.Unnamed(group), "Unnamed group"))
        }
    )
}

/**
 * The full review snapshot behind [people]'s epoch: the host's live copy when
 * it is current (set synchronously by review()), otherwise read on IO. Null
 * while there is no current People summary.
 */
@Composable
internal fun rememberReviewState(
    host: PeopleDiscoveryHost,
    version: Long,
    people: PeopleHomeSummary?
): PeopleClusterReviewState? {
    val epoch = people?.permissionEpoch
    val loaded by produceState(epoch?.let { host.liveReview(it) }, version, people) {
        value = epoch?.let { host.liveReview(it) ?: withContext(Dispatchers.IO) { host.reviewState(it) } }
    }
    return epoch?.let { host.liveReview(it) } ?: loaded?.takeIf { it.permissionEpoch == epoch }
}

/**
 * [read] on IO. Null means People cannot answer yet, never "no photos" (#2193): with
 * [keepWaiting] it is read again after every People change until it answers or People
 * is turned off, while the page keeps what it shows.
 */
internal suspend fun <T : Any> PeopleDiscoveryHost.readWhenPeopleFollows(
    keepWaiting: Boolean, read: () -> T?
): T? {
    while (true) {
        val seen = changes.value
        withContext(Dispatchers.IO) { read() }?.let { return it }
        if (!keepWaiting || !discoveryOptedIn()) return null
        changes.first { it != seen }
    }
}

private const val PERSON_FEEDBACK_LOG = "AtlasPersonFeedback"

/**
 * #1649: Undo runs after its page may have closed (Hide returns to People),
 * so it cannot use the page's composition scope. One short IO write each.
 */
private val personFeedbackScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
