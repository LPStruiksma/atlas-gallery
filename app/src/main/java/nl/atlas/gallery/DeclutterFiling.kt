package nl.atlas.gallery

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featurealbums.AlbumSummary
import nl.atlas.gallery.featureorganization.AlbumTransferMode
import nl.atlas.gallery.featureorganization.AlbumTransferTarget

/**
 * TIDY-1C (#944): what the review deck needs from its host to file the
 * current card into a folder. Move and Copy are the existing file operations
 * (Move asks Android's own permission). Nothing is filed until the user picks
 * a folder AND taps Move or Copy; filing never decides Keep or Set aside.
 */
internal class DeclutterFilingHost(
    /** Up to four folders for this item, or null while the folder list loads. */
    val recentFor: (MediaRecord) -> List<AlbumSummary>?,
    /** A folder just chosen in the More folders chooser, until [onPickedShown]. */
    val picked: AlbumTransferTarget?,
    val busy: Boolean,
    /** The last filing result for this card, in the existing transfer wording. */
    val messageFor: (MediaRecord) -> String?,
    val onMoreFolders: () -> Unit,
    val onPickedShown: () -> Unit,
    val onFile: (MediaRecord, AlbumTransferMode, AlbumTransferTarget) -> Unit
)

internal fun AlbumSummary.filingTarget(): AlbumTransferTarget =
    AlbumTransferTarget(volumeName, relativePath, title)

private fun AlbumTransferTarget.sameFolder(other: AlbumTransferTarget?): Boolean =
    other != null && other.relativePath == relativePath && other.volumeName == volumeName

/**
 * The filing panel under the card. The photo stays on screen; the panel
 * scrolls on its own at large text so Move, Copy and More folders stay reachable.
 */
@Composable
internal fun DeclutterFilingPanel(
    media: MediaRecord,
    host: DeclutterFilingHost,
    chosen: AlbumTransferTarget?,
    onChoose: (AlbumTransferTarget) -> Unit,
    onClose: () -> Unit,
    enabled: Boolean
) {
    BackHandler(onBack = onClose)
    val recent = host.recentFor(media)
    val largeText = LocalDensity.current.fontScale >= 1.5f
    val canFile = enabled && !host.busy && chosen != null
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .heightIn(max = (LocalConfiguration.current.screenHeightDp * if (largeText) 0.58f else 0.5f).dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("atlas-declutter-filing"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("File this photo", style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f).testTag("atlas-declutter-filing-title"))
            TextButton(onClick = onClose,
                modifier = Modifier.heightIn(min = 48.dp).testTag("atlas-declutter-filing-close")) {
                Text("Done")
            }
        }
        Text("Recent folders", style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        when {
            recent == null -> Text("Loading folders…", color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("atlas-declutter-filing-loading"))
            recent.isEmpty() -> Text("No other folders yet. Use More folders to make one.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("atlas-declutter-filing-none"))
            else -> {
                // Two per row at large text so names stay readable; four otherwise.
                val perRow = if (largeText) 2 else 4
                recent.chunked(perRow).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { album ->
                            val target = album.filingTarget()
                            FolderCard(album, selected = target.sameFolder(chosen), enabled = enabled && !host.busy,
                                onClick = { onChoose(target) }, modifier = Modifier.weight(1f))
                        }
                        repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        // A folder from More folders that is not one of the cards shows as its own line.
        if (chosen != null && recent.orEmpty().none { it.filingTarget().sameFolder(chosen) }) {
            Text("Chosen: ${chosen.title}", style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.testTag("atlas-declutter-filing-chosen"))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { chosen?.let { host.onFile(media, AlbumTransferMode.MOVE, it) } },
                enabled = canFile,
                modifier = Modifier.weight(1f).heightIn(min = 52.dp).testTag("atlas-declutter-filing-move")
            ) { Text("Move") }
            FilledTonalButton(
                onClick = { chosen?.let { host.onFile(media, AlbumTransferMode.COPY, it) } },
                enabled = canFile,
                modifier = Modifier.weight(1f).heightIn(min = 52.dp).testTag("atlas-declutter-filing-copy")
            ) { Text("Copy") }
        }
        OutlinedButton(
            onClick = host.onMoreFolders,
            enabled = enabled && !host.busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("atlas-declutter-filing-more")
        ) { Text("More folders") }
        if (host.busy) LinearProgressIndicator(Modifier.fillMaxWidth().testTag("atlas-declutter-filing-busy"))
        val result = host.messageFor(media)
        if (result != null) {
            Text(result, style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.testTag("atlas-declutter-filing-result"))
        }
        Text(
            if (chosen == null) "Pick a folder, then Move or Copy. Your review choice stays the same."
            else "Move puts the file in ${chosen.title}; Copy keeps it here too.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("atlas-declutter-filing-help")
        )
    }
}

@Composable
private fun FolderCard(
    album: AlbumSummary,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier
            .clip(shape)
            .then(if (selected) Modifier.background(MaterialTheme.colorScheme.primary) else Modifier)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { role = Role.RadioButton; this.selected = selected }
            .padding(4.dp)
            .testTag("atlas-declutter-filing-folder"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        val cover = album.coverMedia
        Box(
            Modifier.widthIn(max = 72.dp).fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .then(if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.onPrimary,
                    RoundedCornerShape(10.dp)) else Modifier)
        ) {
            if (cover != null) MediaPreview(cover, Modifier.fillMaxSize(), ContentScale.Crop, 256)
        }
        Text(
            album.title,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().heightIn(min = 20.dp)
        )
    }
}

/** Where a Move from the deck put a file (its folder, and its name if a clash renamed it). */
internal data class DeclutterFiledLocation(val relativePath: String, val name: String)

/**
 * The deck stays frozen after a Move, but the file now lives elsewhere. The
 * counted Delete's MediaStore check must compare against that new place, or a
 * filed and then set-aside photo would always fail its check. Only the folder
 * and name change; id, size and modification time are still compared exactly.
 */
internal fun MediaRecord.atFiledLocation(moves: Map<String, DeclutterFiledLocation>): MediaRecord =
    moves[uri]?.let { copy(relativePath = it.relativePath, name = it.name) } ?: this
