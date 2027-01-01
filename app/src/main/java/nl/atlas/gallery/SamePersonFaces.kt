package nl.atlas.gallery

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.splitpreview.ReviewFaceTile
import nl.atlas.gallery.featurepeople.splitpreview.ReviewLink
import nl.atlas.gallery.featurepeople.splitpreview.reviewFaceCount
import nl.atlas.gallery.featurepeople.splitpreview.reviewStacked
import nl.atlas.gallery.featurepeopleui.PersonPageTarget
import nl.atlas.gallery.featurepeopleui.SamePersonQueueItem
import java.util.Locale

/**
 * #170: which side of a "Same person?" question is open to all its faces, which face is drawn large
 * and which faces are chosen to be taken out. It belongs to one pair of groups: another question is
 * closed, the same pair stays open when the list is read again. Survives turning the phone.
 */
@Stable
internal class SamePersonSides {
    private var about by mutableStateOf(emptySet<String>())
    private var open by mutableStateOf<String?>(null)
    private var before: Pair<Set<String>, String>? = null
    private val large = mutableStateMapOf<String, NativeFaceObservationId>()
    /** The faces chosen to be taken out; null while the owner only looks. */
    var chosen by mutableStateOf<Set<NativeFaceObservationId>?>(null)
        private set

    /** True for the first side, false for the second, null while [item] is closed. */
    fun opened(item: SamePersonQueueItem): Boolean? =
        if (open == null || about != sides(item)) null else open == id(item.subject)

    /** [item]'s few faces of one side, the one the owner picked first. */
    fun samples(item: SamePersonQueueItem, subject: Boolean): List<NativeFaceObservationId> {
        val few = if (subject) item.subjectSamples else item.otherSamples
        val picked = large[side(item, subject)]?.takeIf { about == sides(item) } ?: return few
        return listOf(picked) + (few - picked).take(maxOf(0, few.size - 1))
    }

    fun open(item: SamePersonQueueItem, subject: Boolean, face: NativeFaceObservationId?) {
        if (about != sides(item)) large.clear()
        about = sides(item)
        open = side(item, subject)
        chosen = null
        before = null
        if (face != null) large[side(item, subject)] = face
    }

    fun show(item: SamePersonQueueItem, subject: Boolean, face: NativeFaceObservationId) {
        large[side(item, subject)] = face
    }

    fun choose(faces: Set<NativeFaceObservationId>?) { chosen = faces }

    /** One step back: out of choosing, then out of the open side. False when there was nothing to leave. */
    fun back(item: SamePersonQueueItem?): Boolean {
        if (item == null || opened(item) == null) return false
        if (chosen != null) chosen = null else { open = null; before = null }
        return true
    }

    /** Faces were taken out of the open side: [side] is that group now, [other] the one it is compared with. */
    fun moved(side: PersonPageTarget, other: PersonPageTarget) {
        val was = open ?: return
        before = about to was
        large.remove(was)
        chosen = null
        about = setOf(id(side), id(other))
        open = id(side)
    }

    /** Undo put those faces back. */
    fun movedBack() {
        val (pair, side) = before ?: return
        large.remove(open)
        chosen = null
        about = pair
        open = side
        before = null
    }

    companion object {
        /** More chosen faces than this do not fit in what Android saves; then only the choice is lost. */
        private const val MOST_SAVED = 2_000

        private fun id(target: PersonPageTarget) = when (target) {
            is PersonPageTarget.Named -> "n:" + target.person.value
            is PersonPageTarget.Unnamed -> "u:" + target.cluster.anchor.localHex
        }
        private fun sides(item: SamePersonQueueItem) = setOf(side(item, true), side(item, false))
        private fun side(item: SamePersonQueueItem, subject: Boolean) =
            if (subject) id(item.subject) else id(PersonPageTarget.Unnamed(item.other))

        val Saver = Saver<SamePersonSides, ArrayList<ArrayList<String>>>(
            save = { state ->
                arrayListOf(ArrayList(state.about), ArrayList(listOfNotNull(state.open)),
                    ArrayList(state.large.flatMap { listOf(it.key, it.value.localHex) }),
                    ArrayList(state.chosen?.takeIf { it.size <= MOST_SAVED }?.let { faces ->
                        listOf("") + faces.map { it.localHex } }.orEmpty()))
            },
            restore = { (about, open, large, chosen) ->
                SamePersonSides().also { state ->
                    state.about = about.toSet()
                    state.open = open.firstOrNull()
                    large.chunked(2).forEach { (side, face) -> state.large[side] = NativeFaceObservationId(face) }
                    state.chosen = if (chosen.isEmpty()) null
                        else chosen.drop(1).mapTo(LinkedHashSet(), ::NativeFaceObservationId)
                }
            })
    }
}

/** What the screen needs to open a side; without it the question only shows its few faces. */
internal class SamePersonOpening(
    val sides: SamePersonSides,
    /** Every face of the open side in the order they are shown; null until it is read. */
    val all: List<NativeFaceObservationId>?,
    val onRemove: (subject: Boolean, faces: Set<NativeFaceObservationId>) -> Unit
)

/** The last tile of a side's few faces: how many more there are. Opens them. */
@Composable
internal fun SamePersonMoreTile(more: Int, description: String, onOpen: () -> Unit, modifier: Modifier) =
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh,
            RoundedCornerShape(AtlasTokens.Radii.PhotoTile))
        .clickable(role = Role.Button, onClick = onOpen)
        .semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        val style = MaterialTheme.typography.titleSmall
        // In one line whatever the text size: the tile is a third of a face wide.
        BasicText(if (more < 1_000) "+$more" else "+${more / 1_000}k",
            Modifier.padding(horizontal = 4.dp).clearAndSetSemantics {},
            style = style.copy(color = MaterialTheme.colorScheme.onSurface), maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = style.fontSize))
    }

/**
 * One side of the question open: both sides' large faces stay next to each other, and all faces of
 * the open one are under them (beside them in a wide window). A tap draws a face large; choosing
 * takes strangers out of the group.
 */
@Composable
internal fun SamePersonOpenedQuestion(
    item: SamePersonQueueItem,
    subject: Boolean,
    opening: SamePersonOpening,
    wide: Boolean,
    enabled: Boolean,
    face: @Composable (NativeFaceObservationId) -> Unit
) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val width = maxWidth
    val height = maxHeight
    val gutter = AtlasTokens.Spacing.Gutter
    val sides = opening.sides
    val total = if (subject) item.subjectFaces else item.otherFaces
    val chosen = sides.chosen
    val heads: @Composable (Dp) -> Unit = { size ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gutter)) {
            for (first in listOf(true, false)) SideTab(
                title = if (first) item.subjectName ?: "Unnamed person" else "Unnamed group",
                face = sides.samples(item, first).firstOrNull(), size = size, open = first == subject,
                // The faces chosen on one side are not dropped by a look at the other.
                enabled = enabled && chosen == null, draw = face,
                onOpen = { if (first != subject) sides.open(item, first, null) },
                modifier = Modifier.weight(1f)
                    .testTag(if (first) "atlas-same-queue-tab-subject" else "atlas-same-queue-tab-other"))
        }
    }
    val line: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(when {
                chosen == null -> reviewFaceCount(total)
                chosen.isEmpty() -> "Tap the faces of someone else"
                chosen.size >= total -> "Leave at least one face"
                else -> "%,d chosen".format(Locale.US, chosen.size)
            }, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }
                .testTag("atlas-same-queue-faces-count"),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (chosen == null && total > 1) ReviewLink("Select", { sides.choose(emptySet()) },
                Modifier.widthIn(min = 48.dp).testTag("atlas-same-queue-faces-select"), enabled && opening.all != null)
        }
    }
    val grid: @Composable (Modifier, PaddingValues) -> Unit = { modifier, padding ->
        // Its own list per side, so each keeps its place.
        key(subject) {
            AllFaces(opening.all.orEmpty(), sides.samples(item, subject).firstOrNull(), chosen, enabled,
                onTap = { tapped ->
                    sides.show(item, subject, tapped)
                    if (chosen != null) sides.choose(if (tapped in chosen) chosen - tapped else chosen + tapped)
                },
                onHold = { held ->
                    if (total > 1) {
                        sides.show(item, subject, held)
                        sides.choose(chosen.orEmpty() + held)
                    }
                }, face, modifier, padding)
        }
    }
    if (wide) Row(Modifier.fillMaxSize().padding(start = gutter, end = gutter,
            top = if (height < 400.dp) 0.dp else 12.dp),
        horizontalArrangement = Arrangement.spacedBy(gutter)) {
        val half = (width - gutter * 3) * 0.45f
        Column(Modifier.width(half).fillMaxHeight()) {
            // What is left above a title and the count, in a window as low as a phone on its side.
            heads(minOf((half - gutter) / 2, (height - if (reviewStacked()) 140.dp else 100.dp).coerceIn(56.dp, 320.dp)))
            line()
        }
        grid(Modifier.weight(1f).fillMaxHeight(), PaddingValues(bottom = 12.dp))
    } else Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(start = gutter, end = gutter, top = 12.dp)) {
            heads(minOf((width - gutter * 3) / 2, if (reviewStacked()) 96.dp else 200.dp))
            line()
        }
        grid(Modifier.weight(1f).fillMaxWidth(), PaddingValues(start = gutter, end = gutter, bottom = 12.dp))
    }
}

/** A side's large face and who it is; the open one is underlined. */
@Composable
private fun SideTab(
    title: String,
    face: NativeFaceObservationId?,
    size: Dp,
    open: Boolean,
    enabled: Boolean,
    draw: @Composable (NativeFaceObservationId) -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.selectable(open, enabled = enabled, role = Role.Tab, onClick = onOpen)) {
        ReviewFaceTile(Modifier.size(size)) { if (face != null) key(face) { draw(face) } }
        Text(title, Modifier.padding(top = 8.dp, bottom = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleSmall,
            color = if (open) colors.onSurface else colors.onSurfaceVariant)
        Box(Modifier.width(size).height(2.dp).background(if (open) colors.primary else colors.background))
    }
}

/** Every face of a side. Only the pictures of the tiles in view are read. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AllFaces(
    faces: List<NativeFaceObservationId>,
    shown: NativeFaceObservationId?,
    chosen: Set<NativeFaceObservationId>?,
    enabled: Boolean,
    onTap: (NativeFaceObservationId) -> Unit,
    onHold: (NativeFaceObservationId) -> Unit,
    face: @Composable (NativeFaceObservationId) -> Unit,
    modifier: Modifier,
    padding: PaddingValues
) = LazyVerticalGrid(GridCells.Adaptive(72.dp), modifier.testTag("atlas-same-queue-faces"),
    contentPadding = padding, horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp)) {
    itemsIndexed(faces, key = { _, it -> it.localHex }) { index, one ->
        val picked = chosen?.contains(one)
        val edge = if (picked == null && one == shown) Modifier.border(2.dp,
            MaterialTheme.colorScheme.primary, RoundedCornerShape(AtlasTokens.Radii.PhotoTile)) else Modifier
        Box(Modifier.aspectRatio(1f)
            .combinedClickable(enabled, role = if (chosen == null) Role.RadioButton else Role.Checkbox,
                onClickLabel = if (chosen == null) "Show large" else "Choose",
                onLongClickLabel = "Choose faces", onLongClick = { onHold(one) }) { onTap(one) }
            .semantics {
                contentDescription = "Face ${index + 1} of ${faces.size}"
                selected = picked ?: (one == shown)
            }.testTag("atlas-same-queue-face-$index")) {
            // The tile says which face it is; the picture inside has nothing to add.
            ReviewFaceTile(Modifier.fillMaxSize().clearAndSetSemantics {}, chosen = picked) { face(one) }
            Box(Modifier.matchParentSize().then(edge))
        }
    }
}
