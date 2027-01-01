package nl.atlas.gallery.featureidentity.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featuredesign.AtlasLoadingArc
import nl.atlas.gallery.featuredesign.AtlasSelectionSphere
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.atlasRuleColor

/**
 * S1 person sheet: "Swap person" and a grid of portraits (recents, then named People by photo
 * count), "Choose photos" last, search above 12 people, long press opens S7.
 */
@Composable
internal fun PersonPickerSheet(state: SwapPersonUiState, machine: SwapPersonMachine) {
    var height by remember { mutableStateOf(SwapSheetHeight.PART) }
    // With large text a name needs more room than a quarter of the width.
    val columns = if (LocalDensity.current.fontScale >= 1.5f) 3 else 4
    SwapBottomSheet(height, onDismiss = machine::close, tag = "swap-person-sheet", onHeightChange = { height = it }) {
        SwapSheetTitle("Swap person")
        if (state.showSearch) SearchField(state.search, machine::search) { if (it) height = SwapSheetHeight.FULL }
        HorizontalDivider(Modifier.padding(horizontal = AtlasSpace.Gutter), color = atlasRuleColor())
        val people = state.listedPeople
        LazyVerticalGrid(GridCells.Fixed(columns), Modifier.fillMaxWidth().weight(1f).testTag("swap-person-grid"),
            contentPadding = PaddingValues(start = AtlasSpace.Gutter, end = AtlasSpace.Gutter, top = 12.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(AtlasSpace.TileGap),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // SWAP-L1 (#1531): what stands in the way, and what is being read, sit above the faces
            // and scroll with them, so 200% font never clips the actions.
            (state.notice as? SwapNotice.TooFewPhotos)?.let { notice ->
                wholeLine("too-few") { TooFewLine(notice.name, machine::openPhotosUsed) }
            }
            if (!state.peopleLoading && people.isEmpty() && state.search.isBlank()) wholeLine("no-people") {
                Text("No named people yet. Choose a few photos of the person instead.",
                    style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp).testTag("swap-no-people"))
            }
            if (!state.peopleLoading && people.isEmpty() && state.search.isNotBlank()) wholeLine("no-match") {
                Text("No people match “${state.search.trim()}”", style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 4.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite }.testTag("swap-person-no-match"))
            }
            val busy = state.busy
            val busyPerson = busy?.let { b -> state.person?.takeIf { it.profileId == b.profileId } }
            if (busy != null) wholeLine("busy") {
                BusyLine(when (busy.step) {
                    SwapBusyStep.REFERENCES -> "Getting ${busyPerson?.displayName ?: "this person"}'s photos…"
                    SwapBusyStep.TARGET -> "Finding the face…"
                })
            }
            if (state.notice is SwapNotice.PeopleNotReady) wholeLine("people-not-ready") {
                PeopleNotReady(onTryAgain = machine::retryPerson, onChoose = { machine.choosePhotos() })
            }
            if (state.peopleLoading) items(8) { SkeletonTile() }
            else items(people, key = { it.profileId }) { person ->
                PersonTile(person, busy = busy?.profileId == person.profileId,
                    onTap = { machine.pickPerson(person) }, onLongPress = { machine.openPhotosUsed(person) })
            }
            if (!state.peopleLoading) item(key = "choose") { ChoosePhotosTile { machine.choosePhotos() } }
        }
    }
}

private fun LazyGridScope.wholeLine(key: String, content: @Composable () -> Unit) =
    item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }

@Composable
private fun SearchField(text: String, onChange: (String) -> Unit, onFocus: (Boolean) -> Unit) {
    Row(Modifier.padding(horizontal = AtlasSpace.Gutter).padding(bottom = 16.dp).fillMaxWidth()
        .heightIn(min = AtlasSpace.MinimumTarget).clip(CircleShape)
        .background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(start = 16.dp, end = if (text.isEmpty()) 16.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Box(Modifier.weight(1f)) {
            if (text.isEmpty()) Text("Search people", color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyLarge)
            BasicTextField(text, onChange, singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth().testTag("swap-person-search").onFocusChanged { onFocus(it.isFocused) })
        }
        if (text.isNotEmpty()) IconButton({ onChange("") }, Modifier.size(AtlasSpace.MinimumTarget).testTag("swap-person-search-clear")) {
            Icon(Icons.Filled.Close, contentDescription = "Clear search", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Atlas knows too few photos of this person: say so, with the one way on. */
@Composable
private fun TooFewLine(name: String, onAdd: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag("swap-too-few")
        .semantics { liveRegion = LiveRegionMode.Polite }) {
        Text("Add a few more photos of $name", style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(12.dp))
        SwapPrimaryButton("Add photos", "swap-too-few-add", onAdd)
    }
}

/** SWAP-L1 (#1531): the stage line under the title while a tapped person is read. */
@Composable
private fun BusyLine(text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("swap-person-busy")
        .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically) {
        AtlasLoadingArc(progress = null, tag = "swap-person-busy-arc")
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).testTag("swap-person-busy-text"))
    }
}

/** SWAP-L1 (#1531): People cannot answer now; never the "Add a few more photos" shortage copy. */
@Composable
private fun PeopleNotReady(onTryAgain: () -> Unit, onChoose: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag("swap-people-not-ready")
        .semantics { liveRegion = LiveRegionMode.Polite }) {
        Text("People is still sorting faces. Try again in a moment, or choose photos yourself.",
            style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(12.dp))
        SwapPrimaryButton("Try again", "swap-people-not-ready-retry", onTryAgain)
        SwapQuietButton("Choose photos", "swap-people-not-ready-choose", onChoose)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PersonTile(person: SwapPersonChoice, busy: Boolean, onTap: () -> Unit, onLongPress: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(SwapPhotoShape)
        .combinedClickable(onClick = onTap, onLongClick = onLongPress, onLongClickLabel = "Photos used")
        .testTag("swap-person-tile")
        .semantics {
            contentDescription = person.displayName
            if (busy) stateDescription = "Getting photos"
        }) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
            PersonAvatar(person, Modifier.fillMaxSize())
            if (person.looks.size > 1) LooksBadge(Modifier.align(Alignment.BottomEnd).padding(4.dp))
            // The held sphere marks the chosen person while its photos are read.
            if (busy) AtlasSelectionSphere(Modifier.align(Alignment.TopEnd).padding(4.dp))
        }
        TileName(person.displayName)
    }
}

@Composable
private fun TileName(text: String) = Text(text, Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp),
    style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)

@Composable
internal fun PersonAvatar(person: SwapPersonChoice, modifier: Modifier) {
    val face = person.face
    if (face != null) FaceCropImage(face.image, face.box, modifier.clip(SwapPhotoShape))
    else Box(modifier.clip(SwapPhotoShape).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center) {
        Text(person.displayName.take(1).uppercase(), style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Two portraits, one over the other: this person has more than one look. */
@Composable
private fun LooksBadge(modifier: Modifier) {
    Box(modifier.size(18.dp).testTag("swap-looks-badge")) {
        val corner = RoundedCornerShape(3.dp)
        Box(Modifier.size(12.dp).clip(corner).background(SwapColors.StrongScrim).border(1.5.dp, Color.White, corner))
        Box(Modifier.size(12.dp).offset(6.dp, 6.dp).clip(corner).background(SwapColors.StrongScrim).border(1.5.dp, Color.White, corner))
    }
}

@Composable
private fun ChoosePhotosTile(onTap: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(SwapPhotoShape).combinedClickableCompat(onTap).testTag("swap-choose-photos")) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).border(1.dp, MaterialTheme.colorScheme.outline, SwapPhotoShape),
            contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.onBackground)
        }
        TileName("Choose photos")
    }
}

@Composable
private fun SkeletonTile() {
    Column(Modifier.fillMaxWidth().testTag("swap-person-skeleton")) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(SwapPhotoShape).background(MaterialTheme.colorScheme.surfaceVariant))
        Spacer(Modifier.height(8.dp))
        Box(Modifier.size(44.dp, 10.dp).clip(SwapPhotoShape).background(MaterialTheme.colorScheme.surfaceVariant))
    }
}

@OptIn(ExperimentalFoundationApi::class)
internal fun Modifier.combinedClickableCompat(onTap: () -> Unit): Modifier = this.combinedClickable(onClick = onTap)
