package nl.atlas.gallery.featurepeople.splitpreview

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.Locale
import nl.atlas.gallery.featuredesign.AtlasEmptyState
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasLoadingArc
import nl.atlas.gallery.featuredesign.AtlasMotion
import nl.atlas.gallery.featuredesign.AtlasSelectionSphere
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuredesign.atlasRuleColor
import nl.atlas.gallery.featuredesign.atlasShortWindow
import nl.atlas.gallery.featureorganization.SelectionCheckCircle

/** Host-scoped opaque handles only; never expose private media keys in semantics. */
enum class SplitPreviewStatus { READY, LOADING, ERROR }

data class SplitPreviewFace(val handle: String, val sampleHandle: String? = null)
data class SplitPreviewGroup(val id: String, val label: String, val faces: List<SplitPreviewFace>)
data class SplitPreviewUiModel(
    val groups: List<SplitPreviewGroup>,
    val unsure: List<SplitPreviewFace>,
    val totalCount: Int = groups.sumOf { it.faces.size } + unsure.size,
    val status: SplitPreviewStatus = SplitPreviewStatus.READY,
    /** Set only when the producer documents meaningful proposal order. */
    val proposalOrderMeaningful: Boolean = false
) {
    init {
        require(groups.map { it.id }.distinct().size == groups.size) { "Duplicate group" }
        require(groups.all { it.id.isNotBlank() && it.label.isNotBlank() && it.faces.isNotEmpty() })
        val faces = groups.flatMap { it.faces } + unsure
        require(faces.all { it.handle.isNotBlank() })
        require(faces.map { it.handle }.distinct().size == faces.size) { "Duplicate face" }
        require(totalCount == faces.size) { "Count must cover every preview face" }
    }
}

/** Stateless review surface. The host owns selection, moves, navigation and commit. */
@Composable
fun SplitPreviewScreen(
    model: SplitPreviewUiModel,
    onAccept: () -> Unit,
    onAdjust: () -> Unit,
    onCancel: () -> Unit,
    onManualSplit: () -> Unit,
    onSelectFace: (String) -> Unit,
    onMoveFace: (String, String?) -> Unit,
    modifier: Modifier = Modifier,
    selectedFaceHandle: String? = null,
    onRetry: () -> Unit = {},
    facePreview: @Composable (String?) -> Unit = { SyntheticSplitFacePreview() }
) {
    val displayGroups = if (model.proposalOrderMeaningful) model.groups else
        model.groups.sortedWith(compareByDescending<SplitPreviewGroup> { it.faces.size }.thenBy { it.id })
    val selectedFace = (model.groups.flatMap { it.faces } + model.unsure)
        .firstOrNull { it.handle == selectedFaceHandle }
    val ready = model.status == SplitPreviewStatus.READY
    // Unsure faces need their page also when no group is suggested.
    val hasFaces = ready && model.totalCount > 0
    val result = when {
        !hasFaces -> null
        model.groups.size <= 1 -> "No clear split"
        // One line in the shared header; each group states its own count below.
        reviewStacked() -> "${model.groups.size} suggested people"
        else -> "${model.groups.size} suggested people, ${reviewFaceCount(model.totalCount)}"
    }
    val foldedResult = reviewFoldedLine(result)
    // Heads the first section, whichever that is.
    val resultLine: @Composable (Boolean) -> Unit = { first ->
        if (first && foldedResult != null) ReviewFoldedLine(foldedResult,
            Modifier.padding(bottom = 8.dp).testTag("split-preview-result"))
    }
    Scaffold(
        modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .reviewSideBarPadding(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            AtlasGalleryHeader(
                title = "Split this group",
                modifier = Modifier.background(MaterialTheme.colorScheme.background).statusBarsPadding(),
                subtitle = result,
                // A task you can leave: a cross, like Same person? (ONE_ATLAS).
                onBack = onCancel, backDescription = "Close", backIcon = Icons.Filled.Close,
                backTag = "split-preview-close", headline = AtlasHeadline.Sub
            )
        },
        bottomBar = {
            val cancel = ReviewAction("Cancel", "split-preview-cancel", onClick = onCancel)
            ReviewRail(when {
                !ready || model.groups.isEmpty() -> listOf(cancel)
                model.groups.size == 1 -> listOf(cancel,
                    ReviewAction("Split manually", "split-preview-manual", ReviewButtonKind.Filled,
                        onClick = onManualSplit))
                else -> listOf(cancel,
                    ReviewAction("Adjust", "split-preview-adjust", onClick = onAdjust),
                    ReviewAction("Accept", "split-preview-accept", ReviewButtonKind.Filled, onClick = onAccept))
            })
        }
    ) { scaffoldPadding ->
        if (!hasFaces) {
            Column(
                Modifier.fillMaxSize().padding(scaffoldPadding).testTag("split-preview-screen"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)
            ) {
                when (model.status) {
                    SplitPreviewStatus.LOADING -> Column(
                        Modifier.semantics(mergeDescendants = true) {},
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        AtlasLoadingArc(null, tag = "split-preview-loading")
                        Text("Finding groups", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    SplitPreviewStatus.ERROR -> {
                        AtlasEmptyState("Couldn't load suggested groups.", compact = true, bottomInset = 0.dp)
                        ReviewButton("Try again", onRetry, Modifier.testTag("split-preview-retry"),
                            ReviewButtonKind.Filled)
                    }
                    SplitPreviewStatus.READY ->
                        AtlasEmptyState("No faces to split.", compact = true, bottomInset = 0.dp)
                }
            }
        } else LazyColumn(
            modifier = Modifier.fillMaxSize().testTag("split-preview-screen"),
            contentPadding = PaddingValues(
                start = AtlasTokens.Spacing.Gutter,
                top = scaffoldPadding.calculateTopPadding() + 8.dp,
                end = AtlasTokens.Spacing.Gutter,
                bottom = scaffoldPadding.calculateBottomPadding() + 16.dp
            ),
            verticalArrangement = Arrangement.spacedBy(AtlasTokens.Spacing.Section)
        ) {
            itemsIndexed(displayGroups) { groupIndex, group ->
                resultLine(groupIndex == 0)
                SplitSection(
                    tag = "split-preview-group-${groupIndex + 1}",
                    title = group.label, count = reviewFaceCount(group.faces.size),
                    faces = group.faces, selectedFace = selectedFace,
                    faceLabel = { "Face $it in ${group.label}" },
                    faceTag = { "split-preview-face-${groupIndex + 1}-$it" },
                    seeAll = "See all ${group.faces.size} faces",
                    moveLabel = "Move selected face here",
                    moveTag = "split-preview-move-to-${groupIndex + 1}",
                    onSelectFace = onSelectFace,
                    onMove = { onMoveFace(it, group.id) },
                    onAdjust = onAdjust, facePreview = facePreview
                )
            }
            if (model.unsure.isNotEmpty()) item {
                resultLine(displayGroups.isEmpty())
                SplitSection(
                    tag = "split-preview-unsure",
                    title = "Unsure",
                    count = "${reviewFaceCount(model.unsure.size)} not assigned to a suggested person",
                    faces = model.unsure, selectedFace = selectedFace,
                    faceLabel = { "Unsure face $it" },
                    faceTag = { "split-preview-unsure-face-$it" },
                    seeAll = "See all ${model.unsure.size} unsure faces",
                    moveLabel = "Move selected face to Unsure",
                    moveTag = "split-preview-move-to-unsure",
                    onSelectFace = onSelectFace,
                    onMove = { onMoveFace(it, null) },
                    onAdjust = onAdjust, facePreview = facePreview
                )
            }
        }
    }
}

/** One suggested person, or Unsure: who, how many, and up to three large faces to choose from. */
@Composable
private fun SplitSection(
    tag: String,
    title: String,
    count: String,
    faces: List<SplitPreviewFace>,
    selectedFace: SplitPreviewFace?,
    faceLabel: (Int) -> String,
    faceTag: (Int) -> String,
    seeAll: String,
    moveLabel: String,
    moveTag: String,
    onSelectFace: (String) -> Unit,
    onMove: (String) -> Unit,
    onAdjust: () -> Unit,
    facePreview: @Composable (String?) -> Unit
) {
    Column(Modifier.fillMaxWidth().testTag(tag)) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        Text(count, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.padding(top = 10.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(SPLIT_FACES_SHOWN) { index ->
                val face = faces.getOrNull(index)
                if (face == null) Spacer(Modifier.weight(1f)) else {
                    val chosen = selectedFace?.handle == face.handle
                    ReviewFaceTile(
                        Modifier.weight(1f, fill = false).widthIn(max = 132.dp).fillMaxWidth()
                            .aspectRatio(1f)
                            .selectable(chosen, role = Role.RadioButton) { onSelectFace(face.handle) }
                            .semantics { contentDescription = "Select ${faceLabel(index + 1)}" }
                            .testTag(faceTag(index + 1)),
                        chosen = chosen
                    ) { facePreview(face.sampleHandle) }
                }
            }
        }
        if (faces.size > SPLIT_FACES_SHOWN) ReviewLink(seeAll, onAdjust)
        if (selectedFace != null) ReviewButton(moveLabel, { onMove(selectedFace.handle) },
            Modifier.padding(top = 8.dp).testTag(moveTag))
    }
}

private const val SPLIT_FACES_SHOWN = 3

/** Test-safe illustrated exemplar; production hosts inject cropped previews. */
@Composable
fun SyntheticSplitFacePreview(modifier: Modifier = Modifier) {
    val ink = MaterialTheme.colorScheme.onSecondaryContainer
    Canvas(modifier.fillMaxSize().background(MaterialTheme.colorScheme.secondaryContainer)
        .testTag("split-preview-synthetic-face")) {
        drawCircle(ink, radius = size.minDimension * .17f, center = Offset(size.width / 2, size.height * .38f))
        drawCircle(ink, radius = size.width * .3f, center = Offset(size.width / 2, size.height * .98f))
    }
}

// ---- Pieces the three identity review pages share --------------------------
// Same person? and New faces use these too, so the pages read as one. They are
// local until the shared task page has a face tile and a decision rail.

/** Buttons and words stack from this text size on, where a row of them no longer fits. */
internal const val REVIEW_STACK_FONT_SCALE = 1.5f

@Composable
internal fun reviewStacked(): Boolean = LocalDensity.current.fontScale >= REVIEW_STACK_FONT_SCALE

internal fun reviewFaceCount(n: Int): String =
    if (n == 1) "1 face" else "%,d faces".format(Locale.US, n)

/** What a new question ignores: the second tap of a double tap meant for the last one. */
internal const val REVIEW_SETTLE_MS = 400L

/** Keeps a page clear of a navigation bar at its side; the rail keeps clear of one below it. */
@Composable
internal fun Modifier.reviewSideBarPadding(): Modifier =
    windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal))

/** The header's count line where a short window (landscape phone) folds it away, else null. */
@Composable
internal fun reviewFoldedLine(line: String?): String? =
    line.takeIf { atlasShortWindow(LocalConfiguration.current.screenHeightDp) }

/** That same line, small above the page's own content. */
@Composable
internal fun ReviewFoldedLine(line: String, modifier: Modifier = Modifier) = Text(line, modifier,
    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/**
 * The two sides a confirm dialog joins: a face and its name each. A short
 * window has no height to spare, so there the faces stay small, with the names
 * beside them where the window is wide. The dialog scrolls what still does not fit.
 */
@Composable
internal fun ReviewFacePair(
    names: List<String>,
    faceTag: String,
    face: @Composable (Int) -> Unit
) {
    val window = LocalConfiguration.current
    val short = atlasShortWindow(window.screenHeightDp)
    val beside = short && window.screenWidthDp >= REVIEW_WIDE_DP
    val name: @Composable (String) -> Unit = {
        Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        names.forEachIndexed { index, words ->
            val tag = Modifier.testTag("$faceTag-$index")
            if (beside) Row(Modifier.weight(1f), Arrangement.spacedBy(12.dp),
                Alignment.CenterVertically) {
                ReviewFaceTile(tag.size(SHORT_PAIR_FACE)) { face(index) }
                name(words)
            } else Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
                ReviewFaceTile((if (short) tag.widthIn(max = SHORT_PAIR_FACE) else tag)
                    .fillMaxWidth().aspectRatio(1f)) { face(index) }
                name(words)
            }
        }
    }
}

private val SHORT_PAIR_FACE = 112.dp

/**
 * One face, as large as its slot: a square-cornered photo tile (4 dp), never a
 * circle or a card. [chosen] null shows no mark; true or false makes it a
 * choice, held sphere and lapis edge when taken.
 *
 * The host's preview decides its own size (New faces gets a 56 dp crop with
 * 12 dp corners), so the tile measures it to its own bounds plus a small
 * bleed that hides those corners. A bare icon stays an icon, centred.
 */
@Composable
internal fun ReviewFaceTile(
    modifier: Modifier = Modifier,
    chosen: Boolean? = null,
    preview: @Composable () -> Unit
) {
    val context = LocalContext.current
    val still = remember(context) { AtlasMotion.animationsDisabled(context) }
    val shape = RoundedCornerShape(AtlasTokens.Radii.PhotoTile)
    Box(modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Layout(preview, Modifier.matchParentSize()) { measurables, constraints ->
            val width = constraints.maxWidth
            val height = constraints.maxHeight
            val bleed = 3.dp.roundToPx()
            val placeables = measurables.map {
                if (it.maxIntrinsicWidth(height) <= 32.dp.roundToPx())
                    it.measure(Constraints(maxWidth = width, maxHeight = height))
                else it.measure(Constraints.fixed(width + 2 * bleed, height + 2 * bleed))
            }
            layout(width, height) {
                placeables.forEach { it.place((width - it.width) / 2, (height - it.height) / 2) }
            }
        }
        if (chosen != null) {
            SelectionCheckCircle(false, Modifier.padding(6.dp))
            AnimatedVisibility(chosen, Modifier.matchParentSize(),
                enter = fadeIn(AtlasMotion.orCut(AtlasMotion.rigid(), still)),
                exit = fadeOut(AtlasMotion.orCut(AtlasMotion.rigid(), still))) {
                Box(Modifier.fillMaxSize()
                    .border(2.dp, MaterialTheme.colorScheme.primaryContainer, shape)) {
                    AtlasSelectionSphere(Modifier.padding(6.dp))
                }
            }
        }
    }
}

/** The same mark beside words: an empty ring, or the held sphere once taken. */
@Composable
internal fun ReviewChoiceMark(chosen: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val still = remember(context) { AtlasMotion.animationsDisabled(context) }
    Box(modifier) {
        SelectionCheckCircle(false, onPage = true)
        AnimatedVisibility(chosen,
            enter = fadeIn(AtlasMotion.orCut(AtlasMotion.rigid(), still)),
            exit = fadeOut(AtlasMotion.orCut(AtlasMotion.rigid(), still))) { AtlasSelectionSphere() }
    }
}

internal enum class ReviewButtonKind { Filled, Outlined, Text }

/** Lapis pill for the one main action, a ruled pill for the others, plain words for the quiet one. */
@Composable
internal fun ReviewButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ReviewButtonKind = ReviewButtonKind.Outlined,
    enabled: Boolean = true,
    height: Dp = AtlasTokens.Spacing.MinimumTarget
) {
    val colors = MaterialTheme.colorScheme
    val sized = modifier.heightIn(min = height)
    // A rail pill shares its row with others, so its words get the room at large text.
    val rail = height > AtlasTokens.Spacing.MinimumTarget
    val inset = if (rail) PaddingValues(horizontal = 12.dp, vertical = 8.dp) else ButtonDefaults.ContentPadding
    val words: @Composable RowScope.() -> Unit = {
        Text(label, textAlign = TextAlign.Center,
            style = if (rail) MaterialTheme.typography.titleSmall else MaterialTheme.typography.labelLarge)
    }
    when (kind) {
        ReviewButtonKind.Filled -> Button(onClick, sized, enabled, shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = colors.primaryContainer,
                contentColor = colors.onPrimaryContainer), contentPadding = inset, content = words)
        ReviewButtonKind.Outlined -> OutlinedButton(onClick, sized, enabled, shape = CircleShape,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.onSurface),
            border = BorderStroke(1.5.dp, colors.outlineVariant), contentPadding = inset, content = words)
        ReviewButtonKind.Text -> TextButton(onClick, sized, enabled, shape = CircleShape,
            contentPadding = inset, content = words)
    }
}

/** A text action on the gutter: its words line up with the text and faces above it. */
@Composable
internal fun ReviewLink(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) = TextButton(onClick, modifier.heightIn(min = AtlasTokens.Spacing.MinimumTarget), enabled,
    shape = RoundedCornerShape(AtlasTokens.Radii.PhotoTile),
    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 8.dp)) {
    Text(label)
}

internal class ReviewAction(
    val label: String,
    val tag: String,
    val kind: ReviewButtonKind = ReviewButtonKind.Outlined,
    val enabled: Boolean = true,
    val onClick: () -> Unit
)

/**
 * The decision rail under a review page: one rule, the page's own paper, 56 dp
 * pills on the gutter, the main action last. [lead] is a decision that only
 * applies now (it comes and goes in 200 ms) and takes a row of its own, or the
 * end of the row in a wide window. At large text the row of its own goes to
 * that decision, or else to the main action, and the others share the next.
 */
@Composable
internal fun ReviewRail(
    actions: List<ReviewAction>,
    modifier: Modifier = Modifier,
    lead: ReviewAction? = null,
    wide: Boolean = LocalConfiguration.current.screenWidthDp >= REVIEW_WIDE_DP
) {
    val context = LocalContext.current
    val still = remember(context) { AtlasMotion.animationsDisabled(context) }
    val stacked = reviewStacked() && !wide && actions.size > 1 && lead == null
    var shownLead by remember { mutableStateOf(lead) }
    if (lead != null) shownLead = lead
    val height = if (atlasShortWindow(LocalConfiguration.current.screenHeightDp))
        AtlasTokens.Spacing.MinimumTarget else 56.dp
    val pill: @Composable (ReviewAction, Modifier) -> Unit = { action, slot ->
        ReviewButton(action.label, action.onClick, slot.testTag(action.tag), action.kind,
            action.enabled, height)
    }
    Column(modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)
        .navigationBarsPadding().imePadding()) {
        HorizontalDivider(color = atlasRuleColor())
        Column(Modifier.fillMaxWidth()
            .padding(horizontal = AtlasTokens.Spacing.Gutter, vertical = 12.dp)) {
            if (!wide) AnimatedVisibility(lead != null,
                enter = fadeIn(AtlasMotion.orCut(AtlasMotion.rigid(), still)) +
                    expandVertically(AtlasMotion.orCut(AtlasMotion.rigid(), still)),
                exit = fadeOut(AtlasMotion.orCut(AtlasMotion.rigid(), still)) +
                    shrinkVertically(AtlasMotion.orCut(AtlasMotion.rigid(), still))) {
                shownLead?.let { pill(it, Modifier.fillMaxWidth().padding(bottom = 8.dp)) }
            }
            if (stacked) pill(actions.last(), Modifier.fillMaxWidth().padding(bottom = 8.dp))
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                (if (stacked) actions.dropLast(1) else actions).forEach { pill(it, Modifier.weight(1f)) }
                if (wide && lead != null) pill(lead, Modifier.weight(1f))
            }
        }
    }
}

/** From this window width the pages set things side by side (landscape phone, tablet). */
internal const val REVIEW_WIDE_DP = 600
