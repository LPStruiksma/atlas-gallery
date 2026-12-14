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
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasGalleryLoading
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featureorganization.SelectionCheckCircle

/** One user-confirmed scope, frozen at the tap and walked one consent per batch. */
private data class TrashRun(
    val op: TrashOp,
    val batches: List<List<String>>,
    val index: Int = 0,
    val done: Int = 0,
    val skipped: Int = 0,
    val submitted: List<String> = emptyList()
) {
    val total get() = batches.sumOf { it.size }
    val remainingAfterCurrent get() = batches.drop(index + 1).sumOf { it.size }
}

/**
 * TRASH-1 (#1188): Android's Trash, shown under existing access. Restore and
 * Delete forever always go through Android's own consent; Atlas adds no dialog
 * on top. Success is read back from the provider, never inferred from the dialog.
 * API 30+ only; the caller does not offer the entry on API 29.
 */
@RequiresApi(Build.VERSION_CODES.R)
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrashScreen(
    onClose: () -> Unit,
    /** The gallery and viewer requery after every provider result. */
    onChanged: () -> Unit,
    tileRenderer: @Composable (TrashItem, Modifier) -> Unit,
    previewRenderer: @Composable (TrashItem, Modifier) -> Unit,
    modifier: Modifier = Modifier,
    nowSeconds: () -> Long = { System.currentTimeMillis() / 1000L }
) {
    val context = LocalContext.current
    val repo = remember(context) { TrashRepository(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var load by remember { mutableStateOf<TrashLoad>(TrashLoad.Loading) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var preview by remember { mutableStateOf<TrashItem?>(null) }
    var run by remember { mutableStateOf<TrashRun?>(null) }
    var awaitingContinue by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(reloadKey) {
        if (load !is TrashLoad.Items) load = TrashLoad.Loading
        val next = withContext(Dispatchers.IO) { repo.load() }
        load = next
        val visible = (next as? TrashLoad.Items)?.items.orEmpty().map { it.uri }.toSet()
        selected = selected intersect visible
        if (preview?.uri !in visible) preview = null
    }

    fun finish(r: TrashRun, cancelled: Boolean) {
        val remaining = r.total - r.done - r.skipped
        message = TrashPlan.outcome(r.op, cancelled, r.done, remaining, r.skipped)
        run = null
        awaitingContinue = false
        busy = false
    }

    val consent = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val r = run ?: run { busy = false; reloadKey++; onChanged(); return@rememberLauncherForActivityResult }
        scope.launch {
            val after = withContext(Dispatchers.IO) { repo.states(r.submitted) }
            val ok = TrashPlan.succeeded(r.op, r.submitted, after)
            val unchanged = r.submitted.size - ok.size
            val next = r.copy(done = r.done + ok.size, submitted = emptyList())
            selected = selected - ok.toSet()
            reloadKey++
            onChanged()
            // Cancelled, or a provider failure (OK but nothing changed): stop, no further batches.
            val failed = result.resultCode != Activity.RESULT_OK || (unchanged > 0 && ok.isEmpty())
            if (failed || next.index + 1 >= next.batches.size) {
                finish(next, cancelled = result.resultCode != Activity.RESULT_OK)
            } else {
                // Every further batch is an explicit, separate consent.
                run = next.copy(index = next.index + 1)
                awaitingContinue = true
                busy = false
                message = TrashPlan.outcome(r.op, false, next.done,
                    next.total - next.done - next.skipped, next.skipped)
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
            if (valid.isEmpty()) {
                val next = r.copy(skipped = skipped)
                if (r.index + 1 >= r.batches.size) finish(next, false)
                else submitCurrent(next.copy(index = r.index + 1))
                return@launch
            }
            val withBatch = r.copy(skipped = skipped, submitted = valid)
            try {
                val pending = withContext(Dispatchers.IO) { repo.request(r.op, valid) }
                run = withBatch
                consent.launch(IntentSenderRequest.Builder(pending.intentSender).build())
            } catch (_: Exception) {
                finish(withBatch.copy(submitted = emptyList()), false)
                message = "Android could not open its dialog. " + (message ?: "")
                reloadKey++
            }
        }
    }

    fun start(op: TrashOp, visibleUris: List<String>) {
        if (busy || run != null) return // single flight
        val frozen = TrashPlan.freeze(visibleUris)
        if (frozen.isEmpty()) return
        message = null
        submitCurrent(TrashRun(op, TrashPlan.batches(frozen)))
    }

    val selecting = selected.isNotEmpty()
    BackHandler {
        when {
            preview != null -> preview = null
            selecting -> selected = emptySet()
            else -> onClose()
        }
    }

    preview?.let { item ->
        TrashPreview(item, previewRenderer,
            expiry = TrashPlan.expiryLabel(item.expiresAtSeconds, nowSeconds()),
            busy = busy,
            onBack = { preview = null },
            onRestore = { start(TrashOp.RESTORE, listOf(item.uri)) },
            onDelete = { start(TrashOp.DELETE_FOREVER, listOf(item.uri)) })
        return
    }

    val items = (load as? TrashLoad.Items)?.items.orEmpty()
    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
        .testTag("atlas-trash")) {
        AtlasGalleryHeader(
            title = if (selecting) "${selected.size} selected" else "Trash",
            onBack = { if (selecting) selected = emptySet() else onClose() },
            backDescription = if (selecting) "Cancel selection" else "Back")
        if (!selecting && items.isNotEmpty()) {
            TextButton(
                enabled = !busy && run == null,
                onClick = { start(TrashOp.DELETE_FOREVER, items.map { it.uri }) },
                modifier = Modifier.padding(horizontal = AtlasSpace.Gutter)
                    .heightIn(min = 48.dp).testTag("atlas-trash-empty-action")
                    .semantics { contentDescription = "Empty Trash, delete ${items.size} items forever" }
            ) {
                Text(TrashPlan.emptyLabel(items.size), color = MaterialTheme.colorScheme.error)
            }
        }
        HorizontalDivider()
        message?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = AtlasSpace.Gutter, vertical = 8.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag("atlas-trash-message"))
        }
        if (awaitingContinue) run?.let { r ->
            val n = r.batches[r.index].size
            Button(onClick = { submitCurrent(r) }, enabled = !busy,
                modifier = Modifier.padding(horizontal = AtlasSpace.Gutter)
                    .heightIn(min = 48.dp).testTag("atlas-trash-continue")) {
                Text(if (r.op == TrashOp.RESTORE) "Restore next $n" else "Delete next $n forever")
            }
            TextButton(onClick = { finish(r, cancelled = false) },
                modifier = Modifier.padding(horizontal = AtlasSpace.Gutter).heightIn(min = 48.dp)
                    .testTag("atlas-trash-stop")) { Text("Stop here") }
        }
        when (val l = load) {
            TrashLoad.Loading -> AtlasGalleryLoading("Loading Trash…", bottomInset = 0.dp)
            TrashLoad.Empty -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Trash is empty.", style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.testTag("atlas-trash-empty"))
            }
            TrashLoad.Error -> Column(Modifier.fillMaxSize().padding(AtlasSpace.Gutter),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Trash could not load.", style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.testTag("atlas-trash-error"))
                TextButton(onClick = { reloadKey++ },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-trash-retry")) { Text("Retry") }
            }
            is TrashLoad.Items -> {
                if (l.limited) Text(
                    "Atlas can see only the photos you allowed. Other items in Trash may not show here.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = AtlasSpace.Gutter, vertical = 8.dp)
                        .testTag("atlas-trash-limited"))
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(3),
                    contentPadding = PaddingValues(bottom = if (selecting) 8.dp else 96.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalItemSpacing = 2.dp,
                    modifier = Modifier.weight(1f).testTag("atlas-trash-grid")
                ) {
                    items(l.items, key = { it.uri }) { item ->
                        val isSelected = item.uri in selected
                        val kind = if (item.isVideo) "Video" else "Photo"
                        val expiry = TrashPlan.expiryLabel(item.expiresAtSeconds, nowSeconds())
                        Box(
                            Modifier.fillMaxWidth().aspectRatio(ratio(item))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .combinedClickable(
                                    onClick = {
                                        if (selecting) selected =
                                            if (isSelected) selected - item.uri else selected + item.uri
                                        else preview = item
                                    },
                                    onLongClick = { selected = selected + item.uri },
                                    onClickLabel = if (selecting) "Toggle selection" else "Open",
                                    onLongClickLabel = "Select",
                                    role = Role.Button)
                                .semantics {
                                    contentDescription = "$kind in Trash. $expiry"
                                    if (selecting) stateDescription = if (isSelected) "Selected" else "Not selected"
                                }
                                .testTag("atlas-trash-tile")
                        ) {
                            tileRenderer(item, Modifier.fillMaxSize())
                            if (selecting) SelectionCheckCircle(isSelected,
                                Modifier.align(Alignment.TopStart).padding(8.dp))
                        }
                    }
                }
                if (selecting) {
                    val chosen = l.items.filter { it.uri in selected }.map { it.uri }
                    ActionBar(chosen.size, busy || run != null,
                        onRestore = { start(TrashOp.RESTORE, chosen) },
                        onDelete = { start(TrashOp.DELETE_FOREVER, chosen) })
                }
            }
        }
    }
}

@Composable
private fun ActionBar(count: Int, disabled: Boolean, onRestore: () -> Unit, onDelete: () -> Unit) {
    Row(Modifier.fillMaxWidth().navigationBarsPadding()
        .padding(horizontal = AtlasSpace.Gutter, vertical = 8.dp)
        .testTag("atlas-trash-actions"),
        verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onDelete, enabled = !disabled,
            modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-trash-delete")
                .semantics { contentDescription = "Delete ${if (count == 1) "1 item" else "$count items"} forever" }) {
            Text("Delete forever, $count", color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.weight(1f))
        Button(onClick = onRestore, enabled = !disabled,
            modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-trash-restore")
                .semantics { contentDescription = "Restore ${if (count == 1) "1 item" else "$count items"}" }) {
            Text("Restore")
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
            subtitle = expiry, onBack = onBack)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            renderer(item, Modifier.fillMaxSize())
        }
        Row(Modifier.fillMaxWidth().navigationBarsPadding()
            .padding(horizontal = AtlasSpace.Gutter, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onDelete, enabled = !busy,
                modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-trash-preview-delete")) {
                Text("Delete forever", color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.width(8.dp).weight(1f))
            Button(onClick = onRestore, enabled = !busy,
                modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-trash-preview-restore")) {
                Text("Restore")
            }
        }
    }
}

private fun ratio(item: TrashItem): Float =
    if (item.width > 0 && item.height > 0)
        (item.width.toFloat() / item.height).coerceIn(0.5f, 2f) else 1f
