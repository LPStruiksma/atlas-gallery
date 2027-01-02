package nl.atlas.gallery

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.crossfade
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featurecuration.cleanupSize
import nl.atlas.gallery.featurecuration.compare.COMPARE_MAX_ITEMS
import nl.atlas.gallery.featurecuration.compare.CompareQualityAdvisor
import nl.atlas.gallery.featurecuration.compare.CompareState
import nl.atlas.gallery.featurecuration.compare.UncalibratedQualityAdvisor
import nl.atlas.gallery.featurecuration.compare.compareDecisions
import nl.atlas.gallery.featureorganization.AlbumTransferTarget
import nl.atlas.gallery.featuredesign.AtlasConfirm
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasPageColor
import nl.atlas.gallery.featuresearch.AtlasSearch
import nl.atlas.gallery.featuresearch.AtlasSearchScope
import nl.atlas.gallery.featuresearch.keyboardObscuredPx
import nl.atlas.gallery.featuresearch.rememberHostWindowGeometry
import nl.atlas.gallery.featuresearch.scopedNamedMatches
import kotlinx.coroutines.delay

/** #663: the same phone-style sizes as Photo DNA ("1 KB", "4.2 MB"). */
private fun readableBytes(size: Long): String = cleanupSize(size)

/**
 * #1648: when Android doesn't ask about each round, one tap on the counted Delete goes through all
 * of them. [goOn] is true while more rounds follow the running one by themselves; Stop clears it.
 */
@Stable
internal class DeclutterRounds {
    var goOn by mutableStateOf(false)
    /** How many this one tap has already moved to Trash. */
    var moved = 0

    /** What a round that did not happen says after rounds that did; without them nothing. */
    val before: String get() = if (moved == 0) "" else ". $moved were moved to Trash before this"
}

/**
 * Source-level wrapper (TIDY-1): with a [keepStore] and [scopeKey] it offers to
 * resume where saved Keeps end and records new Keeps. Without them it behaves
 * exactly like the plain folder review.
 */
@androidx.compose.runtime.NonSkippableComposable
@Composable
internal fun DeclutterScreen(
    folder: String,
    deck: List<MediaRecord>,
    onExit: () -> Unit,
    onSearchWholeLibrary: () -> Unit = {},
    onTrashRequest: (List<MediaRecord>) -> Unit,
    verifying: Boolean = false,
    validationError: String? = null,
    scopeKey: String? = null,
    keepStore: DeclutterKeepStore? = null,
    completedBatch: List<MediaRecord>? = null,
    onBatchConsumed: (Boolean) -> Unit = {},
    /** ROT-1 (#1192): keeps the review across a rotation; null keeps nothing. */
    retention: DeclutterReviewRetention? = null,
    /** TIDY-1C (#944): a similar-photo source (Photo DNA) offers Compare. */
    compareSimilar: Boolean = false,
    compareAdvisor: CompareQualityAdvisor = UncalibratedQualityAdvisor,
    /** TIDY-1C (#944): filing the current card into a folder; null hides File. */
    filing: DeclutterFilingHost? = null,
    /** TIPS-1 (#1650): a real swipe decision, never inferred. */
    onSwipePerformed: (() -> Unit)? = null,
    /** TIDY-1D (#945): false below Android 11, which has no Trash request; Delete is then disabled. */
    trashSupported: Boolean = true,
    rounds: DeclutterRounds = remember { DeclutterRounds() }
) {
    if (scopeKey == null || keepStore == null) {
        DeclutterReviewScreen(folder, deck, onExit, onSearchWholeLibrary,
            onTrashRequest, verifying, validationError, 0, deck.size, null, null, null,
            completedBatch, onBatchConsumed, retention,
            DeclutterReviewRetention.Key(deck, scopeKey, false, 0),
            compareSimilar, compareAdvisor, filing, onSwipePerformed, trashSupported, rounds)
        return
    }
    val sourceKey = CatalogSourceKey(deck)
    // Bumped when the Keeps are cleared so progress and the resume choice rebuild.
    var generation by remember(sourceKey, scopeKey) { mutableIntStateOf(0) }
    val progress = remember(sourceKey, scopeKey, generation) {
        DeclutterProgress.of(deck, keepStore.load(scopeKey))
    }
    // null = still asking; false = start again; true = resume.
    var resume by remember(sourceKey, scopeKey, generation) {
        mutableStateOf<Boolean?>(
            retention?.restoredResume(deck, scopeKey, generation)
                ?: if (progress.reviewed == 0) false else null)
    }
    SideEffect { retention?.saveResume(deck, scopeKey, generation, resume) }
    var confirmingReset by remember(sourceKey, scopeKey, generation) { mutableStateOf(false) }
    val chosen = resume
    if (chosen == null) {
        if (confirmingReset) {
            DeclutterResetDialog(
                kept = progress.reviewed,
                onConfirm = {
                    keepStore.clear(scopeKey)
                    confirmingReset = false
                    generation++
                },
                onCancel = { confirmingReset = false }
            )
        }
        if (progress.complete) {
            // Every item is kept: a deliberate finished state, never a resume offer
            // for a photo that does not exist. Nothing resets without a confirmation.
            Surface(Modifier.fillMaxSize(), color = AtlasPageColor,
                contentColor = MaterialTheme.colorScheme.onBackground) {
                Column(
                    Modifier.fillMaxSize()
                        .testTag("atlas-declutter-complete")
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AtlasGalleryHeader(
                        title = "Keep or delete",
                        headline = AtlasHeadline.Sub,
                        onBack = onExit,
                        backDescription = "Back"
                    )
                    DeclutterCompletedBody(
                        total = progress.total,
                        onExit = onExit,
                        onRestart = { confirmingReset = true },
                        modifier = Modifier.weight(1f).fillMaxWidth()
                    )
                }
            }
        } else {
            // ONE-14C (#1900): the resume choice is the review's own landing page,
            // not a sheet over an empty deck. It stays composed under the
            // Start again confirmation, so Cancel returns to the same page.
            DeclutterResumeLanding(
                total = progress.total,
                reviewed = progress.reviewed,
                next = progress.unreviewed.firstOrNull(),
                onResume = { resume = true },
                onStartAgain = { confirmingReset = true },
                onNotNow = onExit
            )
        }
        return
    }
    // `progress` is frozen per source, so new Keeps never reshuffle this deck.
    // Fresh start keeps the full source; resume leaves only unkept items.
    val retentionKey = DeclutterReviewRetention.Key(deck, scopeKey, chosen, generation)
    val reviewDeck = remember(sourceKey, scopeKey, chosen, generation) {
        // ROT-1: after a rotation reuse the very deck the kept session was made on.
        retention?.restoredReview(retentionKey)?.reviewDeck
            ?: sourceDeclutterDeck(if (chosen) progress.unreviewed else deck)
    }
    DeclutterReviewScreen(
        folder, reviewDeck, onExit, onSearchWholeLibrary, onTrashRequest, verifying,
        validationError,
        reviewedBefore = if (chosen) progress.reviewed else 0,
        sourceTotal = progress.total,
        onKeep = { keepStore.add(scopeKey, declutterKeepIdentity(it)) },
        onUnkeep = { keepStore.remove(scopeKey, declutterKeepIdentity(it)) },
        onRestartSource = { keepStore.clear(scopeKey); generation++ },
        completedBatch = completedBatch,
        onBatchConsumed = onBatchConsumed,
        retention = retention,
        retentionKey = retentionKey,
        compareSimilar = compareSimilar,
        compareAdvisor = compareAdvisor,
        filing = filing,
        onSwipePerformed = onSwipePerformed,
        trashSupported = trashSupported,
        rounds = rounds
    )
}

/** Completed source: every item kept. Safe exit, restart only via a confirmation. */
@Composable
private fun DeclutterCompletedBody(
    total: Int,
    onExit: () -> Unit,
    onRestart: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("All $total items reviewed.",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground)
                Text("You kept every photo here. Nothing was deleted.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Button(
            onClick = onExit,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .testTag("atlas-declutter-complete-back")
        ) { Text("Back to album") }
        TextButton(
            onClick = onRestart,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .testTag("atlas-declutter-complete-restart")
        ) { Text("Start this review again") }
    }
}

/**
 * Resumable source (ONE-14C, #1900, frame 04 after): the photo Resume opens
 * first, how far the review got, one primary Resume, then Start again and
 * Not now. Back (header or system) is Not now. The page scrolls so all three
 * actions stay reachable in landscape and at 200% font; the hero gives up
 * height first.
 */
@Composable
private fun DeclutterResumeLanding(
    total: Int,
    reviewed: Int,
    next: MediaRecord?,
    onResume: () -> Unit,
    onStartAgain: () -> Unit,
    onNotNow: () -> Unit
) {
    BackHandler(onBack = onNotNow)
    Surface(Modifier.fillMaxSize(), color = AtlasPageColor,
        contentColor = MaterialTheme.colorScheme.onBackground) {
        BoxWithConstraints(
            Modifier.fillMaxSize()
                .testTag("atlas-declutter-resume-landing")
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            // Frame 04: the hero takes the room text does not need. Large text
            // shrinks it first so Resume stays on screen; never under 120 dp.
            val heroShare = if (LocalDensity.current.fontScale >= 1.5f) 0.22f else 0.38f
            val heroHeight = (maxHeight * heroShare).coerceIn(120.dp, 420.dp)
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(bottom = 16.dp)
            ) {
                AtlasGalleryHeader(title = "", onBack = onNotNow, backDescription = "Back")
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp)
                        .semantics(mergeDescendants = true) {},
                    verticalAlignment = Alignment.Bottom
                ) {
                    Text(
                        "Keep or delete",
                        style = MaterialTheme.typography.displayMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f, fill = false)
                            .semantics { heading() }
                            .testTag("atlas-declutter-resume-title")
                    )
                    Spacer(Modifier.width(16.dp))
                    Text(
                        "$total",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 6.dp)
                            .testTag("atlas-declutter-resume-total")
                    )
                }
                HorizontalDivider(
                    Modifier.padding(horizontal = 20.dp).padding(top = 12.dp),
                    color = MaterialTheme.colorScheme.outlineVariant
                )
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (next != null) {
                        // A video shows its poster only: no player on the landing.
                        MediaPreview(
                            next,
                            Modifier.fillMaxWidth().height(heroHeight)
                                .clip(RoundedCornerShape(22.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                .testTag("atlas-declutter-resume-hero"),
                            ContentScale.Crop, 800
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { if (total > 0) reviewed.toFloat() / total else 0f },
                        modifier = Modifier.fillMaxWidth()
                            .testTag("atlas-declutter-resume-progress")
                    )
                    Text(
                        "$reviewed of $total reviewed",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("atlas-declutter-resume-count")
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = onResume,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                            .testTag("atlas-declutter-resume")
                    ) { Text("Resume") }
                    TextButton(
                        onClick = onStartAgain,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .testTag("atlas-declutter-start-again")
                    ) { Text("Start again") }
                    TextButton(
                        onClick = onNotNow,
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .testTag("atlas-declutter-not-now")
                    ) { Text("Not now") }
                }
            }
        }
    }
}

/** Clearing a source's Keeps, on the shared confirmation. Nothing is deleted. */
@Composable
private fun DeclutterResetDialog(kept: Int, onConfirm: () -> Unit, onCancel: () -> Unit) {
    AtlasConfirm(
        question = "Start this review again?",
        consequence = if (kept == 1) "Your 1 kept photo here will come back for review. Nothing is deleted."
            else "Your $kept kept photos here will come back for review. Nothing is deleted.",
        actionLabel = "Start again",
        onConfirm = onConfirm,
        onDismiss = onCancel,
        modifier = Modifier.testTag("atlas-declutter-reset-dialog"),
        confirmTag = "atlas-declutter-reset-confirm",
        cancelTag = "atlas-declutter-reset-cancel"
    )
}

/**
 * Left = stage for trash, right = keep, both reversible until the counted Delete
 * on the review page. That asks Android, which may answer without a window (#1648):
 * this page and its number are then what the user says yes to. No direct file or
 * MediaStore mutations occur here.
 */
@androidx.compose.runtime.NonSkippableComposable
@Composable
private fun DeclutterReviewScreen(
    folder: String,
    deck: List<MediaRecord>,
    onExit: () -> Unit,
    onSearchWholeLibrary: () -> Unit,
    onTrashRequest: (List<MediaRecord>) -> Unit,
    verifying: Boolean,
    validationError: String?,
    reviewedBefore: Int,
    sourceTotal: Int,
    onKeep: ((MediaRecord) -> Unit)?,
    onUnkeep: ((MediaRecord) -> Unit)?,
    onRestartSource: (() -> Unit)?,
    completedBatch: List<MediaRecord>?,
    onBatchConsumed: (Boolean) -> Unit,
    retention: DeclutterReviewRetention? = null,
    retentionKey: DeclutterReviewRetention.Key? = null,
    compareSimilar: Boolean = false,
    compareAdvisor: CompareQualityAdvisor = UncalibratedQualityAdvisor,
    filing: DeclutterFilingHost? = null,
    onSwipePerformed: (() -> Unit)? = null,
    trashSupported: Boolean = true,
    rounds: DeclutterRounds
) {
    // ROT-1: the review kept across a rotation, for this very deck/choice only.
    val restored = remember(CatalogSourceKey(deck)) {
        if (retention != null && retentionKey != null) retention.restoredReview(retentionKey) else null
    }
    // The review deck may contain 150k entries; never ask Compose to
    // structurally compare List contents in remember/effect keys. Fresh
    // immutable deck generations reset safely even with equal metadata.
    var searchText by remember(CatalogSourceKey(deck)) { mutableStateOf(restored?.searchText ?: "") }
    var session by remember(CatalogSourceKey(deck)) {
        mutableStateOf(restored?.session ?: DeclutterSession())
    }
    var reviewing by remember(CatalogSourceKey(deck)) { mutableStateOf(restored?.reviewing ?: false) }
    // FIND-5 (#341): the panel's scope, and the D1 "leave Declutter?" step.
    var searchScope by remember(CatalogSourceKey(deck)) {
        mutableStateOf(restored?.searchScope ?: AtlasSearchScope.THIS_SCREEN)
    }
    SideEffect {
        if (retention != null && retentionKey != null)
            retention.saveReview(retentionKey, deck, session, reviewing, searchText, searchScope)
    }
    // null: no dialog; true: whole library; false: return to gallery.
    var confirmingLeave by remember(CatalogSourceKey(deck)) { mutableStateOf<Boolean?>(null) }
    var confirmingRestart by remember(CatalogSourceKey(deck)) { mutableStateOf(false) }
    var dragX by remember(CatalogSourceKey(deck), session.position) { mutableFloatStateOf(0f) }
    // A held swipe is not a settled card: postpone hires/player allocation.
    var dragging by remember(CatalogSourceKey(deck), session.position) { mutableStateOf(false) }
    val threshold = with(LocalDensity.current) { 96.dp.toPx() }
    val context = LocalContext.current
    // Status stays O(1) on each swipe. Build the actual bounded Trash
    // review list only on review/confirm, not after every Keep decision.
    val pending = remember(CatalogSourceKey(deck), session, reviewing) {
        if (reviewing) session.staged() else emptyList()
    }
    val pendingCount = session.stagedCount
    val current = deck.getOrNull(session.position)
    // Persist only positive Keeps; a stage or skip is never saved.
    fun decide(discard: Boolean) {
        if (verifying) return
        val media = deck.getOrNull(session.position) ?: return
        session = session.decide(deck, discard)
        if (!discard) onKeep?.invoke(media)
    }
    // TIDY-1C (#944): compare the current card with the next ones, in deck order.
    var compare by remember(CatalogSourceKey(deck), session.position) { mutableStateOf<CompareState?>(null) }
    val upcoming = if (compareSimilar && !reviewing)
        session.upcomingPositions(deck.size, COMPARE_MAX_ITEMS) else emptyList()
    fun openCompare() {
        if (verifying || upcoming.size < 2) return
        compare = CompareState(upcoming.take(2).map { deck[it].uri })
    }
    // A compare choice is ordinary Keep / Set aside decisions, one per compared
    // card, made through the same path as a swipe (Keeps saved, Undo per card).
    fun applyCompare(keepAll: Boolean) {
        val state = compare ?: return
        if (verifying) return
        val positions = session.upcomingPositions(deck.size, state.uris.size)
        if (positions.map { deck[it].uri } != state.uris) {
            android.util.Log.w("ATLAS_DECLUTTER", "Compare items are no longer next in the deck")
            compare = null
            return
        }
        compareDecisions(state, keepAll).forEach { discard -> decide(discard) }
        compare = null
    }
    // TIDY-1C: the filing panel belongs to the card it was opened on.
    var filingOpen by remember(CatalogSourceKey(deck), current?.uri) { mutableStateOf(false) }
    var filingChoice by remember(CatalogSourceKey(deck), current?.uri) {
        mutableStateOf<AlbumTransferTarget?>(null)
    }
    val pickedFolder = filing?.picked
    LaunchedEffect(pickedFolder) {
        if (pickedFolder != null) {
            filingChoice = pickedFolder
            filingOpen = true
            filing?.onPickedShown()
        }
    }
    fun undoLast() {
        if (verifying) return
        val last = session.lastDecision ?: return
        session = session.undo()
        // The item returns to review, so its saved Keep (if any) must go.
        if (!last.stageForTrash) onUnkeep?.invoke(last.media)
    }
    // Rapid left/right swipes should not instantiate a new ExoPlayer
    // for each briefly focused video. Show the existing thumbnail and
    // instantiate the actual player only after the video settles.
    // Card-local state: an earlier card's settled=true MUST NEVER cause
    // an eagerly allocated ExoPlayer (or 1600px decode) on the next card's
    // first Compose frame, before its LaunchedEffect has restarted.
    var mediaSettled by remember(CatalogSourceKey(deck), current?.uri, reviewing, dragging, verifying) {
        mutableStateOf(false)
    }
    // Source replacement with the same URI resets mediaSettled above; its
    // settle effect must restart for that same new deck generation as well.
    // Otherwise a fresh deck can remain permanently stuck on the low-res
    // poster (or never mount the paused video player).
    LaunchedEffect(CatalogSourceKey(deck), current?.uri, reviewing, dragging, verifying) {
        if (current != null && !reviewing && !dragging && !verifying) {
            // Low-res poster appears immediately. Only decode full-size
            // photos or allocate Media3 after the user's swipe settles.
            delay(if (current.isVideo) 180L else 110L)
            mediaSettled = true
        }
    }
    LaunchedEffect(CatalogSourceKey(deck), session.position, reviewing, verifying, dragging) {
        if (reviewing || verifying || dragging) return@LaunchedEffect
        val neighbors = nextDeclutterPreviewIndices(session.position, deck.size)
        if (neighbors.isEmpty()) return@LaunchedEffect
        // The pending request is canceled when the user moves to another
        // card. Never decode a whole album or pre-create ExoPlayers.
        delay(65)
        val loader = SingletonImageLoader.get(context)
        prewarmDeclutterPreviewIndices(neighbors) { index ->
            loader.execute(
                ImageRequest.Builder(context)
                    .data(deck[index].uri)
                    .size(800, 800)
                    .crossfade(false)
                    .build()
            )
        }
    }
    val heavyReady = shouldRenderDeclutterHeavy(
        mediaSettled, dragging, reviewing, verifying
    )
    val maxTrashBatch = DECLUTTER_TRASH_BATCH_SIZE
    val batch = remember(pending) { pending.take(maxTrashBatch) }
    // #1648: Android doesn't ask about each round, so one tap is for all of them.
    val media = currentMediaManagement()
    val allAtOnce = media.state == MediaManagementState.ON
    val searchWholeLibrary = {
        confirmingLeave = null
        searchText = ""
        onSearchWholeLibrary()
    }
    fun requestLeave(wholeLibrary: Boolean = false) {
        if (verifying) return
        if (pendingCount > 0) confirmingLeave = wholeLibrary
        else if (wholeLibrary) searchWholeLibrary()
        else onExit()
    }
    // The host's Back handler is for preparing/resume/forced exits; the active
    // review owns user Back, including gestures, after the search popup closes.
    BackHandler { requestLeave() }

    LaunchedEffect(completedBatch) {
        if (completedBatch != null) {
            if (completedBatch == session.nextTrashBatch() && completedBatch.isNotEmpty()) {
                session = session.completeTrashBatch(completedBatch)
                rounds.moved += completedBatch.size
                reviewing = true
                searchText = ""
                val next = session.nextTrashBatch()
                val further = rounds.goOn && next.isNotEmpty() && media.silent()
                onBatchConsumed(session.stagedCount == 0)
                rounds.goOn = further && session.stagedCount > next.size
                if (further) onTrashRequest(next)
            } else {
                rounds.goOn = false
                android.util.Log.e("ATLAS_DECLUTTER", "Trash result does not match the current staged batch")
                // Rebuild rather than risk another request against an ambiguous deck.
                onBatchConsumed(true)
            }
        }
    }

    val leaveToLibrary = confirmingLeave
    if (leaveToLibrary != null) {
        val cancelLeave = {
            confirmingLeave = null
            searchScope = AtlasSearchScope.THIS_SCREEN
        }
        // ONE-14C (#1900): the shared confirmation; Discard keeps its old tag.
        AtlasConfirm(
            question = "Discard your choices?",
            consequence = if (pendingCount == 1) "Your 1 set-aside choice will be lost."
                else "Your $pendingCount set-aside choices will be lost.",
            actionLabel = "Discard",
            onConfirm = {
                confirmingLeave = null
                if (leaveToLibrary) searchWholeLibrary() else onExit()
            },
            onDismiss = cancelLeave,
            modifier = Modifier.testTag("atlas-declutter-leave-dialog"),
            confirmTag = "atlas-declutter-leave-search",
            cancelTag = "atlas-declutter-leave-stay"
        )
    }

    // The page and its header must inherit the same light/dark ink as other
    // gallery routes. A background modifier alone does not set LocalContentColor.
    Surface(Modifier.fillMaxSize(), color = AtlasPageColor,
        contentColor = MaterialTheme.colorScheme.onBackground) {
        Column(
            Modifier.fillMaxSize()
                .testTag("atlas-declutter-surface")
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
        AtlasGalleryHeader(
            title = if (reviewing) "Review your choices" else "Keep or delete, one by one",
            wrapTitle = true,
            headline = AtlasHeadline.Sub,
            onBack = { requestLeave() },
            backDescription = "Back",
            actions = {
                AtlasSearch(
                    query = searchText,
                    onQueryChange = { searchText = it },
                    initialScope = AtlasSearchScope.THIS_SCREEN,
                    // #1318 landscape single row keeps Move and Back beside the keyboard.
                    headerBar = false,
                    selectedScope = searchScope,
                    onScopeChange = { scope ->
                        if (scope == AtlasSearchScope.LIBRARY) {
                            if (!verifying) {
                                searchScope = AtlasSearchScope.LIBRARY
                                requestLeave(wholeLibrary = true)
                            }
                        } else {
                            searchScope = AtlasSearchScope.THIS_SCREEN
                        }
                    },
                    // Frame E: while swiping, search never filters the deck.
                    suggestionsTool = if (reviewing) null else {
                        {
                            Column(
                                Modifier.padding(horizontal = 12.dp)
                                    .testTag("atlas-declutter-search-staged-note")
                            ) {
                                Text(
                                    when (pendingCount) {
                                        0 -> "Searches what you set aside. Nothing yet."
                                        1 -> "Searches the 1 file you set aside."
                                        else -> "Searches the $pendingCount files you set aside."
                                    },
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (pendingCount > 0) TextButton(
                                    onClick = { reviewing = true },
                                    enabled = !verifying,
                                    modifier = Modifier.testTag("atlas-declutter-search-show-staged")
                                ) { Text("Show what you set aside") }
                            }
                        }
                    }
                )
            }
        )
        if (validationError != null) {
            Text(validationError, color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("atlas-declutter-validation-error"))
        }
        if (verifying) {
            LinearProgressIndicator(Modifier.fillMaxWidth()
                .testTag("atlas-declutter-verifying"))
            Text("Checking ${batch.size}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (rounds.goOn) TextButton(onClick = { rounds.goOn = false },
                modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-declutter-stop")) { Text("Stop here") }
        }
        if (onKeep != null && sourceTotal > 0) {
            Text(
                "Reviewed ${reviewedBefore + session.position} of $sourceTotal",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("atlas-declutter-progress")
            )
        }
        if (reviewing) {
            val visiblePending = scopedNamedMatches(pending, searchText) { it.name + " " + it.album }
            // #702: only the body scrolls. The counted Delete action is a sibling
            // anchored below the scrolling list in the keyboard-free area; the list
            // yields its height first, even when large text grows the action.
            // #1318: safeDrawing above does not see the keyboard when the
            // window fits it (Compose IME inset 0), and the host may or may not
            // resize. So reserve exactly the part of this viewport the keyboard
            // physically covers on screen (0 when the host already resized or
            // safeDrawing already moved it up), never the raw inset size.
            // The search popup owns a separate IME window. On S24+ landscape,
            // its visible top is 57px above the Activity review viewport bottom
            // even after safeDrawing; keep a small non-IME clearance for the
            // anchored action on top of that.
            val host by rememberHostWindowGeometry()
            var viewportBottomInHostPx by remember { mutableIntStateOf(-1) }
            val viewportObscuredDp = if (viewportBottomInHostPx < 0) 0.dp else {
                val obscuredPx = keyboardObscuredPx(
                    host.topOnScreen + viewportBottomInHostPx, host.imeTopOnScreen)
                // Round up so the action never ends a fraction of a pixel under the keyboard.
                kotlin.math.ceil(obscuredPx / LocalDensity.current.density).dp
            }
            Column(Modifier.weight(1f).fillMaxWidth()
                .onGloballyPositioned { coordinates ->
                    viewportBottomInHostPx = kotlin.math.ceil(
                        coordinates.positionInRoot().y + coordinates.size.height).toInt()
                }
                .padding(bottom = 24.dp + viewportObscuredDp)) {
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth().testTag("atlas-declutter-review-body"),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(bottom = 8.dp)
                ) {
                    item {
                        Text("$pendingCount set aside", style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onBackground)
                        Text(readableBytes(session.stagedBytes()), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    // S1/S2: a plain centered message, never a fake search hit.
                    if (visiblePending.isEmpty()) {
                        item {
                            Box(Modifier.fillParentMaxHeight(0.65f).fillMaxWidth(),
                                contentAlignment = Alignment.Center) {
                                Column(Modifier.testTag("atlas-declutter-search-empty"),
                                    horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        if (pending.isEmpty()) "Nothing set aside yet"
                                        else "Nothing you set aside matches",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onBackground
                                    )
                                    Text(
                                        if (pending.isEmpty()) "Swipe left on a photo to set it aside."
                                        else "Clear the search to see all ${pending.size}.",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    } else {
                        itemsIndexed(visiblePending, key = { _, media -> media.uri }) { index, media ->
                            if (!allAtOnce && searchText.isBlank() && index == maxTrashBatch) {
                                Text("Remaining ${pendingCount - maxTrashBatch}",
                                    style = MaterialTheme.typography.titleMedium)
                            }
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                    .padding(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                MediaPreview(media, Modifier.size(64.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .testTag("atlas-declutter-thumbnail"), ContentScale.Crop, 160)
                                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                                    Text(media.name,
                                        color = MaterialTheme.colorScheme.onSurface)
                                    Text(readableBytes(media.sizeBytes),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                TextButton(
                                    enabled = !verifying,
                                    onClick = {
                                        session = session.unstage(media.uri)
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp).semantics {
                                        contentDescription = "Remove from list: ${media.name}"
                                    }
                                ) { Text("Remove") }
                            }
                        }
                    }
                    if (pending.size > maxTrashBatch && searchText.isNotBlank()) {
                        item { Text(if (allAtOnce) "Clear the search to delete all $pendingCount files."
                            else "Clear the search to review the next 200 files.") }
                    }
                    // In short landscape windows this action stays reachable
                    // via the same scroll, instead of compressing the primary CTA.
                    item {
                        TextButton(onClick = { reviewing = false }, enabled = !verifying) {
                            Text("Return to swiping")
                        }
                    }
                }
                // The list yields available height to the counted Delete target.
                if (!trashSupported) {
                    Text("Moving to Trash needs Android 11 or newer. Keep and Skip still work.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp).testTag("atlas-declutter-trash-unsupported"))
                }
                Button(
                    onClick = { if (!verifying) {
                        // Only what the button said: a "200 of 450" never deletes 450, also when
                        // Android's setting was turned on after the button was drawn.
                        rounds.goOn = allAtOnce && pendingCount > batch.size && media.silent()
                        rounds.moved = 0
                        onTrashRequest(batch)
                    } },
                    enabled = trashSupported && !verifying && batch.isNotEmpty() &&
                        (pending.size <= maxTrashBatch || searchText.isBlank()),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .testTag("atlas-declutter-trash")
                ) { Text(if (pendingCount > maxTrashBatch && !allAtOnce) "Delete ${batch.size} of $pendingCount"
                    else "Delete $pendingCount") }
            }
        } else if (current == null && pendingCount == 0 && session.unmarked.isEmpty() && !session.hasCommittedTrash && onKeep != null && onRestartSource != null) {
            // The last photo was kept in this session: same completed state as a reopen.
            DeclutterCompletedBody(
                total = sourceTotal,
                onExit = onExit,
                onRestart = { confirmingRestart = true },
                modifier = Modifier.weight(1f).fillMaxWidth().testTag("atlas-declutter-complete")
            )
            if (confirmingRestart) {
                DeclutterResetDialog(
                    kept = sourceTotal,
                    onConfirm = { confirmingRestart = false; onRestartSource() },
                    onCancel = { confirmingRestart = false }
                )
            }
        } else if (current == null) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (session.unmarked.isNotEmpty()) "Review paused" else "Folder review complete",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground)
                    Text(if (session.unmarked.isNotEmpty()) "Removed choices remain undecided when you reopen this review."
                        else "${pendingCount} set aside for review",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Button(onClick = { reviewing = true },
                modifier = Modifier.fillMaxWidth().testTag("atlas-declutter-review")) {
                Text("Review set aside (${pendingCount})")
            }
            TextButton(onClick = { undoLast() },
                enabled = !verifying && session.lastDecision != null) { Text("Undo last decision") }
        } else if (compare != null) {
            val state = compare!!
            val compareItems = remember(state.uris, CatalogSourceKey(deck)) {
                upcoming.map { deck[it] }
            }
            val hint = remember(state.uris) {
                compareAdvisor.advise(state.uris).also {
                    android.util.Log.i("ATLAS_DECLUTTER", "compare hint for ${state.uris.size} items: $it")
                }
            }
            DeclutterCompareBody(
                items = compareItems,
                state = state,
                hint = hint,
                canAddNext = upcoming.size > state.uris.size,
                enabled = !verifying,
                onState = { compare = it },
                onAddNext = {
                    upcoming.getOrNull(state.uris.size)?.let { compare = state.including(deck[it].uri) }
                },
                onKeepAll = { applyCompare(keepAll = true) },
                onKeepSelected = { applyCompare(keepAll = false) },
                onCancel = { compare = null },
                modifier = Modifier.weight(1f).fillMaxWidth()
            )
        } else {
            Text(
                "${current.name}, ${readableBytes(current.sizeBytes)}" +
                (if (current.isVideo) ", video" else ""),
                maxLines = 2, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Box(Modifier.fillMaxWidth().weight(1f).heightIn(min = 120.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.fillMaxSize()
                        .clip(RoundedCornerShape(22.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .graphicsLayer { translationX = dragX }
                        .pointerInput(current.uri, session.position, verifying) {
                            if (!verifying) detectHorizontalDragGestures(
                                onDragStart = { dragging = true },
                                onDragCancel = { dragX = 0f; dragging = false },
                                onDragEnd = {
                                    val delta = dragX
                                    dragX = 0f
                                    dragging = false
                                    if (delta < -threshold || delta > threshold) {
                                        if (deck.getOrNull(session.position) != null) {
                                            decide(delta < 0f)
                                            onSwipePerformed?.invoke()
                                        }
                                    }
                                },
                                onHorizontalDrag = { change, amount ->
                                    change.consume()
                                    dragX += amount
                                }
                            )
                        }
                        .testTag("atlas-declutter-card")
                ) {
                    if (current.isVideo) {
                        if (heavyReady) {
                            VideoPage(current.uri)
                        } else {
                            Box(
                                Modifier.fillMaxSize()
                                    .testTag("atlas-declutter-video-poster"),
                                contentAlignment = Alignment.Center
                            ) {
                                MediaPreview(current, Modifier.fillMaxSize(),
                                    ContentScale.Fit, 800)
                                Icon(
                                    Icons.Filled.PlayArrow,
                                    contentDescription = "Video preview",
                                    modifier = Modifier.size(64.dp),
                                    tint = Color.White
                                )
                            }
                        }
                    } else {
                        // Let Coil show the inexpensive prefetched preview
                        // immediately. A stationary card upgrades to a
                        // sharper image after the gesture settles.
                        Box(Modifier.fillMaxSize()
                            .testTag("atlas-declutter-photo-progressive")) {
                            MediaPreview(current, Modifier.fillMaxSize(),
                                ContentScale.Fit, 800)
                            if (heavyReady) {
                                MediaPreview(current, Modifier.fillMaxSize()
                                    .testTag("atlas-declutter-photo-hires"),
                                    ContentScale.Fit, 1600)
                            }
                        }
                    }
                }
            }
            if (filing != null && filingOpen) {
                DeclutterFilingPanel(
                    media = current,
                    host = filing,
                    chosen = filingChoice,
                    onChoose = { filingChoice = it },
                    onClose = { filingOpen = false },
                    enabled = !verifying
                )
            } else {
            Row(Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { decide(true) },
                    enabled = !verifying,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("atlas-declutter-discard")
                ) {
                    Text("Set aside")
                }
                Button(
                    onClick = { decide(false) },
                    enabled = !verifying,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("atlas-declutter-keep")
                ) {
                    Text("Keep")
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(
                    enabled = !verifying && session.lastDecision != null,
                    onClick = { undoLast() },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-declutter-undo")
                ) { Text("Undo") }
                TextButton(onClick = { reviewing = true },
                    enabled = !verifying,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-declutter-review")) {
                    Text("Review set aside (${pendingCount})")
                }
            }
            // TIDY-1C (#944): Compare and File sit under the original row, by the thumb.
            val canCompare = compareSimilar && upcoming.size >= 2
            if (canCompare || filing != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    if (canCompare) {
                        TextButton(onClick = { openCompare() },
                            enabled = !verifying,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-declutter-compare-open")) {
                            Text("Compare similar")
                        }
                    }
                    if (filing != null) {
                        TextButton(onClick = { filingOpen = true },
                            enabled = !verifying,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-declutter-file-open")) {
                            Text("File to folder")
                        }
                    }
                }
            }
            }
        }
        }
    }
}
