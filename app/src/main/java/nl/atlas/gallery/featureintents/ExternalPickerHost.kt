package nl.atlas.gallery.featureintents

import android.content.ClipData
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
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
import nl.atlas.gallery.featurealbums.AlbumMediaFilter
import nl.atlas.gallery.featurealbums.AlbumRoute
import nl.atlas.gallery.featurealbums.AlbumSort
import nl.atlas.gallery.featurealbums.AlbumSummary
import nl.atlas.gallery.featurealbums.AtlasAlbumCard
import nl.atlas.gallery.featurealbums.AtlasAlbumOrderLine
import nl.atlas.gallery.featurealbums.HiddenAlbums
import nl.atlas.gallery.featurealbums.buildAlbumSummaries
import nl.atlas.gallery.featuredesign.AtlasEmptyState
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasGalleryLoading
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasScrollAwayHeader
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuregrid.AtlasTimelineGallery
import nl.atlas.gallery.featuregrid.TimelineSort
import nl.atlas.gallery.featuregrid.rememberAtlasGridState
import nl.atlas.gallery.featuresearch.AtlasSearch
import nl.atlas.gallery.featuresearch.ScopedSearchState
import nl.atlas.gallery.featuresearch.scopedNamedMatches
import nl.atlas.gallery.matchesAlbumRoute
import nl.atlas.gallery.necessaryPermissions
import nl.atlas.gallery.needsNewGrantBoundScan
import nl.atlas.gallery.readGalleryMediaGrant

/** Test tags for the external picker (#573 A2b). */
internal object ExternalPickerTags {
    const val ROOT = "atlas-picker"
    /** The shared header's headline: "Choose photos", or the open album or person. */
    const val TITLE = "atlas-header-title"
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
    /** The searches of the Albums and People pages, kept while an album or a person is open. */
    val albumSearch = ScopedSearchState()
    val peopleSearch = ScopedSearchState()
    var albumSort by mutableStateOf(AlbumSort.RECENT)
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

    val cancel = { onFinish(null) }
    val replace: (Set<String>, List<String>) -> Unit = { newSet, shown ->
        pick.error = null
        pick.chosen = PickSelection.replaced(pick.chosen, newSet, shown, request.allowMultiple)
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
        onCancel = cancel,
        onDone = ::done
    ) {
        key(hiddenSnapshot) {
            val items = offered
            when {
                items == null || (items.isEmpty() && (busy || inventory.fromCache)) -> Column(Modifier.fillMaxSize()) {
                    PickerHeader(PickCopy.title(request), cancel)
                    AtlasGalleryLoading(bottomInset = 0.dp)
                }
                items.isEmpty() -> PickerEmpty(request, cancel)
                pick.tab == PickerTab.PEOPLE && visiblePerson == null -> PickerPeopleList(
                    title = PickCopy.title(request),
                    people = people.people,
                    available = people.available,
                    search = pick.peopleSearch,
                    onOpen = { pick.personKey = it.key },
                    onCancel = cancel,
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
                    onReplace = replace,
                    onCancel = cancel,
                    onBack = { pick.personKey = null }
                )
                pick.tab == PickerTab.ALBUMS && visibleRoute == null -> PickerAlbums(
                    items = items,
                    sort = pick.albumSort,
                    onSort = { pick.albumSort = it },
                    search = pick.albumSearch,
                    header = { order, search -> PickerHeader(PickCopy.title(request), cancel, orderLine = order, search = search) }
                ) {
                    // A callback from an old card must not restore a just-hidden route.
                    pick.albumRoute = pickerVisibleAlbumRoute(it, HiddenAlbums.read(hiddenStore))
                }
                else -> {
                    val route = visibleRoute.takeIf { pick.tab == PickerTab.ALBUMS }
                    PickerGrid(
                        items = items,
                        route = route,
                        epoch = inventory.epoch,
                        chosen = pick.chosen,
                        allowMultiple = request.allowMultiple,
                        onToggle = ::toggle,
                        onReplace = replace
                    ) {
                        if (route == null) PickerHeader(PickCopy.title(request), cancel)
                        else PickerHeader(
                            route.relativePath.trimEnd('/').substringAfterLast('/').ifBlank { "Album" }, cancel,
                            onBack = { pick.albumRoute = null }, backDescription = "Back to albums",
                            backTag = ExternalPickerTags.ALBUM_BACK)
                    }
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
 * The picker around [body], a page that draws its own [PickerHeader]: what went wrong, then the
 * three ways in and Done on one line under the thumb. Stateless, so every state can also be
 * rendered from synthetic values.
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
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding()
        .testTag(ExternalPickerTags.ROOT)) {
        if (!hasAccess) {
            PickerHeader(PickCopy.title(request), onCancel)
            AtlasEmptyState(
                title = "Photos need access",
                explanation = "Atlas shows your own photos and videos here so you can choose some.",
                actionLabel = "Allow access",
                onAction = onAllowAccess,
                bottomInset = 0.dp,
                modifier = Modifier.weight(1f).testTag(ExternalPickerTags.PERMISSION)
            )
            return@Column
        }
        Box(Modifier.weight(1f).fillMaxWidth(), content = body)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        error?.let { message ->
            Text(message, Modifier.fillMaxWidth()
                .padding(start = AtlasSpace.Gutter, end = AtlasSpace.Gutter, top = 12.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }.testTag(ExternalPickerTags.ERROR),
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onBackground)
        }
        PickerBar(
            doneLabel = PickCopy.done(request, chosenCount),
            doneEnabled = !resolving && PickResultPlanner.doneEnabled(request, chosenCount),
            onDone = onDone
        ) {
            PickerPlace("Pictures", tab == PickerTab.PICTURES, ExternalPickerTags.TAB_PICTURES) { onTab(PickerTab.PICTURES) }
            PickerPlace("Albums", tab == PickerTab.ALBUMS, ExternalPickerTags.TAB_ALBUMS) { onTab(PickerTab.ALBUMS) }
            PickerPlace("People", tab == PickerTab.PEOPLE, ExternalPickerPeopleTags.TAB) { onTab(PickerTab.PEOPLE) }
        }
    }
}

/** The shared headline with Cancel in the same place on every page; Back only inside an album or a person. */
@Composable
internal fun PickerHeader(
    title: String,
    onCancel: () -> Unit,
    onBack: (() -> Unit)? = null,
    backDescription: String = "Back",
    backTag: String = "atlas-header-back",
    orderLine: (@Composable () -> Unit)? = null,
    search: (@Composable () -> Unit)? = null
) = AtlasGalleryHeader(
    title = title,
    headline = AtlasHeadline.Sub,
    modifier = Modifier.background(MaterialTheme.colorScheme.background),
    onBack = onBack,
    backDescription = backDescription,
    backTag = backTag,
    orderLine = orderLine,
    actions = {
        search?.invoke()
        TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = AtlasSpace.MinimumTarget)
            .testTag(ExternalPickerTags.CANCEL),
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onBackground)) {
            Text("Cancel", style = MaterialTheme.typography.labelLarge)
        }
    }
)

/** Nothing of the requested kind on the phone (or within ATLAS's access). */
@Composable
internal fun PickerEmpty(request: ExternalEntry.Pick, onCancel: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        PickerHeader(PickCopy.title(request), onCancel)
        AtlasEmptyState(
            title = PickCopy.empty(request.filter),
            bottomInset = 0.dp,
            modifier = Modifier.testTag(ExternalPickerTags.EMPTY),
            titleTag = "atlas-picker-empty-title"
        )
    }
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

/**
 * The ways in as plain words, the open one in ink with a lapis line under it, and Done beside them.
 * With large text Done goes to a line of its own; nothing is ever clipped.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PickerBar(
    doneLabel: String,
    doneEnabled: Boolean,
    onDone: () -> Unit,
    doneTag: String = ExternalPickerTags.DONE,
    places: @Composable () -> Unit
) {
    FlowRow(
        Modifier.fillMaxWidth().navigationBarsPadding()
            .padding(horizontal = AtlasSpace.Gutter, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically
    ) {
        // The words, not their touch areas, stand on the page's margin.
        FlowRow(Modifier.offset(x = -PickerPlacePadding).selectableGroup()) { places() }
        Button(onClick = onDone, enabled = doneEnabled,
            shape = RoundedCornerShape(AtlasTokens.Radii.Slab),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer),
            contentPadding = PaddingValues(horizontal = 16.dp),
            modifier = Modifier.weight(1f).heightIn(min = AtlasSpace.MinimumTarget)
                .testTag(doneTag)) {
            Text(doneLabel, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

private val PickerPlacePadding = 8.dp

/** One way into the photos, in a [PickerBar]. */
@Composable
internal fun PickerPlace(label: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    val line = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent
    Box(Modifier.heightIn(min = AtlasSpace.MinimumTarget).widthIn(min = AtlasSpace.MinimumTarget)
        .selectable(selected = selected, role = Role.Tab, onClick = onClick)
        .padding(horizontal = PickerPlacePadding)
        .testTag(tag),
        contentAlignment = Alignment.Center) {
        Text(label, Modifier.drawBehind {
            val y = size.height + 4.dp.toPx()
            drawLine(line, Offset(0f, y), Offset(size.width, y), 2.dp.toPx())
        }, style = MaterialTheme.typography.labelLarge, maxLines = 1,
            color = if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The folders that hold something to choose, under the picker's own [header]: its order line and its search. */
@Composable
internal fun PickerAlbums(
    items: List<MediaRecord>,
    sort: AlbumSort,
    onSort: (AlbumSort) -> Unit,
    search: ScopedSearchState,
    header: @Composable (orderLine: @Composable () -> Unit, search: @Composable () -> Unit) -> Unit,
    onOpen: (AlbumRoute) -> Unit
) {
    val albums by produceState<List<AlbumSummary>?>(null, items, sort) {
        value = null
        value = withContext(Dispatchers.Default) {
            val job = coroutineContext
            buildAlbumSummaries(items, sort, checkActive = { job.ensureActive() },
                mediaFilter = AlbumMediaFilter.ALL, volumeOf = { it.volumeName })
        }
    }
    val list = albums
    val shown = remember(list, search.query) { scopedNamedMatches(list.orEmpty(), search.query) { it.title } }
    PickerCoverGrid("atlas-album-grid", loading = list == null, header = {
        header(
            { AtlasAlbumOrderLine(sort, onSort, offersCustom = false) },
            { PickerSearch(search, if (list != null && shown.isEmpty()) "No albums match “${search.query.trim()}”" else null) }
        )
    }) {
        // Positional keys: folder paths never reach lazy saved state.
        itemsIndexed(shown) { _, album ->
            AtlasAlbumCard(album, onOpen, AlbumMediaFilter.ALL,
                coverRenderer = { record, modifier -> MediaPreview(record, modifier, ContentScale.Crop, 512) })
        }
    }
}

/** Search among the albums or people of this page; its field takes the headline's place while it is open. */
@Composable
internal fun PickerSearch(search: ScopedSearchState, noMatch: String?) = AtlasSearch(
    query = search.query,
    onQueryChange = { search.query = it },
    showScopeChips = false,
    kept = search,
    noMatchText = noMatch
)

/**
 * Albums and people stand in one grid: three across, two with large text. The headline leaves with
 * it, and is the same one while the covers load: a search opened meanwhile stays open.
 */
@Composable
internal fun PickerCoverGrid(
    tag: String,
    header: @Composable () -> Unit,
    loading: Boolean = false,
    covers: LazyGridScope.() -> Unit
) {
    val state = rememberLazyGridState()
    AtlasScrollAwayHeader(state, Modifier.fillMaxSize(), header = header) { headerHeight ->
        if (loading) Box(Modifier.fillMaxSize().padding(top = headerHeight)) { AtlasGalleryLoading(bottomInset = 0.dp) }
        else LazyVerticalGrid(
            columns = GridCells.Fixed(if (LocalDensity.current.fontScale >= 1.5f) 2 else 3),
            state = state,
            contentPadding = PaddingValues(start = AtlasSpace.Gutter, end = AtlasSpace.Gutter,
                top = headerHeight + 8.dp, bottom = AtlasSpace.Section),
            horizontalArrangement = Arrangement.spacedBy(AtlasSpace.TileGap),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize().testTag(tag),
            content = covers
        )
    }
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
    header: @Composable () -> Unit
) {
    val shown by produceState(if (route == null) items else null, items, route) {
        value = if (route == null) items else withContext(Dispatchers.Default) {
            items.filter { matchesAlbumRoute(it, route) }
        }
    }
    PickerTimeline(shown, "picker", epoch, chosen, allowMultiple, onToggle, onReplace, header)
}

/**
 * The photos to choose from; [list] is null while they are read. The [header] is the same one all along:
 * with another one for the photos, a tap on Cancel or Back at the moment they came was lost.
 */
@Composable
internal fun PickerTimeline(
    list: List<MediaRecord>?,
    viewKey: String,
    epoch: Long,
    chosen: List<String>,
    allowMultiple: Boolean,
    onToggle: (MediaRecord) -> Unit,
    onReplace: (Set<String>, List<String>) -> Unit,
    header: @Composable () -> Unit
) {
    val gridState = rememberAtlasGridState()
    val items = list.orEmpty()
    val listUris = remember(items) { items.map { it.uri } }
    if (list == null) AtlasGalleryLoading(bottomInset = 0.dp)
    AtlasTimelineGallery(
        items = items,
        busy = list == null,
        sort = TimelineSort.NEWEST,
        gridState = gridState,
        onOpen = onToggle,
        viewKey = viewKey,
        catalogueEpoch = epoch,
        selectedMediaUris = chosen.toSet(),
        onMediaToggle = onToggle,
        onSelectionChange = if (allowMultiple) ({ set -> onReplace(set, listUris) }) else null,
        header = header,
        mediaSort = nl.atlas.gallery.MediaSort.default
    )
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
    onCancel: () -> Unit,
    onBack: () -> Unit
) {
    // Keyed by the person, the offer and the People publication: a new grant, catalogue
    // or newly matched face re-reads the person's media. The old list stays while it reads.
    val read by produceState<PickerPersonRead?>(null, items, person.key, peopleRevision) {
        value = withContext(Dispatchers.IO) { readPickerPersonMedia(items, person.key, mediaUris) }
    }
    val header = @Composable {
        PickerHeader(person.name, onCancel, onBack = onBack, backDescription = "Back to people",
            backTag = ExternalPickerPeopleTags.PERSON_BACK)
    }
    val current = read
    val list = current?.items
    if (list == null || list.isNotEmpty())
        PickerTimeline(list, "picker-person", epoch, chosen, allowMultiple, onToggle, onReplace, header)
    else Column(Modifier.fillMaxSize()) {
        header()
        AtlasEmptyState(
            title = if (current?.failure != null) "Couldn't read ${person.name}'s photos"
                else "Nothing of ${person.name} to choose here",
            explanation = current?.failure.orEmpty(),
            bottomInset = 0.dp,
            modifier = Modifier.testTag(ExternalPickerPeopleTags.PERSON_EMPTY)
        )
    }
}
