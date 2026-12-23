package nl.atlas.gallery

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featurecollections.albumCountWords
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasLoadingArc
import nl.atlas.gallery.featuredesign.AtlasQuietAction
import nl.atlas.gallery.featuredesign.AtlasQuietState
import nl.atlas.gallery.featuredesign.AtlasScrollAwayHeader
import nl.atlas.gallery.featuredesign.AtlasSelectionSphere
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuredesign.atlasShortWindow
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featuresearch.face.QueryFaceChoice
import nl.atlas.gallery.featuresearch.scopedNameMatches

/** The photos a search inside a screen looks through, as far as they are known now. */
internal sealed interface SearchInsidePhotos {
    /** The screen's photos are being read, for the first time or after the library changed. */
    data object Reading : SearchInsidePhotos

    /** [items] in the screen's order; [pictures] are the photos among them, which a search can start from. */
    class Here(val items: List<MediaRecord>, val pictures: List<MediaRecord>) : SearchInsidePhotos {
        val words: String get() = albumCountWords(pictures.size, items.size - pictures.size)
        /** Made with it, on a worker: a screen can hold the whole library. */
        val uris: Set<String> = items.mapTo(HashSet(items.size * 2)) { it.uri }
    }

    /** The screen itself is gone (its album was deleted, its person left). */
    data object Gone : SearchInsidePhotos
}

/** The faces on the picked photo. */
internal sealed interface SearchInsideFaces {
    data object NoPhoto : SearchInsideFaces
    data object Looking : SearchInsideFaces
    data object None : SearchInsideFaces
    class Found(val faces: List<QueryFaceChoice>) : SearchInsideFaces

    /** [title] in plain words, [reason] in the words of what stopped it. */
    class Trouble(val title: String, val reason: String?, val again: Boolean) : SearchInsideFaces
}

/** Draws one item, cropped, at about this many pixels; frames without a media library draw their own. */
internal typealias SearchInsidePreview = @Composable (MediaRecord, Modifier, Int) -> Unit

internal val AppPreview: SearchInsidePreview = { media, modifier, pixels ->
    MediaPreview(media, modifier, ContentScale.Crop, pixels)
}

/** Rows of people longer than this get a field to find one by name. */
private const val PEOPLE_WITHOUT_SEARCH = 12

private val PhotoCorner = RoundedCornerShape(AtlasTokens.Radii.PhotoTile)

/**
 * FIND-2 (#181), frames C and D: what to search one screen for. The picked photo
 * stays large at the top; under it the faces on it, the people named in Atlas (for
 * a face) and the screen's own photos. Picking never searches: the button does,
 * and it names the screen it looks in.
 */
@Composable
internal fun SearchInsideChooser(
    forFace: Boolean,
    place: SearchInsidePlace,
    photos: SearchInsidePhotos.Here,
    photo: MediaRecord?,
    faces: SearchInsideFaces,
    faceIndex: Int,
    people: List<SearchInsidePerson>,
    person: SearchInsidePerson?,
    grid: LazyGridState,
    ready: Boolean,
    /** Why the phone's own picture picker did not open. */
    phoneTrouble: String? = null,
    onPhoto: (MediaRecord) -> Unit,
    onFace: (Int) -> Unit,
    onPerson: (SearchInsidePerson) -> Unit,
    onPhone: () -> Unit,
    onFacesAgain: () -> Unit,
    onFind: () -> Unit,
    onBack: () -> Unit,
    portrait: @Composable (NativeFaceObservationId?) -> Unit,
    preview: SearchInsidePreview = AppPreview
) {
    val short = atlasShortWindow(LocalConfiguration.current.screenHeightDp)
    var named by rememberSaveable { mutableStateOf("") }
    val shownPeople = remember(people, named) {
        if (named.isBlank()) people else people.filter { scopedNameMatches(it.name, named) }
    }
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).testTag("atlas-search-inside")) {
        AtlasScrollAwayHeader(grid, Modifier.weight(1f), header = {
            AtlasGalleryHeader(
                title = if (forFace) "Search by face" else "Search with a picture",
                modifier = Modifier.background(MaterialTheme.colorScheme.background),
                onBack = onBack, headline = AtlasHeadline.Sub, wrapTitle = true)
        }) { top ->
            LazyVerticalGrid(
                columns = GridCells.Adaptive(104.dp),
                state = grid,
                modifier = Modifier.fillMaxSize().testTag("atlas-search-inside-photos"),
                contentPadding = PaddingValues(start = AtlasSpace.Gutter, end = AtlasSpace.Gutter,
                    top = top + 8.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                item(key = "place", span = { GridItemSpan(maxLineSpan) }) {
                    PlaceLine("${place.phrase}, ${photos.words}", Modifier.padding(bottom = 9.dp))
                }
                item(key = "chosen", span = { GridItemSpan(maxLineSpan) }) {
                    Chosen(if (short) 128.dp else 176.dp, forFace, photo, person, faces, phoneTrouble,
                        onPhone, onFacesAgain, portrait, preview)
                }
                val found = (faces as? SearchInsideFaces.Found)?.faces
                if (forFace && photo != null && found != null) item(key = "faces", span = { GridItemSpan(maxLineSpan) }) {
                    LazyRow(Modifier.toScreenEdges().padding(top = 9.dp).testTag("atlas-search-inside-faces"),
                        contentPadding = PaddingValues(horizontal = AtlasSpace.Gutter),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        itemsIndexed(found) { index, face ->
                            Pick("Face ${index + 1}", index == faceIndex, "atlas-search-inside-face-$index",
                                { onFace(index) }) {
                                face.preview?.let {
                                    Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                } ?: PersonPortraitFallback()
                            }
                        }
                    }
                }
                if (forFace && people.isNotEmpty()) {
                    item(key = "people", span = { GridItemSpan(maxLineSpan) }) { Heading("People") }
                    if (people.size > PEOPLE_WITHOUT_SEARCH) item(key = "find", span = { GridItemSpan(maxLineSpan) }) {
                        OutlinedTextField(named, { named = it }, singleLine = true,
                            label = { Text("Search people") },
                            shape = RoundedCornerShape(AtlasTokens.Radii.Slab),
                            modifier = Modifier.fillMaxWidth().padding(bottom = 9.dp)
                                .testTag("atlas-search-inside-people-field"))
                    }
                    item(key = "row", span = { GridItemSpan(maxLineSpan) }) {
                        if (shownPeople.isEmpty()) Quiet("Nobody with that name")
                        else LazyRow(Modifier.toScreenEdges().testTag("atlas-search-inside-people"),
                            contentPadding = PaddingValues(horizontal = AtlasSpace.Gutter),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            itemsIndexed(shownPeople, key = { _, it -> it.key.value }) { index, one ->
                                Pick(one.name, one.key == person?.key, "atlas-search-inside-person-$index",
                                    { onPerson(one) }, showName = true) { portrait(one.cover) }
                            }
                        }
                    }
                }
                item(key = "photos", span = { GridItemSpan(maxLineSpan) }) { Heading("Photos") }
                if (photos.pictures.isEmpty()) item(key = "none", span = { GridItemSpan(maxLineSpan) }) {
                    Quiet("Only videos here. A search starts from a photo" +
                        if (forFace) (if (people.isEmpty()) "." else " or a person.") else ".")
                }
                // Positional keys: never a private content URI as a saveable key.
                items(photos.pictures.size, key = { it }) { index ->
                    val one = photos.pictures[index]
                    val chosen = photo != null && !photo.fromPhonePicker && one.hasSameUri(photo)
                    Box(Modifier.aspectRatio(1f).clip(PhotoCorner)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable(onClickLabel = "Search with this photo") { onPhoto(one) }
                        .semantics { selected = chosen }
                        .testTag("atlas-search-inside-photo-$index")) {
                        preview(one, Modifier.fillMaxSize(), 256)
                        if (chosen) Sphere()
                    }
                }
            }
        }
        AtlasQuietAction("Find in ${place.name}", onFind, enabled = ready, tag = "atlas-search-inside-find",
            modifier = Modifier.fillMaxWidth().padding(horizontal = AtlasSpace.Gutter, vertical = 8.dp))
    }
}

/** The picked photo or person, large, with what is known about it beside it (under it at large text). */
@Composable
private fun Chosen(
    size: Dp, forFace: Boolean, photo: MediaRecord?, person: SearchInsidePerson?, faces: SearchInsideFaces,
    phoneTrouble: String?, onPhone: () -> Unit, onFacesAgain: () -> Unit,
    portrait: @Composable (NativeFaceObservationId?) -> Unit, preview: SearchInsidePreview
) {
    @Composable fun Slot() {
        Box(Modifier.size(size).clip(PhotoCorner).background(MaterialTheme.colorScheme.surfaceVariant)
            .testTag("atlas-search-inside-chosen"), contentAlignment = Alignment.Center) {
            when {
                photo != null -> preview(photo, Modifier.fillMaxSize(), 700)
                person != null -> portrait(person.cover)
                else -> Icon(emptySlotIcon(forFace), null, Modifier.size(32.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    @Composable fun Words() {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                !forFace -> {
                    if (photo == null) Text("Choose a picture", style = MaterialTheme.typography.bodyLarge)
                    OutlinedButton(onPhone, Modifier.heightIn(min = AtlasSpace.MinimumTarget)
                        .testTag("atlas-search-inside-phone")) { Text("Choose from phone", textAlign = TextAlign.Center) }
                    phoneTrouble?.let { Quiet(it, Modifier.testTag("atlas-search-inside-phone-trouble")) }
                }
                person != null -> Text(person.name, style = AtlasQuietState.titleStyle())
                else -> FaceWords(faces, onFacesAgain)
            }
        }
    }
    if (LocalDensity.current.fontScale > 1.3f) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Slot()
        Words()
    } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Slot()
        Box(Modifier.weight(1f)) { Words() }
    }
}

private fun emptySlotIcon(forFace: Boolean): ImageVector = if (forFace) Icons.Filled.Person else Icons.Filled.Image

@Composable
private fun FaceWords(faces: SearchInsideFaces, onAgain: () -> Unit) {
    when (faces) {
        SearchInsideFaces.NoPhoto -> Text("Choose a person, or a photo with the face",
            style = MaterialTheme.typography.bodyLarge)
        SearchInsideFaces.Looking -> Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AtlasLoadingArc(null, tag = "atlas-search-inside-faces-looking")
            Text("Looking for faces", style = MaterialTheme.typography.bodyLarge)
        }
        SearchInsideFaces.None -> Text("No faces found in this photo", Modifier.testTag("atlas-search-inside-no-face"),
            style = MaterialTheme.typography.bodyLarge)
        is SearchInsideFaces.Found -> Text(
            if (faces.faces.size == 1) "1 face in this photo" else "${faces.faces.size} faces in this photo",
            style = MaterialTheme.typography.bodyLarge)
        is SearchInsideFaces.Trouble -> {
            Text(faces.title, Modifier.testTag("atlas-search-inside-face-trouble"),
                style = MaterialTheme.typography.bodyLarge)
            faces.reason?.let { Quiet(it, Modifier.testTag("atlas-search-inside-face-reason")) }
            if (faces.again) TextLink("Try again", "atlas-search-inside-face-again", onAgain)
        }
    }
}

/** One face to pick: 96 dp, the held sphere on the picked one, and a name under it when it has one. */
@Composable
private fun Pick(
    name: String, picked: Boolean, tag: String, onPick: () -> Unit, showName: Boolean = false,
    face: @Composable () -> Unit
) {
    Column(Modifier.width(96.dp).clip(PhotoCorner).clickable(onClick = onPick)
        .semantics(mergeDescendants = true) {
            selected = picked
            if (!showName) contentDescription = name
        }.testTag(tag)) {
        Box(Modifier.size(96.dp).clip(PhotoCorner).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center) {
            face()
            if (picked) Sphere()
        }
        if (showName) Text(name, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun BoxScope.Sphere() = AtlasSelectionSphere(Modifier.align(Alignment.TopEnd).padding(4.dp))

@Composable
private fun Heading(text: String) = Text(text, Modifier.padding(top = 21.dp, bottom = 5.dp).semantics { heading() },
    style = AtlasQuietState.titleStyle())

/**
 * Which photos are searched, whole and on every page: the header's own count line is
 * one line that is cut at large text and left out in landscape, and it may name a filter.
 */
@Composable
internal fun PlaceLine(text: String, modifier: Modifier = Modifier) =
    Quiet(text.replaceFirstChar { it.uppercase() }, modifier.testTag("atlas-search-inside-place"))

/** A lapis text button whose words stand on the text edge above it, also when they take two lines. */
@Composable
internal fun TextLink(words: String, tag: String, onClick: () -> Unit) = TextButton(onClick,
    Modifier.heightIn(min = AtlasSpace.MinimumTarget).testTag(tag), shape = PhotoCorner,
    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 8.dp)) { Text(words) }

/** A row that scrolls sideways runs to the screen's edges, past the grid's own margins. */
private fun Modifier.toScreenEdges(): Modifier = layout { row, room ->
    val margin = AtlasSpace.Gutter.roundToPx()
    val width = room.maxWidth + 2 * margin
    val placed = row.measure(room.copy(minWidth = width, maxWidth = width))
    layout(room.maxWidth, placed.height) { placed.place(-margin, 0) }
}

@Composable
internal fun Quiet(text: String, modifier: Modifier = Modifier) = Text(text, modifier,
    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
