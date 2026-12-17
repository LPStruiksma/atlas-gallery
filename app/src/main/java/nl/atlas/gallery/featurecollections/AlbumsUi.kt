package nl.atlas.gallery.featurecollections

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.PhotoAlbum
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuredesign.AtlasSpace

/** Large type (font scale 1.5 and up) drops the Albums home to two columns (preflight A4). */
@Composable
fun albumsHomeColumnsMinSize() = if (LocalDensity.current.fontScale >= 1.5f) 140.dp else 96.dp

/**
 * ORG-2 (#1568) Albums home: the Albums section (lists, never copies) comes
 * first, then the Folders heading above the existing folder cards. Returns the
 * number of grid items it emitted, so the folder grid can offset its indices.
 */
fun LazyGridScope.albumsHomeLeadingItems(
    albums: List<AlbumEntry>,
    onOpen: (AlbumEntry) -> Unit,
    onNewAlbum: () -> Unit,
    coverRenderer: (@Composable (MediaRecord, Modifier) -> Unit)?
): Int {
    var emitted = 0
    item(key = "org2-albums-heading", span = { GridItemSpan(maxLineSpan) }) {
        SectionHeading("Albums", "atlas-albums-section-albums")
    }
    emitted++
    if (albums.isEmpty()) {
        item(key = "org2-new-album-card") { NewAlbumCard(onNewAlbum) }
        emitted++
    }
    albums.forEach { entry ->
        item(key = "org2-album-" + entry.uid) { ListAlbumCard(entry, onOpen, coverRenderer) }
        emitted++
    }
    item(key = "org2-folders-heading", span = { GridItemSpan(maxLineSpan) }) {
        SectionHeading("Folders", "atlas-albums-section-folders")
    }
    emitted++
    return emitted
}

/** How many grid items [albumsHomeLeadingItems] emits for [albums]. */
fun albumsHomeLeadingCount(albums: List<AlbumEntry>): Int = 2 + maxOf(1, albums.size)

@Composable
private fun SectionHeading(text: String, tag: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp).semantics { heading() }.testTag(tag)
    )
}

@Composable
private fun NewAlbumCard(onNewAlbum: () -> Unit) {
    val corner = RoundedCornerShape(AtlasSpace.CoverCorner)
    Column(
        Modifier.fillMaxWidth().clip(corner)
            .clickable(role = Role.Button, onClickLabel = "Make a new album", onClick = onNewAlbum)
            .testTag("atlas-albums-new-album-card")
            .padding(bottom = 8.dp)
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(corner)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(36.dp),
                tint = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(8.dp))
        Text("New album", style = MaterialTheme.typography.titleSmall, maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 2.dp))
    }
}

@Composable
private fun ListAlbumCard(
    entry: AlbumEntry,
    onOpen: (AlbumEntry) -> Unit,
    coverRenderer: (@Composable (MediaRecord, Modifier) -> Unit)?
) {
    val corner = RoundedCornerShape(AtlasSpace.CoverCorner)
    val count = remember(entry.photoCount, entry.videoCount) { albumCountWords(entry.photoCount, entry.videoCount) }
    val large = LocalDensity.current.fontScale >= 1.5f
    Column(
        Modifier.fillMaxWidth().clip(corner)
            .semantics { contentDescription = entry.title + ", " + count + (entry.living?.let { ", " + livingCardWords(it) } ?: "") }
            .clickable(role = Role.Button, onClickLabel = "Open album") { onOpen(entry) }
            .testTag("atlas-list-album-card")
            .padding(bottom = 8.dp)
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(corner)
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            val cover = entry.cover
            if (cover != null && coverRenderer != null) coverRenderer(cover, Modifier.fillMaxSize())
            else Icon(Icons.Outlined.PhotoAlbum, contentDescription = null,
                modifier = Modifier.align(Alignment.Center).size(40.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f))
        }
        Spacer(Modifier.height(8.dp))
        // Normal type: one line, cut at the card width (A3). Large type: two lines, never one cut word (A4).
        Text(entry.title, style = MaterialTheme.typography.titleSmall, maxLines = if (large) 2 else 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp))
        Text(count, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = if (large) 3 else 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 3.dp, vertical = 2.dp))
        // ORG-LIVE (#1788) frame 19: a living album is an ordinary card with one quiet kind line.
        entry.living?.let { living ->
            Row(verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 3.dp).testTag("atlas-living-card-mark")) {
                Icon(Icons.Outlined.Autorenew, contentDescription = null, modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(4.dp))
                Text(livingCardWords(living), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * B1-B7: the Add to album sheet. New album first, then albums most recently
 * used first (Find an album past eight), then the two file actions after a
 * divider, each saying what it does to the file.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddToAlbumSheet(
    albums: List<AlbumEntry>,
    existing: List<AtlasCollection>,
    onAdd: (AlbumEntry) -> Unit,
    onCreate: (String) -> Unit,
    onMoveToFolder: (() -> Unit)?,
    onCopyToFolder: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var find by rememberSaveable { mutableStateOf("") }
    val shown = remember(albums, find) {
        if (find.isBlank()) albums else albums.filter { it.title.contains(find.trim(), ignoreCase = true) }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state,
        modifier = Modifier.testTag("atlas-add-to-album-sheet")) {
        Column(Modifier.fillMaxWidth().imePadding()) {
            Text("Add to album", style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp).semantics { heading() })
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                item(key = "new") {
                    val typed = editing
                    if (typed == null) SheetRow("New album", null, Icons.Outlined.Add, "atlas-add-sheet-new-album",
                        brand = true) { editing = "" }
                    else AlbumNameField(
                        value = typed, onValueChange = { editing = it },
                        check = checkAlbumName(typed, existing), confirmLabel = "Create",
                        onConfirm = { onCreate(typed.trim()) }
                    )
                }
                if (albums.size > FIND_THRESHOLD && editing == null) item(key = "find") {
                    OutlinedTextField(
                        value = find, onValueChange = { find = it }, singleLine = true,
                        placeholder = { Text("Find an album") },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
                            .testTag("atlas-add-sheet-find")
                    )
                }
                items(shown, key = { "album-" + it.uid }) { entry ->
                    SheetAlbumRow(entry) { onAdd(entry) }
                }
                if (onMoveToFolder != null || onCopyToFolder != null) {
                    item(key = "divider") { HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                    if (onMoveToFolder != null) item(key = "move") {
                        SheetRow("Move to folder", "Moves the file", Icons.Outlined.DriveFileMove,
                            "atlas-add-sheet-move-to-folder", onClick = onMoveToFolder)
                    }
                    if (onCopyToFolder != null) item(key = "copy") {
                        SheetRow("Copy to folder", "Makes a second file", Icons.Outlined.ContentCopy,
                            "atlas-add-sheet-copy-to-folder", onClick = onCopyToFolder)
                    }
                }
                item(key = "end") { Spacer(Modifier.height(16.dp)) }
            }
        }
    }
}

private const val FIND_THRESHOLD = 8

@Composable
private fun SheetRow(
    label: String,
    sub: String?,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tag: String,
    brand: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(tag)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null,
                tint = if (brand) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge,
                color = if (brand) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SheetAlbumRow(entry: AlbumEntry, onClick: () -> Unit) {
    val count = remember(entry.photoCount, entry.videoCount) { albumCountWords(entry.photoCount, entry.videoCount) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag("atlas-add-sheet-album")
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.PhotoAlbum, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f), modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(count, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The name field with its one button. Blank dims the button; a problem says what is wrong (B5, B6). */
@Composable
fun AlbumNameField(
    value: String,
    onValueChange: (String) -> Unit,
    check: AlbumNameCheck,
    confirmLabel: String,
    placeholder: String = "New album",
    onConfirm: () -> Unit
) {
    // A parent may replace the editor's target while this field stays mounted.
    // A local edit is echoed back as value: never reselect it on that echo.
    var field by remember { mutableStateOf(
        androidx.compose.ui.text.input.TextFieldValue(value,
            selection = androidx.compose.ui.text.TextRange(0, value.length))
    ) }
    var lastEmitted by remember { mutableStateOf<String?>(null) }
    if (field.text != value && value != lastEmitted) {
        field = androidx.compose.ui.text.input.TextFieldValue(value,
            selection = androidx.compose.ui.text.TextRange(0, value.length))
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val ok = check == AlbumNameCheck.Ok
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = field, onValueChange = { next ->
                    field = next
                    lastEmitted = next.text
                    onValueChange(next.text)
                }, singleLine = true,
                placeholder = { Text(placeholder) },
                isError = check is AlbumNameCheck.Problem,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (ok) onConfirm() }),
                modifier = Modifier.weight(1f).focusRequester(focus).testTag("atlas-album-name-field")
            )
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = onConfirm, enabled = ok,
                modifier = Modifier.heightIn(min = AtlasSpace.MinimumTarget).testTag("atlas-album-name-confirm")) {
                Text(confirmLabel)
            }
        }
        if (check is AlbumNameCheck.Problem) Text(
            check.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(top = 4.dp, start = 4.dp).testTag("atlas-album-name-problem")
        )
    }
}

/** New album (Albums More, empty-state card) and Rename album: one field in a sheet, no dialog. */
@Composable
fun AlbumNameSheet(
    title: String,
    initial: String,
    confirmLabel: String,
    existing: List<AtlasCollection>,
    renaming: AtlasCollection?,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) = NameSheet(title, initial, confirmLabel, "New album",
    check = { checkAlbumName(it, existing, renaming) }, onConfirm = onConfirm, onDismiss = onDismiss)

/**
 * The one name sheet (#1853 reuses it for Rename folder): a title, one field
 * and one confirm button that stays above the keyboard. [check] runs on every
 * keystroke; Back or a tap outside cancels.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NameSheet(
    title: String,
    initial: String,
    confirmLabel: String,
    placeholder: String,
    check: (String) -> AlbumNameCheck,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var typed by rememberSaveable(initial) { mutableStateOf(initial) }
    var submitted by remember(initial) { mutableStateOf(false) }
    fun submit() {
        if (submitted || check(typed) != AlbumNameCheck.Ok) return
        submitted = true
        if (typed.trim() == initial.trim() && title.startsWith("Rename")) onDismiss()
        else onConfirm(typed.trim())
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state,
        modifier = Modifier.testTag("atlas-album-name-sheet")) {
        Column(Modifier.fillMaxWidth().imePadding().padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 24.dp).semantics { heading() })
            AlbumNameField(typed, { next ->
                // A failed destination check leaves this sheet open. A different
                // name is a new attempt; keep the one-shot guard for the same text.
                if (next != typed) submitted = false
                typed = next
            }, check(typed), confirmLabel, placeholder) {
                submit()
            }
        }
    }
}
