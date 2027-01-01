package nl.atlas.gallery.featurecuration

import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.draw.clip
import nl.atlas.gallery.featureorganization.SelectionCheckCircle
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featureaiedit.save.AiEditProvenanceGroup
import nl.atlas.gallery.AI_EDITED_LABEL

/** A request for more verification, NOT authorization for a MediaStore operation. */
data class CurationReviewRequest(
    val scopeEpoch: String,
    val exactGroupKey: String,
    val keeperUri: String,
    val explicitlySelectedUris: Set<String>
)

/** What the host says about the look for pairs, for a page that would otherwise claim there are none. */
internal enum class PairsLook { DONE, PARTIAL, RUNNING, FAILED, NO_PHOTOS }

/**
 * Photo-first, independent Samsung-style cleanup surface. Its thumbnail slot
 * leaves decoding/access control with the host. No files or permissions are
 * accessed here. Unreviewed visual pairs never expose a Trash action.
 *
 * Integration must call plan.prepareManualTrashReview with FRESH data, then
 * rehash the selected photos and keeper, run DeclutterTrashPreflight and obtain
 * separate Android system Trash consent. This composable does NONE of that.
 */
@Composable
internal fun PhotoDnaReviewScreen(
    plan: CurationReviewPlan,
    thumbnail: @Composable (CurationAsset, Modifier) -> Unit,
    onReviewRequested: (CurationReviewRequest) -> Unit,
    onComparePair: (CurationVisualPair) -> Unit,
    /** A frozen exact-family or near-match source; this callback never stages Trash. */
    onDeclutterSource: (String, List<String>) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
    /** An explicit Keep tap (group key, keeper URI). It never stages anything for Trash. */
    onKeeperChosen: (String, String) -> Unit = { _, _ -> },
    /**
     * Per group key, bumped by the host when a Keep tap was refused or
     * ignored: the Keep badge goes back to the group's stored or suggested keeper.
     */
    keeperResets: Map<String, Int> = emptyMap(),
    /** Provenance is display-only and never enters duplicate/Trash review. */
    provenance: List<AiEditProvenanceGroup> = emptyList(),
    provenanceThumbnail: @Composable (String, Modifier) -> Unit = { _, _ -> },
    onOpenProvenancePhoto: (String) -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
    /** ONE-7 (#1222): only this part, without the other's heading; null shows both. */
    part: PhotoDnaPart? = null,
    pairsLook: PairsLook = PairsLook.DONE,
    /** More files wait for another time, so there can be more exact copies. */
    moreCopies: Boolean = false
) {
    val exact = part != PhotoDnaPart.SIMILAR
    val similar = part != PhotoDnaPart.EXACT
    LazyColumn(modifier.fillMaxSize().padding(horizontal = 16.dp).testTag("photo-dna-list"),
        state = listState, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (similar && provenance.isNotEmpty()) item(key = "ai-heading") {
            Text("AI edits (${provenance.size})", style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.testTag("photo-dna-provenance-heading"))
        }
        if (similar) items(provenance, key = { "ai:" + it.originalUri }) { family ->
            Card(
                modifier = Modifier.fillMaxWidth().testTag("photo-dna-provenance-group"),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Original + AI versions (${family.editedUris.size})",
                        style = MaterialTheme.typography.titleSmall)
                    LazyRow(modifier = Modifier.testTag("photo-dna-provenance-tiles"),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(listOf(family.originalUri) + family.editedUris) { uri ->
                            // #458: saved edits read "Edited with AI", the original never does.
                            val tileLabel = if (uri == family.originalUri) "Original" else AI_EDITED_LABEL
                            Column(Modifier.width(144.dp)) {
                                Box(Modifier.fillMaxWidth().height(112.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(onClickLabel = "Open $tileLabel photo") { onOpenProvenancePhoto(uri) }
                                    .semantics { contentDescription = "Open $tileLabel photo" }
                                    .testTag(if (uri == family.originalUri) {
                                        "photo-dna-provenance-original"
                                    } else {
                                        "photo-dna-provenance-edit-${uri.substringAfterLast('/')}"
                                    })) {
                                    provenanceThumbnail(uri, Modifier.fillMaxSize())
                                }
                                Text(tileLabel,
                                    style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                    Text("Saved edit history. Not a visual similarity match.",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (exact) item {
            Text((if (part == null) PhotoDnaCopy.duplicatesHeader(plan.exactGroups.size)
                else if (plan.exactGroups.isEmpty()) part.nothing
                else countOf(plan.exactGroups.size, "group", "groups")) + if (moreCopies) PhotoDnaCopy.SO_FAR else "",
                style = MaterialTheme.typography.titleMedium)
        }
        if (exact) items(plan.exactGroups, key = { "exact:" + it.key }) { group ->
            var keeperUri by remember(plan.scopeEpoch, group.key, keeperResets[group.key] ?: 0) {
                mutableStateOf(group.suggestedKeeperUri)
            }
            var picked by remember(plan.scopeEpoch, group.key) {
                mutableStateOf(emptySet<String>())
            }
            // The keeper is never staged, including after a refused Keep tap.
            val selected = picked - keeperUri
            Card(
                modifier = Modifier.fillMaxWidth().testTag("photo-dna-exact-group"),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(PhotoDnaCopy.groupHeader(group.members.size, group.potentialBytes),
                        style = MaterialTheme.typography.titleMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(group.members, key = { it.uri }) { photo ->
                            Column(Modifier.width(144.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Box(Modifier.fillMaxWidth().height(112.dp)) {
                                    thumbnail(photo, Modifier.fillMaxSize())
                                    // Exactly one visible check circle on each copy.
                                    // A protected or kept copy cannot be staged.
                                    Box(
                                        Modifier.align(Alignment.TopEnd).size(48.dp)
                                            .toggleable(
                                                value = photo.uri in selected,
                                                enabled = !photo.protected && photo.uri != keeperUri,
                                                role = Role.Checkbox,
                                                onValueChange = { checked ->
                                                    picked = if (checked) picked + photo.uri
                                                        else picked - photo.uri
                                                }
                                            )
                                            .semantics {
                                                stateDescription = if (photo.uri in selected) "Selected" else "Not selected"
                                                contentDescription = when {
                                                    photo.protected -> "${photo.title}, protected"
                                                    photo.uri == keeperUri -> "${photo.title}, kept"
                                                    else -> "Select ${photo.title}"
                                                }
                                            }
                                            .testTag("photo-dna-stage"),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        SelectionCheckCircle(photo.uri in selected, size = 24)
                                    }
                                    if (keeperUri == photo.uri) {
                                        Surface(
                                            modifier = Modifier.align(Alignment.BottomStart)
                                                .padding(6.dp),
                                            shape = RoundedCornerShape(22.dp),
                                            color = MaterialTheme.colorScheme.primaryContainer
                                        ) {
                                            Text(PhotoDnaCopy.KEEP,
                                                modifier = Modifier.padding(
                                                    horizontal = 8.dp, vertical = 3.dp)
                                                    .testTag("photo-dna-keep-badge"),
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                                // Tapping a copy's caption moves the Keep badge. The
                                // thumbnail still opens the viewer as before.
                                Text(photo.title, maxLines = 2,
                                    modifier = Modifier.fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clickable(onClickLabel = "Keep ${photo.title}") {
                                            keeperUri = photo.uri
                                            picked = picked - photo.uri
                                            onKeeperChosen(group.key, photo.uri)
                                        }
                                        .semantics { this.selected = keeperUri == photo.uri }
                                        .testTag("photo-dna-keeper"),
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    Button(
                        onClick = {
                            onReviewRequested(CurationReviewRequest(
                                plan.scopeEpoch, group.key, keeperUri, selected.toSet()))
                        },
                        enabled = selected.isNotEmpty() && selected.size <= 200,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("photo-dna-final-review")
                    ) { Text(PhotoDnaCopy.REVIEW_SELECTED) }
                    TextButton(
                        onClick = {
                            onDeclutterSource("exact:${group.key}", group.members.map { it.uri })
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .testTag("photo-dna-declutter-group")
                    ) { Text("Review group with Declutter") }
                }
            }
        }
        if (similar) item {
            Column {
                // While the look goes on or stopped, "none" would not be true.
                val said = when (pairsLook) {
                    PairsLook.RUNNING -> PhotoDnaCopy.PAIRS_RUNNING
                    PairsLook.FAILED -> PhotoDnaCopy.PAIRS_FAILED
                    PairsLook.NO_PHOTOS -> PhotoDnaCopy.PAIRS_NO_PHOTOS
                    PairsLook.PARTIAL, PairsLook.DONE -> null
                }
                if (said == null || plan.visualPairs.isNotEmpty()) Text(
                    (if (part == null) PhotoDnaCopy.similarHeader(plan.visualPairs.size)
                        else if (plan.visualPairs.isEmpty()) part.nothing
                        else countOf(plan.visualPairs.size, "pair", "pairs")) +
                        if (pairsLook == PairsLook.DONE) "" else PhotoDnaCopy.SO_FAR,
                    Modifier.testTag("photo-dna-pairs-count"), style = MaterialTheme.typography.titleMedium)
                if (said != null) Text(said, Modifier.testTag("photo-dna-pairs-look"),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (similar) items(plan.visualPairs, key = { "pair:" + it.left.uri + ":" + it.right.uri }) { pair ->
            Card(
                modifier = Modifier.fillMaxWidth().testTag("photo-dna-visual-pair"),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(when (pair.kind) {
                        CurationPairKind.GEOMETRIC_CANDIDATE -> PhotoDnaCopy.PAIR_RELATED
                        CurationPairKind.GEOMETRIC_REVIEW -> PhotoDnaCopy.PAIR_REVIEW
                        CurationPairKind.UNKNOWN -> PhotoDnaCopy.PAIR_UNKNOWN
                    }, style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            thumbnail(pair.left, Modifier.fillMaxWidth().height(120.dp))
                            Text(pair.left.title, maxLines = 1)
                        }
                        Column(Modifier.weight(1f)) {
                            thumbnail(pair.right, Modifier.fillMaxWidth().height(120.dp))
                            Text(pair.right.title, maxLines = 1)
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            onClick = { onComparePair(pair) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) { Text(PhotoDnaCopy.COMPARE) }
                        TextButton(
                            onClick = {
                                onDeclutterSource(
                                    "visual:${pair.left.uri}:${pair.right.uri}",
                                    listOf(pair.left.uri, pair.right.uri))
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .testTag("photo-dna-declutter-pair")
                        ) { Text("Review with Declutter") }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(18.dp)) }
    }
}
