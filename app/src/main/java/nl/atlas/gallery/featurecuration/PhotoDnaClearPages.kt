package nl.atlas.gallery.featurecuration

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasLoadingArc
import nl.atlas.gallery.featuredesign.AtlasQuietAction
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuredesign.AtlasToolPage
import nl.atlas.gallery.featuredesign.AtlasToolRule
import nl.atlas.gallery.featuredesign.LocalAtlasBottomChrome
import nl.atlas.gallery.featuredesign.atlasRuleColor
import nl.atlas.gallery.featuredesign.atlasShortWindow
import nl.atlas.gallery.featuredesign.atlasToolNameStyle

/** How a clear of all duplicates ended. The words are in [PhotoDnaClearCopy]. */
internal sealed interface PhotoDnaClearEnd {
    data object Complete : PhotoDnaClearEnd
    /** Android's question [number] was answered with no; [refusal] when Android itself refused. */
    data class No(val number: Int, val refusal: String?) : PhotoDnaClearEnd
    data class Stopped(val asking: Boolean) : PhotoDnaClearEnd
    data class Check(val cause: PhotoDnaBulkPlan.StopCause, val uri: String?) : PhotoDnaClearEnd
    /** Android was allowed to, and some files are still in Pictures. */
    data object LeftInPictures : PhotoDnaClearEnd
    /** Everything Android was asked about moved, though its answer was not yes. */
    data object Mismatch : PhotoDnaClearEnd
    data object Uncertain : PhotoDnaClearEnd
    data class Failed(val reason: String) : PhotoDnaClearEnd
}

/** The pages after Exact copies, one at a time. [photos] are kept copies: the same photo, and still in Pictures. */
internal sealed interface PhotoDnaClearStep {
    data object Review : PhotoDnaClearStep
    data class Checking(val total: Int, val moved: Int, val photos: List<CurationAsset>, val next: Int,
        /** So many files are read again. */
        val of: Int,
        /** Android asks about each round; false where it lets Atlas manage photos. */
        val asks: Boolean) : PhotoDnaClearStep
    data class Outcome(val total: Int, val moved: Int, val uncertain: Int, val end: PhotoDnaClearEnd,
        /** The file that did not match. */
        val file: CurationAsset?, val allInPictures: Boolean, val photos: List<CurationAsset>,
        val uncertainPhotos: List<CurationAsset>, val leftPhotos: List<CurationAsset>) : PhotoDnaClearStep {
        val left: Int get() = total - moved - uncertain
    }
}

/** What is chosen on the review. It starts with every copy that may go. */
@Stable
internal class PhotoDnaClearChoice {
    val keepers = mutableStateMapOf<String, String>()
    var leftOut: Set<String> by mutableStateOf(emptySet())
        private set
    var opened: Set<String> by mutableStateOf(emptySet())
        private set
    var listState = LazyListState()
        private set

    fun start(plan: CurationReviewPlan, chosen: Map<String, String>) {
        clear()
        keepers.putAll(chosen)
        listState = LazyListState()
        follow(plan)
    }

    /** What was chosen stays chosen in a newer library, as far as the files are still there. */
    fun follow(plan: CurationReviewPlan) {
        val members = plan.exactGroups.associate { group -> group.key to group.members.mapTo(HashSet()) { it.uri } }
        keepers.entries.toList().forEach { (group, uri) -> if (members[group]?.contains(uri) != true) keepers.remove(group) }
        leftOut = leftOut.filterTo(HashSet()) { uri -> members.values.any { uri in it } }
    }

    fun clear() {
        keepers.clear()
        leftOut = emptySet()
        opened = emptySet()
    }

    fun toggle(group: String) { opened = if (group in opened) opened - group else opened + group }
    fun select(uri: String, goes: Boolean) { leftOut = if (goes) leftOut - uri else leftOut + uri }
    fun keep(group: String, uri: String) {
        keepers[group] = uri
        leftOut = leftOut - uri
    }
}

/** One group of the review: which copy stays in front, which go, and how many stay beside it. */
internal class PhotoDnaClearRow(
    val group: CurationExactGroup, val keeper: CurationAsset, val going: Set<String>,
    val protectedCopies: Int, val leftOut: Int)

/** What the review says; every number comes from the plan that Move to Trash would freeze. */
internal class PhotoDnaClearList(
    val rows: List<PhotoDnaClearRow>, val files: Int, val bytes: Long,
    /** Groups in which every copy is the kept one or protected. They are counted, not listed. */
    val untouched: Int) {
    val protectedCopies: Int get() = rows.sumOf { it.protectedCopies }
}

internal fun photoDnaClearList(
    plan: CurationReviewPlan, keepers: Map<String, String>, leftOut: Set<String>
): PhotoDnaClearList {
    val frozen = PhotoDnaBulkPlan.freeze(plan, keepers, leftOut)
    val going = frozen.groups.associate { it.digest to it.eligibleUris.toSet() }
    val rows = plan.exactGroups.mapNotNull { group ->
        val keeper = keepers[group.key] ?: group.suggestedKeeperUri
        val others = group.members.filter { it.uri != keeper }
        val stays = others.count { it.protected }
        // Its own keeper too: a group does not leave the page because another copy of it was tapped.
        if (stays == others.size && group.members.all { it.protected || it.uri == group.suggestedKeeperUri })
            return@mapNotNull null
        val goes = going[group.key].orEmpty()
        PhotoDnaClearRow(group, group.members.first { it.uri == keeper }, goes, stays, others.size - stays - goes.size)
    }
    return PhotoDnaClearList(rows, frozen.totalCount, frozen.totalBytes, plan.exactGroups.size - rows.size)
}

/** Every group once. Nothing moves before Move to Trash, and nothing can be chosen after it. */
@Composable
internal fun PhotoDnaClearReview(
    plan: CurationReviewPlan,
    choice: PhotoDnaClearChoice,
    /** More files wait for another look. */
    soFar: Boolean,
    /** The app still shows the library that is reviewed here. */
    current: Boolean,
    asks: Boolean,
    photo: @Composable (CurationAsset, Modifier) -> Unit,
    /** The photo of an open group; a tap opens it. */
    tile: @Composable (CurationAsset, Modifier) -> Unit,
    onCancel: () -> Unit,
    onMove: () -> Unit
) {
    val keepers = choice.keepers.toMap()
    val leftOut = choice.leftOut
    val list = remember(plan, keepers, leftOut) { photoDnaClearList(plan, keepers, leftOut) }
    PhotoDnaClearPage(PhotoDnaClearCopy.ACTION, onCancel, choice.listState, bar = { side ->
        PhotoDnaClearBar(PhotoDnaClearCopy.total(list.files, list.bytes), side) {
            Plain(PhotoDnaClearCopy.CANCEL, "photo-dna-clear-cancel", onCancel)
            Primary(PhotoDnaClearCopy.MOVE, "photo-dna-clear-move", onMove, enabled = current && list.files > 0, side)
        }
    }) {
        item(key = "notes") {
            Column(Modifier.padding(bottom = 14.dp).testTag("photo-dna-clear-notes")) {
                PhotoDnaClearCopy.notes(list.protectedCopies, soFar, if (asks) list.files else 0).forEach { Body(it) }
            }
            AtlasToolRule()
        }
        items(list.rows, key = { it.group.key }) { row ->
            val open = row.group.key in choice.opened
            Column {
                GroupRow(row, open, photo) { choice.toggle(row.group.key) }
                if (open) Box(Modifier.padding(bottom = 12.dp).testTag("photo-dna-clear-open")) {
                    PhotoDnaTiles(row.group.members) { copy, width ->
                        PhotoDnaTile(copy, width, kept = copy.uri == row.keeper.uri, selected = copy.uri in row.going,
                            onSelect = { choice.select(copy.uri, it) },
                            onKeep = { choice.keep(row.group.key, copy.uri) }, thumbnail = tile, marked = true)
                    }
                }
                AtlasToolRule()
            }
        }
        if (list.untouched > 0) item(key = "untouched") {
            Body(PhotoDnaClearCopy.untouched(list.untouched), Modifier.padding(top = 14.dp).testTag("photo-dna-clear-untouched"))
        }
    }
}

/** The photo that stays in front, slivers of its copies behind it, and what happens to them. */
@Composable
private fun GroupRow(
    row: PhotoDnaClearRow, open: Boolean, photo: @Composable (CurationAsset, Modifier) -> Unit, onToggle: () -> Unit
) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onToggle)
        .semantics {
            contentDescription = PhotoDnaClearCopy.spokenGroup(row)
            stateDescription = if (open) "Expanded" else "Collapsed"
        }.testTag("photo-dna-clear-group").heightIn(min = 100.dp)
        .padding(horizontal = AtlasSpace.Gutter, vertical = 14.dp),
    horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically
) {
    Row(Modifier.clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Box(Modifier.size(FRONT, FRONT_HEIGHT)) {
            photo(row.keeper, Modifier.fillMaxSize())
            PhotoDnaMark(kept = true, Modifier.align(Alignment.BottomStart).padding(6.dp), 22.dp)
        }
        repeat(minOf(row.group.members.size - 1, 2)) {
            Box(Modifier.size(9.dp, FRONT_HEIGHT).clip(RoundedCornerShape(3.dp)).clipToBounds()) {
                photo(row.keeper, Modifier.wrapContentWidth(Alignment.Start, unbounded = true).size(FRONT, FRONT_HEIGHT))
            }
        }
    }
    Column(Modifier.weight(1f).clearAndSetSemantics {}) {
        Text(PhotoDnaClearCopy.groupTitle(row.going.size), style = atlasToolNameStyle())
        PhotoDnaClearCopy.groupLines(row).forEach {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Icon(if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, contentDescription = null,
        Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

private val FRONT = 96.dp
private val FRONT_HEIGHT = 72.dp

/** A copy that stays: a bookmark on the kept one, a shield on a protected one. */
@Composable
internal fun PhotoDnaMark(kept: Boolean, modifier: Modifier = Modifier, size: Dp = 24.dp) =
    Box(modifier.size(size).background(Color.Black.copy(alpha = .7f), CircleShape), contentAlignment = Alignment.Center) {
        Icon(if (kept) Icons.Filled.Bookmark else Icons.Outlined.Shield, contentDescription = null,
            Modifier.size(size * .62f), tint = Color.White)
    }

/** The files are read again, before Android's first question and before each next one. */
@Composable
internal fun PhotoDnaClearChecking(
    step: PhotoDnaClearStep.Checking, checked: Int,
    photo: @Composable (CurationAsset, Modifier) -> Unit, onStop: () -> Unit
) {
    val first = step.moved == 0
    PhotoDnaClearPage(if (first) PhotoDnaClearCopy.ACTION else PhotoDnaClearCopy.moved(step.moved, step.total),
        onStop, rememberLazyListState(), bar = { side ->
            PhotoDnaClearBar(null, side) {
                Plain(if (first) PhotoDnaClearCopy.CANCEL else PhotoDnaClearCopy.STOP, "photo-dna-clear-stop", onStop,
                    Modifier.then(if (side) Modifier else Modifier.weight(1f)))
            }
        }) {
        item(key = "checking") {
            Contact(step.photos, photo)
            val words = if (first) PhotoDnaClearCopy.checking(checked, step.of)
                else PhotoDnaClearCopy.checkingMore(step.next, step.next == step.total - step.moved, step.asks)
            Row(Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = AtlasSpace.MinimumTarget)
                .padding(horizontal = AtlasSpace.Gutter).testTag("photo-dna-clear-checking"),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                AtlasLoadingArc(if (step.of == 0) null else checked.toFloat() / step.of, size = 48.dp,
                    tag = "photo-dna-clear-arc", track = atlasRuleColor())
                // Read when it starts, not for every file.
                Text(words, Modifier.semantics {
                    liveRegion = LiveRegionMode.Polite
                    contentDescription = if (first) PhotoDnaClearCopy.CHECKING else words
                }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (first) Body(PhotoDnaClearCopy.NOTHING_YET, Modifier.padding(top = 14.dp))
        }
    }
}

/** What is true now, what did not move, and why. */
@Composable
internal fun PhotoDnaClearOutcomePage(
    step: PhotoDnaClearStep.Outcome, photo: @Composable (CurationAsset, Modifier) -> Unit,
    onDone: () -> Unit, onOpenTrash: () -> Unit
) {
    val nothing = step.moved == 0 && step.uncertain == 0
    val why = PhotoDnaClearCopy.why(step)
    PhotoDnaClearPage(if (nothing) PhotoDnaClearCopy.NOTHING_MOVED else PhotoDnaClearCopy.moved(step.moved, step.total),
        onDone, rememberLazyListState(), bar = { side ->
            PhotoDnaClearBar(null, side) {
                if (step.uncertain > 0) Plain(PhotoDnaClearCopy.OPEN_TRASH, "photo-dna-clear-open-trash", onOpenTrash)
                Primary(PhotoDnaClearCopy.DONE, "photo-dna-clear-done", onDone, enabled = true, side)
            }
        }) {
        item(key = "moved") {
            if (step.moved > 0 || nothing && step.file == null) Contact(step.photos, photo)
            if (nothing) {
                step.file?.let { FileShown(it, step, photo) }
                Body(why, Modifier.padding(top = 14.dp).testTag("photo-dna-clear-why"))
            } else if (step.end == PhotoDnaClearEnd.Complete)
                Body(PhotoDnaClearCopy.COMPLETE, Modifier.padding(top = 14.dp).testTag("photo-dna-clear-why"))
        }
        if (step.uncertain > 0) rest("uncertain", PhotoDnaClearCopy.uncertain(step.uncertain), PhotoDnaClearCopy.UNCERTAIN_WHY) {
            Contact(step.uncertainPhotos, photo)
        }
        if (!nothing && step.left > 0) rest("left", PhotoDnaClearCopy.left(step.left), why) {
            if (step.file != null) FileShown(step.file, step, photo) else Contact(step.leftPhotos, photo)
        }
    }
}

private fun LazyListScope.rest(key: String, title: String, why: String, photos: @Composable () -> Unit) = item(key = key) {
    Column(Modifier.padding(top = 20.dp).testTag("photo-dna-clear-$key")) {
        AtlasToolRule()
        Text(title, Modifier.padding(horizontal = AtlasSpace.Gutter).padding(top = 16.dp).semantics { heading() },
            style = atlasToolNameStyle())
        Body(why, Modifier.padding(top = 2.dp, bottom = 10.dp))
        photos()
    }
}

/** The file that did not match, unless there is nothing left to show of it. */
@Composable
private fun FileShown(
    file: CurationAsset, step: PhotoDnaClearStep.Outcome, photo: @Composable (CurationAsset, Modifier) -> Unit
) {
    val cause = (step.end as? PhotoDnaClearEnd.Check)?.cause
    if (cause in GONE) Contact(if (step.moved > 0) step.leftPhotos else step.photos, photo)
    else Box(Modifier.padding(horizontal = AtlasSpace.Gutter).padding(top = 4.dp)
        .widthIn(max = if (short()) 200.dp else 232.dp).fillMaxWidth().height(contactHeight())
        .testTag("photo-dna-clear-file").clearAndSetSemantics {}) { photo(file, Modifier.fillMaxSize()) }
}

private val GONE = setOf(PhotoDnaBulkPlan.StopCause.KEEPER_MISSING, PhotoDnaBulkPlan.StopCause.MEMBER_MISSING,
    PhotoDnaBulkPlan.StopCause.UNREADABLE)

/** Up to three of the photos, side by side. Decoration: the words say how many. */
@Composable
private fun Contact(photos: List<CurationAsset>, photo: @Composable (CurationAsset, Modifier) -> Unit) {
    if (photos.isEmpty()) return
    Row(Modifier.padding(horizontal = AtlasSpace.Gutter).padding(top = 4.dp)
        .widthIn(max = if (short()) 520.dp else Dp.Infinity).fillMaxWidth().height(contactHeight())
        .clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        photos.forEachIndexed { index, it -> photo(it, Modifier.weight(if (index == 0) 1.5f else 1f).fillMaxHeight()) }
    }
}

@Composable
private fun short() = atlasShortWindow(LocalConfiguration.current.screenHeightDp)

@Composable
private fun contactHeight(): Dp = if (short()) 104.dp else 156.dp

@Composable
private fun Body(text: String, modifier: Modifier = Modifier) = Text(text,
    Modifier.padding(horizontal = AtlasSpace.Gutter).then(modifier),
    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** One page to the end: the list, and a bar that never leaves. [bar] is told when it stands on one line. */
@Composable
private fun PhotoDnaClearPage(
    title: String, onBack: () -> Unit, listState: LazyListState, bar: @Composable (Boolean) -> Unit,
    content: LazyListScope.() -> Unit
) = Column(Modifier.fillMaxSize().semantics { paneTitle = title }.testTag("photo-dna-clear")) {
    Box(Modifier.weight(1f)) {
        // The bar stands under the list, so the list has nothing to keep clear of.
        CompositionLocalProvider(LocalAtlasBottomChrome provides 0.dp) {
            AtlasToolPage(title, onBack, listState, "photo-dna-clear-list", headline = AtlasHeadline.Sub,
                backTag = "atlas-photo-dna-clear-back", content = content)
        }
    }
    bar(short())
}

@Composable
private fun PhotoDnaClearBar(total: String?, side: Boolean, buttons: @Composable RowScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).testTag("photo-dna-clear-bar")) {
        HorizontalDivider(thickness = 1.dp, color = atlasRuleColor())
        val said: @Composable (Modifier) -> Unit = { modifier ->
            if (total != null) Text(total, modifier.semantics { liveRegion = LiveRegionMode.Polite }
                .testTag("photo-dna-clear-total"), style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onBackground)
        }
        val around = Modifier.fillMaxWidth().navigationBarsPadding()
            .padding(horizontal = AtlasSpace.Gutter, vertical = 10.dp)
        if (side) Row(around, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically) {
            said(Modifier.weight(1f).padding(end = 12.dp))
            buttons()
        } else Column(around) {
            said(Modifier.padding(top = 2.dp, bottom = 10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically, content = buttons)
        }
    }

@Composable
private fun RowScope.Primary(label: String, tag: String, onClick: () -> Unit, enabled: Boolean, side: Boolean) =
    AtlasQuietAction(label, onClick, if (side) Modifier.widthIn(min = 220.dp) else Modifier.weight(1f), enabled, tag)

@Composable
private fun Plain(label: String, tag: String, onClick: () -> Unit, modifier: Modifier = Modifier) = TextButton(onClick,
    modifier.heightIn(min = AtlasSpace.MinimumTarget).testTag(tag), shape = RoundedCornerShape(AtlasTokens.Radii.Slab),
    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onBackground)) {
    Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
}
