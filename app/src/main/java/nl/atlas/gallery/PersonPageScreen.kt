package nl.atlas.gallery

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.semantics.clearAndSetSemantics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featuregrid.TimelineDisplayedSlots
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import nl.atlas.gallery.featuredesign.AtlasHeadlineRule
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.HeroShape
import nl.atlas.gallery.featuredesign.CollectionPageRow
import nl.atlas.gallery.featuredesign.AtlasEmptyState
import nl.atlas.gallery.featuredesign.AtlasMotion
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.atlasHeaderBar
import nl.atlas.gallery.featuredesign.fadesUnderAtlasBar
import nl.atlas.gallery.featuredesign.leavesWithAtlasHeader
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasHeaderMenuItem
import nl.atlas.gallery.featuredesign.LocalAtlasBottomChrome
import nl.atlas.gallery.featureorganization.SamsungSelectionTopBar
import nl.atlas.gallery.featuredesign.NameFieldFocus
import nl.atlas.gallery.featuredesign.rememberNameFieldText
import nl.atlas.gallery.featuregrid.AtlasRatioGallery
import nl.atlas.gallery.featuregrid.AtlasTimelineGallery
import nl.atlas.gallery.featuregrid.GalleryZoomStop
import nl.atlas.gallery.featuregrid.GridDensity
import nl.atlas.gallery.featuregrid.LocalPicturesKeeper
import nl.atlas.gallery.featuregrid.PicturesKeeper
import nl.atlas.gallery.featuregrid.TimelineSort
import nl.atlas.gallery.featurepeople.cluster.FaceClusterId
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.NativePersonAlbum
import nl.atlas.gallery.featuresearch.AtlasSearch
import nl.atlas.gallery.featuresearch.SearchHistoryScope
import nl.atlas.gallery.featuresearch.AtlasSearchScope
import nl.atlas.gallery.featuresearch.SearchMediaKind
import nl.atlas.gallery.featuresearch.ScopedSearchState
import nl.atlas.gallery.featuresearch.atlasBarSaysNoMatch
import nl.atlas.gallery.featuresearch.scopedNamedMatches

/**
 * #551: everything the person page draws, already resolved by its route.
 * [items] is null while the photos are still being resolved.
 */
internal data class PersonPageUi(
    val name: String?,
    val items: List<MediaRecord>?,
    val hidden: Boolean,
    /** Offered only for a named person (an unknown group has no stable key to hide). */
    val mayHide: Boolean,
    /** YEARS-1 (#586): the person, or (#2343) the group without a name, is ignored. */
    val ignored: Boolean = false,
    val hasBirthDate: Boolean = false,
    /** PEOPLE-FILTER-1 (#2528): what [items] were narrowed to; an empty page then says what it has none of. */
    val kind: SearchMediaKind = SearchMediaKind.ALL,
    /** #1756: the role and associations under the name, or why they are not there; empty without any. */
    val groups: String = "",
    /** PEOPLE-GROUPS-2 (#2548): "Perhaps Rowing?", while nothing is chosen yet. */
    val groupsHint: String = ""
)

/** PEOPLE-FILTER-1 (#2528): photos, videos or both in the page's View sheet. */
internal class PersonPageView(
    val kind: SearchMediaKind,
    /** False on a page with only photos or only videos: there is nothing to choose. */
    val offersKind: Boolean,
    val onKind: (SearchMediaKind) -> Unit
)

/** The step the page is in; one at a time, like Samsung. */
internal sealed interface PersonPageDialog {
    data object EditName : PersonPageDialog
    data object MergePicker : PersonPageDialog

    /** The question before this person joins [into]. [typed]: the name given here that [into] already has. */
    data class ConfirmMerge(val into: PersonKey, val typed: String? = null) : PersonPageDialog
}

/**
 * FIND-1A (#2098): the scene search a person page shows under its order line
 * while the committed words have one. The route owns the search; the page only
 * places the shared panel and draws the list it was given.
 */
internal class PersonPageScene(
    /** The Search tab's own line, card or feedback panel. */
    val panel: @Composable () -> Unit,
    /** Scene matches follow the word matches, best first: the grid shows no date headers. */
    val ranked: Boolean = false,
    /** "A photo here doesn't fit": the marked URIs, or null while not marking. */
    val marked: Set<String>? = null,
    val onMark: (MediaRecord) -> Unit = {},
    /** The words, once words and scenes are both done and found nothing; else null. */
    val noResultsFor: String? = null,
    /** #177: the order of a list with scene matches in it. The page's line then shows and sets this one. */
    val order: GridSortState? = null
)

/**
 * Samsung Gallery's person page (#551): the name (or "Add name", which opens naming),
 * the count and one large photo of the person ([PersonHeader]), then their photos in the
 * same timeline grid as Photos (newest first, same pinch levels). ⋮ holds
 * Edit name, Cover photo, Merge with…, Remove from this person and Hide this person.
 * "Remove from this person" turns the grid into a selection with one Remove
 * action at the bottom. Stateless apart from transient UI state: the route
 * owns every read and write.
 */
@Composable
internal fun PersonPageScreen(
    ui: PersonPageUi,
    gridState: LazyGridState,
    catalogueEpoch: Long,
    searching: Boolean = false,
    /** #584: a new opening of the page starts at the grid; a retarget keeps the stop. */
    opening: Long = 0L,
    portrait: @Composable () -> Unit,
    /** #788: the large photo under the name, or the face alone. */
    picture: PersonPicture = PersonPicture.Face,
    picturePreview: @Composable (MediaRecord, Modifier) -> Unit = { photo, modifier ->
        MediaPreview(photo, modifier, ContentScale.Crop, 1600)
    },
    /** A tap on the large photo; null while it only shows. */
    onPicture: ((MediaRecord) -> Unit)? = null,
    onBack: () -> Unit,
    onOpen: (MediaRecord) -> Unit,
    dialog: PersonPageDialog? = null,
    onDialog: (PersonPageDialog?) -> Unit,
    nameDialog: @Composable () -> Unit,
    mergePicker: @Composable () -> Unit,
    onHide: (Boolean) -> Unit,
    selectedUris: Set<String>?,
    onSelectionChange: (Set<String>?) -> Unit,
    /** Null when the current selection cannot be removed (none or every photo). */
    onRemoveSelected: (() -> Unit)?,
    /**
     * SELECT-P1 (#1747): the app hosts selection. The header shows the Photos
     * selection top bar ("All" + count) and the app's bottom pill carries the
     * actions, so this page draws no Remove-only bar of its own.
     */
    hostedSelection: Boolean = false,
    confirmMerge: @Composable (PersonPageDialog.ConfirmMerge) -> Unit,
    /** #580: the person's open "Same person?" question, drawn under the header. */
    samePerson: (@Composable () -> Unit)? = null,
    /** Only a named person with current faces may open the profile chooser. */
    onChangePortrait: (() -> Unit)? = null,
    searchAction: (@Composable () -> Unit)? = null,
    /** SORT-1P (#1796): the page's own sort; [items] already arrive in this order. */
    sort: MediaSort = MediaSort.default,
    /** Null hides the sort control (tests of other header states). */
    onSort: ((MediaSort) -> Unit)? = null,
    onShuffle: () -> Unit = {},
    /**
     * VIEW-R1 (review on #1840): the viewer closed on a photo of this album.
     * The host passes it only once [ui]'s items are the current projection;
     * the grid seeks to that photo (or its nearest surviving neighbour) when it
     * is offscreen, then reports [onReturnApplied].
     */
    returnTarget: NativePersonViewerReturn? = null,
    onReturnApplied: (NativePersonViewerReturn) -> Unit = {},
    /** Search words or chips narrow [ui]'s items: an empty list keeps the order line in place. */
    narrowed: Boolean = false,
    /** FIND-1A (#2098): null while no scene search is shown. */
    scene: PersonPageScene? = null,
    /**
     * KEEP-2 (#2266): the opening, search and order that [ui]'s photos belong to. As long as it is
     * the same, a changed library leaves the photos on screen where they are.
     */
    place: Any? = null,
    /** YEARS-1 (#586): "Through the years", drawn above the order line; null for a person without a Story. */
    years: (@Composable () -> Unit)? = null,
    onBirthDate: (() -> Unit)? = null,
    /** #1756: "Role and association", for a named person; also what a tap on them under the name opens. */
    onGroups: (() -> Unit)? = null,
    onIgnore: ((Boolean) -> Unit)? = null,
    /** PEOPLE-FILTER-1 (#2528): the View sheet; null leaves its icon out. */
    view: PersonPageView? = null,
    /** The row of faces of who else is on these photos; null when nobody is. */
    people: (@Composable () -> Unit)? = null
) {
    // ONE-14A (#1898): a page of its own lies over this one, which is out of reach meanwhile.
    val covered = dialog is PersonPageDialog.EditName || dialog is PersonPageDialog.ConfirmMerge
    val items = ui.items
    val selecting = selectedUris != null
    // The full header leaves only a few pixels of grid on an S24+
    // landscape selection (and on short split-screen windows). Keep the
    // person identity and count, but make room for checked thumbnails and the
    // bottom action while selecting; non-selection views remain unchanged.
    // FIND-1A (#2098): the scene panel and its matches need that room too.
    val compactHeader = (selecting || scene != null) && LocalConfiguration.current.screenHeightDp < 500
    val title = ui.name ?: "Add name"
    val menu = buildList {
        if (hostedSelection && !items.isNullOrEmpty()) add(AtlasHeaderMenuItem("Select", "atlas-person-select",
            onClick = { onSelectionChange(emptySet()) }))
        add(AtlasHeaderMenuItem(if (ui.name == null) "Add name" else "Edit name",
            "atlas-person-edit-name", onClick = { onDialog(PersonPageDialog.EditName) }))
        if (onChangePortrait != null) add(AtlasHeaderMenuItem(
            "Cover photo", "atlas-person-change-picture", onClick = onChangePortrait))
        add(AtlasHeaderMenuItem("Merge with…", "atlas-person-merge",
            onClick = { onDialog(PersonPageDialog.MergePicker) }))
        add(AtlasHeaderMenuItem("Remove from this person", "atlas-person-remove",
            enabled = (items?.size ?: 0) > 1,
            onClick = { onSelectionChange(emptySet()) }))
        if (onBirthDate != null) add(AtlasHeaderMenuItem(
            if (ui.hasBirthDate) "Edit birth date" else "Set birth date", "atlas-person-birth-date", onClick = onBirthDate))
        if (onGroups != null) add(AtlasHeaderMenuItem("Role and association", "atlas-person-groups-open", onClick = onGroups))
        // An ignored person is out of People already: only the way back is offered.
        if (ui.mayHide && !ui.ignored) add(AtlasHeaderMenuItem(
            if (ui.hidden) "Show this person" else "Hide this person",
            "atlas-person-hide", onClick = { onHide(!ui.hidden) }))
        if (onIgnore != null) add(AtlasHeaderMenuItem(
            if (ui.ignored) "Stop ignoring this person" else "Ignore this person",
            "atlas-person-ignore", onClick = { onIgnore(!ui.ignored) }))
    }
    // Real-ratio rows (#527) are a zoom stop of this page, not a separate route.
    var originalProportions by rememberSaveable(opening) { mutableStateOf(false) }
    var returnDensity by remember(opening) { mutableStateOf<GridDensity?>(null) }
    val menuOpen = remember(opening) { mutableStateOf(false) }
    val ratioRows = originalProportions && (hostedSelection || !selecting)
    val ranked = scene?.ranked == true
    // #2729: as on Pictures (#1681), a changed library leaves the photos on screen until the new ones are laid
    // out. Only the same page of photos ([place]), under the same photo access: [catalogueEpoch] moves with that.
    val keeper = remember(opening) { PicturesKeeper() }
    val keepFor = place?.let { listOf(it, catalogueEpoch) }
    val drawn = items?.let { newest ->
        keeper.show(newest, catalogueEpoch, catalogueEpoch, keepFor, pending = searching,
            order = if (ranked) null else sort)
    }
    // #1018: these rows have their own scroll state, not the square grid's.
    val rows = key(keepFor ?: items?.let(::CatalogSourceKey)) { rememberLazyListState() }
    val marked = scene?.marked?.takeIf { !selecting }
    val filtered = ui.kind != SearchMediaKind.ALL || people != null
    var viewOpen by rememberSaveable(opening) { mutableStateOf(false) }
    if (view != null && viewOpen && !selecting) PersonViewSheet(view, ratioRows, returnDensity,
        onOriginal = { originalProportions = true },
        onSquare = { returnDensity = it; originalProportions = false },
        onDismiss = { viewOpen = false })
    // #584: the app root colour, like Photos and People (one dark theme).
    Box(Modifier.fillMaxSize().background(DeepBg)
        .then(if (covered) Modifier.clearAndSetSemantics {} else Modifier.testTag("atlas-person-page"))) {
        val header: @Composable () -> Unit = {
            // Keep Back and ⋮ clear of the status bar, like the album page.
            Column(Modifier.fillMaxWidth().background(DeepBg)
                // A scene card can make the header taller than a small window or
                // 200 % font leaves room for; its buttons must stay reachable.
                .then(if (scene == null) Modifier else Modifier.scrollingHeader(
                    if (items.isNullOrEmpty()) null else if (ratioRows) rows else gridState))
                .statusBarsPadding()) {
                if (selecting && hostedSelection) {
                    val chosen = selectedUris.orEmpty()
                    val shown = items.orEmpty()
                    val allSelected = shown.isNotEmpty() && chosen.size >= shown.size
                    SamsungSelectionTopBar(
                        modifier = Modifier.atlasHeaderBar(),
                        headline = false, // The name stays the headline.
                        count = chosen.size,
                        allSelected = allSelected,
                        onToggleAll = {
                            onSelectionChange(if (allSelected) emptySet()
                                else shown.mapTo(HashSet()) { it.uri })
                        }
                    )
                } else if (selecting) {
                    SelectionBar(selectedUris.orEmpty().size, Modifier.atlasHeaderBar()) { onSelectionChange(null) }
                } else {
                    AtlasGalleryHeader(title = "", onBack = onBack, menuItems = menu, menuOpen = menuOpen,
                        passedTitle = ui.name.orEmpty(), actions = {
                            if (view != null) PageViewButton(view.kind, "atlas-person-view") {
                                // A size picked again after a pinch is a new choice.
                                returnDensity = null
                                viewOpen = true
                            }
                            // The sphere in the slab searches the page on top, and that one has no search.
                            if (!covered) searchAction?.invoke()
                        })
                }
                Column(Modifier.leavesWithAtlasHeader()) {
                Box(Modifier.fadesUnderAtlasBar()) { PersonHeader(ui, title, items,
                    // Words or a scene to look for need the room for what they find.
                    if (narrowed || scene != null) PersonPicture.Undecided else picture, portrait, picturePreview,
                    onPicture = if (selecting) null else onPicture,
                    onName = if (selecting) null else ({ onDialog(PersonPageDialog.EditName) }),
                    // #1649: the picture opens the chooser, except while
                    // selecting, when the selected photos stay the focus.
                    onPortrait = if (selecting) null else onChangePortrait,
                    onGroups = if (selecting) null else onGroups,
                    compact = compactHeader) }
                if (!selecting && scene == null && !narrowed) years?.invoke()
                // SORT-UI #1797: the same order line as Pictures, under the
                // person's name and count (no separate sort popup).
                if (!selecting && onSort != null && items != null && (items.isNotEmpty() || narrowed || filtered)) {
                    if (scene?.order != null) PhotosOrderLine(scene.order,
                        toTop = { gridState.requestScrollToItem(0) })
                    else PhotosOrderLine(sort = sort, onSort = {
                        // The rows of original proportions have no headings, and the albums' names are what this order is for.
                        if (it.key == MediaSortKey.ALBUM && sort.key != MediaSortKey.ALBUM && ratioRows) {
                            returnDensity = GridDensity.LARGE
                            originalProportions = false
                        }
                        onSort(it)
                    }, onShuffle = onShuffle, options = personSortOptions)
                }
                if (!selecting) people?.invoke()
                if (!selecting && scene != null) {
                    // The line or card sits right above its matches; the "Same
                    // person?" question is about the page and waits meanwhile.
                    scene.panel()
                    scene.noResultsFor?.let { words ->
                        AtlasEmptyState(
                            title = "No results for \u201C$words\u201D",
                            explanation = "Try another word or name.",
                            modifier = Modifier.padding(vertical = 24.dp),
                            bottomInset = 0.dp,
                            titleTag = "atlas-person-search-empty",
                            compact = true
                        )
                    }
                } else if (!selecting) samePerson?.invoke()
                } // Leaves with the photos (#2353).
            }
        }
        if (ratioRows) {
            // Real-ratio rows keep their own position; a return there is plain.
            val target = returnTarget
            LaunchedEffect(target) { if (target != null) onReturnApplied(target) }
        }
        // #2749: the gallery holds the header from the first frame on, also while the photos are read. Drawn by
        // another part of the page until then, it was a new header when they came, and a finger on it was lost.
        val loading: (@Composable () -> Unit)? = if (items != null) null else ({
            Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(28.dp).testTag("atlas-person-loading"))
            }
        })
        val photos = drawn?.items.orEmpty()
        CompositionLocalProvider(LocalPicturesKeeper provides keeper) { if (ratioRows) {
            // #527 on the person page: pinching out past the largest square stop
            // enters the same bar-free real-ratio rows as Photos and albums, and
            // pinching in returns to the grid. The header leaves with the rows as it
            // does with the squares: with a large photo in it, it would hold most of the screen.
            ObserveGridScrollFrames(rows, UsageAction.A10)
            AtlasRatioGallery(
                items = photos,
                loading = loading,
                aspectRatioOf = { it.displayAspectRatioOrNull() },
                onOpen = onOpen,
                state = rows,
                catalogueEpoch = catalogueEpoch,
                // SELECT-P1 (#1747): real-ratio rows select like Photos' rows.
                selectedMediaUris = marked ?: if (hostedSelection) selectedUris else null,
                onSelectionChange = if (hostedSelection && marked == null)
                    ({ next -> onSelectionChange(next) }) else null,
                onMediaToggle = if (marked != null) scene.onMark
                    else if (hostedSelection) ({ media ->
                    val current = selectedUris.orEmpty()
                    onSelectionChange(if (media.uri in current) current - media.uri
                        else current + media.uri)
                }) else null,
                onCompactGridRequested = { request ->
                    if (request.catalogueEpoch == catalogueEpoch) {
                        returnDensity = request.destination?.squareDensityOrNull()
                            ?: GridDensity.LARGE
                        originalProportions = false
                    }
                },
                keepPlaceFor = place,
                header = header
            )
        } else {
            var displayed by remember { mutableStateOf<TimelineDisplayedSlots?>(null) }
            val target = returnTarget
            LaunchedEffect(target, displayed, items, catalogueEpoch) {
                if (target == null || items == null) return@LaunchedEffect
                // Wait for the grid's own plan of exactly this projection, not of the photos it still shows (#2729).
                val slots = displayed?.takeIf {
                    it.source === items && it.catalogueEpoch == catalogueEpoch
                } ?: return@LaunchedEffect
                val index = withContext(Dispatchers.Default) { nativePersonReturnIndex(target, items) }
                if (index != null && index < slots.timeline.mediaCount) {
                    val slot = slots.timeline.entryForMedia(index)
                    if (!gridState.isItemOnScreen(slot)) gridState.scrollToItem(slot)
                }
                onReturnApplied(target)
            }
            val shownPlace = remember { arrayOfNulls<Any>(1) }
            val samePlace = place != null && shownPlace[0] == place
            SideEffect { if (items != null && !searching) shownPlace[0] = place }
            val order = if (drawn != null) drawn.order else sort.takeUnless { ranked }
            AtlasTimelineGallery(
                items = photos,
                loading = loading,
                // Best first is no date order: no date headers, and the scrub
                // handle counts photos.
                sort = order?.timelineSort() ?: TimelineSort.RANDOM,
                mediaSort = order,
                gridState = gridState,
                onOpen = onOpen,
                // Under a scene panel an empty list is still a search, never "No photos yet".
                busy = searching || (items.isNullOrEmpty() && (scene != null || narrowed && atlasBarSaysNoMatch())),
                emptyTitle = when {
                    narrowed -> "No matching pictures"
                    ui.kind == SearchMediaKind.VIDEOS -> "No videos"
                    ui.kind == SearchMediaKind.PHOTOS -> "No photos"
                    filtered -> "No matching pictures"
                    else -> null
                },
                onDisplayedSlots = { displayed = it },
                viewKey = PERSON_GRID_KEY,
                catalogueEpoch = catalogueEpoch,
                preserveScrollOnIncremental = samePlace && sort.key != MediaSortKey.RANDOM,
                keepPlaceFor = place,
                // #642: a person's photos are spread over many days; merge the
                // sparse ones so they fill rows instead of one photo per header.
                mergeSparseDays = true,
                selectedMediaUris = marked ?: selectedUris,
                // #556: long-press starts selection, drag extends it, header circles toggle a day.
                onSelectionChange = if (marked != null) null else ({ next -> onSelectionChange(next) }),
                onMediaToggle = if (marked != null) scene.onMark else ({ media ->
                    val current = selectedUris.orEmpty()
                    onSelectionChange(if (media.uri in current) current - media.uri
                        else current + media.uri)
                }),
                header = header,
                onOriginalProportionsRequested = { request ->
                    if ((hostedSelection || !selecting) && request.catalogueEpoch == catalogueEpoch &&
                        request.destination == GalleryZoomStop.ORIGINAL) {
                        originalProportions = true
                    }
                },
                entryDensity = returnDensity,
                modifier = Modifier.fillMaxSize()
            )
        } }
        if (selecting && !hostedSelection) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            ) {
                Box(Modifier.navigationBarsPadding().heightIn(min = 64.dp).fillMaxWidth(),
                    contentAlignment = Alignment.Center) {
                    TextButton(
                        onClick = { onRemoveSelected?.invoke() },
                        enabled = onRemoveSelected != null,
                        modifier = Modifier.testTag("atlas-person-remove-confirm")
                    ) { Text("Remove from this person") }
                }
            }
        }
    }
    when (val step = dialog) {
        PersonPageDialog.EditName -> nameDialog()
        PersonPageDialog.MergePicker -> mergePicker()
        is PersonPageDialog.ConfirmMerge -> confirmMerge(step)
        null -> Unit
    }
}

/**
 * FIND-1A (#2098): scrolls a header that is taller than its page. It lies over
 * [grid], so a drag it does not need itself still scrolls the photos, as it does
 * on the plain header; null when no grid lies under it. A header that reaches under
 * the floating bar gets room after its end, so its last button scrolls clear of it.
 */
@Composable
internal fun Modifier.scrollingHeader(grid: ScrollableState?): Modifier {
    val fling = ScrollableDefaults.flingBehavior()
    val toGrid = remember(grid, fling) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                if (grid == null || source != NestedScrollSource.UserInput) Offset.Zero
                else Offset(0f, -grid.dispatchRawDelta(-available.y))

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (grid == null) return Velocity.Zero
                grid.scroll { with(fling) { performFling(-available.y) } }
                return available
            }
        }
    }
    val bar = LocalAtlasBottomChrome.current
    var window by remember { mutableIntStateOf(Constraints.Infinity) }
    return nestedScroll(toGrid)
        .layout { measurable, constraints ->
            window = constraints.maxHeight
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        }
        .verticalScroll(rememberScrollState())
        .layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            val end = placeable.height + bar.roundToPx()
            layout(placeable.width, if (end > window) end else placeable.height) { placeable.place(0, 0) }
        }
}

@Composable
private fun SelectionBar(count: Int, modifier: Modifier = Modifier, onClose: () -> Unit) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 4.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onClose, modifier = Modifier.testTag("atlas-person-select-close")) {
            Icon(Icons.Filled.Close, contentDescription = "Cancel")
        }
        Text(if (count == 0) "Select items" else "$count selected",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.testTag("atlas-person-select-count"))
    }
}

/**
 * #580 "Same person?": an unnamed group that may be this person, with its
 * face and size. Only a question: Yes adds the group to this person, No keeps
 * it apart and the pair is not asked again. Nothing is joined without an answer.
 */
@Composable
internal fun SamePersonCard(
    otherFaces: Int,
    otherPortrait: @Composable () -> Unit,
    onAnswer: (Boolean) -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag("atlas-person-same")) {
        Row(Modifier.padding(start = AtlasSpace.Gutter, top = 8.dp, end = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(56.dp).clip(HeroShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .testTag("atlas-person-same-portrait"),
                contentAlignment = Alignment.Center
            ) { otherPortrait() }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("Same person?", style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface)
                Text(if (otherFaces == 1) "1 more face" else "%,d more faces"
                        .format(java.util.Locale.US, otherFaces),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("atlas-person-same-count"))
            }
            TextButton(onClick = { onAnswer(false) },
                modifier = Modifier.testTag("atlas-person-same-no")) { Text("No") }
            TextButton(onClick = { onAnswer(true) },
                modifier = Modifier.testTag("atlas-person-same-yes")) { Text("Yes") }
        }
        AtlasHeadlineRule()
    }
}

/** The default portrait while no face crop is available. */
@Composable
internal fun PersonPortraitFallback() {
    Icon(Icons.Filled.Person, contentDescription = null,
        modifier = Modifier.fillMaxSize(0.6f), tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

/**
 * "Edit name" on the Same person? question, which stays behind it: the faces it is about, one
 * field, existing names suggested as you type, Cancel and Save. It stays open while it saves.
 * A person page asks for a name in its own headline ([PersonNamePage]).
 */
@Composable
internal fun PersonNameDialog(
    initial: String,
    suggestions: (String) -> List<NativePersonAlbum>,
    suggestionPortrait: @Composable (NativePersonAlbum) -> Unit,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    sourcePreview: @Composable (Boolean) -> Unit,
    busy: Boolean = false,
    error: String? = null,
    valid: Boolean = true,
    editing: Boolean = initial.isNotEmpty(),
    loading: Boolean = false,
    onPick: ((NativePersonAlbum) -> Unit)? = null,
    onRetry: ((String) -> Unit)? = null,
    expandedMatches: Boolean = false,
    onExpandedChange: (Boolean) -> Unit = {},
    onQueryChange: (String) -> Unit = {},
    /** #1647: the saved name, when [initial] is what the user was still typing. */
    originalName: String = initial
) {
    var text by remember { mutableStateOf(initial) }
    val original = remember { originalName }
    // The page closes this dialog when the phone turns.
    val field = rememberNameFieldText(text, selected = initial == original, saved = false)
    fun save(name: String) =
        if (original.isNotEmpty() && name.trim() == original) onDismiss() else onSave(name)
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val shown = suggestions(text)
    val expanded = expandedMatches
    Dialog(onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false,
            dismissOnBackPress = !busy, dismissOnClickOutside = !busy)) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center) {
            val compact = maxHeight < 400.dp || LocalDensity.current.fontScale > 1.2f
            Surface(Modifier.widthIn(max = 420.dp).fillMaxWidth()
                .testTag("atlas-person-name-dialog"),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(if (editing) "Edit name" else "Add name",
                        style = MaterialTheme.typography.titleMedium)
                    sourcePreview(compact)
                    if (valid) {
                        NameFieldFocus(focus)
                        OutlinedTextField(value = field.value,
                            onValueChange = { next ->
                                field.edit(next) { if (it.length <= 80) { text = it; onQueryChange(it) } }
                            },
                            enabled = !busy, singleLine = true,
                            placeholder = { Text("Name") },
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = {
                                if (!busy && !loading && error == null && text.isNotBlank()) {
                                    keyboard?.hide()
                                    save(text)
                                }
                            }),
                            modifier = Modifier.fillMaxWidth().focusRequester(focus)
                                .testTag("atlas-person-name-field"))
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Name search", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f))
                        if (compact && !expanded && shown.size > 5 && !busy &&
                            !loading && valid && error == null)
                            TextButton(onClick = { onExpandedChange(true) },
                                modifier = Modifier.heightIn(min = 48.dp)
                                    .testTag("atlas-person-name-more")) { Text("More people") }
                    }
                    if (busy || loading || !valid || error != null) {
                        Row(Modifier.heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (busy || loading) QueueNamingProgress()
                            Text(if (busy) "Saving name…" else if (loading) "Loading face…"
                                else error ?: "Group changed.",
                                modifier = Modifier.weight(1f))
                            if (!busy && !loading && valid && onRetry != null)
                                TextButton(onClick = { onRetry(text) }) { Text("Retry") }
                        }
                    } else if (shown.isEmpty()) {
                        Text(if (text.isBlank()) "Type a name" else "No matching names",
                            Modifier.padding(vertical = 8.dp))
                    } else {
                        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)
                            .heightIn(max = if (compact) 48.dp else 144.dp)
                            .testTag("atlas-person-name-results")) {
                            items(if (expanded) shown else shown.take(5),
                                key = { it.person.value }) { person ->
                                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    .clickable {
                                        keyboard?.hide()
                                        if (onPick == null) onSave(person.name) else onPick(person)
                                    }.testTag("atlas-person-name-suggestion"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Box(Modifier.size(36.dp).clip(HeroShape)
                                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                                        contentAlignment = Alignment.Center) { suggestionPortrait(person) }
                                    Text(person.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        if (!compact && !expanded && shown.size > 5)
                            TextButton(onClick = { onExpandedChange(true) },
                                modifier = Modifier.heightIn(min = 48.dp)
                                    .testTag("atlas-person-name-more")) { Text("More people") }
                    }
                    Row(Modifier.fillMaxWidth().testTag("atlas-person-name-footer"),
                        horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onDismiss, enabled = !busy,
                            modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(if (valid) "Cancel" else "Return")
                        }
                        Button(onClick = { keyboard?.hide(); save(text) },
                            enabled = valid && !busy && !loading && error == null && text.isNotBlank(),
                            modifier = Modifier.heightIn(min = 48.dp)
                                .testTag("atlas-person-name-save")) { Text("Save") }
                    }
                }
            }
        }
    }
}

/** Indeterminate held sphere: climbs its arc while working, without fake counts. */
@Composable
private fun QueueNamingProgress() {
    val context = LocalContext.current
    val reducedMotion = AtlasMotion.animationsDisabled(context)
    val phase = if (reducedMotion) 0.15f else {
        val transition = rememberInfiniteTransition(label = "naming held sphere")
        val animated by transition.animateFloat(initialValue = 0.08f, targetValue = 0.92f,
            animationSpec = infiniteRepeatable(
                animation = AtlasMotion.loop(900, AtlasMotion.SineInOut70),
                repeatMode = RepeatMode.Reverse),
            label = "sphere arc")
        animated
    }
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val brand = MaterialTheme.colorScheme.primary
    Canvas(Modifier.size(32.dp).testTag("atlas-person-name-progress")) {
        val radius = size.minDimension / 2 - 6.dp.toPx()
        val origin = Offset(size.width / 2, size.height / 2)
        drawArc(ink.copy(alpha = .55f), 180f, 180f, false,
            topLeft = Offset(origin.x - radius, origin.y - radius),
            size = androidx.compose.ui.geometry.Size(radius * 2, radius * 2),
            style = Stroke(2.dp.toPx()))
        val angle = Math.PI * (1.0 + phase)
        drawCircle(brand, radius = 4.dp.toPx(),
            center = Offset(origin.x + radius * kotlin.math.cos(angle).toFloat(),
                origin.y + radius * kotlin.math.sin(angle).toFloat()))
    }
}

/** "Merge with…": every other named person as a round face with a name. */
@Composable
internal fun PersonMergePicker(
    people: List<NativePersonAlbum>,
    portrait: @Composable (NativePersonAlbum) -> Unit,
    onDismiss: () -> Unit,
    onPick: (NativePersonAlbum) -> Unit
) {
    Dialog(onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("atlas-person-merge-picker"),
            color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                AtlasGalleryHeader(title = "Merge with", onBack = onDismiss, headline = AtlasHeadline.Sub)
                if (people.isEmpty()) {
                    Text("No other named people yet", Modifier.padding(24.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(people, key = { it.person.value }) { person ->
                            Column(
                                Modifier.clickable { onPick(person) }
                                    .testTag("atlas-person-merge-candidate"),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(HeroShape)
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                                    contentAlignment = Alignment.Center) { portrait(person) }
                                Text(person.name, style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The merge question over the Same person? page. A person page asks it as [PersonSameNamePage]. */
@Composable
internal fun PersonMergeConfirm(
    currentName: String?,
    into: NativePersonAlbum,
    onDismiss: () -> Unit,
    onMerge: () -> Unit,
    portraits: @Composable () -> Unit,
    enabled: Boolean = true,
    busy: Boolean = false,
    error: String? = null,
    onRetry: (() -> Unit)? = null,
    loading: Boolean = false
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Merge people?") },
        text = {
            // Scrolls when a short window or large text leaves too little room.
            Column(Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                portraits()
                if (busy || loading) QueueNamingProgress()
                Text(error ?: if (busy) "Saving name…" else if (loading) "Loading faces…"
                    else if (currentName == null) "These photos will be added to ${into.name}."
                    else "$currentName and ${into.name} will become one person.")
            }
        },
        confirmButton = {
            Button(onClick = if (error != null && onRetry != null) onRetry else onMerge,
                enabled = enabled && !busy && !loading && (error == null || onRetry != null),
                modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-person-merge-confirm")) {
                Text(if (error != null && onRetry != null) "Retry" else "Merge")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") } },
        modifier = Modifier.testTag("atlas-person-merge-dialog")
    )
}

/**
 * Collections → Hidden → Hidden people: one row each; tapping one opens its
 * page, where ⋮ → Show this person brings it back.
 */
@Composable
internal fun HiddenPeopleScreen(
    people: List<NativePersonAlbum>,
    portrait: @Composable (NativePersonAlbum) -> Unit,
    onBack: () -> Unit,
    onOpen: (NativePersonAlbum) -> Unit,
    onSearchWholeLibrary: (() -> Unit)? = null,
    onOpenNeedsSplitting: (() -> Unit)? = null,
    needsSplittingCount: Int = 0,
    /** #1646: the scroll place, held by the host while a person page covers the list. */
    listState: LazyListState = rememberLazyListState(),
    /** #1646: this list's own search when the host keeps it across Back and rotation, as on People. */
    search: ScopedSearchState? = null,
    /** YEARS-1 (#586): the same list for Ignored people. */
    ignored: Boolean = false,
    /** #2343: the ignored groups without a name, largest first, under the people with one. */
    groups: List<IgnoredGroupRow> = emptyList(),
    groupPortrait: @Composable (FaceClusterId) -> Unit = {},
    onOpenGroup: (FaceClusterId) -> Unit = {},
    /** False while People has not been read: a list that is not there yet is not an empty one. */
    known: Boolean = true
) {
    val name = if (ignored) "ignored" else "hidden"
    val ownSearch = remember { ScopedSearchState() }
    val listSearch = search ?: ownSearch
    var searchText by listSearch.queryState
    val visiblePeople = scopedNamedMatches(people, searchText) { it.name }
    // A search in this list goes by name.
    val visibleGroups = if (searchText.isBlank()) groups else emptyList()
    val nobody = people.isEmpty() && groups.isEmpty()
    // AtlasGalleryHeader already clears the status bar here (People's own inset).
    Column(Modifier.fillMaxSize().background(DeepBg).testTag("atlas-people-$name")) {
        AtlasGalleryHeader(title = if (ignored) "Ignored people" else "Hidden people", onBack = onBack, headline = AtlasHeadline.Sub,
            actions = {
            AtlasSearch(query = searchText, onQueryChange = { searchText = it },
                historyScope = SearchHistoryScope.PEOPLE,
                barNoMatchText = if (visiblePeople.isEmpty() && visibleGroups.isEmpty() && !nobody)
                    "No people match “${searchText.trim()}”" else null,
                kept = search,
                onScopeChange = { scope ->
                    if (scope == AtlasSearchScope.LIBRARY) onSearchWholeLibrary?.invoke()
                })
        })
        if (onOpenNeedsSplitting != null) {
            // The count is intentionally local to Hidden, never ordinary People.
            TextButton(
                onClick = onOpenNeedsSplitting,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .testTag("atlas-hidden-needs-splitting-open")
            ) { Text("Needs splitting ($needsSplittingCount)") }
        }
        if (visiblePeople.isEmpty() && visibleGroups.isEmpty()) {
            if (known) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                // Without hidden people the bar has nothing to say about a word.
                if (searchText.isBlank() || nobody || !atlasBarSaysNoMatch()) Text(
                    if (searchText.isBlank()) "No $name people" else "No matching people",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return@Column
        }
        // The headline ends in a line of its own, so the first row under it draws none.
        val underHeadline = onOpenNeedsSplitting == null
        LazyColumn(Modifier.fillMaxSize().testTag("atlas-people-$name-list"), state = listState) {
            itemsIndexed(visiblePeople, key = { _, person -> person.person.value }) { at, person ->
                CollectionPageRow(person.name, null, emptyList(), onOpen = { onOpen(person) },
                    modifier = Modifier.padding(horizontal = AtlasSpace.Gutter).testTag("atlas-people-$name-person"),
                    portrait = { portrait(person) }, ruled = at > 0 || !underHeadline) { _, _ -> }
            }
            itemsIndexed(visibleGroups, key = { _, row -> row.group.anchor.localHex }) { at, row ->
                CollectionPageRow("No name", row.count, emptyList(), onOpen = { onOpenGroup(row.group) },
                    modifier = Modifier.padding(horizontal = AtlasSpace.Gutter).testTag("atlas-people-$name-group"),
                    portrait = { groupPortrait(row.group) },
                    ruled = at > 0 || visiblePeople.isNotEmpty() || !underHeadline,
                    spoken = listOfNotNull("Person without a name", row.count).joinToString()) { _, _ -> }
            }
        }
    }
}

/** #2343: a group without a name on the list of ignored people; [count] is null until its photos are counted. */
internal data class IgnoredGroupRow(val group: FaceClusterId, val count: String?)
