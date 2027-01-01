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
import java.time.Instant
import java.time.ZoneId
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.atlas.gallery.MediaPreview
import nl.atlas.gallery.MediaSort
import nl.atlas.gallery.MediaSortKey
import nl.atlas.gallery.PhotosOrderLine
import nl.atlas.gallery.asSelection
import nl.atlas.gallery.asStandardSort
import nl.atlas.gallery.featurealbums.AlbumRoute
import nl.atlas.gallery.featurealbums.AlbumSort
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
import nl.atlas.gallery.featureintents.PickerSearch
import nl.atlas.gallery.featuresearch.ScopedSearchState
import nl.atlas.gallery.sortMedia
import nl.atlas.gallery.standardMediaSortOptions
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
        // Registered after the chooser's own: Back answers the question, and leaves the search under it open.
        BackHandler(covered) { machine.close() }
        val focus = LocalFocusManager.current
        LaunchedEffect(asking != null) { if (asking != null) focus.clearFocus() } // The keyboard goes with the search.
        if (pick.naming) NamingPage(pick, machine)
        if (asking != null) WhichFacePage(asking, state.person?.displayName ?: "this person", machine, pick.message)
    }
}

@Composable
private fun PhotoChooser(pick: SwapPickState, who: String?, machine: SwapPersonMachine, active: Boolean) {
    val search = remember(pick.photos) { ScopedSearchState() }
    val query = search.query
    var sort by remember(pick.photos) { mutableStateOf(MediaSort.default) }
    var albumSort by remember(pick.photos) { mutableStateOf(AlbumSort.RECENT) }
    var album by remember(pick.photos) { mutableStateOf<AlbumRoute?>(null) }
    var place by remember(pick.photos) { mutableStateOf(SwapPickerPlace.PICTURES) }
    val route = album.takeIf { place == SwapPickerPlace.ALBUMS }
    BackHandler(active && route != null) { album = null }
    val visiblePhotos by produceState(pick.photos, pick.photos, query, sort, route, pick.personPhotoUris, who) {
        value = withContext(Dispatchers.Default) {
            val tokens = query.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
            val peopleUris = pick.personPhotoUris.orEmpty()
            val selected = pick.photos.filter { photo ->
                val media = photo.media ?: return@filter tokens.isEmpty() && route == null
                if (route != null && (media.volumeName != route.volumeName || media.relativePath != route.relativePath))
                    return@filter false
                val date = Instant.ofEpochMilli(media.takenAtMillis).atZone(ZoneId.systemDefault()).toLocalDate()
                val personText = if (photo.id in peopleUris) who.orEmpty() else ""
                val searchable = media.name + " " + media.relativePath + " " + date.toString() + " " +
                    date.month.name + " " + date.year + " " + personText
                tokens.all { searchable.contains(it, ignoreCase = true) }
            }
            // The shared timeline sorts full MediaStore catalogues itself. Avoid an
            // additional 150k-item sort/copy here; only non-MediaStore test fallback is ordered
            // locally because it cannot be passed to AtlasTimelineGallery.
            val records = selected.mapNotNull { it.media }
            if (records.size == selected.size) selected
            else {
                val byUri = selected.mapNotNull { photo -> photo.media?.let { it.uri to photo } }.toMap()
                val sorted = sortMedia(records, sort, seed = 0L).mapNotNull { byUri[it.uri] }
                sorted + selected.filter { it.media == null }
            }
        }
    }
    val timelineGridState = rememberAtlasGridState()
    val photoByUri = remember(visiblePhotos) {
        visiblePhotos.mapNotNull { photo -> photo.media?.let { it.uri to photo } }.toMap()
    }
    val records = remember(pick.photos) { pick.photos.mapNotNull { it.media } }
    val visibleRecords = remember(visiblePhotos) { visiblePhotos.mapNotNull { it.media } }
    // Also with no photo left: the search stays the same one, with its words and its keyboard.
    val canUseTimeline = records.isNotEmpty() && visibleRecords.size == visiblePhotos.size
    val selectedUris = remember(pick.chosen) { pick.chosen.mapTo(LinkedHashSet()) { it.first.id } }
    val pickNumbers = remember(pick.chosen) { pick.chosen.withIndex().associate { (i, chosen) -> chosen.first.id to i + 1 } }
    val personPhotos = remember(visiblePhotos, pick.personPhotoUris, sort) {
        val peopleUris = pick.personPhotoUris.orEmpty()
        val photos = if (peopleUris.isEmpty()) emptyList() else visiblePhotos.filter { it.id in peopleUris }
        val byUri = photos.mapNotNull { photo -> photo.media?.let { it.uri to photo } }.toMap()
        sortMedia(photos.mapNotNull { it.media }, sort, seed = 0L)
            .mapNotNull { byUri[it.uri] } + photos.filter { it.media == null }
    }

    @Composable fun Header(orderLine: (@Composable () -> Unit)?, find: (@Composable () -> Unit)?) = AtlasGalleryHeader(
        title = route?.let { it.relativePath.trimEnd('/').substringAfterLast('/').ifBlank { "Root" } } ?: "Choose photos",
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
                find = { PickerSearch(search, if (visiblePhotos.isEmpty() && query.isNotBlank()) "No photos match “${query.trim()}”" else null) }
            )
            if (route == null && query.isBlank() && personPhotos.isNotEmpty() && who != null) AtlasHeaderPart {
                Column(Modifier.background(MaterialTheme.colorScheme.background).padding(top = 8.dp, bottom = 4.dp)) {
                    GroupTitle(photosOf(personPhotos.size, who), "swap-choose-person-heading")
                    LazyRow(Modifier.fillMaxWidth().testTag("swap-choose-person-strip"),
                        contentPadding = PaddingValues(horizontal = AtlasSpace.Gutter),
                        horizontalArrangement = Arrangement.spacedBy(AtlasSpace.TileGap)) {
                        items(personPhotos, key = { it.id }) { photo ->
                            SwapPickPhotoTile(photo, pick.chosen, machine, Modifier.width(84.dp))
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
                pick.photos.isEmpty() -> Column(Modifier.fillMaxSize()) {
                    Header(null, null)
                    if (pick.message == null) AtlasEmptyState(title = "No photos to choose from", bottomInset = 0.dp)
                }
                place == SwapPickerPlace.ALBUMS && route == null -> PickerAlbums(
                    items = records,
                    sort = albumSort,
                    onSort = { albumSort = it },
                    search = search,
                    header = { order, find -> Header(order, find) },
                    // The words that found the album are not words in its photos.
                    onOpen = { search.query = ""; album = it }
                )
                canUseTimeline -> key(route) {
                    AtlasTimelineGallery(
                        items = visibleRecords,
                        sort = sort.timelineSort(),
                        gridState = if (route == null) timelineGridState else rememberAtlasGridState(),
                        onOpen = { record -> photoByUri[record.uri]?.let(machine::togglePick) },
                        modifier = Modifier.fillMaxSize().testTag("swap-choose-grid"),
                        viewKey = "swap-choose-photos",
                        selectedMediaUris = selectedUris,
                        pickNumbers = pickNumbers,
                        onMediaToggle = { record -> photoByUri[record.uri]?.let(machine::togglePick) },
                        fastScrollAlwaysShown = true,
                        header = header,
                        mediaSort = sort,
                        emptyTitle = "" // The search has said that nothing matches.
                    )
                }
                else -> {
                    val grid = rememberLazyGridState()
                    AtlasScrollAwayHeader(grid, Modifier.fillMaxSize(), header = header) { top ->
                        LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize().testTag("swap-choose-grid"), state = grid,
                            contentPadding = PaddingValues(top = top, bottom = AtlasSpace.Section),
                            horizontalArrangement = Arrangement.spacedBy(AtlasSpace.TileGap),
                            verticalArrangement = Arrangement.spacedBy(AtlasSpace.TileGap)) {
                            items(visiblePhotos, key = { it.id }) { photo ->
                                SwapPickPhotoTile(photo, pick.chosen, machine, Modifier.fillMaxWidth())
                            }
                        }
                    }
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
                    if (photo.media != null) MediaPreview(photo.media, Modifier.fillMaxSize(), ContentScale.Crop, 128)
                    else FaceCropImage(photo.image, null, Modifier.fillMaxSize())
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
private fun SwapPickPhotoTile(
    photo: SwapPickPhoto,
    selected: List<Pair<SwapPickPhoto, FaceBox>>,
    machine: SwapPersonMachine,
    modifier: Modifier
) {
    val number = selected.indexOfFirst { it.first.id == photo.id } + 1
    val chosen = number > 0
    Box(modifier.aspectRatio(1f).clip(SwapPhotoShape).clickable { machine.togglePick(photo) }
        .testTag("swap-choose-photo").semantics { this.selected = chosen }) {
        if (photo.media != null) {
            MediaPreview(photo.media, Modifier.fillMaxSize(), ContentScale.Crop, 256)
        } else {
            FaceCropImage(photo.image, null, Modifier.fillMaxSize())
        }
        if (chosen) AtlasSelectionSphere(Modifier.align(Alignment.TopStart).padding(6.dp), order = number)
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
