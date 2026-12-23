package nl.atlas.gallery.featurepeopleui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import nl.atlas.gallery.featuredesign.AtlasSelectionSphere
import nl.atlas.gallery.featuredesign.AtlasTaskPage
import nl.atlas.gallery.featuredesign.atlasEditorialColors
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.PaddingValues
import nl.atlas.gallery.featuredesign.atlasImePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonSkippableComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasLoadingArc
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeople.cluster.UnknownFaceCluster

// Diagnostic semantics use a synthetic-only scope token; no private IDs are exposed.
internal val ReviewRowDiagnosticKey = SemanticsPropertyKey<String>("ReviewRowDiagnostic")
internal var SemanticsPropertyReceiver.reviewRowDiagnostic by ReviewRowDiagnosticKey

// Owned above the route. Never save a review page or its callbacks in a Bundle.
internal class ReviewDisplay(val scopeCurrent: (String) -> Boolean) {
    var page: Pair<NativeFaceReviewQueue, PeopleClusterReviewState?>? = null
}

internal val LocalReviewDisplay = staticCompositionLocalOf<ReviewDisplay?> { null }

/**
 * Separate native face-DETECTION review route; NOT an identity picker.
 *
 * I must read a bounded, committed X FaceIndexStore page on IO and pass its
 * current permission epoch + source generation from the authorized catalogue.
 * This component never opens media directly, imports V4 CSV, or edits a DB.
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
    refreshing: Boolean = false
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
    fun resolveDestination(
        candidates: List<NativePersonAlbum>, selectedPosition: Int?, excluded: PersonKey?
    ): PersonKey? = currentSelectedReviewedPersonOrNull(
        visiblePeople, candidates, selectedPosition, excluded,
        currentPermissionEpoch, currentSourceGeneration,
        liveClusterReviewAtAction?.invoke()
    )

    fun sendPeopleDecision(action: PeopleReviewAction) {
        val rendered = visiblePeople ?: return
        val live = liveClusterReviewAtAction?.invoke()
        currentPeopleReviewActionOrNull(
            rendered, action, currentPermissionEpoch, currentSourceGeneration, live
        )?.let { permitted ->
            onClusterReviewCommand?.invoke(PeopleClusterReviewCommand(rendered, permitted))
        }
    }

    // #448: with the keyboard open on a short viewport or when suggestion
    // actions lengthen the name form, the full sticky faces header would cover
    // its title. Shrink to one row of faces before obscuring the form.
    // Both inset and height reads sit inside derivedStateOf, so only a
    // flip of the boolean recomposes, never each keyboard animation frame
    // (the #411 lesson: per-frame recomposition lost a Create tap).
    val reviewImeInsets = WindowInsets.ime
    val reviewDensity = LocalDensity.current
    var listHeightPx by remember { mutableIntStateOf(0) }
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
    Column(modifier.fillMaxSize().testTag("atlas-unknown-faces-page")) {
    AtlasGalleryHeader(title = UNKNOWN_FACES_TITLE, onBack = onClose,
        backDescription = "Back to People", headline = AtlasHeadline.Sub)
    key(ReviewReferenceKey(current), selectionScope,
        currentPermissionEpoch, currentSourceGeneration) {
        LazyColumn(
            // #448: atlasImePadding, not imePadding: inside the app scaffold the
            // tab pill's padding is already applied, and adding the full IME inset
            // on top left a 350 px dead band above the keyboard on the S24+.
            modifier = Modifier.fillMaxSize().atlasImePadding()
                .onSizeChanged { listHeightPx = it.height }
                .testTag("atlas-unknown-face-review-screen"),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (visiblePeople != null) {
                if (!canEditPeople) {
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
                    if (compactHeader) {
                        // #448 (Lukas 2026-12-11, #1890): while the keyboard is open on a
                        // short viewport or with suggestion actions, the faces header
                        // scrolls with the list instead of pinning. Pinned (even in one
                        // row) it left 249 px in landscape for a form needing 354 px,
                        // and 26 px too little with two name matches.
                        item { UnknownGroupHeader(group, clusterFacePreview, compact = false) }
                    } else {
                        stickyHeader {
                            Box(Modifier.onSizeChanged { stickyHeaderPx.intValue = it.height }) {
                                UnknownGroupHeader(group, clusterFacePreview, compact = false)
                            }
                        }
                    }
                    item {
                        UnknownIdentityGroupCard(
                            group = group, albums = albums, reviewState = visiblePeople,
                            selectionScope = selectionScope,
                            enabled = canEditPeople,
                            onAction = ::sendPeopleDecision,
                            resolveDestination = ::resolveDestination,
                            destinationTagPrefix = "atlas-group-${index + 1}-destination",
                            preview = clusterFacePreview, coverByPerson = coverByPerson,
                            stickyHeaderPx = { if (compactHeader) 0 else stickyHeaderPx.intValue }
                        )
                    }
                }
                val hiddenSmall = visiblePeople.clusters.unknownClusters.size - shownGroups.size
                if (hiddenSmall > 0 || showSmallGroups) {
                    item {
                        TextButton(
                            onClick = { showSmallGroups = !showSmallGroups },
                            modifier = Modifier.testTag("atlas-people-show-small-groups")
                        ) {
                            Text(if (showSmallGroups) "Hide small groups"
                                else "Show all ($hiddenSmall smaller groups)")
                        }
                    }
                }
                if (albums.isNotEmpty()) {
                    item {
                        Text("Reviewed person albums",
                            style = MaterialTheme.typography.titleLarge)
                    }
                    itemsIndexed(albums) { index, album ->
                        ReviewedIdentityCard(
                            album = album, allAlbums = albums, selectionScope = selectionScope,
                            enabled = canEditPeople,
                            onAction = ::sendPeopleDecision,
                            resolveDestination = ::resolveDestination,
                            destinationTagPrefix = "atlas-album-${index + 1}-destination",
                            preview = clusterFacePreview, coverByPerson = coverByPerson
                        )
                    }
                }
                if (visiblePeople.undoHistory.isNotEmpty()) {
                    item {
                        OutlinedButton(
                            enabled = canEditPeople,
                            onClick = { sendPeopleDecision(PeopleReviewAction.Undo) }
                        ) { Text("Undo last People review change") }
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
            } else {
                item {
                    Text(
                        "${current.totalVisibleObservations} faces to review",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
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
                        Text(
                            if (current.totalVisibleObservations == 0)
                                "No unknown-face observations are awaiting review."
                            else "No more unknown faces on this page.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
                // Numeric lazy positions are safe for saved UI state. The enclosing
                // key(current) discards positional slots on ANY page replacement,
                // so a retained native face UID cannot resurrect an old-grant crop.
                // No UUID, media key or raw path is a Compose saveable-item key.
                items(current.candidates) { candidate ->
                    if (reviewBackendReady) {
                        UnknownFaceReviewCard(
                            candidate = candidate,
                            currentPermissionEpoch = currentPermissionEpoch,
                            onDecide = { attempted ->
                                // Revalidate against *this* visible review page.
                                currentNativeReviewCommandWithLiveScopeOrNull(
                                    current, candidate.key, attempted.decision,
                                    currentPermissionEpoch, currentSourceGeneration,
                                    liveReviewStateAtAction()
                                )?.let(onDecide)
                            },
                            sourcePreview = { sourcePreview(candidate) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Column(
                            modifier = Modifier.fillMaxWidth()
                                .testTag("atlas-review-placeholder"),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            sourcePreview(candidate)
                            Text(candidate.title, style = MaterialTheme.typography.titleMedium)
                            Text("View only",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (current.hasMore) {
                    item {
                        if (onNextPage != null) {
                            TextButton(onClick = {
                                if (nativeReviewNextPageAllowed(
                                        current, currentPermissionEpoch,
                                        currentSourceGeneration, liveReviewStateAtAction()
                                    )) onNextPage()
                            }) { Text("More unknown faces") }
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
 * grant-authorized host and are reset by the outer review reference key.
 */
@Composable
private fun UnknownGroupHeader(
    group: UnknownFaceCluster,
    preview: @Composable (NativeFaceObservationId) -> Unit,
    compact: Boolean = false
) {
    var showAll by remember(group) { mutableStateOf(false) }
    // Six full-size face crops and the See all action fit in landscape, but
    // not in a narrow portrait viewport when suggestion actions need the
    // compact header. Shrink these noninteractive previews before clipping any.
    val compactFaceSize = if (LocalConfiguration.current.screenWidthDp < 420) 32.dp else 44.dp
    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp,
        modifier = Modifier.testTag(
            if (compact) "atlas-unknown-group-header-compact" else "atlas-unknown-group-header")) {
        if (compact) {
            // #448: one row, same faces and the same "See all faces" action.
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                group.members.take(6).forEachIndexed { index, face ->
                    Box(Modifier.size(compactFaceSize).testTag("atlas-group-face-${index + 1}")) {
                        preview(face)
                    }
                }
                TextButton(onClick = { showAll = true }) {
                    Text("See all faces")
                }
            }
        } else
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(64.dp).testTag("atlas-group-face-1")) { preview(group.members.first()) }
                Text(
                    if (group.members.size == 1) "1 face in this group"
                    else "${group.members.size} faces in this group",
                    style = MaterialTheme.typography.titleMedium
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                group.members.drop(1).take(5).forEachIndexed { index, face ->
                    Box(Modifier.size(44.dp).testTag("atlas-group-face-${index + 2}")) {
                        preview(face)
                    }
                }
            }
            TextButton(onClick = { showAll = true }) {
                Text("See all faces")
            }
        }
    }
    if (showAll) {
        UnknownGroupAllFacesPage(group, preview, onBack = { showAll = false })
    }
}

/**
 * ONE-14A (#1898): "See all faces" as an Editorial task page instead of a dialog. The
 * chosen face is the hero, every member is a tile (held sphere on the one shown), and the
 * existing "Who is this?" naming step stays the one action. Back and "Who is this?" both
 * return to this exact group; nothing is named or changed here.
 */
@Composable
private fun UnknownGroupAllFacesPage(
    group: UnknownFaceCluster,
    preview: @Composable (NativeFaceObservationId) -> Unit,
    onBack: () -> Unit
) {
    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        UnknownGroupFacesPage(group, preview, onBack)
    }
}

/** The page itself, separate from its full-screen window so JVM renders can draw it. */
@Composable
internal fun UnknownGroupFacesPage(
    group: UnknownFaceCluster,
    preview: @Composable (NativeFaceObservationId) -> Unit,
    onBack: () -> Unit
) {
    val c = atlasEditorialColors()
    var selected by rememberSaveable(group) { mutableIntStateOf(0) }
    val index = selected.coerceIn(0, group.members.lastIndex)
    // At large font sizes the hero gives room to the text; the grid still scrolls.
    val heroHeight = if (LocalDensity.current.fontScale >= 1.5f) 120.dp else 188.dp
    run {
        AtlasTaskPage(
            title = "Faces",
            sub = if (group.members.size == 1) "1 face in this group"
                else "${group.members.size} faces in this group",
            onBack = onBack,
            backTag = "atlas-all-faces-back",
            modifier = Modifier.testTag("atlas-all-faces-page"),
            bottomBar = {
                Button(onClick = onBack, shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = c.brandFill, contentColor = c.onBrand),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .testTag("atlas-all-faces-name")) {
                    Text("Who is this?")
                }
            }
        ) {
            LazyVerticalGrid(columns = GridCells.Adaptive(72.dp),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize().testTag("atlas-all-faces-grid")) {
                // The hero and its caption scroll with the grid, so a short (landscape)
                // viewport always leaves every face reachable.
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        Box(Modifier.fillMaxWidth().height(heroHeight)
                            .clip(RoundedCornerShape(8.dp)).testTag("atlas-all-faces-hero"),
                            contentAlignment = Alignment.Center) {
                            preview(group.members[index])
                        }
                        Text("Face ${index + 1} of ${group.members.size}", color = c.inkSecondary,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 6.dp, bottom = 4.dp))
                    }
                }
                gridItemsIndexed(group.members) { i, face ->
                    val on = i == index
                    Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(6.dp))
                        .then(if (on) Modifier.border(2.dp, c.brandFill, RoundedCornerShape(6.dp)) else Modifier)
                        .clickable(role = Role.Button,
                            onClickLabel = "Show face ${i + 1} of ${group.members.size}") { selected = i }
                        .semantics { contentDescription = "Face ${i + 1} of ${group.members.size}" }
                        .testTag("atlas-all-faces-tile-$i"),
                        contentAlignment = Alignment.Center) {
                        preview(face)
                        if (on) Box(Modifier.align(Alignment.TopStart).padding(4.dp)) {
                            AtlasSelectionSphere(size = 20.dp)
                        }
                    }
                }
            }
        }
    }
}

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
    coverByPerson: Map<PersonKey, NativeFaceObservationId>,
    stickyHeaderPx: () -> Int = { 0 }
) {
    var name by remember(selectionScope, group) { mutableStateOf("") }
    var tooLong by remember(selectionScope, group) { mutableStateOf(false) }
    var searching by remember(selectionScope, group) { mutableStateOf(false) }
    var splitting by remember(selectionScope, group) { mutableStateOf(false) }
    var selectedPosition by remember(selectionScope, group, albums) {
        mutableStateOf<Int?>(null)
    }
    var confirmPosition by remember(selectionScope, group, albums) {
        mutableStateOf<Int?>(null)
    }
    var selected by remember(selectionScope, group) {
        mutableStateOf(emptySet<NativeFaceObservationId>())
    }
    var splitFacesShown by remember(selectionScope, group) {
        mutableStateOf(SPLIT_GRID_PAGE_FACES)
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
                // field. On a short viewport "Who is this?" may sit under the header.
                val margin = with(density) { NAME_FORM_KEYBOARD_MARGIN.toPx() }
                // Pinned header: keep the field below it. Unpinned (0): ask from the
                // field itself, so the request stays shorter than the viewport and
                // never overflows to a whole-window pan (the 87 px landscape shift).
                val top = if (headerPx > 0) minOf(0f, nameFieldTop - headerPx) else nameFieldTop
                nameFormView.bringIntoView(Rect(0f, top, nameFormSize.width.toFloat(),
                    nameFormSize.height + margin))
            }
        }
    }
    val suggestions = eligibleScoredGroupSuggestions(
        group, albums, reviewState.clusters.policy.suggestThreshold,
        reviewState.clusters.reviews.rejectedPeople
    )
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)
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
        OutlinedTextField(
            value = name,
            onValueChange = {
                if (it.length <= 80) { name = it; tooLong = false }
                else tooLong = true
            },
            singleLine = true, label = { Text("Name this person") },
            isError = tooLong,
            supportingText = if (tooLong) { { Text("Use a shorter name.") } } else null,
            modifier = Modifier.fillMaxWidth().testTag("atlas-group-name")
                .onPlaced { nameFieldTop = it.positionInParent().y }
                .onFocusChanged { nameFocused = it.isFocused }
        )
        if (duplicates.isNotEmpty()) {
            Text("There's already a person called ${cleanedName}.",
                style = MaterialTheme.typography.bodySmall)
            duplicates.take(5).forEachIndexed { index, match ->
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    (coverByPerson[match.value.person]
                        ?.takeIf { it in match.value.observations }
                        ?: match.value.observations.firstOrNull())?.let { face ->
                        Box(Modifier.size(48.dp)) { preview(face) }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(match.value.name)
                        Text("${match.value.observations.size} confirmed faces",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedButton(enabled = enabled,
                        modifier = Modifier.testTag("atlas-group-duplicate-add-${index + 1}"),
                        onClick = { confirmPosition = match.index }) {
                        Text("Add")
                    }
                }
            }
            Button(
                enabled = enabled && cleanedName.isNotBlank(),
                onClick = {
                    onAction(PeopleReviewAction.NameCluster(
                        group.id, newPersonKey(reviewState, group.id), cleanedName))
                }
            ) { Text("Create another ${cleanedName}") }
        } else {
            Button(
                enabled = enabled && cleanedName.isNotBlank(),
                modifier = Modifier.testTag("atlas-group-create-person"),
                onClick = {
                    onAction(PeopleReviewAction.NameCluster(
                        group.id, newPersonKey(reviewState, group.id), cleanedName))
                }
            ) { Text("Create person") }
        }

        // Include eligible suggestions in the same keyboard-aware bring-into-view region.
        if (!splitting && name.isBlank() && suggestions.isNotEmpty()) {
            Text("Looks like someone you know?",
                style = MaterialTheme.typography.titleSmall)
            suggestions.forEach { album ->
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val face = coverByPerson[album.person]
                        ?.takeIf { it in album.observations }
                        ?: album.observations.first()
                    Box(Modifier.size(48.dp)) { preview(face) }
                    // #1577: the rejection label must not force the weighted name
                    // into a one-character column and inflate the form past the IME.
                    Text(album.name, Modifier.weight(1f),
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    TextButton(enabled = enabled,
                        onClick = { confirmPosition = albums.indexOf(album) }) {
                        Text("Add")
                    }
                    TextButton(enabled = enabled,
                        modifier = Modifier.widthIn(max = 120.dp),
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

        TextButton(enabled = enabled, onClick = { searching = !searching },
            modifier = Modifier.testTag("${destinationTagPrefix}-toggle-search")) {
            Text(if (searching) "Hide person search" else "Find a person")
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
            OutlinedButton(
                enabled = enabled && selectedPosition != null,
                modifier = Modifier.testTag("${destinationTagPrefix}-assign"),
                onClick = { confirmPosition = selectedPosition }
            ) {
                Text("Add to selected person")
            }
        }

        TextButton(enabled = enabled, onClick = {
            splitting = !splitting
            if (!splitting) selected = emptySet()
        }) { Text(if (splitting) "Cancel" else "Some faces are different") }
        if (splitting) {
            Text("Select faces that belong elsewhere.",
                style = MaterialTheme.typography.bodySmall)
            // #356: bound the grid; a large group must not compose and decode
            // every crop at once. Selection semantics are unchanged.
            val gridFaces = group.members.take(splitFacesShown)
            gridFaces.chunked(4).forEachIndexed { row, faces ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    faces.forEachIndexed { col, face ->
                        val faceIndex = row * 4 + col
                        Column(Modifier.weight(1f)) {
                            Box(Modifier.size(56.dp)) { preview(face) }
                            Checkbox(
                                checked = face in selected,
                                onCheckedChange = { checked ->
                                    selected = if (checked) selected + face else selected - face
                                },
                                enabled = enabled,
                                modifier = Modifier.testTag(
                                    "${destinationTagPrefix}-face-${faceIndex + 1}")
                            )
                        }
                    }
                    repeat(4 - faces.size) { Box(Modifier.weight(1f)) }
                }
            }
            val hiddenFaces = group.members.size - gridFaces.size
            if (hiddenFaces > 0) {
                TextButton(
                    enabled = enabled,
                    modifier = Modifier.testTag("${destinationTagPrefix}-show-more-faces"),
                    onClick = {
                        splitFacesShown = nextSplitGridLimit(
                            splitFacesShown, group.members.size)
                    }
                ) {
                    Text("Show more (${minOf(hiddenFaces, SPLIT_GRID_PAGE_FACES)} of $hiddenFaces)")
                }
            }
            Text("${selected.size} selected")
            OutlinedButton(
                enabled = enabled && selected.isNotEmpty() &&
                    selected.size < group.members.size,
                onClick = {
                    onAction(PeopleReviewAction.SplitUnknownCluster(group.id, selected))
                }
            ) { Text("Separate selected faces") }
            OutlinedButton(
                enabled = enabled && selected.size == 1 && selectedPosition != null,
                modifier = Modifier.testTag("${destinationTagPrefix}-reassign"),
                onClick = {
                    val face = selected.singleOrNull()
                    val person = resolveDestination(albums, selectedPosition, null)
                    if (face != null && person != null) {
                        selectedPosition = null
                        onAction(PeopleReviewAction.ReassignFace(face, person))
                    }
                }
            ) { Text("Move selected face") }
        }
    }
    val targetPosition = confirmPosition
    if (targetPosition != null) {
        val destination = albums.getOrNull(targetPosition)
        if (destination == null) {
            // Invalidated by a changed catalogue; never dispatch.
            androidx.compose.runtime.SideEffect { confirmPosition = null }
        } else {
            AlertDialog(
                onDismissRequest = { confirmPosition = null },
                title = { Text("Add these faces to ${destination.name}?") },
                text = {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(64.dp)) { preview(group.members.first()) }
                        Text("+")
                        (coverByPerson[destination.person]
                            ?.takeIf { it in destination.observations }
                            ?: destination.observations.firstOrNull())?.let {
                            Box(Modifier.size(64.dp)) { preview(it) }
                        }
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmPosition = null }) { Text("Cancel") }
                },
                confirmButton = {
                    Button(
                        enabled = enabled,
                        modifier = Modifier.testTag("${destinationTagPrefix}-confirm"),
                        onClick = {
                            resolveDestination(albums, targetPosition, null)?.let {
                                confirmPosition = null
                                selectedPosition = null
                                onAction(PeopleReviewAction.AssignCluster(group.id, it))
                            }
                        }
                    ) { Text("Add to ${destination.name}") }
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
    Card(Modifier.fillMaxWidth().testTag("atlas-reviewed-identity-album")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(album.name, style = MaterialTheme.typography.titleMedium)
            Text("${album.observations.size} explicitly confirmed faces",
                style = MaterialTheme.typography.bodySmall)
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
            OutlinedButton(
                enabled = enabled && selectedPosition != null,
                modifier = Modifier.testTag("${destinationTagPrefix}-merge"),
                onClick = {
                resolveDestination(destinations, selectedPosition, album.person)?.let { person ->
                    selectedPosition = null
                    onAction(PeopleReviewAction.MergePeople(album.person, person))
                }
            }) { Text("Merge this person into selected person") }
            Text("Select faces to split or reassign (first 20 shown).",
                style = MaterialTheme.typography.bodySmall)
            album.observations.take(20).forEachIndexed { index, face ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Checkbox(checked = face in selected,
                        onCheckedChange = { checked ->
                            selected = if (checked) selected + face else selected - face
                        }, enabled = enabled,
                        modifier = Modifier.testTag("${destinationTagPrefix}-face-${index + 1}"))
                    Text("Face ${index + 1}", modifier = Modifier.padding(top = 12.dp))
                    preview(face)
                }
            }
            OutlinedButton(
                enabled = enabled && selected.isNotEmpty() &&
                    selected.size < album.observations.size,
                onClick = {
                    onAction(PeopleReviewAction.SplitPerson(album.person, selected))
                }
            ) { Text("Split selected from this person") }
            OutlinedButton(enabled = enabled && selected.size == 1 &&
                selectedPosition != null,
                modifier = Modifier.testTag("${destinationTagPrefix}-reassign"), onClick = {
                val face = selected.singleOrNull()
                val person = resolveDestination(destinations, selectedPosition, album.person)
                if (face != null && person != null) {
                    selectedPosition = null
                    onAction(PeopleReviewAction.ReassignFace(face, person))
                }
            }) { Text("Reassign selected face") }
            OutlinedButton(enabled = enabled && selected.size == 1, onClick = {
                selected.singleOrNull()?.let {
                    onAction(PeopleReviewAction.UnassignFace(it))
                }
            }) { Text("Return selected face to Unknown") }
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
