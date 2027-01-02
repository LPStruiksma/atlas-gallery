package nl.atlas.gallery.featureidentity.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nl.atlas.gallery.CatalogSourceKey
import nl.atlas.gallery.MediaPreview
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.MediaSort
import nl.atlas.gallery.MediaSortKey
import nl.atlas.gallery.OverviewFacetPanel
import nl.atlas.gallery.PhotosOrderLine
import nl.atlas.gallery.Same
import nl.atlas.gallery.WantSearchPlaces
import nl.atlas.gallery.asSelection
import nl.atlas.gallery.asStandardSort
import nl.atlas.gallery.featurealbums.AlbumRoute
import nl.atlas.gallery.featurealbums.AlbumSort
import nl.atlas.gallery.featurealbums.albumDisplayName
import nl.atlas.gallery.featuredesign.AtlasConfirm
import nl.atlas.gallery.featuredesign.AtlasEmptyState
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasGalleryLoading
import nl.atlas.gallery.featuredesign.AtlasHeaderPart
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasScrollAwayHeader
import nl.atlas.gallery.featuredesign.AtlasSelectionSphere
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuredesign.atlasRuleColor
import nl.atlas.gallery.featuredesign.rememberNameFieldText
import nl.atlas.gallery.featuregrid.AtlasTimelineGallery
import nl.atlas.gallery.featuregrid.rememberAtlasGridState
import nl.atlas.gallery.featureidentity.engine.FaceBox
import nl.atlas.gallery.featureintents.PickerAlbums
import nl.atlas.gallery.featureintents.PickerBar
import nl.atlas.gallery.featureintents.PickerPlace
import nl.atlas.gallery.featuresearch.AtlasSearch
import nl.atlas.gallery.featuresearch.ScopedSearchState
import nl.atlas.gallery.featuresearch.whyNothing
import nl.atlas.gallery.overviewOwn
import nl.atlas.gallery.rememberLastLoaded
import nl.atlas.gallery.rememberOverviewMatches
import nl.atlas.gallery.rememberOverviewScopeChip
import nl.atlas.gallery.standardMediaSortOptions
import nl.atlas.gallery.steadyNoMatchText
import nl.atlas.gallery.timelineSort

/** "8 photos of Ada": what a page about somebody's reference photos says under its headline. */
internal fun photosOf(count: Int, name: String) = when (count) {
    0 -> "No photos of $name"
    1 -> "1 photo of $name"
    else -> "$count photos of $name"
}

/**
 * S7 "Photos used" (#1898, #796): a page with the reference faces, each removable, "Add photos" as
 * the one thing to do and "Forget photos for <name>" behind the shared question.
 */
@Composable
internal fun PhotosUsedPage(state: SwapPersonUiState, machine: SwapPersonMachine) {
    val name = state.person?.displayName ?: "this person"
    val photos = state.photosUsed
    SwapPage("swap-photos-used-sheet") {
        val grid = rememberLazyGridState()
        AtlasScrollAwayHeader(grid, Modifier.fillMaxWidth().weight(1f), header = {
            AtlasGalleryHeader(
                title = "Photos used",
                headline = AtlasHeadline.Sub,
                modifier = Modifier.background(MaterialTheme.colorScheme.background),
                subtitle = photos?.let { photosOf(it.size, name) },
                onBack = machine::closeSheet,
                backTag = "swap-photos-used-close"
            )
        }) { top ->
            LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize().testTag("swap-photos-used-grid"), state = grid,
                contentPadding = PaddingValues(start = AtlasSpace.Gutter, end = AtlasSpace.Gutter, top = top + 8.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(AtlasSpace.TileGap),
                verticalArrangement = Arrangement.spacedBy(AtlasSpace.TileGap)) {
                if (photos == null) items(6) {
                    Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(SwapPhotoShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant))
                } else items(photos, key = { it.id }) { photo ->
                    Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(SwapPhotoShape).testTag("swap-reference")) {
                        FaceCropImage(photo.face.image, photo.face.box, Modifier.fillMaxSize())
                        IconButton({ machine.removeReference(photo.id) }, Modifier.align(Alignment.TopEnd)
                            .size(AtlasSpace.MinimumTarget).testTag("swap-reference-remove")) {
                            RemoveMark("Remove this photo")
                        }
                    }
                }
            }
        }
        HorizontalDivider(color = atlasRuleColor())
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = AtlasSpace.Gutter, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SwapPrimaryButton("Add photos", "swap-add-photos", { machine.choosePhotos(state.person?.profileId) })
            SwapQuietButton("Forget photos for $name", "swap-forget", machine::askForget)
        }
    }
    if (state.forgetDialog) AtlasConfirm(
        question = "Forget photos for $name?",
        consequence = "Your saved photos stay.",
        actionLabel = "Forget",
        onConfirm = machine::forget,
        onDismiss = machine::cancelForget,
        modifier = Modifier.testTag("swap-forget-dialog"),
        confirmTag = "swap-forget-confirm"
    )
}

@Composable
private fun RemoveMark(description: String, modifier: Modifier = Modifier) =
    Box(modifier.size(24.dp).clip(CircleShape).background(SwapColors.StrongScrim), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.Close, contentDescription = description, tint = Color.White, modifier = Modifier.size(16.dp))
    }

private enum class SwapPickerPlace { PICTURES, ALBUMS }

/** How many are chosen, and what that means for going on. */
internal fun chosenLine(chosen: Int): String = when {
    chosen >= SwapPickState.MAX_PICK -> "$chosen chosen. Remove one to choose another."
    chosen >= SwapPickState.MIN_PICK -> "$chosen chosen, up to ${SwapPickState.MAX_PICK}"
    else -> "$chosen chosen, at least ${SwapPickState.MIN_PICK}"
}

/**
 * S8 "Choose photos" (#1898, #796): a page to pick 3 to 12 photos of one person from the whole
 * library or an album, as the picker another app opens (#800). Then, for somebody new, a page for an
 * optional name. A photo with several faces asks "Which one is <name>?" unless the local match is
 * clear; the search, the album and the place in the photos wait underneath.
 */
@Composable
internal fun ChoosePhotosPage(state: SwapPersonUiState, pick: SwapPickState, machine: SwapPersonMachine) {
    val who = state.person?.displayName
    val asking = pick.asking?.takeIf { state.sheet == SwapSheet.WHICH_FACE }
    val covered = pick.naming || asking != null
    Box(Modifier.fillMaxSize()) {
        // What is under another page is not read out.
        Box(if (covered) Modifier.fillMaxSize().clearAndSetSemantics { } else Modifier.fillMaxSize()) {
            PhotoChooser(pick, who, machine, active = !covered)
        }
        // Made only when a page opens, so that it comes after the handler of an open search:
        // Back answers the question, and leaves the search under it open.
        if (covered) BackHandler { machine.close() }
        val focus = LocalFocusManager.current
        LaunchedEffect(asking != null) { if (asking != null) focus.clearFocus() } // The keyboard goes with the search.
        if (pick.naming) NamingPage(pick, machine)
        if (asking != null) WhichFacePage(asking, state.person?.displayName ?: "this person", machine, pick.message)
    }
}

/** Photos in the order [sort], of one access to the library; never compared by content. */
private class ChooserPhotos(val items: List<MediaRecord>, val sort: MediaSort, val of: Any, val searched: Boolean = false)

/**
 * The photos of one place of the chooser for [of], in the order of [sort]: null before the first answer.
 * The last ones stay while another order or a changed library is laid out, but never those of another place
 * or of another access to the library.
 */
@Composable
private fun rememberChooserPhotos(
    source: List<MediaRecord>?, sort: MediaSort, of: Any, arrange: (List<MediaRecord>, () -> Unit) -> List<MediaRecord>
): ChooserPhotos? {
    val arranged by produceState<ChooserPhotos?>(null, source?.let(::CatalogSourceKey), sort, of) {
        if (value?.of != of) value = null
        if (source != null) value = withContext(Dispatchers.Default) {
            val work = coroutineContext
            ChooserPhotos(arrange(source) { work.ensureActive() }, sort, of)
        }
    }
    return arranged?.takeIf { it.of == of }
}

/** Runs [then] with the value before, each time that [value] is another one; not for the first. */
@Composable
private fun <T> OnChange(value: T, then: (before: T) -> Unit) {
    val before = remember { arrayOfNulls<Any>(1).also { it[0] = value } }
    LaunchedEffect(value) {
        @Suppress("UNCHECKED_CAST") val old = before[0] as T
        before[0] = value
        if (old != value) then(old)
    }
}

@Composable
private fun PhotoChooser(pick: SwapPickState, who: String?, machine: SwapPersonMachine, active: Boolean) {
    var sort by remember(pick.session) { mutableStateOf(MediaSort.default) }
    var albumSort by remember(pick.session) { mutableStateOf(AlbumSort.RECENT) }
    var album by remember(pick.session) { mutableStateOf<AlbumRoute?>(null) }
    var place by remember(pick.session) { mutableStateOf(SwapPickerPlace.PICTURES) }
    val route = album.takeIf { place == SwapPickerPlace.ALBUMS }
    BackHandler(active && route != null) { album = null }
    // As on the pages of Atlas, each place has its own search (#1920).
    val photoSearch = remember(pick.session) { ScopedSearchState() }
    val albumsSearch = remember(pick.session) { ScopedSearchState() }
    val insideSearch = remember(pick.session, route) { ScopedSearchState() }
    val search = if (route == null) photoSearch else insideSearch

    val library = pick.photos.records
    val ordered = rememberChooserPhotos(library, sort, pick.access) { all, going -> swapChooserOrder(all, sort, going) }
    val inAlbum = rememberChooserPhotos(ordered?.items.takeIf { route != null }, ordered?.sort ?: sort, pick.access to route) { all, going ->
        if (route == null) all else swapAlbumPhotos(all, route, going)
    }
    val page = if (route == null) ordered else inAlbum

    // The shared search of Atlas: the same words, dates, people and albums as on Pictures, only in this place.
    val atlas = LocalSwapChooserSearch.current
    WantSearchPlaces(search.active)
    val matches = rememberOverviewMatches(search, search.active && page != null, page?.items.orEmpty(), library,
        atlas.people, atlas.epoch, atlas.galleryGrant, atlas.named, atlas.roster)
    val searching = search.active && matches == null
    val found = if (!search.active) page else if (page == null || matches == null) null
        else remember(page, CatalogSourceKey(matches)) { ChooserPhotos(matches, page.sort, page.of, searched = true) }
    // While other words are looked for, the photos before them stay.
    val shown = rememberLastLoaded(Triple(pick.session, pick.access, route), found)
    val nobody = atlas.named.groups.whyNothing(search.facets)
    val noMatch = steadyNoMatchText(if (!search.active || searching || found?.items?.isEmpty() != true) null
        else nobody ?: "No photos match ${search.described}", pending = searching, page = search)

    // What a search finds has its own place: it opens at its top, right under the field, and the
    // photos are where they were once it closes.
    val timelineGridState = rememberAtlasGridState()
    val albumGridState = key(route) { rememberAtlasGridState() }
    val foundGridState = key(route) { rememberAtlasGridState() }
    val pageGridState = if (route == null) timelineGridState else albumGridState
    OnChange(search to sort) { if (it.first === search) pageGridState.requestScrollToItem(0) }
    OnChange(listOf(search, search.query, search.facets, sort)) { foundGridState.requestScrollToItem(0) }
    val selectedUris = remember(pick.chosen) { pick.chosen.mapTo(LinkedHashSet()) { it.first.id } }
    val pickNumbers = remember(pick.chosen) { pick.chosen.withIndex().associate { (i, chosen) -> chosen.first.id to i + 1 } }
    val toggle = { record: MediaRecord -> machine.togglePick(pick.photos.pick(record)) }
    val personPhotos = rememberChooserPhotos(ordered?.items, ordered?.sort ?: sort, pick.access to Same(pick.personPhotoUris)) { all, _ ->
        pick.personPhotoUris.orEmpty().let { theirs -> if (theirs.isEmpty()) emptyList() else all.filter { it.uri in theirs } }
    }?.items.orEmpty()

    val albumName = route?.let { albumDisplayName(it.relativePath) }
    val albumChip = rememberOverviewScopeChip(albumName.orEmpty(), page?.items?.firstOrNull())
    @Composable fun Header(orderLine: (@Composable () -> Unit)?, find: (@Composable () -> Unit)?) = AtlasGalleryHeader(
        title = albumName ?: "Choose photos",
        headline = AtlasHeadline.Sub,
        modifier = Modifier.background(MaterialTheme.colorScheme.background),
        subtitle = if (route == null) "3 to 12 photos of " + (who?.takeIf { pick.forProfile != null } ?: "one person") else null,
        onBack = { if (route != null) album = null else machine.closeSheet() },
        backDescription = if (route != null) "Back to albums" else "Back",
        backTag = if (route != null) "swap-choose-album-back" else "swap-choose-close",
        orderLine = orderLine,
        actions = { find?.invoke() }
    )
    val header = @Composable {
        Column {
            Header(
                orderLine = { PhotosOrderLine(sort.asSelection(), { chosen -> chosen.asStandardSort()?.let { sort = it } },
                    onShuffle = {}, options = swapPickSorts) },
                find = {
                    AtlasSearch(
                        query = search.query,
                        onQueryChange = { search.query = it },
                        showScopeChips = false,
                        kept = search,
                        noMatchText = noMatch,
                        onClosed = { search.clear() },
                        // The Search key reads a typed name as the person, as it does on Pictures.
                        onSubmitted = { search.submit(atlas.named.groups) },
                        scopeChip = albumChip.takeIf { route != null },
                        suggestionsTool = {
                            OverviewFacetPanel(search, albumName ?: "All photos", page?.items.orEmpty(), atlas.people,
                                atlas.named, overviewOwn(route, null))
                        }
                    )
                }
            )
            if (route == null && !search.active && personPhotos.isNotEmpty() && who != null) AtlasHeaderPart {
                Column(Modifier.background(MaterialTheme.colorScheme.background).padding(top = 8.dp, bottom = 4.dp)) {
                    GroupTitle(photosOf(personPhotos.size, who), "swap-choose-person-heading")
                    LazyRow(Modifier.fillMaxWidth().testTag("swap-choose-person-strip"),
                        contentPadding = PaddingValues(horizontal = AtlasSpace.Gutter),
                        horizontalArrangement = Arrangement.spacedBy(AtlasSpace.TileGap)) {
                        items(personPhotos, key = { it.uri }) { photo ->
                            SwapPickPhotoTile(photo, pickNumbers[photo.uri], { toggle(photo) }, Modifier.width(84.dp))
                        }
                    }
                    GroupTitle("All photos", "swap-choose-all-photos-heading")
                }
            }
        }
    }

    SwapPage("swap-choose-sheet") {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            when {
                pick.loading -> Column(Modifier.fillMaxSize()) {
                    Header(null, null)
                    AtlasGalleryLoading(bottomInset = 0.dp)
                }
                pick.failed -> Column(Modifier.fillMaxSize()) {
                    Header(null, null)
                    AtlasEmptyState(title = "Your photos couldn't be loaded",
                        explanation = if (pick.chosen.isEmpty()) "" else "Nothing you chose is lost.",
                        actionLabel = "Try again", onAction = machine::retryPhotos, bottomInset = 0.dp)
                }
                pick.photos.isEmpty() -> Column(Modifier.fillMaxSize()) {
                    Header(null, null)
                    AtlasEmptyState(title = "No photos to choose from", bottomInset = 0.dp)
                }
                place == SwapPickerPlace.ALBUMS && route == null -> PickerAlbums(
                    items = library,
                    sort = albumSort,
                    onSort = { albumSort = it },
                    search = albumsSearch,
                    header = { order, find -> Header(order, find) },
                    onOpen = { album = it }
                )
                shown == null -> Column(Modifier.fillMaxSize()) {
                    header()
                    AtlasGalleryLoading(bottomInset = 0.dp)
                }
                else -> key(route) {
                    AtlasTimelineGallery(
                        items = shown.items,
                        sort = shown.sort.timelineSort(),
                        gridState = if (shown.searched) foundGridState else pageGridState,
                        onOpen = toggle,
                        modifier = Modifier.fillMaxSize().testTag("swap-choose-grid"),
                        viewKey = "swap-choose-photos",
                        catalogueEpoch = pick.access.toLong(),
                        // New photos that arrive meanwhile do not move the ones being looked at.
                        preserveScrollOnIncremental = !search.active,
                        selectedMediaUris = selectedUris,
                        pickNumbers = pickNumbers,
                        onMediaToggle = toggle,
                        fastScrollAlwaysShown = true,
                        header = header,
                        mediaSort = shown.sort,
                        emptyTitle = "" // The search has said that nothing matches.
                    )
                }
            }
        }
        HorizontalDivider(color = atlasRuleColor())
        pick.message?.let { SwapMessage(it, "swap-choose-message") }
        Text(chosenLine(pick.chosen.size), Modifier.fillMaxWidth()
            .padding(start = AtlasSpace.Gutter, end = AtlasSpace.Gutter, top = 10.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }.testTag("swap-choose-count"),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (pick.chosen.isNotEmpty()) LazyRow(Modifier.fillMaxWidth().testTag("swap-choose-tray"),
            contentPadding = PaddingValues(start = AtlasSpace.Gutter, end = AtlasSpace.Gutter, top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            items(pick.chosen, key = { it.first.id }) { (photo, _) ->
                Box(Modifier.size(AtlasSpace.MinimumTarget).clip(SwapPhotoShape)
                    .clickable(role = Role.Button) { machine.togglePick(photo) }.testTag("swap-choose-tray-photo")) {
                    MediaPreview(photo.media, Modifier.fillMaxSize(), ContentScale.Crop, 128)
                    RemoveMark("Remove selected photo", Modifier.align(Alignment.TopEnd).padding(2.dp))
                }
            }
        }
        PickerBar(doneLabel = "Next", doneEnabled = pick.canContinue, onDone = machine::pickNext, doneTag = "swap-choose-next") {
            PickerPlace("Pictures", place == SwapPickerPlace.PICTURES, "swap-choose-photos-tab") { place = SwapPickerPlace.PICTURES }
            PickerPlace("Albums", place == SwapPickerPlace.ALBUMS, "swap-choose-albums-tab") {
                album = null
                place = SwapPickerPlace.ALBUMS
            }
        }
    }
    if (pick.leaving) AtlasConfirm(
        question = if (pick.chosen.size == 1) "Discard the chosen photo?" else "Discard ${pick.chosen.size} chosen photos?",
        consequence = "You can choose again later.",
        actionLabel = "Discard",
        onConfirm = machine::discardChoice,
        onDismiss = machine::keepChoosing,
        modifier = Modifier.testTag("swap-choose-leave-dialog"),
        confirmTag = "swap-choose-discard",
        cancelTag = "swap-choose-keep",
        cancelLabel = "Keep choosing"
    )
}

/** Random says nothing when you look for somebody's photos; the other orders of Pictures do. */
private val swapPickSorts = standardMediaSortOptions.filter { it.key != MediaSortKey.RANDOM.name.lowercase() }

@Composable
private fun GroupTitle(text: String, tag: String) = Text(text, Modifier.fillMaxWidth()
    .padding(horizontal = AtlasSpace.Gutter, vertical = 8.dp).semantics { heading() }.testTag(tag),
    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)

/** What went wrong, in full: a long record scrolls in its own place and can be copied. */
@Composable
private fun SwapMessage(text: String, tag: String) = SelectionContainer {
    Text(text, Modifier.fillMaxWidth().heightIn(max = 160.dp).verticalScroll(rememberScrollState())
        .padding(start = AtlasSpace.Gutter, end = AtlasSpace.Gutter, top = 12.dp)
        .semantics { liveRegion = LiveRegionMode.Polite }.testTag(tag),
        style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onBackground)
}

@Composable
private fun SwapPickPhotoTile(photo: MediaRecord, number: Int?, onToggle: () -> Unit, modifier: Modifier) {
    Box(modifier.aspectRatio(1f).clip(SwapPhotoShape).clickable(onClick = onToggle)
        .testTag("swap-choose-photo").semantics { this.selected = number != null }) {
        MediaPreview(photo, Modifier.fillMaxSize(), ContentScale.Crop, 256)
        if (number != null) AtlasSelectionSphere(Modifier.align(Alignment.TopStart).padding(6.dp), order = number)
    }
}

/** An optional name for somebody new, with the chosen faces above it; Done stays above the keyboard. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NamingPage(pick: SwapPickState, machine: SwapPersonMachine) = SwapPage("swap-name-page") {
    AtlasGalleryHeader(
        title = "Name this person",
        headline = AtlasHeadline.Sub,
        onBack = machine::closeSheet,
        backTag = "swap-name-back"
    )
    // #1647: a name typed before going back to the photos is selected when this step returns.
    val field = rememberNameFieldText(pick.name)
    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
        .padding(horizontal = AtlasSpace.Gutter, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        FlowRow(Modifier.fillMaxWidth().testTag("swap-name-crops"),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            pick.chosen.forEach { (photo, box) -> FaceCropImage(photo.image, box, Modifier.size(64.dp).clip(SwapPhotoShape)) }
        }
        OutlinedTextField(field.value, { field.edit(it, machine::nameChanged) },
            Modifier.fillMaxWidth().testTag("swap-name-field"),
            placeholder = { Text("Name") }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { machine.pickDone() }))
    }
    pick.message?.let { SwapMessage(it, "swap-name-message") }
    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = AtlasSpace.Gutter, vertical = 12.dp)) {
        SwapPrimaryButton("Done", "swap-name-done", machine::pickDone)
    }
}

/** "Which one is <name>?": the photo with every face outlined (≥ 48 dp targets) and Skip. */
@Composable
private fun WhichFacePage(photo: SwapPickPhoto, who: String, machine: SwapPersonMachine, message: String?) = SwapPage("swap-which-face") {
    AtlasGalleryHeader(
        title = "Which one is $who?",
        headline = AtlasHeadline.Sub,
        wrapTitle = true,
        onBack = { machine.answerWhichFace(null) },
        backTag = "swap-which-back"
    )
    message?.let { SwapMessage(it, "swap-which-face-message") }
    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).padding(horizontal = AtlasSpace.Gutter, vertical = 12.dp)) {
        val rect = fit(photo.image.width, photo.image.height, constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        FittedImage(photo.image, Modifier.fillMaxSize())
        FaceOutlines(rect, photo.faces, "swap-which-face", onFace = { machine.answerWhichFace(photo.faces[it]) })
    }
    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = AtlasSpace.Gutter, vertical = 8.dp)) {
        SwapQuietButton("Skip this photo", "swap-which-skip") { machine.answerWhichFace(null) }
    }
}

/** A white line around every face of a photo, over its place in [rect], with a target of at least 48 dp. */
@Composable
private fun FaceOutlines(rect: FitRect, faces: List<FaceBox>, tag: String, onFace: (Int) -> Unit) {
    val density = LocalDensity.current
    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
        val out = 4.dp.toPx()
        faces.forEach { box ->
            val tl = rect.toView(box.left.toFloat(), box.top.toFloat())
            val br = rect.toView(box.right.toFloat(), box.bottom.toFloat())
            drawRoundRect(Color.White, Offset(tl.x - out, tl.y - out), Size(br.x - tl.x + 2 * out, br.y - tl.y + 2 * out),
                CornerRadius(AtlasTokens.Radii.PhotoTile.toPx()), style = Stroke(2.dp.toPx()))
        }
    }
    val minTarget = with(density) { AtlasSpace.MinimumTarget.toPx() }
    faces.forEachIndexed { i, box ->
        val tl = rect.toView(box.left.toFloat(), box.top.toFloat())
        val br = rect.toView(box.right.toFloat(), box.bottom.toFloat())
        val side = max(max(br.x - tl.x, br.y - tl.y) + 16f, minTarget)
        val cx = (tl.x + br.x) / 2; val cy = (tl.y + br.y) / 2
        with(density) {
            Box(Modifier.padding(start = (cx - side / 2).coerceAtLeast(0f).toDp(), top = (cy - side / 2).coerceAtLeast(0f).toDp())
                .size(side.toDp()).clickable { onFace(i) }.testTag("$tag-$i")
                .semantics { role = Role.Button; contentDescription = "Face ${i + 1} of ${faces.size}" })
        }
    }
}
