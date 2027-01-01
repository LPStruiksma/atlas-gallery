package nl.atlas.gallery.featurepeopleui

import android.util.Log
import java.lang.ref.WeakReference
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.AtlasTaskPage
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import nl.atlas.gallery.featuredesign.atlasImePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonSkippableComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import nl.atlas.gallery.featuredesign.AtlasEmptyState
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasHeaderAboveList
import nl.atlas.gallery.featuredesign.AtlasHeaderHeight
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.NameFieldFocus
import nl.atlas.gallery.featuredesign.scrollPastFoldedRoom
import nl.atlas.gallery.featuredesign.AtlasLoadingArc
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuredesign.atlasRuleColor
import nl.atlas.gallery.featuredesign.atlasShortWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.cluster.FaceClusterId
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeople.cluster.UnknownFaceCluster
import nl.atlas.gallery.featurepeople.splitpreview.ReviewButton
import nl.atlas.gallery.featurepeople.splitpreview.ReviewButtonKind
import nl.atlas.gallery.featurepeople.splitpreview.ReviewFacePair
import nl.atlas.gallery.featurepeople.splitpreview.ReviewFaceTile
import nl.atlas.gallery.featurepeople.splitpreview.ReviewLink
import nl.atlas.gallery.featurepeople.splitpreview.reviewFaceCount
import nl.atlas.gallery.featurepeople.splitpreview.reviewStacked
import nl.atlas.gallery.featurepersistence.IndexedFacePageCursor

// Diagnostic semantics use a synthetic-only scope token; no private IDs are exposed.
internal val ReviewRowDiagnosticKey = SemanticsPropertyKey<String>("ReviewRowDiagnostic")
internal var SemanticsPropertyReceiver.reviewRowDiagnostic by ReviewRowDiagnosticKey

// Owned above the route. Never save a review page or its callbacks in a Bundle.
internal class ReviewDisplay(val scopeCurrent: (String) -> Boolean) {
    private var shown: NativeFaceReviewQueue? = null
    private var review: WeakReference<PeopleClusterReviewState>? = null

    /** #2580: after the page closed it is there as long as the People host keeps its review, not longer. */
    var page: Pair<NativeFaceReviewQueue, PeopleClusterReviewState?>?
        get() {
            val queue = shown ?: return null
            return queue to review?.let { it.get() ?: return null }
        }
        set(value) { shown = value?.first; review = value?.second?.let(::WeakReference) }
}

internal val LocalReviewDisplay = staticCompositionLocalOf<ReviewDisplay?> { null }

/**
 * Separate native face-DETECTION review route; NOT an identity picker.
 *
 * I must read a bounded, committed X FaceIndexStore page on IO and pass its
 * current permission epoch + source generation from the authorized catalogue.
 * This component never opens media directly, imports a list, or edits a DB.
 * Default thumbnails are neutral: I supplies the revision-aware MediaPreview.
 */
// A new committed review object can be value-equal to the old one. The caller
// must re-enter this boundary so reference-scoped row state can be discarded;
// Compose's structural-equality skip would otherwise retain a stale choice.
@OptIn(ExperimentalFoundationApi::class)
@NonSkippableComposable
@Composable
fun UnknownFacesReviewScreen(
    queue: NativeFaceReviewQueue?,
    currentPermissionEpoch: String?,
    currentSourceGeneration: String?,
    /**
     * Mandatory live-state reader supplied by Lane I. Read during onClick,
     * not composition, so an old button cannot apply a decision after revoke.
     * Read current scope AND exact current page in a single snapshot. Returning
     * a previous page reference or null always disables the action.
     */
    liveReviewStateAtAction: () -> NativeReviewActionSnapshot?,
    reviewBackendReady: Boolean,
    onDecide: (NativeFaceReviewCommand) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onNextPage: (() -> Unit)? = null,
    /** Committed identity review snapshot, separate from detection decisions. */
    clusterReview: PeopleClusterReviewState? = null,
    /** Must read current committed review snapshot at button/transaction time. */
    liveClusterReviewAtAction: (() -> PeopleClusterReviewState?)? = null,
    onClusterReviewCommand: ((PeopleClusterReviewCommand) -> Unit)? = null,
    /** Matching grant/review-generation cover hints; never change decision targets. */
    coverByPerson: Map<PersonKey, NativeFaceObservationId> = emptyMap(),
    /** A grant-aware crop supplied by the host; no raw URI requests here. */
    clusterFacePreview: @Composable (NativeFaceObservationId) -> Unit = {
        Icon(Icons.Filled.PhotoLibrary, "Face preview unavailable")
    },
    sourcePreview: @Composable (DetectedFaceReviewCandidate) -> Unit = {
        Icon(Icons.Filled.PhotoLibrary, "Photo preview unavailable")
    },
    /** The face scan's grant-checked state, for the loading line's progress. */
    scanState: FaceDiscoveryUiState? = null,
    /**
     * PEOPLE-OPEN-1 (#1805): the host is reading a newer page. The page on
     * screen (same grant, read-only while refreshing) stays.
     */
    refreshing: Boolean = false,
    /** #447: a tap was refused here and logged; the host says why and loads the page again. */
    onRefused: (PeopleReviewRefusal) -> Unit = {},
    /** The same face for the one large picture on the Faces page; null draws [clusterFacePreview]. */
    clusterFaceLarge: (@Composable (NativeFaceObservationId) -> Unit)? = null,
    /** From a tap until the page that shows its result is here: a second tap sends nothing. */
    busy: () -> Boolean = { false },
    /**
     * What the person's place, typed names and open Faces page belong to. The host's own value
     * stays the same while the library changes under the same photo access; an epoch does not.
     */
    photoAccess: Any? = currentPermissionEpoch,
    /** #170: the faces of a group with the ones to show first in front; null until they are chosen. */
    clearFaces: @Composable (UnknownFaceCluster) -> List<NativeFaceObservationId>? = { it.members },
    /** All faces of a group in the order of its Faces page; null until that is known. */
    allFaces: @Composable (UnknownFaceCluster) -> List<NativeFaceObservationId>? = { it.members },
    /** What a turn of the phone may not take away, for the host that outlives one. */
    keptReview: KeptNewFaces = remember { KeptNewFaces() }
) {
    // Suppress a whole stale page; never briefly render old private previews.
    val display = LocalReviewDisplay.current
    val committed = currentNativeFaceReviewQueueOrNull(
        queue, currentPermissionEpoch, currentSourceGeneration
    )
    // Only bridge the initial IO read. A rejected queue or a changed scope
    // must never fall back to an older page. Retained rows are view-only.
    val held = display?.page?.takeIf {
        refreshing && !reviewBackendReady && queue == null && currentSourceGeneration == null &&
            it.first.permissionEpoch == currentPermissionEpoch && display.scopeCurrent(it.first.permissionEpoch)
    }
    val current = committed ?: held?.first
    val displayedGeneration = currentSourceGeneration ?: held?.first?.sourceGeneration
    // Reset *all* remembered previews and row UI state on a new committed
    // page object, including a regrant that keeps the same native face UID.
    // Never use that private UID as a LazyColumn saveable-item key: Compose
    // may persist lazy keys into Android saved-instance-state Bundles.
    // The review page object is identity-based and is NOT a saveable key.
    val visiblePeople = (held?.second ?: clusterReview)?.takeIf {
        it.permissionEpoch == currentPermissionEpoch &&
            it.sourceGeneration == displayedGeneration
    }
    SideEffect {
        display?.page = current?.let { it to visiblePeople }
    }
    // Use snapshot identity, not data-class equality, as the lifecycle of row UI state.
    // An equal-valued committed copy is still a new review transaction.
    val selectionScope = ReviewReferenceKey(visiblePeople)
    val albums = remember(selectionScope) {
        // Hidden people (#551) are still people you can assign faces to.
        peopleAlbumsForGrant(visiblePeople, currentPermissionEpoch, displayedGeneration,
            includeHidden = true)
    }
    // #579: like Samsung, groups with fewer than PEOPLE_MIN_GROUP_FACES faces
    // wait behind "Show all". A generic layout choice; nothing private.
    var showSmallGroups by rememberSaveable { mutableStateOf(false) }
    val canEditPeople = reviewBackendReady && liveClusterReviewAtAction != null &&
        onClusterReviewCommand != null
    val working = busy()
    // Held here, outside the rows: a reload (a scan batch, a refused tap, a new photo) makes every
    // group anew, and the person's place, typed name and open page must outlive that.
    var pagesTurned by remember { mutableIntStateOf(0) }
    val listState = remember(photoAccess, pagesTurned) { LazyListState() }
    val kept = remember(keptReview, photoAccess) { keptReview.of(photoAccess) }
    // "Who is this?" on the Faces page: the group whose name field gets the cursor.
    var naming by remember(photoAccess) { mutableStateOf<OpenGroup?>(null) }
    val groups = visiblePeople?.clusters?.unknownClusters
    // #1898: after a turn of the phone the list is read again before it can stand where it stood.
    val here by rememberUpdatedState(listState)
    DisposableEffect(kept) {
        onDispose { if (kept.place == null) kept.place = here.firstVisibleItemIndex to here.firstVisibleItemScrollOffset }
    }
    LaunchedEffect(kept, groups != null) {
        val (index, offset) = kept.place?.takeIf { groups != null } ?: return@LaunchedEffect
        kept.place = null
        listState.scrollToItem(index, offset)
    }
    val places = remember(kept, selectionScope) { if (groups == null) kept.places else kept.follow(groups) }
    SideEffect { if (groups != null) kept.keep(places) }
    fun refused(action: String, why: PeopleReviewRefusal) {
        Log.w(REVIEW_LOG_TAG, reviewRefusedLine(action, why.reason, "screen"))
        onRefused(why)
    }

    /** Read on a tap only: Add to, Merge and Move stop here when the page is no longer the live one. */
    fun resolveDestination(
        candidates: List<NativePersonAlbum>, selectedPosition: Int?, excluded: PersonKey?
    ): PersonKey? {
        if (busy()) return null
        val live = liveClusterReviewAtAction?.invoke()
        return currentSelectedReviewedPersonOrNull(
            visiblePeople, candidates, selectedPosition, excluded,
            currentPermissionEpoch, currentSourceGeneration, live
        ) ?: null.also {
            refused("ChooseDestination", peopleReviewRefusal(visiblePeople, currentPermissionEpoch,
                currentSourceGeneration, live) ?: PeopleReviewRefusal.STALE_SNAPSHOT)
        }
    }

    fun sendPeopleDecision(action: PeopleReviewAction) {
        if (busy()) return
        val rendered = visiblePeople
        val live = liveClusterReviewAtAction?.invoke()
        val permitted = currentPeopleReviewActionOrNull(
            rendered, action, currentPermissionEpoch, currentSourceGeneration, live)
        if (rendered != null && permitted != null) {
            if (action is PeopleReviewAction.SplitUnknownCluster)
                groups?.firstOrNull { it.id == action.cluster }?.let { kept.separate(it, action.selected) }
            onClusterReviewCommand?.invoke(PeopleClusterReviewCommand(rendered, permitted))
        } else refused(action.javaClass.simpleName, peopleReviewRefusal(rendered,
            currentPermissionEpoch, currentSourceGeneration, live) ?: PeopleReviewRefusal.STALE_SNAPSHOT)
    }

    // #448: with the keyboard open on a short viewport or when suggestion
    // actions lengthen the name form, the full sticky faces header would cover
    // its title. Shrink to one row of faces before obscuring the form.
    // Both inset and height reads sit inside derivedStateOf, so only a
    // flip of the boolean recomposes, never each keyboard animation frame
    // (the #411 lesson: per-frame recomposition lost a Create tap).
    val reviewImeInsets = WindowInsets.ime
    val reviewDensity = LocalDensity.current
    var listPx by remember { mutableIntStateOf(0) }
    var headerPx by remember { mutableIntStateOf(0) }
    // With the headline folded, as it is once the form has scrolled into view.
    val listHeightPx by remember(reviewDensity) {
        derivedStateOf {
            if (listPx == 0) 0 else listPx + headerPx - with(reviewDensity) { AtlasHeaderHeight.roundToPx() }
        }
    }
    // #448: the sticky header's height. The name form asks to be shown below
    // it, not merely inside the list, or in landscape the header covers the field.
    val stickyHeaderPx = remember { mutableIntStateOf(0) }
    // An eligible suggestion adds controls beneath Create. In the regular
    // portrait header the form is taller than the unobscured list, which
    // scrolls "Who is this?" behind the sticky faces even after adjustResize.
    // Keep all six face thumbnails while giving that longer form room.
    val hasEligibleSuggestion = visiblePeople?.let { review ->
        review.clusters.unknownClusters.any { group ->
            eligibleScoredGroupSuggestions(
                group, albums, review.clusters.policy.suggestThreshold,
                review.clusters.reviews.rejectedPeople
            ).isNotEmpty()
        }
    } == true
    val compactHeader by remember(reviewDensity, hasEligibleSuggestion) {
        derivedStateOf {
            reviewImeInsets.getBottom(reviewDensity) > 0 && listHeightPx > 0 &&
                (listHeightPx < with(reviewDensity) { COMPACT_HEADER_BELOW.roundToPx() } ||
                    hasEligibleSuggestion)
        }
    }
    // ONE-6A (#1806, ONE_ATLAS §3 and §6): the shared page header with a back
    // arrow and the title only. How detection and grouping work is told once in
    // Settings → About, not on this screen (Lukas 2026-12-10 overrides #357).
    // The headline folds with the scroll only: folding for the keyboard moved every row up
    // under a finger that was on its way to one.
    val listPadding = remember {
        PaddingValues(start = AtlasTokens.Spacing.Gutter, end = AtlasTokens.Spacing.Gutter,
            top = 4.dp, bottom = 20.dp)
    }
    AtlasHeaderAboveList(listState, listPadding,
        modifier = modifier.fillMaxSize().testTag("atlas-unknown-faces-page"),
        header = {
            AtlasGalleryHeader(title = UNKNOWN_FACES_TITLE, onBack = onClose,
                modifier = Modifier.onSizeChanged { headerPx = it.height },
                backDescription = "Back to People", headline = AtlasHeadline.Sub,
                foldsForKeyboard = false)
        }
    ) { padding ->
    // A new page starts every row anew (key(...) below), so no face, tick or choice of the last one
    // stays in it. Only a group's name field lives on: its cursor and the keyboard belong to the
    // person who types, not to the snapshot.
    val pageKey = listOf(ReviewReferenceKey(current), selectionScope, currentPermissionEpoch, currentSourceGeneration)
    key(listState) {
        LazyColumn(
            state = listState,
            // #448: atlasImePadding, not imePadding: inside the app scaffold the
            // tab pill's padding is already applied, and adding the full IME inset
            // on top left a 350 px dead band above the keyboard on the S24+.
            modifier = Modifier.fillMaxSize().atlasImePadding()
                .onSizeChanged { listPx = it.height }
                .testTag("atlas-unknown-face-review-screen"),
            contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (visiblePeople != null) {
                // Not for the moment a newer page takes to load: a line that comes and goes
                // above them moves every row twice.
                val readOnly = !canEditPeople && !refreshing
                if (readOnly) {
                    item {
                        Text("You can view faces, but can't make changes right now.",
                            modifier = Modifier.testTag("atlas-cluster-review-read-only"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                val shownGroups = peopleGroupsToShow(
                    visiblePeople.clusters.unknownClusters, showSmallGroups)
                shownGroups.forEachIndexed { index, group ->
                    val place = places.of(group)
                    val faces = @Composable {
                        key(selectionScope) {
                            UnknownGroupHeader(group, clearFaces(group), clusterFacePreview, compact = false) {
                                kept.facesPage = OpenGroup(group, it)
                            }
                        }
                    }
                    if (compactHeader) {
                        // #448 (Lukas 2026-12-11, #1890): while the keyboard is open on a
                        // short viewport or with suggestion actions, the faces header
                        // scrolls with the list instead of pinning. Pinned (even in one
                        // row) it left 249 px in landscape for a form needing 354 px,
                        // and 26 px too little with two name matches.
                        item("faces $place") { faces() }
                    } else {
                        stickyHeader("faces $place") {
                            Box(Modifier.onSizeChanged { stickyHeaderPx.intValue = it.height }) { faces() }
                        }
                    }
                    item("group $place") {
                        UnknownIdentityGroupCard(
                            group = group, albums = albums, reviewState = visiblePeople,
                            selectionScope = selectionScope,
                            enabled = canEditPeople && !working,
                            onAction = ::sendPeopleDecision,
                            resolveDestination = ::resolveDestination,
                            destinationTagPrefix = "atlas-group-${index + 1}-destination",
                            preview = clusterFacePreview, portrait = { clearFaces(group)?.first() },
                            coverByPerson = coverByPerson,
                            stickyHeaderPx = { if (compactHeader) 0 else stickyHeaderPx.intValue },
                            listPx = { listPx },
                            split = kept.split(visiblePeople, group),
                            name = kept.name(place),
                            onName = { kept.type(place, group, it) },
                            onCursorHere = { kept.cursor(place, group, it) },
                            onShown = listState::scrollPastFoldedRoom,
                            takesCursor = naming?.isStill(group) == true,
                            onCursor = { naming = null }
                        )
                    }
                }
                val hiddenSmall = visiblePeople.clusters.unknownClusters.size - shownGroups.size
                if (hiddenSmall > 0 || showSmallGroups) {
                    item {
                        ReviewLink(
                            if (showSmallGroups) "Hide small groups"
                            else if (hiddenSmall == 1) "Show 1 smaller group"
                            else "Show $hiddenSmall smaller groups",
                            { showSmallGroups = !showSmallGroups },
                            Modifier.testTag("atlas-people-show-small-groups"))
                    }
                }
                if (albums.isNotEmpty()) {
                    item {
                        Text("Named people", Modifier.semantics { heading() },
                            style = MaterialTheme.typography.titleLarge)
                    }
                    itemsIndexed(albums) { index, album ->
                        key(selectionScope) { ReviewedIdentityCard(
                            album = album, allAlbums = albums, selectionScope = selectionScope,
                            enabled = canEditPeople && !working,
                            onAction = ::sendPeopleDecision,
                            resolveDestination = ::resolveDestination,
                            destinationTagPrefix = "atlas-album-${index + 1}-destination",
                            preview = clusterFacePreview, coverByPerson = coverByPerson
                        ) }
                    }
                }
                if (visiblePeople.undoHistory.isNotEmpty()) {
                    item {
                        ReviewButton("Undo last People review change",
                            { sendPeopleDecision(PeopleReviewAction.Undo) },
                            enabled = canEditPeople && !working)
                    }
                }
            }
            // #357: groups or albums on screen already prove faces are ready, so the
            // "not ready" line would contradict them. visiblePeople is grant-checked above.
            val groupsShown = visiblePeople != null &&
                (visiblePeople.clusters.unknownClusters.isNotEmpty() || albums.isNotEmpty())
            if (current == null) {
                if (!groupsShown) {
                    // ONE-6A: the shared loading state (held-sphere arc and one
                    // line), with the scan's own progress while it runs.
                    item { UnknownFacesLoading(scanState) }
                }
            } else if (current.totalVisibleObservations > 0 || !groupsShown) {
                // Nothing waiting is only news on an otherwise empty page.
                if (current.totalVisibleObservations > 0 || !reviewBackendReady && !refreshing) item {
                    if (current.totalVisibleObservations > 0) Text(
                        "${reviewFaceCount(current.totalVisibleObservations)} to review",
                        Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleMedium
                    )
                    if (!reviewBackendReady && !refreshing) {
                        Text(
                            "You can look at faces, but can't review them right now.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("atlas-review-read-only")
                        )
                    }
                }
                if (current.candidates.isEmpty()) {
                    item {
                        AtlasEmptyState(
                            if (current.totalVisibleObservations == 0) "No faces left to review."
                            else "No more unknown faces on this page.",
                            modifier = Modifier.padding(top = 96.dp), compact = true, bottomInset = 0.dp
                        )
                    }
                }
                // Numeric lazy positions are safe for saved UI state. The page's own
                // key discards positional slots on ANY page replacement,
                // so a retained native face UID cannot resurrect an old-grant crop.
                // No UUID, media key or raw path is a Compose saveable-item key.
                items(current.candidates) { candidate ->
                    key(pageKey) { DetectedFaceRow(
                        candidate = candidate,
                        currentPermissionEpoch = currentPermissionEpoch,
                        reviewable = reviewBackendReady,
                        enabled = !working,
                        onDecide = decide@{ attempted ->
                            if (busy()) return@decide
                            // Revalidate against *this* visible review page.
                            val live = liveReviewStateAtAction()
                            val command = currentNativeReviewCommandWithLiveScopeOrNull(
                                current, candidate.key, attempted.decision,
                                currentPermissionEpoch, currentSourceGeneration, live
                            )
                            if (command != null) onDecide(command)
                            else refused(attempted.decision.name, nativeReviewRefusal(current,
                                currentPermissionEpoch, currentSourceGeneration, live))
                        },
                        sourcePreview = { sourcePreview(candidate) }
                    ) }
                }
                if (current.hasMore) {
                    item {
                        if (onNextPage != null) {
                            ReviewLink("More unknown faces", next@{
                                if (busy()) return@next
                                val live = liveReviewStateAtAction()
                                if (nativeReviewNextPageAllowed(
                                        current, currentPermissionEpoch,
                                        currentSourceGeneration, live
                                    )) { pagesTurned++; onNextPage() }
                                else refused("NextPage", nativeReviewRefusal(current,
                                    currentPermissionEpoch, currentSourceGeneration, live))
                            }, enabled = !working)
                        } else {
                            Text(
                                "More faces to review, but you can't view them right now.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        }
    }
    }

    // The page is a window of its own, outside the list: the keyboard and a reload change the
    // rows under it. It follows its group and closes when that is gone.
    kept.facesPage?.let { open ->
        val group = groups?.let(open::find)
        if (group != null) UnknownGroupAllFacesPage(group, allFaces(group), open.face,
            onShow = { kept.facesPage = OpenGroup(group, it) },
            preview = clusterFacePreview, large = clusterFaceLarge ?: clusterFacePreview,
            onBack = { kept.facesPage = null },
            onName = { kept.facesPage = null; naming = open })
    }
    LaunchedEffect(selectionScope, naming) {
        if (groups == null) return@LaunchedEffect
        if (kept.facesPage?.find(groups) == null) kept.facesPage = null
        val place = naming?.let { group -> peopleGroupsToShow(groups, showSmallGroups).indexOfFirst(group::isStill) }
            ?: return@LaunchedEffect
        if (place < 0) { naming = null; return@LaunchedEffect }
        // Each group is its faces and its card; the read-only line stands above them.
        val card = place * 2 + if (canEditPeople || refreshing) 1 else 2
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == card }) listState.scrollToItem(card - 1)
    }
}

/**
 * A group the person opened, by its faces: a reload makes new groups, and an id can change when
 * a group grows. [face] is the one shown large.
 */
internal class OpenGroup(private val group: UnknownFaceCluster, val face: NativeFaceObservationId = group.members.first()) {
    fun find(groups: List<UnknownFaceCluster>): UnknownFaceCluster? =
        groups.firstOrNull { face in it.members } ?: groups.firstOrNull(::isStill)
    fun isStill(other: UnknownFaceCluster): Boolean =
        other === group || other.id == group.id || other.members.any { it in group.members }
}

/**
 * ONE-14A (#1898): what is kept of New faces when the phone turns. The host holds it in memory as
 * long as the page is open, never in a Bundle, and each photo access has its own: after another
 * choice of photos nothing of the last one comes back.
 */
class KeptNewFaces {
    private var access: Any? = null
    private var groups: KeptGroups? = null

    internal fun of(photoAccess: Any?): KeptGroups {
        // No access is no place to keep anything; what was kept waits for the same access.
        if (photoAccess == null) return KeptGroups()
        return groups?.takeIf { access == photoAccess } ?: KeptGroups().also { access = photoAccess; groups = it }
    }
}

/** "Some faces are different" of one group: open or not, the faces ticked and how many are shown. */
@Stable
internal class SplitChoice {
    var open by mutableStateOf(false)
    var selected by mutableStateOf(emptySet<NativeFaceObservationId>())
    var shown by mutableIntStateOf(SPLIT_GRID_PAGE_FACES)
}

/**
 * What New faces keeps of its groups while People hands it new ones: which row a group has, so its
 * name field, the cursor in it and the person's place go with the group when the order changes, and
 * the names typed and not yet saved. In memory only; a row is a number, never a face id.
 */
@Stable
internal class KeptGroups {
    /** The open Faces page with the face it shows. */
    var facesPage by mutableStateOf<OpenGroup?>(null)
    /** The page of older candidates this one continues from. */
    var after by mutableStateOf<IndexedFacePageCursor?>(null)
    /** The first row in sight and how far it was scrolled, for the next list. */
    var place: Pair<Int, Int>? = null

    private var splitScope: PeopleClusterReviewState? = null
    private val splits = HashMap<FaceClusterId, SplitChoice>()

    /** Ticks belong to exactly the groups they were made in: with new ones from People they are gone. */
    fun split(scope: PeopleClusterReviewState, group: UnknownFaceCluster): SplitChoice {
        if (scope !== splitScope) { splitScope = scope; splits.clear() }
        return splits.getOrPut(group.id) { SplitChoice() }
    }

    /** [name], typed for [faces], never for the faces taken [apart]. No name yet: the cursor is there. */
    private class Typed(val faces: Set<NativeFaceObservationId>, val name: String,
        val apart: Set<NativeFaceObservationId> = emptySet())
    private val typed = mutableStateMapOf<Int, Typed>()

    /** The rows on screen now. */
    var places = GroupPlaces(emptyMap(), 0)
        private set

    fun name(place: Int): String = typed[place]?.name.orEmpty()
    fun type(place: Int, group: UnknownFaceCluster, name: String) {
        val apart = typed[place]?.apart.orEmpty()
        typed[place] = Typed(group.members.toSet() - apart, name, apart)
    }
    fun cursor(place: Int, group: UnknownFaceCluster, here: Boolean) {
        val now = typed[place]
        if (here && now == null) type(place, group, "")
        else if (!here && now?.name?.isEmpty() == true && now.apart.isEmpty()) typed.remove(place)
    }

    /** The faces someone just took out of a group are someone else: its name is not theirs. */
    fun separate(group: UnknownFaceCluster, others: Set<NativeFaceObservationId>) {
        val place = places.numbers[group.id] ?: return
        val now = typed[place]
        typed[place] = Typed((now?.faces ?: group.members.toSet()) - others, name(place), now?.apart.orEmpty() + others)
    }

    /**
     * The rows of [groups]. A typed name goes with the group that has the most of the faces it was
     * typed for ([groupWithMost]), and with none if two have as many or the faces are gone. Every
     * other group keeps its row by its id, or by its last id: a group that grows can get another.
     */
    fun follow(groups: List<UnknownFaceCluster>): GroupPlaces = Snapshot.withoutReadObservation {
        val rows = HashMap<FaceClusterId, Int>(groups.size * 2)
        val shares = HashMap<FaceClusterId, Int>()
        for ((place, typed) in typed.toSortedMap()) {
            val (group, share) = groupWithMost(typed.faces, groups) ?: continue
            if (share > (shares[group.id] ?: 0)) { rows[group.id] = place; shares[group.id] = share }
        }
        val free = places.numbers.filterValues { it !in typed }.toMutableMap()
        for (group in groups) if (group.id !in rows) free.remove(group.id)?.let { rows[group.id] = it }
        var next = places.next
        for (group in groups) if (group.id !in rows) rows[group.id] =
            group.members.firstNotNullOfOrNull { free.remove(FaceClusterId(it)) } ?: next++
        GroupPlaces(rows, next)
    }

    /** [now] is on screen: names that have no row there are gone. */
    fun keep(now: GroupPlaces) {
        if (now === places) return
        places = now
        val rows = now.numbers.values.toHashSet()
        typed.keys.toList().forEach { if (it !in rows) typed.remove(it) }
    }
}

internal class GroupPlaces(val numbers: Map<FaceClusterId, Int>, val next: Int) {
    fun of(group: UnknownFaceCluster): Int = numbers.getValue(group.id)
}

/** The group that has the most of [faces] and how many, or null for none or two with as many. */
internal fun groupWithMost(
    faces: Set<NativeFaceObservationId>, groups: List<UnknownFaceCluster>
): Pair<UnknownFaceCluster, Int>? {
    var best: UnknownFaceCluster? = null
    var most = 0
    var second = 0
    for (group in groups) {
        val share = group.members.count { it in faces }
        if (share > most) { second = most; most = share; best = group } else if (share > second) second = share
        if (most * 2 > faces.size) break
    }
    return best?.takeIf { most > second }?.let { it to most }
}

/**
 * ONE-6A (#1806): the page title. The help card's row says what to do ("New
 * faces to name", ONE_ATLAS §3); the page names what it holds, short enough
 * for the 38 sp header beside the back arrow on a 360 dp phone.
 */
internal const val UNKNOWN_FACES_TITLE = "New faces"

/** The words under the arc while the review page is not readable yet. */
internal fun unknownFacesLoadingLine(scan: FaceDiscoveryUiState?): String =
    scan?.takeIf { it.isBusy }?.let { nl.atlas.gallery.peopleScanLine(it) } ?: "Getting faces ready"

/**
 * The shared loading state (ONE_ATLAS §3: the held-sphere arc and one line),
 * with the scan's determinate progress while faces are being found.
 */
@Composable
private fun UnknownFacesLoading(scan: FaceDiscoveryUiState?) {
    val line = unknownFacesLoadingLine(scan)
    Column(
        Modifier.fillMaxWidth().padding(top = 96.dp)
            .semantics(mergeDescendants = true) { stateDescription = line }
            .testTag("atlas-review-scope-pending"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AtlasLoadingArc(scan?.takeIf { it.phase == FaceDiscoveryPhase.SCANNING }?.progress,
            tag = "atlas-review-loading-arc")
        Text(line, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * #448: below this list height, with the keyboard open, the sticky faces
 * header shrinks to one row. Portrait S24+ with the keyboard open has about
 * 460 dp and keeps the full header; landscape has about 190 dp.
 */
private val COMPACT_HEADER_BELOW = 360.dp

/** #448 brief: the gap kept between Create and the keyboard's top edge. */
private val NAME_FORM_KEYBOARD_MARGIN = 16.dp

/**
 * Compact, persistent context while scrolling or using the keyboard.
 * Only positional semantics are exported; previews are provided by the live,
 * grant-authorized host and are reset with every new snapshot, by the key around this header.
 */
@Composable
private fun UnknownGroupHeader(
    group: UnknownFaceCluster,
    /** The group's faces, the ones to show first in front; null draws their places empty. */
    chosen: List<NativeFaceObservationId>?,
    drawn: @Composable (NativeFaceObservationId) -> Unit,
    compact: Boolean = false,
    onSeeAll: (NativeFaceObservationId) -> Unit
) {
    val members = chosen ?: group.members
    val preview: @Composable (NativeFaceObservationId) -> Unit = { if (chosen != null) drawn(it) }
    val open = { onSeeAll(members.first()) }
    // Six full-size face crops and the See all action fit in landscape, but
    // not in a narrow portrait viewport when suggestion actions need the
    // compact header. Shrink these noninteractive previews before clipping any.
    val compactFaceSize = if (LocalConfiguration.current.screenWidthDp < 420) 32.dp else 44.dp
    // Pinned above the form, so the faces stay beside the name you type: flat on
    // the page's own paper, closed by a rule, never a tinted slab.
    Surface(color = MaterialTheme.colorScheme.background,
        modifier = Modifier.testTag(
            if (compact) "atlas-unknown-group-header-compact" else "atlas-unknown-group-header")) {
        if (compact) {
            // #448: one row, same faces and the same "See all faces" action.
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                members.take(6).forEachIndexed { index, face ->
                    Box(Modifier.size(compactFaceSize).testTag("atlas-group-face-${index + 1}")) {
                        preview(face)
                    }
                }
                TextButton(onClick = open) {
                    Text("See all faces")
                }
            }
        } else
        Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            val count: @Composable (Modifier) -> Unit = {
                Text(reviewFaceCount(group.members.size), it.semantics { heading() },
                    style = MaterialTheme.typography.titleMedium)
            }
            val seeAll: @Composable () -> Unit = { ReviewLink("See all faces", open) }
            val words: @Composable () -> Unit = {
                FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically) { count(Modifier); seeAll() }
            }
            if (atlasShortWindow(LocalConfiguration.current.screenHeightDp)) BoxWithConstraints {
                // One row of small faces, or the pinned header would leave no form. A landscape
                // phone has width for the words beside them, half a split screen does not.
                val gap = 4.dp
                val faces = members.take(6)
                val tile = minOf((maxWidth - gap * (faces.size - 1)) / faces.size, 56.dp)
                val tiles: @Composable () -> Unit = {
                    faces.forEachIndexed { index, face ->
                        GroupFace(index, Modifier.size(tile)) { preview(face) }
                    }
                }
                if (maxWidth >= (tile + gap) * faces.size +
                    SHORT_HEADER_WORDS * LocalDensity.current.fontScale) {
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(gap), Alignment.CenterVertically) {
                        tiles()
                        count(Modifier.padding(start = 12.dp).weight(1f))
                        seeAll()
                    }
                } else Column {
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) { tiles() }
                    words()
                }
            } else if (group.members.size == 1) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    GroupFace(0, Modifier.size(GROUP_FACE_MAX)) { preview(members.first()) }
                    Column { count(Modifier); seeAll() }
                }
            } else {
                GroupFaces(members, preview)
                words()
            }
            HorizontalDivider(Modifier.padding(top = 4.dp), color = atlasRuleColor())
        }
    }
}

/**
 * ONE-14A (#1898): "See all faces" as an Editorial task page instead of a dialog. The
 * chosen face is the hero, every member is a tile (held sphere on the one shown), and the
 * existing "Who is this?" naming step stays the one action. Back returns to this exact group
 * and "Who is this?" also puts the cursor in its name field; nothing is named or changed here.
 */
@Composable
private fun UnknownGroupAllFacesPage(
    group: UnknownFaceCluster,
    order: List<NativeFaceObservationId>?,
    shown: NativeFaceObservationId,
    onShow: (NativeFaceObservationId) -> Unit,
    preview: @Composable (NativeFaceObservationId) -> Unit,
    large: @Composable (NativeFaceObservationId) -> Unit,
    onBack: () -> Unit,
    onName: () -> Unit
) {
    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        UnknownGroupFacesPage(group, shown, onShow, preview, large, onBack, onName, order)
    }
}

/** The page itself, separate from its full-screen window so JVM renders can draw it. */
@Composable
internal fun UnknownGroupFacesPage(
    group: UnknownFaceCluster,
    shown: NativeFaceObservationId,
    onShow: (NativeFaceObservationId) -> Unit,
    preview: @Composable (NativeFaceObservationId) -> Unit,
    large: @Composable (NativeFaceObservationId) -> Unit,
    onBack: () -> Unit,
    onName: () -> Unit,
    /** #170: every member, the clearest first; null until that is known, then only the large face is drawn. */
    order: List<NativeFaceObservationId>? = group.members
) {
    val c = MaterialTheme.colorScheme
    val count = group.members.size
    val faces = order ?: listOf(shown)
    val index = faces.indexOf(shown).coerceAtLeast(0)
    // Square, as a face crop is: a wide box would cut the forehead and chin off. At large text or
    // in a short window it gives its room to the words and the faces under it.
    val hero = if (LocalDensity.current.fontScale >= 1.5f ||
        atlasShortWindow(LocalConfiguration.current.screenHeightDp)) 120.dp else 228.dp
    AtlasTaskPage(
        title = "Faces",
        sub = if (count == 1) "1 face in this group" else "$count faces in this group",
        onBack = onBack,
        backTag = "atlas-all-faces-back",
        modifier = Modifier.testTag("atlas-all-faces-page"),
        bottomBar = {
            Button(onClick = onName, shape = CircleShape,
                colors = ButtonDefaults.buttonColors(c.primaryContainer, c.onPrimaryContainer),
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .testTag("atlas-all-faces-name")) {
                Text("Who is this?")
            }
        }
    ) {
        LazyVerticalGrid(columns = GridCells.Adaptive(72.dp),
            contentPadding = PaddingValues(horizontal = AtlasSpace.Gutter, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize().testTag("atlas-all-faces-grid")) {
            // The hero and its caption scroll with the grid, so a short (landscape)
            // viewport always leaves every face reachable.
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    ReviewFaceTile(Modifier.size(hero).testTag("atlas-all-faces-hero")) {
                        val face = faces[index]
                        key(face) { large(face) }
                    }
                    Text(if (order == null) "" else "Face ${index + 1} of $count", color = c.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp, bottom = 4.dp))
                }
            }
            if (order != null) gridItemsIndexed(order) { i, face ->
                ReviewFaceTile(Modifier.aspectRatio(1f)
                    .selectable(i == index, role = Role.RadioButton) { onShow(face) }
                    .semantics { contentDescription = "Face ${i + 1} of $count" }
                    .testTag("atlas-all-faces-tile-$i"),
                    chosen = true.takeIf { i == index }) {
                    // The tile says which face it is; the picture inside has nothing to add.
                    Box(Modifier.clearAndSetSemantics {}, propagateMinConstraints = true) { preview(face) }
                }
            }
        }
    }
}

@Composable
private fun GroupFace(index: Int, modifier: Modifier, preview: @Composable () -> Unit) =
    ReviewFaceTile(modifier.testTag("atlas-group-face-${index + 1}"), preview = preview)

/**
 * The group's faces as large as the pinned header can spare: up to four side
 * by side, or one large face with two rows beside it.
 */
@Composable
private fun GroupFaces(
    members: List<NativeFaceObservationId>,
    preview: @Composable (NativeFaceObservationId) -> Unit
) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val gap = 4.dp
    if (members.size <= 4) {
        val tile = minOf((maxWidth - gap * (members.size - 1)) / members.size, GROUP_FACE_MAX)
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            members.forEachIndexed { index, face ->
                GroupFace(index, Modifier.size(tile)) { preview(face) }
            }
        }
    } else {
        val columns = (((maxWidth + gap) / 72.dp).toInt() - 2).coerceIn(3, 8)
        val tile = (maxWidth - gap * (columns + 1)) / (columns + 2)
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            GroupFace(0, Modifier.size(tile * 2 + gap)) { preview(members.first()) }
            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                members.drop(1).take(columns * 2).chunked(columns).forEachIndexed { row, faces ->
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        faces.forEachIndexed { column, face ->
                            GroupFace(1 + row * columns + column, Modifier.size(tile)) { preview(face) }
                        }
                    }
                }
            }
        }
    }
}

/** Width the count and "See all faces" take beside the faces at 100% text. */
private val SHORT_HEADER_WORDS = 185.dp

/** Tallest a pinned face gets: with the keyboard open the name form still fits under it. */
private val GROUP_FACE_MAX = 140.dp

/** One Unknown group: name first, then only evidence-backed matches and explicit search. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UnknownIdentityGroupCard(
    group: UnknownFaceCluster,
    albums: List<NativePersonAlbum>,
    reviewState: PeopleClusterReviewState,
    selectionScope: ReviewReferenceKey,
    enabled: Boolean,
    onAction: (PeopleReviewAction) -> Unit,
    resolveDestination: (List<NativePersonAlbum>, Int?, PersonKey?) -> PersonKey?,
    destinationTagPrefix: String,
    preview: @Composable (NativeFaceObservationId) -> Unit,
    /** The face the header above shows first; null until it is chosen. */
    portrait: @Composable () -> NativeFaceObservationId?,
    coverByPerson: Map<PersonKey, NativeFaceObservationId>,
    stickyHeaderPx: () -> Int,
    listPx: () -> Int,
    split: SplitChoice,
    /** The typed name, held by the screen so a reload does not take it. */
    name: String,
    onName: (String) -> Unit,
    onCursorHere: (Boolean) -> Unit,
    /** After the form was scrolled into view for the keyboard. */
    onShown: suspend () -> Unit,
    /** Puts the cursor in the name field, then [onCursor]. */
    takesCursor: Boolean,
    onCursor: () -> Unit
) {
    var tooLong by remember(selectionScope, group) { mutableStateOf(false) }
    var searching by remember(selectionScope, group) { mutableStateOf(false) }
    var selectedPosition by remember(selectionScope, group, albums) {
        mutableStateOf<Int?>(null)
    }
    var confirmPosition by remember(selectionScope, group, albums) {
        mutableStateOf<Int?>(null)
    }
    val cleanedName = name.trim()
    val duplicates = if (cleanedName.isBlank()) emptyList() else albums.withIndex()
        .filter { it.value.name.equals(cleanedName, ignoreCase = true) }
    val nameFormView = remember { BringIntoViewRequester() }
    // #448: the name form's size, so the request can keep a margin under Create.
    var nameFormSize by remember { mutableStateOf(IntSize.Zero) }
    // #448: where the name field starts inside the form, so the request can
    // keep the field (not only the form) clear of the sticky header.
    var nameFieldTop by remember { mutableFloatStateOf(0f) }
    var nameFocused by remember { mutableStateOf(false) }
    // #394/#409: the keyboard can take far longer than NAME_FORM_SETTLE_MS to
    // appear (about 2 s on the CI emulator). A one-shot bringIntoView then ran
    // before the list shrank, and the IME covered Create. Follow the IME inset
    // and request once it has held still for NAME_FORM_SETTLE_MS.
    // #411 review: read the inset inside snapshotFlow, not in composition.
    // Reading it in composition recomposed this card on every IME animation
    // frame, and a Create tap made while the keyboard opened was lost
    // (PeoplePrototypeJourneyTest, run 44295914177).
    val imeInsets = WindowInsets.ime
    val density = LocalDensity.current
    LaunchedEffect(nameFocused, duplicates.isEmpty()) {
        if (nameFocused) {
            // The header height is read here too: it shrinks to one row once
            // the keyboard is up in landscape, and the request follows it.
            snapshotFlow { imeInsets.getBottom(density) to stickyHeaderPx() }.collectLatest {
                (_, headerPx) ->
                // Let the keyboard inset settle first, then show the field and its action.
                delay(NAME_FORM_SETTLE_MS)
                // #448 brief: Create's bottom stays at least 16 dp above the
                // keyboard. Ask for the form plus that margin below it, and, above
                // the field, room for the sticky header so it never covers the
                // field. On a short viewport "Who is this?" may sit under the header; where
                // there is room it stays below it, also when the list stood further down.
                val margin = with(density) { NAME_FORM_KEYBOARD_MARGIN.toPx() }
                // Pinned header: keep the field below it. Unpinned (0): ask from the
                // field itself, so the request stays shorter than the viewport and
                // never overflows to a whole-window pan (the 87 px landscape shift).
                val top = when {
                    headerPx <= 0 -> nameFieldTop
                    headerPx + nameFormSize.height + margin <= listPx() -> -headerPx.toFloat()
                    else -> minOf(0f, nameFieldTop - headerPx)
                }
                // No more than the list can show: a longer request moves nothing once the field is scrolled partly away.
                nameFormView.bringIntoView(Rect(0f, top, nameFormSize.width.toFloat(),
                    minOf(nameFormSize.height + margin, top + listPx())))
                onShown()
            }
        }
    }
    val suggestions = eligibleScoredGroupSuggestions(
        group, albums, reviewState.clusters.policy.suggestThreshold,
        reviewState.clusters.reviews.rejectedPeople
    )
    Column(
        Modifier.fillMaxWidth().padding(bottom = 12.dp)
            .testTag("atlas-unknown-identity-group")
            .semantics {
                reviewRowDiagnostic = "Review row scope ${selectionScope.hashCode()}; " +
                    "selected choice ${selectedPosition ?: "none"}"
            },
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // #266: while typing, keep the name field and its Create action above the
        // keyboard. The sticky group header keeps the faces visible on top.
        Column(Modifier.bringIntoViewRequester(nameFormView)
            .onSizeChanged { nameFormSize = it },
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Who is this?", style = MaterialTheme.typography.titleMedium)
        val createPerson = {
            onAction(PeopleReviewAction.NameCluster(
                group.id, newPersonKey(reviewState, group.id), cleanedName))
        }
        val nameField = remember { FocusRequester() }
        if (takesCursor) NameFieldFocus(nameField, onCursor)
        OutlinedTextField(
            value = name,
            onValueChange = {
                if (it.length <= 80) { onName(it); tooLong = false }
                else tooLong = true
            },
            singleLine = true, label = { Text("Name this person") },
            isError = tooLong,
            supportingText = if (tooLong) { { Text("Use a shorter name.") } } else null,
            // #1647: Done is Create person. Someone else's name asks first, with the buttons below.
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                if (enabled && cleanedName.isNotBlank() && duplicates.isEmpty()) createPerson()
                else defaultKeyboardAction(ImeAction.Done)
            }),
            modifier = Modifier.fillMaxWidth().focusRequester(nameField).testTag("atlas-group-name")
                .onPlaced { nameFieldTop = it.positionInParent().y }
                .onFocusChanged { if (it.isFocused != nameFocused) { nameFocused = it.isFocused; onCursorHere(it.isFocused) } }
        )
        // Everything but the name field starts anew with a new snapshot.
        key(selectionScope) {
        if (duplicates.isNotEmpty()) {
            Text("There's already a person called ${cleanedName}.",
                style = MaterialTheme.typography.bodySmall)
            duplicates.take(5).forEachIndexed { index, match ->
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    (coverByPerson[match.value.person]
                        ?.takeIf { it in match.value.observations }
                        ?: match.value.observations.firstOrNull())?.let { face ->
                        ReviewFaceTile(Modifier.size(64.dp)) { preview(face) }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(match.value.name, style = MaterialTheme.typography.titleSmall,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(confirmedFaceCount(match.value.observations.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    ReviewButton("Add", { confirmPosition = match.index },
                        Modifier.testTag("atlas-group-duplicate-add-${index + 1}"), enabled = enabled)
                }
            }
            ReviewButton("Create another ${cleanedName}", createPerson,
                kind = ReviewButtonKind.Filled, enabled = enabled && cleanedName.isNotBlank())
        } else {
            ReviewButton("Create person", createPerson,
                Modifier.testTag("atlas-group-create-person"), ReviewButtonKind.Filled,
                enabled && cleanedName.isNotBlank())
        }

        // Include eligible suggestions in the same keyboard-aware bring-into-view region.
        if (!split.open && name.isBlank() && suggestions.isNotEmpty()) {
            Text("Looks like someone you know?",
                style = MaterialTheme.typography.titleSmall)
            suggestions.forEach { album ->
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val face = coverByPerson[album.person]
                        ?.takeIf { it in album.observations }
                        ?: album.observations.first()
                    ReviewFaceTile(Modifier.size(92.dp)) { preview(face) }
                    Column(Modifier.weight(1f)) {
                        Text(album.name, style = MaterialTheme.typography.titleSmall,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(confirmedFaceCount(album.observations.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(itemVerticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Button(enabled = enabled, modifier = Modifier.heightIn(min = 48.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer),
                                onClick = { confirmPosition = albums.indexOf(album) }) {
                                Text("Add")
                            }
                            // #1577: a long name must not push Add aside or inflate
                            // the form past the keyboard.
                            TextButton(enabled = enabled,
                                modifier = if (reviewStacked()) Modifier
                                    else Modifier.widthIn(max = 120.dp),
                                contentPadding = PaddingValues(0.dp),
                                onClick = {
                                    onAction(PeopleReviewAction.RejectSuggestion(group.id, album.person))
                                }) {
                                Text("Not ${album.name}", maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
        }

        }

        key(selectionScope) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            ReviewLink(if (searching) "Hide person search" else "Find a person",
                { searching = !searching },
                Modifier.testTag("${destinationTagPrefix}-toggle-search"), enabled)
            // The same control turns it off again, so TalkBack keeps its place.
            ReviewLink(if (split.open) "Cancel split" else "Some faces are different", {
                split.open = !split.open
                if (!split.open) split.selected = emptySet()
            }, enabled = enabled)
        }
        if (searching) {
            PeopleDestinationSelector(
                selectionScope = selectionScope,
                candidates = albums,
                selectedPosition = selectedPosition,
                onSelect = { selectedPosition = it },
                enabled = enabled,
                tagPrefix = destinationTagPrefix,
                preview = preview,
                coverByPerson = coverByPerson
            )
            ReviewButton("Add to selected person", { confirmPosition = selectedPosition },
                Modifier.testTag("${destinationTagPrefix}-assign"), ReviewButtonKind.Filled,
                enabled && selectedPosition != null)
        }
        if (split.open) {
            val selected = split.selected
            Text("Select faces that belong elsewhere.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            // #356: bound the grid; a large group must not compose and decode
            // every crop at once. Selection semantics are unchanged.
            val gridFaces = group.members.take(split.shown)
            FaceChoiceGrid(gridFaces, group.members.size, selected, enabled, destinationTagPrefix,
                preview) { split.selected = it }
            val hiddenFaces = group.members.size - gridFaces.size
            if (hiddenFaces > 0) ReviewLink(
                if (hiddenFaces <= SPLIT_GRID_PAGE_FACES) "Show $hiddenFaces more"
                else "Show $SPLIT_GRID_PAGE_FACES of $hiddenFaces more",
                { split.shown = nextSplitGridLimit(split.shown, group.members.size) },
                Modifier.testTag("${destinationTagPrefix}-show-more-faces"), enabled)
            Text("${selected.size} selected", style = MaterialTheme.typography.titleSmall)
            ReviewButton("Separate selected faces",
                { onAction(PeopleReviewAction.SplitUnknownCluster(group.id, selected)) },
                kind = ReviewButtonKind.Filled,
                enabled = enabled && selected.isNotEmpty() && selected.size < group.members.size)
            ReviewButton("Move selected face", {
                val face = selected.singleOrNull()
                val person = resolveDestination(albums, selectedPosition, null)
                if (face != null && person != null) {
                    selectedPosition = null
                    onAction(PeopleReviewAction.ReassignFace(face, person))
                }
            }, Modifier.testTag("${destinationTagPrefix}-reassign"),
                enabled = enabled && selected.size == 1 && selectedPosition != null)
        }
        }
    }
    val targetPosition = confirmPosition
    if (targetPosition != null) key(selectionScope) {
        val destination = albums.getOrNull(targetPosition)
        if (destination == null) {
            // Invalidated by a changed catalogue; never dispatch.
            androidx.compose.runtime.SideEffect { confirmPosition = null }
        } else {
            AlertDialog(
                onDismissRequest = { confirmPosition = null },
                title = {
                    // A long name may not push the faces out of a short window.
                    Text("Add these faces to ${destination.name}?", overflow = TextOverflow.Ellipsis,
                        maxLines = if (atlasShortWindow(LocalConfiguration.current.screenHeightDp)) 2
                            else Int.MAX_VALUE)
                },
                text = {
                    val cover = coverByPerson[destination.person]
                        ?.takeIf { it in destination.observations }
                        ?: destination.observations.firstOrNull()
                    // Scrolls when a short window or large text leaves too little room.
                    Box(Modifier.verticalScroll(rememberScrollState())) {
                        ReviewFacePair(listOf(reviewFaceCount(group.members.size), destination.name),
                            "atlas-group-confirm-face") { index ->
                            (if (index == 0) portrait() else cover)?.let { preview(it) }
                        }
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmPosition = null }) { Text("Cancel") }
                },
                confirmButton = {
                    ReviewButton("Add to ${destination.name}", {
                        resolveDestination(albums, targetPosition, null)?.let {
                            confirmPosition = null
                            selectedPosition = null
                            onAction(PeopleReviewAction.AssignCluster(group.id, it))
                        }
                    }, Modifier.testTag("${destinationTagPrefix}-confirm"),
                        ReviewButtonKind.Filled, enabled)
                }
            )
        }
    }
}

@Composable
private fun ReviewedIdentityCard(
    album: NativePersonAlbum,
    allAlbums: List<NativePersonAlbum>,
    selectionScope: ReviewReferenceKey,
    enabled: Boolean,
    onAction: (PeopleReviewAction) -> Unit,
    resolveDestination: (List<NativePersonAlbum>, Int?, PersonKey?) -> PersonKey?,
    destinationTagPrefix: String,
    preview: @Composable (NativeFaceObservationId) -> Unit,
    coverByPerson: Map<PersonKey, NativeFaceObservationId>
) {
    val destinations = allAlbums.filter { it.person != album.person }
    var selectedPosition by remember(selectionScope, album, allAlbums) {
        mutableStateOf<Int?>(null)
    }
    var selected by remember(selectionScope, album) {
        mutableStateOf(emptySet<NativeFaceObservationId>())
    }
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp).testTag("atlas-reviewed-identity-album"),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            (coverByPerson[album.person]?.takeIf { it in album.observations }
                ?: album.observations.firstOrNull())?.let { face ->
                ReviewFaceTile(Modifier.size(92.dp)) { preview(face) }
            }
            Column(Modifier.weight(1f)) {
                Text(album.name, Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleMedium)
                Text(confirmedFaceCount(album.observations.size),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        PeopleDestinationSelector(
            selectionScope = selectionScope,
            candidates = destinations,
            selectedPosition = selectedPosition,
            onSelect = { selectedPosition = it },
            enabled = enabled,
            tagPrefix = destinationTagPrefix,
            preview = preview,
            coverByPerson = coverByPerson
        )
        // Each action shows once there is something chosen for it to act on.
        if (selectedPosition != null) ReviewButton("Merge this person into selected person", {
            resolveDestination(destinations, selectedPosition, album.person)?.let { person ->
                selectedPosition = null
                onAction(PeopleReviewAction.MergePeople(album.person, person))
            }
        }, Modifier.testTag("${destinationTagPrefix}-merge"), ReviewButtonKind.Filled, enabled)
        val shown = album.observations.take(20)
        Text("Select faces to split or reassign" +
            if (shown.size < album.observations.size) " (first ${shown.size} of ${album.observations.size})."
            else ".",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        FaceChoiceGrid(shown, album.observations.size, selected, enabled, destinationTagPrefix,
            preview) { selected = it }
        if (selected.isNotEmpty()) {
            Text("${selected.size} selected", style = MaterialTheme.typography.titleSmall)
            ReviewButton("Split selected from this person",
                { onAction(PeopleReviewAction.SplitPerson(album.person, selected)) },
                enabled = enabled && selected.size < album.observations.size)
            ReviewButton("Reassign selected face", {
                val face = selected.singleOrNull()
                val person = resolveDestination(destinations, selectedPosition, album.person)
                if (face != null && person != null) {
                    selectedPosition = null
                    onAction(PeopleReviewAction.ReassignFace(face, person))
                }
            }, Modifier.testTag("${destinationTagPrefix}-reassign"),
                enabled = enabled && selected.size == 1 && selectedPosition != null)
            ReviewButton("Return selected face to Unknown", {
                selected.singleOrNull()?.let { onAction(PeopleReviewAction.UnassignFace(it)) }
            }, enabled = enabled && selected.size == 1)
        }
    }
}

/** Faces to pick from: large tiles, each one its own checkbox. */
@Composable
private fun FaceChoiceGrid(
    faces: List<NativeFaceObservationId>,
    total: Int,
    selected: Set<NativeFaceObservationId>,
    enabled: Boolean,
    tagPrefix: String,
    preview: @Composable (NativeFaceObservationId) -> Unit,
    onSelected: (Set<NativeFaceObservationId>) -> Unit
) {
    val columns = (LocalConfiguration.current.screenWidthDp / 90).coerceIn(4, 10)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        faces.chunked(columns).forEachIndexed { row, line ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                line.forEachIndexed { column, face ->
                    val number = row * columns + column + 1
                    ReviewFaceTile(
                        Modifier.weight(1f).aspectRatio(1f)
                            .toggleable(face in selected, enabled = enabled, role = Role.Checkbox) {
                                onSelected(if (it) selected + face else selected - face)
                            }
                            .semantics { contentDescription = "Face $number of $total" }
                            .testTag("$tagPrefix-face-$number"),
                        chosen = face in selected
                    ) { preview(face) }
                }
                repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

internal fun confirmedFaceCount(n: Int): String =
    if (n == 1) "1 confirmed face" else "%,d confirmed faces".format(java.util.Locale.US, n)

/** One detected face that is not in a group: the face, and whether it is one. */
@Composable
private fun DetectedFaceRow(
    candidate: DetectedFaceReviewCandidate,
    /** Current grant; a wrong epoch hides the entire row. */
    currentPermissionEpoch: String?,
    reviewable: Boolean,
    enabled: Boolean,
    onDecide: (NativeFaceReviewCommand) -> Unit,
    sourcePreview: @Composable () -> Unit
) {
    if (reviewable && !candidate.key.validFor(currentPermissionEpoch)) return
    // The source epoch and native UID are rechecked at click time; the store
    // checks the committed epoch and face UID again in its own transaction.
    fun decide(decision: DetectionReviewChoice) {
        nativeReviewCommandOrNull(candidate.key, decision, currentPermissionEpoch)?.let(onDecide)
    }
    // Stable, nonsensitive test tag. Never log a private MediaStore source key.
    Row(Modifier.fillMaxWidth()
        .testTag(if (reviewable) "atlas-unknown-face-review" else "atlas-review-placeholder"),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        ReviewFaceTile(Modifier.size(120.dp)) { sourcePreview() }
        Column(Modifier.weight(1f)) {
            Text(candidate.title, style = MaterialTheme.typography.titleSmall)
            val state = when {
                !reviewable -> "View only"
                candidate.decision == DetectionReviewChoice.LATER -> "Postponed"
                candidate.decision == DetectionReviewChoice.NOT_A_FACE -> "Marked as not a face"
                else -> null
            }
            if (state != null) Text(state, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (reviewable) {
                if (candidate.decision == DetectionReviewChoice.UNREVIEWED) FlowRow(
                    Modifier.padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    ReviewButton("Not a face", { decide(DetectionReviewChoice.NOT_A_FACE) }, enabled = enabled)
                    ReviewLink("Later", { decide(DetectionReviewChoice.LATER) }, enabled = enabled)
                } else ReviewLink("Undo decision", { decide(DetectionReviewChoice.UNREVIEWED) },
                    enabled = enabled)
            }
        }
    }
}

/** #579: Samsung shows a person once they are in at least this many photos. */
const val PEOPLE_MIN_GROUP_FACES = 3

/** #356: faces the "Some faces are different" grid shows per page. */
const val SPLIT_GRID_PAGE_FACES = 40

/** #356: the grid limit after one "Show more" tap, never past [total]. */
fun nextSplitGridLimit(current: Int, total: Int): Int =
    minOf(total, current + SPLIT_GRID_PAGE_FACES).coerceAtLeast(current)

/** #266: wait for the keyboard inset before bringing the name form into view. */
private const val NAME_FORM_SETTLE_MS = 300L

/**
 * Unknown groups the review list shows: every group of at least
 * [PEOPLE_MIN_GROUP_FACES] faces (largest first, as clustering orders them),
 * or all of them with [showAll]. If no group is that large, all are shown,
 * so a small library never looks empty.
 */
fun peopleGroupsToShow(
    groups: List<UnknownFaceCluster>, showAll: Boolean
): List<UnknownFaceCluster> {
    if (showAll) return groups
    val large = groups.filter { it.members.size >= PEOPLE_MIN_GROUP_FACES }
    return if (large.isEmpty()) groups else large
}
