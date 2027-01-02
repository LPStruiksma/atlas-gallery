package nl.atlas.gallery.featuretrash

import android.app.Activity
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.atlas.gallery.MediaManagementState
import nl.atlas.gallery.PhotosOrderLine
import nl.atlas.gallery.currentMediaManagement
import nl.atlas.gallery.order
import nl.atlas.gallery.rememberGridSort
import nl.atlas.gallery.featuredesign.AtlasConfirm
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasHeaderMenuItem
import nl.atlas.gallery.featuredesign.LocalAtlasBottomChrome
import nl.atlas.gallery.featuredesign.AtlasGalleryLoading
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.aboveResultCards
import nl.atlas.gallery.featureorganization.SelectionCheckCircle

/** One user-confirmed scope, frozen at the tap and walked one request to Android per batch. */
private data class TrashRun(
    val op: TrashOp,
    val batches: List<List<String>>,
    val index: Int = 0,
    val done: Int = 0,
    val skipped: Int = 0,
    val submitted: List<String> = emptyList(),
    /** The user said yes to Atlas's own question for all of it (#1648). */
    val confirmed: Boolean = false
) {
    val total get() = batches.sumOf { it.size }
    val left get() = batches.drop(index).sumOf { it.size }
}

/**
 * Render seed for the state-matrix renders (JVM and emulator): starts the
 * screen in a state a person reaches by tapping. Never set in production.
 */
data class TrashSeed(
    val selected: Set<String> = emptySet(),
    val selectMode: Boolean = false,
    val previewUri: String? = null,
    val message: String? = null,
    val againOp: TrashOp? = null,
    val againUris: List<String> = emptyList()
)

/** What a finished run left in Trash, offered as "Restore again, N items". */
private data class TrashLeftover(val op: TrashOp, val uris: List<String>)

/**
 * TRASH-1 (#1188): Android's Trash, shown under existing access (frames:
 * docs/design/TRASH1_PREFLIGHT.md). Restore and Delete forever are requests to
 * Android, which asks about each batch in its own window. When Android lets Atlas
 * manage media there is no such window (#1648): Atlas then asks once itself before
 * anything is deleted for good, and the batches follow each other. Success is read
 * back from the provider, never inferred from the answer. API 30+ only; the caller
 * does not offer the entry on API 29.
 */
@RequiresApi(Build.VERSION_CODES.R)
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrashScreen(
    onClose: () -> Unit,
    /** The gallery and viewer requery after every provider result. */
    onChanged: () -> Unit,
    /** The host hides its slab while Trash's own bar (selection or preview) is up. */
    onOwnBarChange: (Boolean) -> Unit = {},
    tileRenderer: @Composable (TrashItem, Modifier) -> Unit,
    previewRenderer: @Composable (TrashItem, Modifier) -> Unit,
    modifier: Modifier = Modifier,
    /** Limited access: Android's own picker to allow more photos; null hides the button. */
    onChooseMore: (() -> Unit)? = null,
    /** Requery when this changes (the media grant after Choose more photos). */
    refreshSignal: Any? = null,
    nowSeconds: () -> Long = { System.currentTimeMillis() / 1000L },
    /** Tests and renders inject a load; production reads MediaStore. */
    loader: (suspend () -> TrashLoad)? = null,
    seed: TrashSeed? = null
) {
    val context = LocalContext.current
    val repo = remember(context) { TrashRepository(context.applicationContext) }
    val media = currentMediaManagement()
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var load by remember { mutableStateOf<TrashLoad>(TrashLoad.Loading) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var selectMode by remember { mutableStateOf(seed?.selectMode == true) }
    var selected by remember { mutableStateOf(seed?.selected.orEmpty()) }
    var preview by remember { mutableStateOf<TrashItem?>(null) }
    var seedPreview by remember { mutableStateOf(seed?.previewUri) }
    var run by remember { mutableStateOf<TrashRun?>(null) }
    var awaitingContinue by remember { mutableStateOf(false) }
    /** What Atlas's own question is open for; nothing is submitted before its yes. */
    var question by remember { mutableStateOf<TrashRun?>(null) }
    var stopAsked by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf(seed?.message) }
    var leftover by remember {
        mutableStateOf(seed?.againOp?.let { TrashLeftover(it, seed.againUris) })
    }
    // SORT-1T (#2139): the order only changes what the grid draws. Restore, Delete
    // forever and Select all keep reading [items], so they never depend on it.
    val sort = rememberGridSort(trashSort)
    val gridState = rememberLazyStaggeredGridState()
    val items = (load as? TrashLoad.Items)?.items.orEmpty()
    // A new order starts at its first item, also from halfway down the old one.
    val order = sort.order(items, toTop = { gridState.requestScrollToItem(0) }) { it.asSortRecord() }

    LaunchedEffect(reloadKey, refreshSignal) {
        if (load !is TrashLoad.Items) load = TrashLoad.Loading
        val next = loader?.invoke() ?: withContext(Dispatchers.IO) { repo.load() }
        load = next
        val visible = (next as? TrashLoad.Items)?.items.orEmpty().map { it.uri }.toSet()
        selected = selected intersect visible
        seedPreview?.let { uri -> preview = (next as? TrashLoad.Items)?.items?.firstOrNull { it.uri == uri } }
        seedPreview = null
        if (preview?.uri !in visible) preview = null
        leftover = leftover?.let { l -> l.copy(uris = l.uris.filter { it in visible }) }
            ?.takeIf { it.uris.isNotEmpty() }
    }

    fun finish(r: TrashRun, cancelled: Boolean, reason: String? = null, left: List<String> = emptyList()) {
        val remaining = r.total - r.done - r.skipped
        message = TrashPlan.outcome(r.op, cancelled, r.done, remaining, r.skipped, reason)
        leftover = if (!cancelled && left.isNotEmpty()) TrashLeftover(r.op, left) else null
        run = null
        awaitingContinue = false
        stopAsked = false
        busy = false
        if (!cancelled && r.done > 0) media.offer.succeeded()
    }

    // Read right before anything is deleted for good: Android's setting can change at any moment.
    fun mustAsk(r: TrashRun) = r.op == TrashOp.DELETE_FOREVER && !r.confirmed && media.silent()

    // The launcher's callback and this function call each other.
    val submit = remember { arrayOf<(TrashRun) -> Unit>({}) }

    val consent = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) media.answeredYes()
        val r = run ?: run { busy = false; reloadKey++; onChanged(); return@rememberLauncherForActivityResult }
        scope.launch {
            val after = withContext(Dispatchers.IO) { repo.states(r.submitted) }
            val ok = TrashPlan.succeeded(r.op, r.submitted, after)
            val stillTrashed = r.submitted.filter { after[it] == TrashRowState.TRASHED }
            val next = r.copy(done = r.done + ok.size, submitted = emptyList())
            selected = selected - ok.toSet()
            if (selected.isEmpty()) selectMode = false
            reloadKey++
            onChanged()
            val cancelled = result.resultCode != Activity.RESULT_OK
            // Android said done but some rows did not change: stop, say so with the
            // provider's view of each row, and offer to retry only those.
            val partial = !cancelled && ok.size < r.submitted.size
            if (cancelled || partial || stopAsked || next.index + 1 >= next.batches.size) {
                val reason = if (partial) "Android returned OK, but " +
                    after.filterKeys { it in r.submitted && it !in ok }.values
                        .groupingBy { it }.eachCount().entries
                        .joinToString { (state, n) -> "$n ${state.name.lowercase()}" } +
                    " after the request" else media.refusal(result.resultCode)
                finish(next, cancelled, reason, stillTrashed)
            } else {
                val further = next.copy(index = next.index + 1)
                run = further
                message = TrashPlan.outcome(r.op, false, next.done,
                    next.total - next.done - next.skipped, next.skipped)
                if (media.silent() && !mustAsk(further)) submit[0](further)
                else {
                    // Android asks about every further batch, so each is the user's own next step.
                    awaitingContinue = true
                    busy = false
                }
            }
        }
    }

    fun submitCurrent(r: TrashRun) {
        busy = true
        awaitingContinue = false
        scope.launch {
            val batch = r.batches[r.index]
            val states = withContext(Dispatchers.IO) { repo.states(batch) }
            val valid = TrashPlan.submittable(batch, states)
            val skipped = r.skipped + (batch.size - valid.size)
            // Tapped while this part was being read: nothing of it was asked of Android yet.
            if (stopAsked) { finish(r, false); return@launch }
            if (valid.isEmpty()) {
                val next = r.copy(skipped = skipped)
                if (r.index + 1 >= r.batches.size) finish(next, false)
                else submitCurrent(next.copy(index = r.index + 1))
                return@launch
            }
            val withBatch = r.copy(skipped = skipped, submitted = valid)
            try {
                val pending = withContext(Dispatchers.IO) { repo.request(r.op, valid) }
                // Android opens nothing for an app in the background, and there anything can happen to
                // these items: on the return they are read again.
                if (!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    owner.lifecycle.withResumed { }
                    submitCurrent(r)
                    return@launch
                }
                // Turned on since the tap: Android's window is no longer there to stop this.
                if (mustAsk(r)) { busy = false; question = r; return@launch }
                run = withBatch
                consent.launch(IntentSenderRequest.Builder(pending.intentSender).build())
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (e: Exception) {
                android.util.Log.w("AtlasTrash", "consent request failed", e)
                finish(withBatch.copy(submitted = emptyList()), false,
                    "Android could not open its dialog ($e)", valid)
                reloadKey++
            }
        }
    }

    submit[0] = ::submitCurrent

    /** The one way in for a new run, a further batch and a yes: with Atlas's question first where it must. */
    fun proceed(r: TrashRun) {
        if (busy || question != null) return
        if (mustAsk(r)) { question = r; return }
        if (run == null) { message = null; leftover = null }
        submitCurrent(r)
    }

    fun start(op: TrashOp, visibleUris: List<String>) {
        if (busy || run != null) return // single flight
        val frozen = TrashPlan.freeze(visibleUris)
        if (frozen.isEmpty()) return
        proceed(TrashRun(op, TrashPlan.batches(frozen)))
    }

    question?.let { r ->
        AtlasConfirm(
            question = TrashPlan.foreverQuestion(r.left),
            consequence = "This can't be undone.",
            actionLabel = "Delete forever",
            onConfirm = { question = null; proceed(r.copy(confirmed = true)) },
            // Between two batches the choice to go on or stop comes back.
            onDismiss = { question = null; awaitingContinue = run != null },
            modifier = Modifier.testTag("atlas-trash-forever-question"),
            confirmTag = "atlas-trash-forever-confirm",
            cancelTag = "atlas-trash-forever-cancel")
    }

    val selecting = selectMode || selected.isNotEmpty()
    fun clearSelection() { selected = emptySet(); selectMode = false }
    val latestOwnBarChange by rememberUpdatedState(onOwnBarChange)
    val ownBar = selecting || preview != null
    LaunchedEffect(ownBar) { latestOwnBarChange(ownBar) }
    DisposableEffect(Unit) { onDispose { latestOwnBarChange(false) } }
    BackHandler {
        when {
            preview != null -> preview = null
            selecting -> clearSelection()
            else -> onClose()
        }
    }

    preview?.let { item ->
        TrashPreview(item, previewRenderer,
            expiry = TrashPlan.expiryLabel(item.expiresAtSeconds, nowSeconds()),
            busy = busy || run != null,
            onBack = { preview = null },
            onRestore = { start(TrashOp.RESTORE, listOf(item.uri)) },
            onDelete = { start(TrashOp.DELETE_FOREVER, listOf(item.uri)) })
        return
    }

    val now = nowSeconds()
    // A media key is one run of tiles without section headers. Null: no order to draw yet.
    val sections: List<Pair<String?, List<TrashItem>>>? = order?.let {
        remember(it.items, it.selection, it.flat, now / 3600) {
            if (it.flat) listOf(null to it.items) else trashSections(it.items, it.selection.direction, now)
        }
    }
    val idle = !busy && run == null
    // #1648: its parts follow each other by themselves, until Stop.
    val goesOnByItself = media.state == MediaManagementState.ON && (run?.batches?.size ?: 0) > 1
    // The result line stays visible while a selection is kept (a cancelled consent keeps it).
    val headShown = !selecting || message != null || awaitingContinue || goesOnByItself
    // A selection has no head. One that comes back during a run, with its Stop or Continue, is put
    // above the first photo, so out of sight: go there.
    LaunchedEffect(headShown) { if (headShown && run != null) gridState.requestScrollToItem(0) }
    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
        .testTag("atlas-trash")) {
        AtlasGalleryHeader(
            title = if (selecting) "${selected.size} selected" else "Trash",
            headline = if (selecting) AtlasHeadline.Sub else AtlasHeadline.Page,
            secondary = if (!selecting && items.isNotEmpty()) itemCount(items.size) else null,
            onBack = { if (selecting) clearSelection() else onClose() },
            backDescription = if (selecting) "Cancel selection" else "Back",
            backIcon = if (selecting) Icons.Filled.Close else Icons.AutoMirrored.Filled.ArrowBack,
            menuItems = if (!selecting && items.isNotEmpty()) listOf(
                AtlasHeaderMenuItem("Select", "atlas-trash-select", onClick = { selectMode = true })
            ) else emptyList(),
            orderLine = if (!selecting && items.isNotEmpty()) ({ PhotosOrderLine(sort) }) else null,
            actions = {
                if (selecting) {
                    val all = items.isNotEmpty() && selected.size == items.size
                    TextButton(
                        onClick = { selected = if (all) emptySet() else items.map { it.uri }.toSet() },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-trash-select-all")
                    ) { Text(if (all) "Deselect all" else "Select all") }
                }
            })
        when (val l = load) {
            TrashLoad.Loading -> AtlasGalleryLoading("Loading Trash…")
            TrashLoad.Empty -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(AtlasSpace.Gutter)) {
                    Text("Trash is empty.", style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.testTag("atlas-trash-empty"))
                    message?.let { TrashMessage(it) }
                }
            }
            is TrashLoad.Error -> Column(Modifier.fillMaxSize().padding(AtlasSpace.Gutter),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.Start) {
                Text("Trash could not load.", style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.testTag("atlas-trash-error"))
                Text(l.reason, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp).testTag("atlas-trash-error-reason"))
                Button(onClick = { reloadKey++ },
                    modifier = Modifier.padding(top = 16.dp).heightIn(min = 48.dp)
                        .testTag("atlas-trash-retry")) { Text("Try again") }
            }
            is TrashLoad.Items -> {
                val overBar = PaddingValues(start = AtlasSpace.Gutter, end = AtlasSpace.Gutter,
                    bottom = LocalAtlasBottomChrome.current + 8.dp).aboveResultCards()
                // Reopened (also after a rotation) in a media key: the first order is still being worked
                // out. A grid drawn without its tiles would forget the place it is reopened at.
                if (sections == null) Box(Modifier.weight(1f)) { AtlasGalleryLoading("Loading Trash…") }
                else LazyVerticalStaggeredGrid(
                    state = gridState,
                    columns = StaggeredGridCells.Fixed(3),
                    contentPadding = if (selecting) PaddingValues(start = AtlasSpace.Gutter, end = AtlasSpace.Gutter,
                        bottom = 8.dp) else overBar,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalItemSpacing = 2.dp,
                    modifier = Modifier.weight(1f).testTag("atlas-trash-grid")
                ) {
                    if (headShown) item(key = "trash-head", span = StaggeredGridItemSpan.FullLine) {
                        // A flat order has no section title to keep its first tiles off the rule.
                        Column(Modifier.fillMaxWidth()
                            .padding(top = 8.dp, bottom = if (sections.firstOrNull()?.first == null) 8.dp else 0.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (!selecting && l.limited) {
                                Text("Showing Trash only for the photos and videos you allowed Atlas to see.",
                                    style = MaterialTheme.typography.bodyLarge,
                                    modifier = Modifier.testTag("atlas-trash-limited"))
                                if (onChooseMore != null) Button(onClick = onChooseMore,
                                    modifier = Modifier.heightIn(min = 48.dp)
                                        .testTag("atlas-trash-choose-more")) { Text("Choose more photos") }
                            }
                            message?.let { TrashMessage(it) }
                            if (awaitingContinue) run?.let { r ->
                                val n = r.batches[r.index].size
                                Button(onClick = { proceed(r) }, enabled = !busy,
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-trash-continue")) {
                                    Text(if (r.op == TrashOp.RESTORE) "Restore, ${itemCount(n)}"
                                        else "Delete forever, ${itemCount(n)}")
                                }
                                OutlinedButton(onClick = { finish(r, cancelled = false) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-trash-stop")) {
                                    Text("Stop here")
                                }
                            }
                            else if (goesOnByItself) OutlinedButton(
                                onClick = { stopAsked = true }, enabled = !stopAsked,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-trash-stop")) {
                                Text("Stop here")
                            }
                            if (!selecting) leftover?.let { left ->
                                Button(onClick = { start(left.op, left.uris) }, enabled = idle,
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-trash-again")) {
                                    Text(TrashPlan.againLabel(left.op, left.uris.size))
                                }
                            }
                            if (!selecting && items.isNotEmpty() && !awaitingContinue) OutlinedButton(
                                enabled = idle,
                                onClick = { start(TrashOp.DELETE_FOREVER, items.map { it.uri }) },
                                modifier = Modifier.heightIn(min = 48.dp)
                                    .testTag("atlas-trash-empty-action")
                                    .semantics {
                                        contentDescription =
                                            "Empty Trash, delete ${itemCount(items.size)} forever"
                                    }
                            ) { Text(TrashPlan.emptyLabel(items.size)) }
                            if (!selecting && items.isEmpty()) Text("No photos or videos in Trash that Atlas can show.",
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.testTag("atlas-trash-none-visible"))
                            if (!selecting) HorizontalDivider()
                        }
                    }
                    sections.forEach { (title, rows) ->
                        if (title != null) item(key = "section-$title", span = StaggeredGridItemSpan.FullLine) {
                            Column(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 10.dp)
                                .semantics(mergeDescendants = true) { heading() }
                                .testTag("atlas-trash-section")) {
                                Text(title, style = MaterialTheme.typography.headlineSmall,
                                    color = MaterialTheme.colorScheme.onBackground)
                                Text(TrashPlan.kindsLabel(rows.count { !it.isVideo }, rows.count { it.isVideo }),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        items(rows, key = { it.uri }) { item ->
                            TrashTile(item, title ?: TrashPlan.expiryLabel(item.expiresAtSeconds, now),
                                selecting, item.uri in selected, tileRenderer,
                                onClick = {
                                    if (selecting) selected =
                                        if (item.uri in selected) selected - item.uri else selected + item.uri
                                    else preview = item
                                },
                                onLongClick = { selected = selected + item.uri })
                        }
                    }
                }
                if (selecting) {
                    val chosen = items.filter { it.uri in selected }.map { it.uri }
                    ActionBar(chosen.size, !idle || chosen.isEmpty(),
                        onRestore = { start(TrashOp.RESTORE, chosen) },
                        onDelete = { start(TrashOp.DELETE_FOREVER, chosen) })
                }
            }
        }
    }
}

private fun itemCount(n: Int) = if (n == 1) "1 item" else "$n items"

@Composable
private fun TrashMessage(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.padding(vertical = 4.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("atlas-trash-message"))
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TrashTile(
    item: TrashItem,
    expiry: String,
    selecting: Boolean,
    isSelected: Boolean,
    renderer: @Composable (TrashItem, Modifier) -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val kind = if (item.isVideo) "Video" else "Photo"
    Box(
        Modifier.fillMaxWidth().aspectRatio(ratio(item))
            .clip(RoundedCornerShape(4.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
                onClickLabel = if (selecting) "Toggle selection" else "Open",
                onLongClickLabel = "Select",
                role = Role.Button)
            .semantics {
                contentDescription = "$kind in Trash. $expiry" +
                    (item.durationMs?.let { ", " + TrashPlan.durationLabel(it) } ?: "")
                if (selecting) stateDescription = if (isSelected) "Selected" else "Not selected"
            }
            .testTag("atlas-trash-tile")
    ) {
        renderer(item, Modifier.fillMaxSize())
        if (item.isVideo) Row(
            Modifier.align(Alignment.BottomStart).padding(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White,
                modifier = Modifier.size(16.dp))
            item.durationMs?.let {
                Text(TrashPlan.durationLabel(it), color = Color.White,
                    style = MaterialTheme.typography.labelMedium.copy(
                        shadow = Shadow(Color.Black.copy(alpha = .6f), blurRadius = 4f)))
            }
        }
        if (selecting) SelectionCheckCircle(isSelected,
            Modifier.align(Alignment.TopEnd).padding(6.dp))
    }
}

/** Restore (lapis, the one primary) and "Delete forever, N" in the thumb zone; stacked at large font. */
@Composable
private fun ActionBar(count: Int, disabled: Boolean, onRestore: () -> Unit, onDelete: () -> Unit) {
    val stack = LocalDensity.current.fontScale > 1.5f
    val restore = @Composable { m: Modifier ->
        Button(onClick = onRestore, enabled = !disabled,
            modifier = m.heightIn(min = 48.dp).testTag("atlas-trash-restore")
                .semantics { contentDescription = "Restore ${itemCount(count)}" }) { Text("Restore") }
    }
    val delete = @Composable { m: Modifier ->
        OutlinedButton(onClick = onDelete, enabled = !disabled,
            modifier = m.heightIn(min = 48.dp).testTag("atlas-trash-delete")
                .semantics { contentDescription = "Delete ${itemCount(count)} forever" }) {
            Text("Delete forever, $count")
        }
    }
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)
        .padding(PaddingValues().aboveResultCards())) {
        HorizontalDivider()
        if (stack) Column(Modifier.fillMaxWidth().navigationBarsPadding()
            .padding(horizontal = AtlasSpace.Gutter, vertical = 8.dp)
            .testTag("atlas-trash-actions"),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            restore(Modifier.fillMaxWidth()); delete(Modifier.fillMaxWidth())
        } else Row(Modifier.fillMaxWidth().navigationBarsPadding()
            .padding(horizontal = AtlasSpace.Gutter, vertical = 8.dp)
            .testTag("atlas-trash-actions"),
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            restore(Modifier.weight(1f)); delete(Modifier.weight(1f))
        }
    }
}

@Composable
private fun TrashPreview(
    item: TrashItem,
    renderer: @Composable (TrashItem, Modifier) -> Unit,
    expiry: String,
    busy: Boolean,
    onBack: () -> Unit,
    onRestore: () -> Unit,
    onDelete: () -> Unit
) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
        .testTag("atlas-trash-preview")) {
        AtlasGalleryHeader(title = if (item.isVideo) "Video" else "Photo",
            headline = AtlasHeadline.Sub, subtitle = expiry, onBack = onBack)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            renderer(item, Modifier.fillMaxSize())
        }
        Row(Modifier.fillMaxWidth().padding(PaddingValues().aboveResultCards()).navigationBarsPadding()
            .padding(horizontal = AtlasSpace.Gutter, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onRestore, enabled = !busy,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    .testTag("atlas-trash-preview-restore")) { Text("Restore") }
            OutlinedButton(onClick = onDelete, enabled = !busy,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    .testTag("atlas-trash-preview-delete")) { Text("Delete forever") }
        }
    }
}

private fun ratio(item: TrashItem): Float =
    if (item.width > 0 && item.height > 0)
        (item.width.toFloat() / item.height).coerceIn(0.4f, 2.5f) else 1f
