package nl.atlas.gallery.featureidentity.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.atlas.gallery.MediaPreview
import nl.atlas.gallery.featureidentity.engine.FaceBox
import nl.atlas.gallery.featuregrid.AtlasTimelineGallery
import nl.atlas.gallery.featuregrid.TimelineSort
import nl.atlas.gallery.featuregrid.rememberAtlasGridState
import nl.atlas.gallery.MediaSort
import nl.atlas.gallery.MediaSortKey
import nl.atlas.gallery.SortDirection
import nl.atlas.gallery.sortMedia
import java.time.Instant
import java.time.ZoneId
import kotlin.math.max

/**
 * S7 "Photos used for <name>": the reference faces, each removable; "+ Add photos"; and
 * "Forget photos for <name>" behind "Forget? Your saved photos stay."
 */
@Composable
internal fun PhotosUsedSheet(state: SwapPersonUiState, machine: SwapPersonMachine) {
    val name = state.person?.displayName ?: "this person"
    SwapBottomSheet(expanded = true, onExpandedChange = {}, onDismiss = machine::closeSheet, tag = "swap-photos-used-sheet") {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Photos used for $name", fontSize = 20.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            IconButton(machine::closeSheet, Modifier.size(48.dp).testTag("swap-photos-used-close")) {
                Icon(Icons.Filled.Close, contentDescription = "Close")
            }
        }
        Spacer(Modifier.height(8.dp))
        val photos = state.photosUsed
        LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxWidth().weight(1f).testTag("swap-photos-used-grid"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (photos == null) items(6) {
                Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant))
            } else items(photos, key = { it.id }) { photo ->
                Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)).testTag("swap-reference")) {
                    FaceCropImage(photo.face.image, photo.face.box, Modifier.fillMaxSize())
                    IconButton({ machine.removeReference(photo.id) }, Modifier.align(Alignment.TopEnd).size(48.dp)
                        .testTag("swap-reference-remove")) {
                        Box(Modifier.size(24.dp).clip(CircleShape).background(SwapColors.StrongScrim), contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Close, contentDescription = "Remove this photo", tint = Color.White,
                                modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
            item(key = "add") {
                Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp))
                    .border(1.5.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                    .clickable { machine.choosePhotos(state.person?.profileId) }.testTag("swap-add-photos"),
                    contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("Add photos", fontSize = 12.sp)
                    }
                }
            }
        }
        TextButton(machine::askForget, Modifier.padding(horizontal = 12.dp, vertical = 8.dp).heightIn(min = 48.dp)
            .testTag("swap-forget")) {
            Text("Forget photos for $name", color = MaterialTheme.colorScheme.error)
        }
    }
    if (state.forgetDialog) AlertDialog(
        onDismissRequest = machine::cancelForget,
        text = { Text("Forget? Your saved photos stay.") },
        confirmButton = { TextButton(machine::forget, Modifier.testTag("swap-forget-confirm")) { Text("Forget") } },
        dismissButton = { TextButton(machine::cancelForget) { Text("Cancel") } },
        modifier = Modifier.testTag("swap-forget-dialog")
    )
}

/**
 * S8 "Choose photos": pick 3–12 photos of one person, then (for a new person) an optional name
 * pinned above the keyboard with the chosen faces visible. A multi-face photo asks
 * "Which one is <name>?" unless the local match is clear.
 */
private enum class SwapPickerTab { PHOTOS, ALBUMS }

@Composable
internal fun ChoosePhotosSheet(state: SwapPersonUiState, pick: SwapPickState, machine: SwapPersonMachine) {
    val who = state.person?.displayName ?: "this person"
    if (state.sheet == SwapSheet.WHICH_FACE && pick.asking != null)
        return WhichFaceSheet(pick.asking, who, machine, pick.message)
    var query by remember(pick.photos) { mutableStateOf("") }
    var sortKey by remember(pick.photos) { mutableStateOf(MediaSortKey.DATE_CREATED) }
    var sortDirection by remember(pick.photos) { mutableStateOf(SortDirection.DESCENDING) }
    var album by remember(pick.photos) { mutableStateOf<Pair<String, String>?>(null) }
    var tab by remember(pick.photos) { mutableStateOf(SwapPickerTab.PHOTOS) }
    var sortMenu by remember { mutableStateOf(false) }
    val albums = remember(pick.photos) {
        pick.photos.mapNotNull { photo -> photo.media?.let { it.volumeName to it.relativePath } }
            .distinct().sortedBy { it.second.lowercase() }
    }
    val visiblePhotos by produceState(pick.photos, pick.photos, query, sortKey, sortDirection, album,
        pick.personPhotoUris, who) {
        value = withContext(Dispatchers.Default) {
            val tokens = query.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
            val peopleUris = pick.personPhotoUris.orEmpty()
            val selected = pick.photos.filter { photo ->
                val media = photo.media ?: return@filter tokens.isEmpty() && album == null
                if (album != null && (media.volumeName to media.relativePath) != album) return@filter false
                val date = Instant.ofEpochMilli(media.takenAtMillis).atZone(ZoneId.systemDefault()).toLocalDate()
                val personText = if (photo.id in peopleUris) who else ""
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
                val sorted = sortMedia(records, MediaSort(sortKey, sortDirection), seed = 0L)
                    .mapNotNull { byUri[it.uri] }
                sorted + selected.filter { it.media == null }
            }
        }
    }
    val timelineGridState = rememberAtlasGridState()
    val photoByUri = remember(visiblePhotos) {
        visiblePhotos.mapNotNull { photo -> photo.media?.let { it.uri to photo } }.toMap()
    }
    val visibleRecords = remember(visiblePhotos) { visiblePhotos.mapNotNull { it.media } }
    val canUseTimeline = visibleRecords.isNotEmpty() && visibleRecords.size == visiblePhotos.size
    val selectedUris = remember(pick.chosen) { pick.chosen.mapTo(LinkedHashSet()) { it.first.id } }
    val personPhotos = remember(visiblePhotos, pick.personPhotoUris, sortKey, sortDirection) {
        val peopleUris = pick.personPhotoUris.orEmpty()
        val photos = if (peopleUris.isEmpty()) emptyList() else visiblePhotos.filter { it.id in peopleUris }
        val byUri = photos.mapNotNull { photo -> photo.media?.let { it.uri to photo } }.toMap()
        sortMedia(photos.mapNotNull { it.media }, MediaSort(sortKey, sortDirection), seed = 0L)
            .mapNotNull { byUri[it.uri] } + photos.filter { it.media == null }
    }
    val timelineSort = when (sortKey) {
        MediaSortKey.DATE_CREATED -> if (sortDirection == SortDirection.DESCENDING) TimelineSort.NEWEST else TimelineSort.OLDEST
        MediaSortKey.SIZE -> if (sortDirection == SortDirection.DESCENDING) TimelineSort.LARGEST else TimelineSort.SMALLEST
        else -> TimelineSort.RANDOM
    }
    SwapBottomSheet(expanded = true, onExpandedChange = {}, onDismiss = machine::closeSheet, tag = "swap-choose-sheet") {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(machine::closeSheet, Modifier.size(48.dp).testTag("swap-choose-close")) {
                Icon(Icons.Filled.Close, contentDescription = "Close")
            }
            Text(if (pick.naming) "Name this person" else "Choose photos", fontSize = 20.sp,
                fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            if (!pick.naming) Button(machine::pickNext, enabled = pick.canContinue,
                modifier = Modifier.heightIn(min = 48.dp).testTag("swap-choose-next")) { Text("Next") }
        }
        if (pick.naming) NamingStep(pick, machine)
        else {
            Text("Choose 3 to 12 photos of one person. " + pick.chosen.size + " chosen.", fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp).testTag("swap-choose-count"))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("swap-choose-search"),
                singleLine = true,
                label = { Text("Search photos, people, folders or dates") }
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                FilterChip(selected = tab == SwapPickerTab.PHOTOS, onClick = { tab = SwapPickerTab.PHOTOS },
                    label = { Text("Photos") }, modifier = Modifier.testTag("swap-choose-photos-tab"))
                FilterChip(selected = tab == SwapPickerTab.ALBUMS, onClick = {
                    album = null
                    tab = SwapPickerTab.ALBUMS
                }, label = { Text("Albums") }, modifier = Modifier.testTag("swap-choose-albums-tab"))
                Spacer(Modifier.weight(1f))
                Box {
                    TextButton(onClick = { sortMenu = true }, modifier = Modifier.heightIn(min = 48.dp)
                        .testTag("swap-choose-sort")) {
                        Text("Sort: " + when (sortKey) {
                            MediaSortKey.DATE_CREATED -> if (sortDirection == SortDirection.DESCENDING) "Newest" else "Oldest"
                            MediaSortKey.SIZE -> if (sortDirection == SortDirection.DESCENDING) "Largest" else "Smallest"
                            MediaSortKey.FILE_NAME -> if (sortDirection == SortDirection.ASCENDING) "Name A–Z" else "Name Z–A"
                            else -> "Date"
                        })
                    }
                    DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                        listOf(
                            Triple(MediaSortKey.DATE_CREATED, SortDirection.DESCENDING, "Newest first"),
                            Triple(MediaSortKey.DATE_CREATED, SortDirection.ASCENDING, "Oldest first"),
                            Triple(MediaSortKey.SIZE, SortDirection.DESCENDING, "Largest first"),
                            Triple(MediaSortKey.SIZE, SortDirection.ASCENDING, "Smallest first"),
                            Triple(MediaSortKey.FILE_NAME, SortDirection.ASCENDING, "Name A–Z"),
                            Triple(MediaSortKey.FILE_NAME, SortDirection.DESCENDING, "Name Z–A")
                        ).forEach { option ->
                            DropdownMenuItem(text = { Text(option.third) }, onClick = {
                                sortKey = option.first
                                sortDirection = option.second
                                sortMenu = false
                            })
                        }
                    }
                }
            }
            if (pick.loading) Text("Loading your photos", modifier = Modifier.padding(horizontal = 24.dp))
            if (!pick.loading && pick.photos.isEmpty()) Text("No photos to choose from.", modifier = Modifier.padding(horizontal = 24.dp))
            pick.message?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp).testTag("swap-choose-message")) }
            if (tab == SwapPickerTab.ALBUMS && album == null) {
                LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("swap-choose-albums-list"),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)) {
                    items(albums.filter { option ->
                        val title = option.second.trimEnd('/').ifBlank { option.second }
                        query.isBlank() || title.contains(query.trim(), ignoreCase = true)
                    }, key = { it.first + "|" + it.second }) { option ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable {
                            album = option
                            tab = SwapPickerTab.PHOTOS
                        }.padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(option.second.trimEnd('/').substringAfterLast('/').ifBlank { "Root" },
                                    fontWeight = FontWeight.Medium)
                                Text(option.second.trimEnd('/').ifBlank { "Root folder" },
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                            }
                            Text(visiblePhotos.count { it.media?.let { media ->
                                media.volumeName == option.first && media.relativePath == option.second
                            } == true }.toString(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            } else {
                if (album != null) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { album = null; tab = SwapPickerTab.ALBUMS },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("swap-choose-album-back")) {
                            Text("Albums")
                        }
                        Text(album!!.second.trimEnd('/').substringAfterLast('/').ifBlank { "Root" },
                            fontWeight = FontWeight.Medium)
                    }
                } else if (tab == SwapPickerTab.PHOTOS && query.isBlank() && personPhotos.isNotEmpty()) {
                    Text("Photos of " + who, fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(start = 16.dp, top = 6.dp, bottom = 4.dp)
                            .testTag("swap-choose-person-heading"))
                    LazyRow(Modifier.fillMaxWidth().testTag("swap-choose-person-strip"),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(personPhotos, key = { it.id }) { photo ->
                            SwapPickPhotoTile(photo, pick.chosen, machine, Modifier.width(84.dp))
                        }
                    }
                }
                if (album == null && tab == SwapPickerTab.PHOTOS) {
                    Text("All photos", fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp)
                            .testTag("swap-choose-all-photos-heading"))
                }
                if (canUseTimeline) {
                    AtlasTimelineGallery(
                        items = visibleRecords,
                        sort = timelineSort,
                        gridState = timelineGridState,
                        onOpen = { record -> photoByUri[record.uri]?.let(machine::togglePick) },
                        modifier = Modifier.fillMaxWidth().weight(1f).testTag("swap-choose-grid"),
                        viewKey = "swap-choose-photos",
                        selectedMediaUris = selectedUris,
                        onMediaToggle = { record -> photoByUri[record.uri]?.let(machine::togglePick) },
                        fastScrollAlwaysShown = true,
                        mediaSort = MediaSort(sortKey, sortDirection)
                    )
                } else {
                    LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxWidth().weight(1f).testTag("swap-choose-grid"),
                        contentPadding = PaddingValues(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        items(visiblePhotos, key = { it.id }) { photo ->
                            SwapPickPhotoTile(photo, pick.chosen, machine, Modifier.fillMaxWidth())
                        }
                    }
                }
            }
            if (pick.chosen.isNotEmpty()) {
                LazyRow(Modifier.fillMaxWidth().height(64.dp).testTag("swap-choose-tray"),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(pick.chosen, key = { it.first.id }) { (photo, _) ->
                        Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp))
                            .clickable { machine.togglePick(photo) }.testTag("swap-choose-tray-photo")) {
                            if (photo.media != null) MediaPreview(photo.media, Modifier.fillMaxSize(), ContentScale.Crop, 128)
                            else FaceCropImage(photo.image, null, Modifier.fillMaxSize())
                            Icon(Icons.Filled.Close, contentDescription = "Remove selected photo",
                                tint = Color.White, modifier = Modifier.align(Alignment.TopEnd).padding(2.dp).size(16.dp))
                        }
                    }
                }
            }
        }
    }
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
    Box(modifier.aspectRatio(1f).clickable { machine.togglePick(photo) }
        .testTag("swap-choose-photo").semantics { this.selected = chosen }) {
        if (photo.media != null) {
            MediaPreview(photo.media, Modifier.fillMaxSize(), ContentScale.Crop, 256)
        } else {
            FaceCropImage(photo.image, null, Modifier.fillMaxSize())
        }
        Box(Modifier.align(Alignment.TopStart).padding(6.dp).size(24.dp).clip(CircleShape)
            .background(if (chosen) MaterialTheme.colorScheme.primary else SwapColors.Scrim)
            .border(1.5.dp, Color.White, CircleShape), contentAlignment = Alignment.Center) {
            if (chosen) Text(number.toString(), color = MaterialTheme.colorScheme.onPrimary,
                fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.NamingStep(pick: SwapPickState, machine: SwapPersonMachine) {
    Spacer(Modifier.weight(1f))
    LazyRow(Modifier.fillMaxWidth().testTag("swap-name-crops"), contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(pick.chosen, key = { it.first.id }) { (photo, box) ->
            FaceCropImage(photo.image, box, Modifier.size(56.dp).clip(CircleShape))
        }
    }
    Spacer(Modifier.height(16.dp))
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        var field by remember(pick.forProfile, pick.naming) { mutableStateOf(TextFieldValue(pick.name,
            selection = TextRange(0, pick.name.length))) }
        // The machine may reset the name when changing the selected profile.
        // Parent echoes of local typing must not restore selection or move the caret.
        var lastEmitted by remember(pick.forProfile, pick.naming) { mutableStateOf<String?>(null) }
        if (field.text != pick.name && pick.name != lastEmitted) {
            field = TextFieldValue(pick.name, selection = TextRange(0, pick.name.length))
        }
        OutlinedTextField(value = field, onValueChange = { next ->
            field = next
            lastEmitted = next.text
            machine.nameChanged(next.text)
        }, modifier = Modifier.weight(1f).testTag("swap-name-field"),
            placeholder = { Text("Name this person") }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { machine.pickDone() }))
        Spacer(Modifier.width(8.dp))
        Button(machine::pickDone, Modifier.heightIn(min = 48.dp).testTag("swap-name-done")) { Text("Done") }
    }
}

/** "Which one is <name>?": the photo with every face outlined (≥ 48 dp targets) and Skip. */
@Composable
private fun WhichFaceSheet(photo: SwapPickPhoto, who: String, machine: SwapPersonMachine, message: String?) {
    SwapBottomSheet(expanded = true, onExpandedChange = {}, onDismiss = { machine.answerWhichFace(null) }, tag = "swap-which-face") {
        Text("Which one is $who?", fontSize = 20.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        message?.let {
            Text(it, color = MaterialTheme.colorScheme.error,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp)
                    .testTag("swap-which-face-message"))
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).background(Color.Black)) {
            val w = constraints.maxWidth.toFloat()
            val h = constraints.maxHeight.toFloat()
            val rect = fit(photo.image.width, photo.image.height, w, h)
            val density = LocalDensity.current
            val minTarget = with(density) { 48.dp.toPx() }
            val stroke = with(density) { 2.dp.toPx() }
            FittedImage(photo.image, Modifier.fillMaxSize())
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                photo.faces.forEach { box ->
                    val tl = rect.toView(box.left.toFloat(), box.top.toFloat())
                    val br = rect.toView(box.right.toFloat(), box.bottom.toFloat())
                    drawRoundRect(Color.White, Offset(tl.x - 8f, tl.y - 8f), Size(br.x - tl.x + 16f, br.y - tl.y + 16f),
                        CornerRadius(12.dp.toPx()), style = Stroke(stroke))
                }
            }
            photo.faces.forEachIndexed { i, box ->
                val tl = rect.toView(box.left.toFloat(), box.top.toFloat())
                val br = rect.toView(box.right.toFloat(), box.bottom.toFloat())
                val side = max(max(br.x - tl.x, br.y - tl.y) + 16f, minTarget)
                val cx = (tl.x + br.x) / 2; val cy = (tl.y + br.y) / 2
                with(density) {
                    Box(Modifier.padding(start = (cx - side / 2).coerceAtLeast(0f).toDp(), top = (cy - side / 2).coerceAtLeast(0f).toDp())
                        .size(side.toDp()).clickable { machine.answerWhichFace(box) }.testTag("swap-which-face-$i")
                        .semantics { role = Role.Button; contentDescription = "Face ${i + 1} of ${photo.faces.size}" })
                }
            }
        }
        TextButton({ machine.answerWhichFace(null) }, Modifier.align(Alignment.End).padding(8.dp).heightIn(min = 48.dp)
            .testTag("swap-which-skip")) { Text("Skip this photo") }
    }
}
