package nl.atlas.gallery.featurecuration

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import nl.atlas.gallery.AI_EDITED_LABEL
import nl.atlas.gallery.featureaiedit.save.AiEditProvenanceGroup
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuredesign.AtlasToolGroup
import nl.atlas.gallery.featuredesign.AtlasToolNote
import nl.atlas.gallery.featuredesign.AtlasToolPage
import nl.atlas.gallery.featuredesign.AtlasToolPrimary
import nl.atlas.gallery.featuredesign.AtlasToolRule
import nl.atlas.gallery.featuredesign.atlasFigureStyle
import nl.atlas.gallery.featuredesign.atlasShortWindow
import nl.atlas.gallery.featuredesign.atlasToolNameStyle
import nl.atlas.gallery.featureorganization.SelectionCheckCircle

/** A request for more verification, NOT authorization for a MediaStore operation. */
data class CurationReviewRequest(
    val scopeEpoch: String,
    val exactGroupKey: String,
    val keeperUri: String,
    val explicitlySelectedUris: Set<String>
)

/** What was chosen on the page, per group key. Nothing here is saved or stages anything for Trash. */
@Stable
internal class PhotoDnaChoices {
    internal val keepers = mutableStateMapOf<String, String>()
    internal val picks = mutableStateMapOf<String, Set<String>>()

    /** A Keep tap was refused or ignored: Keep goes back to the group's stored or suggested keeper. */
    fun resetKeeper(groupKey: String) { keepers.remove(groupKey) }

    /** The page was left: nothing stays selected for Trash. */
    fun unselect() = picks.clear()
}

/** What the host says about the look for pairs, for a page that would otherwise claim there are none. */
internal enum class PairsLook { DONE, PARTIAL, RUNNING, FAILED, NO_PHOTOS }

/**
 * ONE-7 (#1222): the copies of one file in a group, or two photos that look alike, on the page
 * itself: a line, the photos, what happens to each, and what can be done. Its thumbnail slot
 * leaves decoding/access control with the host. No files or permissions are accessed here.
 * Unreviewed visual pairs never expose a Trash action.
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
    /** The host keeps it while a copy is open in the viewer or the group in the deck. */
    choices: PhotoDnaChoices = remember(plan.scopeEpoch) { PhotoDnaChoices() },
    /** Provenance is display-only and never enters duplicate/Trash review. */
    provenance: List<AiEditProvenanceGroup> = emptyList(),
    provenanceThumbnail: @Composable (String, Modifier) -> Unit = { _, _ -> },
    onOpenProvenancePhoto: (String) -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
    /** ONE-7 (#1222): only this part, without the other's heading; null shows both. */
    part: PhotoDnaPart? = null,
    onBack: () -> Unit = {},
    notice: (@Composable () -> Unit)? = null,
    pairsLook: PairsLook = PairsLook.DONE,
    /** More files wait for another time, so there can be more exact copies. */
    moreCopies: Boolean = false,
    /** DNA-B1 (#1198): Atlas sees only the photos somebody picked for it. */
    limited: Boolean = false,
    /** Opens the review of all exact copies; null where Android has no Trash for it. It stages nothing. */
    onClearAll: (() -> Unit)? = null,
    clearEnabled: Boolean = true
) {
    val keepers = choices.keepers
    val picks = choices.picks
    val groups = plan.exactGroups
    val pairs = plan.visualPairs
    val copiesSoFar = if (moreCopies) PhotoDnaCopy.SO_FAR else ""
    PhotoDnaPage(part, onBack, listState, modifier, notice) {
        if (limited && part != PhotoDnaPart.SIMILAR) item(key = "limited") {
            Text(PhotoDnaClearCopy.LIMITED, Modifier.padding(horizontal = AtlasSpace.Gutter).padding(bottom = 4.dp)
                .testTag("photo-dna-limited"), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (part != PhotoDnaPart.SIMILAR) {
            if (part == null) item(key = "exact-heading") {
                AtlasToolGroup(PhotoDnaCopy.duplicatesHeader(groups.size) + copiesSoFar, "photo-dna-exact-heading")
            } else if (groups.isEmpty()) item(key = "exact-none") {
                Line(part.nothing + copiesSoFar, Modifier.testTag("photo-dna-nothing"))
            } else if (groups.size > 1 || moreCopies) item(key = "exact-count") {
                Count(countOf(groups.size, "group", "groups") + copiesSoFar)
            }
            if (groups.isNotEmpty()) item(key = "exact-clear") {
                // A Keep that is being saved counts already, as in the groups below.
                val all = PhotoDnaBulkPlan.freeze(plan, groups.mapNotNull { group ->
                    keepers[group.key]?.let { group.key to it } }.toMap())
                ClearAll(all.totalCount, all.totalBytes, moreCopies, onClearAll, clearEnabled)
            }
            items(groups, key = { "exact:" + it.key }) { group ->
                val keeperUri = keepers[group.key] ?: group.suggestedKeeperUri
                val picked = picks[group.key].orEmpty()
                // The keeper is never staged, including after a refused Keep tap.
                val selected = picked - keeperUri
                Column(Modifier.testTag("photo-dna-exact-group")) {
                    Line(PhotoDnaCopy.groupHeader(group.members.size, group.potentialBytes))
                    PhotoDnaTiles(group.members) { photo, width ->
                        PhotoDnaTile(photo, width, kept = photo.uri == keeperUri, selected = photo.uri in selected,
                            onSelect = { picks[group.key] = if (it) picked + photo.uri else picked - photo.uri },
                            onKeep = {
                                keepers[group.key] = photo.uri
                                picks[group.key] = picked - photo.uri
                                onKeeperChosen(group.key, photo.uri)
                            }, thumbnail = thumbnail)
                    }
                    AtlasToolPrimary(PhotoDnaCopy.REVIEW_SELECTED, "photo-dna-final-review", {
                        onReviewRequested(CurationReviewRequest(
                            plan.scopeEpoch, group.key, keeperUri, selected.toSet()))
                    }, enabled = selected.isNotEmpty() && selected.size <= 200)
                    OneByOne({ onDeclutterSource("exact:${group.key}", group.members.map { it.uri }) },
                        "photo-dna-declutter-group")
                }
            }
        }
        if (part != PhotoDnaPart.EXACT) {
            if (part == null) item(key = "pairs-heading") {
                AtlasToolGroup(PhotoDnaCopy.similarHeader(pairs.size) +
                    if (pairsLook == PairsLook.DONE) "" else PhotoDnaCopy.SO_FAR, "photo-dna-pairs-heading")
            }
            val said = when (pairsLook) {
                PairsLook.RUNNING -> PhotoDnaCopy.PAIRS_RUNNING
                PairsLook.FAILED -> PhotoDnaCopy.PAIRS_FAILED
                PairsLook.NO_PHOTOS -> PhotoDnaCopy.PAIRS_NO_PHOTOS
                PairsLook.PARTIAL, PairsLook.DONE -> null
            }
            if (said != null) item(key = "pairs-look") {
                AtlasToolNote(said, "photo-dna-pairs-look")
            } else if (part != null && pairs.isEmpty()) item(key = "pairs-none") {
                Line(if (pairsLook == PairsLook.PARTIAL) part.nothing + PhotoDnaCopy.SO_FAR else part.nothing, Modifier.testTag("photo-dna-nothing"))
            } else if (part != null && pairsLook == PairsLook.PARTIAL) item(key = "pairs-count") {
                // Each pair says "1 of 3": without this line that reads as all there are.
                Count(countOf(pairs.size, "pair", "pairs") + PhotoDnaCopy.SO_FAR)
            }
            itemsIndexed(pairs, key = { _, it -> "pair:" + it.left.uri + ":" + it.right.uri }) { index, pair ->
                Column(Modifier.testTag("photo-dna-visual-pair")) {
                    Line(PhotoDnaCopy.pairHeader(index + 1, pairs.size))
                    PhotoDnaTiles(listOf(pair.left, pair.right)) { photo, width ->
                        Column(width) {
                            thumbnail(photo, Modifier.fillMaxWidth().height(tileHeight()))
                            Name(photo.title, Modifier.padding(top = 8.dp))
                        }
                    }
                    AtlasToolPrimary(PhotoDnaCopy.COMPARE, "photo-dna-compare", { onComparePair(pair) })
                    OneByOne({
                        onDeclutterSource("visual:${pair.left.uri}:${pair.right.uri}",
                            listOf(pair.left.uri, pair.right.uri))
                    }, "photo-dna-declutter-pair")
                }
            }
            aiEdits(provenance, provenanceThumbnail, onOpenProvenancePhoto)
        }
    }
}

/** The page of one part, or of both: the headline and Back are there in every state. */
@Composable
internal fun PhotoDnaPage(
    part: PhotoDnaPart?, onBack: () -> Unit, listState: LazyListState, modifier: Modifier = Modifier,
    notice: (@Composable () -> Unit)? = null, content: LazyListScope.() -> Unit
) = AtlasToolPage(part?.title ?: PhotoDnaCopy.TITLE, onBack, listState, "photo-dna-list", modifier,
    AtlasHeadline.Sub, if (part == null) "Back to Albums" else "Back to Clean up", "atlas-photo-dna-back",
    notice, content)

/** What was made with AI, next to its original. Nothing here is a copy, and nothing can be deleted. */
private fun LazyListScope.aiEdits(
    families: List<AiEditProvenanceGroup>, thumbnail: @Composable (String, Modifier) -> Unit,
    onOpen: (String) -> Unit
) {
    if (families.isEmpty()) return
    item(key = "ai-heading") { AtlasToolGroup("AI edits (${families.size})", "photo-dna-provenance-heading") }
    items(families, key = { "ai:" + it.originalUri }) { family ->
        Column(Modifier.testTag("photo-dna-provenance-group")) {
            Line("Original + AI versions (${family.editedUris.size})")
            LazyRow(Modifier.testTag("photo-dna-provenance-tiles"),
                contentPadding = PaddingValues(horizontal = AtlasSpace.Gutter),
                horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                items(listOf(family.originalUri) + family.editedUris) { uri ->
                    // #458: saved edits read "Edited with AI", the original never does.
                    val tileLabel = if (uri == family.originalUri) "Original" else AI_EDITED_LABEL
                    Column(Modifier.width(peekingTile())) {
                        Box(Modifier.fillMaxWidth().height(tileHeight())
                            .clip(RoundedCornerShape(AtlasTokens.Radii.PhotoTile))
                            .clickable(onClickLabel = "Open $tileLabel photo") { onOpen(uri) }
                            .semantics { contentDescription = "Open $tileLabel photo" }
                            .testTag(if (uri == family.originalUri) {
                                "photo-dna-provenance-original"
                            } else {
                                "photo-dna-provenance-edit-${uri.substringAfterLast('/')}"
                            })) {
                            thumbnail(uri, Modifier.fillMaxSize())
                        }
                        Name(tileLabel, Modifier.padding(top = 8.dp))
                    }
                }
            }
            AtlasToolNote("Saved edit history. Not a visual similarity match.", "photo-dna-provenance-note")
        }
    }
}

/** DNA-B1 (#1198): how much all groups together have to spare, and the one way to go through them at once. */
@Composable
private fun ClearAll(copies: Int, bytes: Long, soFar: Boolean, onClearAll: (() -> Unit)?, enabled: Boolean) =
    Column(Modifier.testTag("photo-dna-clear-lead")) {
        Text(if (copies > 0) PhotoDnaClearCopy.extra(copies, bytes, soFar) else PhotoDnaClearCopy.NOTHING,
            Modifier.padding(horizontal = AtlasSpace.Gutter).padding(top = 10.dp).semantics { heading() }
                .testTag("photo-dna-clear-size"), style = atlasFigureStyle())
        if (copies == 0) ClearNote(PhotoDnaClearCopy.NOTHING_WHY)
        else if (onClearAll == null) ClearNote(PhotoDnaClearCopy.TOO_OLD)
        else AtlasToolPrimary(PhotoDnaClearCopy.ACTION, "photo-dna-clear-all", onClearAll, enabled)
        AtlasToolRule()
    }

@Composable
private fun ClearNote(text: String) = Text(text,
    Modifier.padding(horizontal = AtlasSpace.Gutter).padding(top = 4.dp, bottom = 12.dp).testTag("photo-dna-clear-note"),
    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** How many there are, at the top of a page of one part. */
@Composable
private fun Count(text: String) = Text(text,
    Modifier.padding(horizontal = AtlasSpace.Gutter).testTag("photo-dna-count"),
    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** What a group is, above its photos. */
@Composable
private fun Line(text: String, modifier: Modifier = Modifier) = Text(text,
    Modifier.padding(horizontal = AtlasSpace.Gutter).padding(top = 16.dp, bottom = 14.dp)
        .semantics { heading() }.then(modifier), style = atlasToolNameStyle().copy(lineBreak = LineBreak.Heading))

@Composable
private fun Name(title: String, modifier: Modifier = Modifier) = Text(title, modifier, maxLines = 2,
    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onBackground)

/** Two photos share the width; of more the third one shows its edge, so the row asks to be moved. */
@Composable
internal fun PhotoDnaTiles(photos: List<CurationAsset>, tile: @Composable (CurationAsset, Modifier) -> Unit) {
    if (photos.size <= 2) Row(Modifier.fillMaxWidth().padding(horizontal = AtlasSpace.Gutter),
        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        photos.forEach { tile(it, Modifier.weight(1f, fill = false).widthIn(max = WIDEST_TILE).fillMaxWidth()) }
    } else LazyRow(Modifier.testTag("photo-dna-copies"),
        contentPadding = PaddingValues(horizontal = AtlasSpace.Gutter),
        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        items(photos, key = { it.uri }) { tile(it, Modifier.width(peekingTile())) }
    }
}

private val WIDEST_TILE = 290.dp

@Composable
private fun peekingTile(): Dp = min(WIDEST_TILE, (LocalConfiguration.current.screenWidthDp * 0.43f).dp)

@Composable
private fun tileHeight(): Dp = if (atlasShortWindow(LocalConfiguration.current.screenHeightDp)) 126.dp else 172.dp

/**
 * One copy. The photo opens it, its corner selects it for Trash, and its name keeps it. A kept or
 * protected copy has no mark to tap: under its name stands why.
 */
@Composable
internal fun PhotoDnaTile(
    photo: CurationAsset, width: Modifier, kept: Boolean, selected: Boolean,
    onSelect: (Boolean) -> Unit, onKeep: () -> Unit,
    thumbnail: @Composable (CurationAsset, Modifier) -> Unit,
    /** #1198: where every other copy carries the sphere, those that stay carry a mark as well. */
    marked: Boolean = false
) = Column(width) {
    Box(Modifier.fillMaxWidth().height(tileHeight())) {
        thumbnail(photo, Modifier.fillMaxSize())
        val free = !photo.protected && !kept
        Box(
            Modifier.align(Alignment.TopEnd).size(AtlasSpace.MinimumTarget)
                .then(if (free) Modifier.toggleable(value = selected, role = Role.Checkbox, onValueChange = onSelect)
                    else Modifier)
                .semantics {
                    if (!free) disabled()
                    stateDescription = if (selected) "Selected" else "Not selected"
                    contentDescription = when {
                        marked && kept -> "${photo.title}, kept"
                        photo.protected -> "${photo.title}, protected"
                        kept -> "${photo.title}, kept"
                        else -> "Select ${photo.title}"
                    }
                }
                .testTag("photo-dna-stage"),
            contentAlignment = Alignment.Center
        ) {
            if (free) SelectionCheckCircle(selected, size = 24)
            else if (marked) PhotoDnaMark(kept)
        }
    }
    Column(Modifier.fillMaxWidth().heightIn(min = AtlasSpace.MinimumTarget)
        .clickable(onClickLabel = "Keep ${photo.title}", onClick = onKeep)
        .semantics { this.selected = kept }
        .testTag("photo-dna-keeper").padding(top = 8.dp, bottom = 4.dp)) {
        Name(photo.title)
        val state = when {
            kept -> PhotoDnaCopy.KEEP
            photo.protected -> PhotoDnaCopy.PROTECTED
            selected -> PhotoDnaCopy.SELECTED
            else -> null
        }
        // The line keeps its height, so the buttons below do not move under a finger.
        Text(state ?: " ",
            if (state == null) Modifier.clearAndSetSemantics {}
                else Modifier.testTag(if (kept) "photo-dna-keep-badge" else "photo-dna-copy-state"),
            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground)
    }
}

/** The same photos one at a time. */
@Composable
private fun OneByOne(onClick: () -> Unit, tag: String) = TextButton(onClick,
    Modifier.fillMaxWidth().padding(horizontal = AtlasSpace.Gutter).padding(bottom = 20.dp)
        .heightIn(min = AtlasSpace.MinimumTarget).testTag(tag),
    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onBackground)) {
    Text(PhotoDnaCopy.ONE_BY_ONE, style = MaterialTheme.typography.labelLarge.copy(lineBreak = LineBreak.Heading),
        textAlign = TextAlign.Center)
}
