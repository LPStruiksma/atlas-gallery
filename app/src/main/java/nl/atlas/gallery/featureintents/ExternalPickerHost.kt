package nl.atlas.gallery.featureintents

import android.content.ClipData
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.atlas.gallery.GalleryViewModel
import nl.atlas.gallery.MediaPreview
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.collectAsIdentityState
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurealbums.HiddenAlbums
import nl.atlas.gallery.featurealbums.AlbumMediaFilter
import nl.atlas.gallery.featurealbums.AlbumRoute
import nl.atlas.gallery.featurealbums.AlbumSort
import nl.atlas.gallery.featurealbums.AtlasAlbumsScreen
import nl.atlas.gallery.featurealbums.buildAlbumSummaries
import nl.atlas.gallery.featuredesign.AtlasEmptyState
import nl.atlas.gallery.featuredesign.AtlasGalleryLoading
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuregrid.AtlasTimelineGallery
import nl.atlas.gallery.featuregrid.TimelineSort
import nl.atlas.gallery.featuregrid.rememberAtlasGridState
import nl.atlas.gallery.matchesAlbumRoute
import nl.atlas.gallery.necessaryPermissions
import nl.atlas.gallery.needsNewGrantBoundScan
import nl.atlas.gallery.readGalleryMediaGrant

/** Test tags for the external picker (#573 A2b). */
internal object ExternalPickerTags {
    const val ROOT = "atlas-picker"
    const val TITLE = "atlas-picker-title"
    const val TOP_CANCEL = "atlas-picker-top-cancel"
    const val CANCEL = "atlas-picker-cancel"
    const val DONE = "atlas-picker-done"
    const val TAB_PICTURES = "atlas-picker-tab-pictures"
    const val TAB_ALBUMS = "atlas-picker-tab-albums"
    const val ALBUM_BACK = "atlas-picker-album-back"
    const val EMPTY = "atlas-picker-empty"
    const val PERMISSION = "atlas-picker-permission"
    const val ERROR = "atlas-picker-error"
}

/** The picker's three ways in: everything, by album, by person (#1477). */
internal enum class PickerTab { PICTURES, ALBUMS, PEOPLE }

/**
 * The choice survives rotation (a ViewModel, never a saved Bundle), and is
 * dropped with the Activity: a cancelled or finished pick leaves nothing behind.
 */
internal class ExternalPickViewModel : ViewModel() {
    var chosen by mutableStateOf(emptyList<String>())
    var albumRoute by mutableStateOf<AlbumRoute?>(null)
    var tab by mutableStateOf(PickerTab.PICTURES)
    /** #1477: the open person (People tab), by key; never saved outside this ViewModel. */
    var personKey by mutableStateOf<String?>(null)
    var peopleQuery by mutableStateOf("")
    /** "Some items can't be used": kept across rotation like the choice it explains. */
    var error by mutableStateOf<String?>(null)
}

/**
 * BENCH-2 (#573) A2b: another app asked ATLAS for photos or videos
 * (`ACTION_GET_CONTENT` / `ACTION_PICK`).
 *
 * The same Pictures timeline grid and Albums list as the library, with only the
 * requested kind offered, but none of the library's other surfaces (no Settings,
 * Trash, People, Stories, viewer or sharing). A tap chooses; Done hands back
 * exactly the chosen items, re-checked against the provider's own MIME type;
 * Cancel or Back hands back nothing. ATLAS's own media permission is asked for
 * like on any first start; the caller's request is never treated as one.
 */
@Composable
internal fun ExternalPickerHost(
    request: ExternalEntry.Pick,
    /** The Activity's pick session: a new pick intent starts a new one, rotation keeps it. */
    session: Int,
    vm: GalleryViewModel,
    /** Null cancels. Called at most once by the Activity's guard. */
    onFinish: (PickResultPlan?) -> Unit
) {
    val context = LocalContext.current
    // Keyed by session, not only by the (value-equal) request: a second caller's
    // identical GET_CONTENT must not inherit the first caller's choice.
    val pick: ExternalPickViewModel = viewModel(key = "external-pick-$session-$request")
    val inventory by vm.publishedInventory.collectAsIdentityState()
    val busy by vm.busy.collectAsIdentityState()
    var grants by remember { mutableStateOf(readGalleryMediaGrant(context)) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        grants = readGalleryMediaGrant(context)
        if (grants.hasAny) vm.refreshForAccessChange()
    }
    // Same start as the library: show the cached catalogue at once and bind a
    // fresh scan to the current grant; a narrowed or lost grant drops the list.
    val hiddenStore = remember(context) { HiddenAlbums.preferences(context) }
    var hidden by remember(hiddenStore) { mutableStateOf(HiddenAlbums.read(hiddenStore)) }
    fun refreshHidden() {
        val current = HiddenAlbums.read(hiddenStore)
        hidden = current
        // Revoke the stored route as well as the offer; unhiding must not reopen it.
        pick.albumRoute = pickerVisibleAlbumRoute(pick.albumRoute, current)
    }
    DisposableEffect(hiddenStore) {
        val listener = HiddenAlbums.listener { refreshHidden() }
        hiddenStore.registerOnSharedPreferenceChangeListener(listener)
        refreshHidden()
        onDispose { hiddenStore.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val lifecycle = LocalLifecycleOwner.current
    DisposableEffect(lifecycle, vm, hiddenStore) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshHidden()
                val current = readGalleryMediaGrant(context)
                grants = current
                when {
                    !current.hasAny -> vm.revokeMediaAccess()
                    needsNewGrantBoundScan(current, vm.publishedInventory.value.scanBoundGrant, null) ->
                        vm.refreshForAccessChange()
                    else -> vm.refreshIfChanged()
                }
            }
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }

    val filter = request.filter
    val source = inventory.items
    val people = rememberPickerPeople(grants, inventory)
    // A person who is hidden, renamed away or removed while open closes (#1477).
    val visiblePerson = pickerVisiblePerson(pick.personKey, people.people)
    val hiddenSnapshot = hidden
    // Also guard the rendered route during initial composition or preference refresh.
    val visibleRoute = pickerVisibleAlbumRoute(pick.albumRoute, hiddenSnapshot)
    // Revoke the old offer immediately, even while a replacement is computing.
    val result by produceState<PickerOffer?>(null, PickerSourceKey(source), filter, hiddenSnapshot) {
        value = withContext(Dispatchers.Default) {
            val job = coroutineContext
            PickerOffer(source, filter, hiddenSnapshot,
                pickerOfferedMedia(source, filter, hiddenSnapshot) { job.ensureActive() })
        }
    }
    val offered = result?.takeIf {
        it.source === source && it.filter == filter && it.hidden == hiddenSnapshot
    }?.items
    // A chosen item that disappears (deleted, grant narrowed) leaves the choice.
    LaunchedEffect(offered) {
        val now = offered ?: return@LaunchedEffect
        val uris = withContext(Dispatchers.Default) { now.mapTo(HashSet()) { it.uri } }
        pick.chosen = PickSelection.stillOffered(pick.chosen, uris)
    }

    val scope = rememberCoroutineScope()
    var resolving by remember { mutableStateOf(false) }
    fun toggle(record: MediaRecord) {
        pick.error = null
        pick.chosen = PickSelection.toggle(pick.chosen, record.uri, request.allowMultiple)
    }
    fun done() {
        val chosen = pick.chosen
        if (offered == null || resolving || !PickResultPlanner.doneEnabled(request, chosen.size)) return
        resolving = true
        scope.launch {
            val resolver = context.applicationContext.contentResolver
            val currentHidden = HiddenAlbums.read(hiddenStore)
            val currentSource = vm.publishedInventory.value.items
            val allowed = withContext(Dispatchers.Default) {
                val job = coroutineContext
                val selected = chosen.toHashSet()
                val records = currentSource.filterIndexed { index, record ->
                    if ((index and 1023) == 0) job.ensureActive()
                    record.uri in selected && filter.offers(record.isVideo)
                }
                HiddenAlbums.filterPhotos(records, currentHidden).mapTo(HashSet()) { it.uri }
            }
            val usable = withContext(Dispatchers.IO) {
                chosen.filter { it in allowed && usableForCaller(resolver, it, filter) }
            }
            resolving = false
            // Do not return an offer checked against a superseded privacy state.
            if (HiddenAlbums.read(hiddenStore) != currentHidden ||
                vm.publishedInventory.value.items !== currentSource || pick.chosen != chosen) {
                pick.error = PickCopy.SOME_UNAVAILABLE
                return@launch
            }
            if (usable.size != chosen.size) {
                // Keep the picker open with what still works; never return a partial set.
                pick.chosen = usable
                pick.error = PickCopy.SOME_UNAVAILABLE
                return@launch
            }
            PickResultPlanner.plan(request, usable)?.let(onFinish)
        }
    }

    BackHandler {
        when {
            visibleRoute != null -> pick.albumRoute = null
            visiblePerson != null -> pick.personKey = null
            else -> onFinish(null)
        }
    }

    ExternalPickerFrame(
        request = request,
        hasAccess = grants.hasAny,
        tab = pick.tab,
        error = pick.error,
        chosenCount = if (offered == null) 0 else pick.chosen.size,
        resolving = resolving,
        onAllowAccess = { permission.launch(necessaryPermissions()) },
        onTab = {
            pick.tab = it
            pick.albumRoute = null
            pick.personKey = null
        },
        onCancel = { onFinish(null) },
        onDone = ::done
    ) {
        key(hiddenSnapshot) {
            val items = offered
            when {
                items == null || (items.isEmpty() && (busy || inventory.fromCache)) ->
                    AtlasGalleryLoading(bottomInset = 0.dp)
                items.isEmpty() -> PickerEmpty(filter)
                pick.tab == PickerTab.PEOPLE && visiblePerson == null -> PickerPeopleList(
                    people = people.people,
                    available = people.available,
                    query = pick.peopleQuery,
                    onQueryChange = { pick.peopleQuery = it },
                    onOpen = { pick.personKey = it.key },
                    avatar = people.avatar
                )
                pick.tab == PickerTab.PEOPLE && visiblePerson != null -> PickerPersonGrid(
                    items = items,
                    person = visiblePerson,
                    mediaUris = people.mediaUris,
                    peopleRevision = people.revision,
                    epoch = inventory.epoch,
                    chosen = pick.chosen,
                    allowMultiple = request.allowMultiple,
                    onToggle = ::toggle,
                    onReplace = { newSet, shown ->
                        pick.error = null
                        pick.chosen = PickSelection.replaced(pick.chosen, newSet, shown, request.allowMultiple)
                    },
                    onBack = { pick.personKey = null }
                )
                pick.tab == PickerTab.ALBUMS && visibleRoute == null -> PickerAlbums(items) {
                    // A callback from an old card must not restore a just-hidden route.
                    pick.albumRoute = pickerVisibleAlbumRoute(it, HiddenAlbums.read(hiddenStore))
                }
                else -> {
                    PickerGrid(
                        items = items,
                        route = visibleRoute.takeIf { pick.tab == PickerTab.ALBUMS },
                        epoch = inventory.epoch,
                        chosen = pick.chosen,
                        allowMultiple = request.allowMultiple,
                        onToggle = ::toggle,
                        onReplace = { newSet, shown ->
                            pick.error = null
                            pick.chosen = PickSelection.replaced(pick.chosen, newSet, shown, request.allowMultiple)
                        },
                        onAlbumBack = { pick.albumRoute = null }
                    )
                }
            }
        }
    }
}

private class PickerSourceKey(private val source: List<MediaRecord>) {
    override fun equals(other: Any?): Boolean = other is PickerSourceKey && other.source === source
    override fun hashCode(): Int = System.identityHashCode(source)
}

private class PickerOffer(
    val source: List<MediaRecord>,
    val filter: PickMediaFilter,
    val hidden: Set<AlbumBucketKey>,
    val items: List<MediaRecord>
)

/** A hidden bucket must not expose even an empty album's header. */
internal fun pickerVisibleAlbumRoute(route: AlbumRoute?, hidden: Set<AlbumBucketKey>): AlbumRoute? =
    route?.takeIf { AlbumBucketKey(it.volumeName, it.relativePath) !in hidden }

/** One offer feeds Pictures and Albums. Call from a background dispatcher. */
internal fun pickerOfferedMedia(
    source: List<MediaRecord>,
    filter: PickMediaFilter,
    hidden: Set<AlbumBucketKey>,
    checkpoint: () -> Unit = {}
): List<MediaRecord> = HiddenAlbums.filterPhotos(source, hidden, checkpoint)
    .filterIndexed { index, record ->
        if ((index and 1023) == 0) checkpoint()
        filter.offers(record.isVideo)
    }.sortedWith(compareByDescending<MediaRecord> { it.takenAtMillis }.thenByDescending { it.id })

/**
 * The picker's chrome around [body]: title and Cancel, the access prompt or the
 * Pictures/Albums tabs, the unusable-items message and Cancel/Done. Stateless,
 * so every state can also be rendered from synthetic values.
 */
@Composable
internal fun ExternalPickerFrame(
    request: ExternalEntry.Pick,
    hasAccess: Boolean,
    tab: PickerTab,
    error: String?,
    chosenCount: Int,
    resolving: Boolean,
    onAllowAccess: () -> Unit,
    onTab: (PickerTab) -> Unit,
    onCancel: () -> Unit,
    onDone: () -> Unit,
    body: @Composable BoxScope.() -> Unit
) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag(ExternalPickerTags.ROOT)) {
        PickerTopBar(request, onCancel = onCancel)
        if (!hasAccess) {
            AtlasEmptyState(
                title = "Photos need access",
                explanation = "Atlas shows your own photos and videos here so you can choose some.",
                actionLabel = "Allow access",
                onAction = onAllowAccess,
                bottomInset = 0.dp,
                modifier = Modifier.weight(1f).testTag(ExternalPickerTags.PERMISSION)
            )
        } else {
            PickerTabs(tab = tab, onTab = onTab)
            Box(Modifier.weight(1f).fillMaxWidth(), content = body)
        }
        error?.let { message ->
            // BRAND-V14: quiet 22 dp secondary surface, plain ink; never a red banner.
            Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                shape = RoundedCornerShape(PickerLapis.SecondaryRadius),
                color = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurface) {
                Text(message, Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }.testTag(ExternalPickerTags.ERROR),
                    style = MaterialTheme.typography.bodyLarge)
            }
        }
        PickerActions(
            doneLabel = PickCopy.done(request, chosenCount),
            doneEnabled = hasAccess && !resolving && PickResultPlanner.doneEnabled(request, chosenCount),
            onCancel = onCancel,
            onDone = onDone
        )
    }
}

/** Nothing of the requested kind on the phone (or within ATLAS's access). */
@Composable
internal fun PickerEmpty(filter: PickMediaFilter) {
    AtlasEmptyState(
        title = PickCopy.empty(filter),
        bottomInset = 0.dp,
        modifier = Modifier.testTag(ExternalPickerTags.EMPTY),
        titleTag = "atlas-picker-empty-title"
    )
}

/** The provider's own type must satisfy the caller's request, and the item must still open. */
internal fun usableForCaller(resolver: ContentResolver, uri: String, filter: PickMediaFilter): Boolean = try {
    val parsed = Uri.parse(uri)
    filter.accepts(resolver.getType(parsed)) &&
        resolver.openAssetFileDescriptor(parsed, "r")?.use { true } == true
} catch (stopped: kotlinx.coroutines.CancellationException) {
    throw stopped
} catch (_: Exception) {
    false
}

/** `data` holds the first item; `ClipData` holds all, in pick order; one read grant covers both. */
internal fun pickResultIntent(plan: PickResultPlan): Intent = Intent().apply {
    data = Uri.parse(plan.primaryUri)
    val clip = ClipData.newRawUri(null, Uri.parse(plan.clipUris.first()))
    plan.clipUris.drop(1).forEach { clip.addItem(ClipData.Item(Uri.parse(it))) }
    clipData = clip
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

@Composable
private fun PickerTopBar(request: ExternalEntry.Pick, onCancel: () -> Unit) {
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp)
        .heightIn(min = 56.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)
            .testTag(ExternalPickerTags.TOP_CANCEL)) { Text("Cancel") }
        Spacer(Modifier.width(8.dp))
        Text(PickCopy.title(request), Modifier.weight(1f).semantics { heading() }
            .testTag(ExternalPickerTags.TITLE),
            // BRAND-V14: Lapis titles are brand-text (#2639C9 light, #8C9BFF dark).
            style = MaterialTheme.typography.titleLarge, color = PickerLapis.titleColor(),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * BRAND-V14: the picker's three ways in sit on one quiet 22 dp secondary
 * surface; the open one is a lapis pill with white text (the held state), the
 * others plain ink. Each is a 48 dp tab; the change is a cut, never animated.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun PickerTabs(tab: PickerTab, onTab: (PickerTab) -> Unit) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        contentAlignment = androidx.compose.ui.Alignment.Center) {
        Surface(shape = RoundedCornerShape(PickerLapis.SecondaryRadius),
            color = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurface) {
            // Like the navigation slab: one line normally; at large text a place
            // that no longer fits wraps to a second line instead of being clipped.
            androidx.compose.foundation.layout.FlowRow(
                Modifier.padding(AtlasTokens.Spacing.SlabPadding).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(2.dp, androidx.compose.ui.Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                PickerTabPlace("Pictures", tab == PickerTab.PICTURES, ExternalPickerTags.TAB_PICTURES) {
                    onTab(PickerTab.PICTURES)
                }
                PickerTabPlace("Albums", tab == PickerTab.ALBUMS, ExternalPickerTags.TAB_ALBUMS) {
                    onTab(PickerTab.ALBUMS)
                }
                PickerTabPlace("People", tab == PickerTab.PEOPLE, ExternalPickerPeopleTags.TAB) {
                    onTab(PickerTab.PEOPLE)
                }
            }
        }
    }
}

@Composable
private fun PickerTabPlace(label: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    Box(Modifier.heightIn(min = AtlasTokens.Spacing.MinimumTarget)
        .widthIn(min = AtlasTokens.Spacing.MinimumTarget)
        .clip(RoundedCornerShape(PickerLapis.PillRadius))
        .background(if (selected) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent)
        .selectable(selected = selected, role = Role.Tab, onClick = onClick)
        .padding(horizontal = AtlasTokens.Spacing.SlabPlacePadding)
        .testTag(tag),
        contentAlignment = androidx.compose.ui.Alignment.Center) {
        Text(label, style = MaterialTheme.typography.labelLarge,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
            maxLines = 1)
    }
}

@Composable
private fun PickerAlbums(items: List<MediaRecord>, onOpen: (AlbumRoute) -> Unit) {
    var sort by remember { mutableStateOf(AlbumSort.RECENT) }
    var mediaFilter by remember { mutableStateOf(AlbumMediaFilter.ALL) }
    val albums by produceState<List<nl.atlas.gallery.featurealbums.AlbumSummary>?>(null, items, sort, mediaFilter) {
        value = null
        value = withContext(Dispatchers.Default) {
            val job = coroutineContext
            buildAlbumSummaries(items, sort, checkActive = { job.ensureActive() },
                mediaFilter = mediaFilter, volumeOf = { it.volumeName })
        }
    }
    AtlasAlbumsScreen(
        albums = albums.orEmpty(),
        sort = sort,
        onSort = { if (it != AlbumSort.CUSTOM) sort = it },
        onOpenAlbum = onOpen,
        mediaFilter = mediaFilter,
        onMediaFilterChange = { mediaFilter = it },
        isLoading = albums == null,
        coverRenderer = { record, modifier -> MediaPreview(record, modifier, ContentScale.Crop, 512) }
    )
}

@Composable
private fun PickerGrid(
    items: List<MediaRecord>,
    route: AlbumRoute?,
    epoch: Long,
    chosen: List<String>,
    allowMultiple: Boolean,
    onToggle: (MediaRecord) -> Unit,
    onReplace: (Set<String>, List<String>) -> Unit,
    onAlbumBack: () -> Unit
) {
    val shown by produceState(if (route == null) items else null, items, route) {
        value = if (route == null) items else withContext(Dispatchers.Default) {
            items.filter { matchesAlbumRoute(it, route) }
        }
    }
    Column(Modifier.fillMaxSize()) {
        if (route != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                IconButton(onClick = onAlbumBack, modifier = Modifier.size(AtlasTokens.Spacing.MinimumTarget)
                    .testTag(ExternalPickerTags.ALBUM_BACK)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to albums")
                }
                Text(route.relativePath.trimEnd('/').substringAfterLast('/').ifBlank { "Album" },
                    style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        val list = shown
        if (list == null) {
            AtlasGalleryLoading(bottomInset = 0.dp)
        } else {
            val gridState = rememberAtlasGridState()
            val listUris = remember(list) { list.map { it.uri } }
            AtlasTimelineGallery(
                items = list,
                sort = TimelineSort.NEWEST,
                gridState = gridState,
                onOpen = onToggle,
                viewKey = "picker",
                catalogueEpoch = epoch,
                selectedMediaUris = chosen.toSet(),
                onMediaToggle = onToggle,
                onSelectionChange = if (allowMultiple) ({ set -> onReplace(set, listUris) }) else null,
                mediaSort = nl.atlas.gallery.MediaSort.default
            )
        }
    }
}

/** #1477: one person's photos among what the picker offers; same grid and choosing as Pictures. */
@Composable
private fun PickerPersonGrid(
    items: List<MediaRecord>,
    person: PickerPerson,
    mediaUris: (String) -> Set<String>?,
    peopleRevision: Long,
    epoch: Long,
    chosen: List<String>,
    allowMultiple: Boolean,
    onToggle: (MediaRecord) -> Unit,
    onReplace: (Set<String>, List<String>) -> Unit,
    onBack: () -> Unit
) {
    // Keyed by the person, the offer and the People publication: a new grant, catalogue
    // or newly matched face re-reads the person's media. The old list stays while it reads.
    val read by produceState<PickerPersonRead?>(null, items, person.key, peopleRevision) {
        value = withContext(Dispatchers.IO) { readPickerPersonMedia(items, person.key, mediaUris) }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.size(AtlasTokens.Spacing.MinimumTarget)
                .testTag(ExternalPickerPeopleTags.PERSON_BACK)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to people")
            }
            Text(person.name, Modifier.testTag(ExternalPickerPeopleTags.PERSON_TITLE),
                style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val current = read
        val list = current?.items
        when {
            list == null -> AtlasGalleryLoading(bottomInset = 0.dp)
            list.isEmpty() -> AtlasEmptyState(
                title = if (current?.failure != null) "Couldn't read ${person.name}'s photos"
                    else "Nothing of ${person.name} to choose here",
                explanation = current?.failure.orEmpty(),
                bottomInset = 0.dp,
                modifier = Modifier.testTag(ExternalPickerPeopleTags.PERSON_EMPTY)
            )
            else -> {
                val gridState = rememberAtlasGridState()
                val listUris = remember(list) { list.map { it.uri } }
                AtlasTimelineGallery(
                    items = list,
                    sort = TimelineSort.NEWEST,
                    gridState = gridState,
                    onOpen = onToggle,
                    viewKey = "picker-person",
                    catalogueEpoch = epoch,
                    selectedMediaUris = chosen.toSet(),
                    onMediaToggle = onToggle,
                    onSelectionChange = if (allowMultiple) ({ set -> onReplace(set, listUris) }) else null,
                    mediaSort = nl.atlas.gallery.MediaSort.default
                )
            }
        }
    }
}

/**
 * BRAND-V14: no full-width band. Cancel is quiet text; Done is the wide lapis
 * action slab (brand-fill, 24 dp radius, white label) in the thumb zone.
 */
@Composable
private fun PickerActions(doneLabel: String, doneEnabled: Boolean, onCancel: () -> Unit, onDone: () -> Unit) {
    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = AtlasTokens.Spacing.MinimumTarget)
            .testTag(ExternalPickerTags.CANCEL)) { Text("Cancel", style = MaterialTheme.typography.labelLarge) }
        Button(onClick = onDone, enabled = doneEnabled,
            shape = RoundedCornerShape(AtlasTokens.Radii.Slab),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer),
            modifier = Modifier.weight(1f).heightIn(min = PickerLapis.ActionHeight)
                .testTag(ExternalPickerTags.DONE)) {
            Text(doneLabel, style = MaterialTheme.typography.labelLarge, maxLines = 2,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

/** BRAND-V14 measures for the picker's own chrome (Quiet Frame v3). */
internal object PickerLapis {
    /** v3: 22 dp for secondary surfaces. */
    val SecondaryRadius = 22.dp
    /** The open tab's pill inside the 22 dp surface. */
    val PillRadius = 18.dp
    /** The Done slab: taller than the 48 dp minimum, like the v3 action slab. */
    val ActionHeight = 56.dp

    /** brand-text: the theme's primary is #8C9BFF in dark; in light brand-fill and brand-text share #2639C9. */
    @Composable
    fun titleColor() = MaterialTheme.colorScheme.primary
}
