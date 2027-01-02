package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * ONE-7 (#1222): a page that is one list, such as Clean up and Storage. Back stays; the headline
 * scrolls away with the rows and the name then stands in the bar, as on a page of Settings. The
 * page puts its own rule under what follows the headline.
 */
@Composable
internal fun AtlasToolPage(
    title: String,
    onBack: () -> Unit,
    listState: LazyListState,
    listTag: String,
    modifier: Modifier = Modifier,
    headline: AtlasHeadline = AtlasHeadline.Sub,
    backDescription: String = "Back",
    backTag: String = "atlas-header-back",
    /** What the page is busy with. It stays under the bar, wherever the list stands. */
    notice: (@Composable () -> Unit)? = null,
    content: LazyListScope.() -> Unit
) {
    val inBar = atlasShortWindow(LocalConfiguration.current.screenHeightDp) || atlasImeUp()
    val passed by remember(listState) { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
    val named = inBar || passed
    Column(modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalAtlasHeaderCollapsed provides named) {
            AtlasGalleryHeader(title = "", passedTitle = title, onBack = onBack, backDescription = backDescription,
                backTag = backTag)
        }
        AtlasToolRule(if (named) atlasRuleColor() else Color.Transparent)
        notice?.invoke()
        LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag(listTag), state = listState,
            contentPadding = PaddingValues(
                // Without the headline the first line stands clear of the bar's rule.
                top = if (inBar) 12.dp else 0.dp,
                bottom = AtlasSpace.Section + LocalAtlasBottomChrome.current).aboveResultCards()) {
            if (!inBar) item(key = "headline") {
                AtlasPageHeadline(title, headline = headline, rule = false,
                    titleTag = if (named) "atlas-header-title-leaving" else "atlas-header-title")
            }
            content()
        }
    }
}

@Composable
internal fun AtlasToolRule(color: Color = atlasRuleColor(), modifier: Modifier = Modifier) = HorizontalDivider(
    modifier.padding(horizontal = AtlasSpace.Gutter), thickness = 1.dp, color = color)

/** How much there is: the size, and under it how many. TalkBack reads it as one heading. */
@Composable
internal fun AtlasToolTotals(size: String, count: String, spoken: String, tag: String) = Column(
    Modifier.fillMaxWidth().padding(horizontal = AtlasSpace.Gutter).padding(bottom = 14.dp)
        .semantics(mergeDescendants = true) { heading(); contentDescription = spoken }
) {
    Text(size, Modifier.testTag("$tag-total-size"),
        style = atlasHeadlineSecondaryStyle().copy(color = MaterialTheme.colorScheme.onBackground))
    Text(count, Modifier.padding(top = 2.dp).testTag("$tag-total-count"),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** The name above a group of rows. */
@Composable
internal fun AtlasToolGroup(title: String, tag: String) = Text(title,
    Modifier.padding(horizontal = AtlasSpace.Gutter).padding(top = 24.dp, bottom = 4.dp)
        .semantics { heading() }.testTag(tag), style = atlasGroupTitleStyle())

/** Funnel Sans 600, 18 / 24 sp: the name of a tool or a place. */
@Composable
@ReadOnlyComposable
internal fun atlasToolNameStyle(): TextStyle = MaterialTheme.typography.bodyLarge.copy(
    fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold,
    color = MaterialTheme.colorScheme.onBackground)

/** What a row is busy with, on its result line: how far it is, or null while that is not known. */
internal class AtlasToolProgress(val part: Float?, val tag: String)

/**
 * As high as [sample] would be, which is neither drawn nor read out: what comes later in the place of
 * [content] moves nothing under it (#2744).
 */
@Composable
internal fun AtlasToolRoom(sample: @Composable () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    Box(modifier, contentAlignment = Alignment.CenterStart) {
        Box(Modifier.alpha(0f).clearAndSetSemantics {}) { sample() }
        content()
    }

/**
 * One way to go: the name, what is there, an arrow, and the rule under it. The whole row is one
 * button. [leading] is decoration.
 */
@Composable
internal fun AtlasToolRow(
    name: String,
    result: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    nameTag: String = "atlas-tool-name",
    nameMaxLines: Int = Int.MAX_VALUE,
    /** False while what it opens is not known yet: no arrow, and no tap that does nothing. */
    enabled: Boolean = true,
    /** [result] is not the end of it yet. */
    progress: AtlasToolProgress? = null,
    /** About the longest thing [result] can say: the lines that takes are kept free for it, at any size of letters. */
    resultRoom: String? = null,
    leading: (@Composable () -> Unit)? = null
) = Column(modifier.fillMaxWidth().clickable(enabled, role = Role.Button, onClick = onClick)) {
    Row(Modifier.fillMaxWidth().heightIn(min = 76.dp)
        .padding(horizontal = AtlasSpace.Gutter, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        leading?.invoke()
        Column(Modifier.weight(1f)) {
            Text(name, Modifier.testTag(nameTag), style = atlasToolNameStyle(),
                maxLines = nameMaxLines, overflow = TextOverflow.Ellipsis)
            if (resultRoom != null) Box(Modifier.padding(top = 2.dp)) {
                ToolResult(resultRoom, null, Modifier.alpha(0f).clearAndSetSemantics {})
                if (result != null) ToolResult(result, progress)
            } else if (result != null) ToolResult(result, progress, Modifier.padding(top = 2.dp))
        }
        if (enabled) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
            Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        // The arrow comes with the result: its place is kept, so the words do not break differently then.
        else if (resultRoom != null) Spacer(Modifier.size(24.dp))
    }
    AtlasToolRule()
}

@Composable
private fun ToolResult(text: String, progress: AtlasToolProgress?, modifier: Modifier = Modifier) {
    val style = MaterialTheme.typography.bodyMedium
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    if (progress == null) Text(text, modifier, style = style, color = color)
    // A running count is not read aloud each time it grows.
    else Row(modifier.semantics { if (progress.part == null) liveRegion = LiveRegionMode.Polite }.testTag(progress.tag)) {
        // No higher than a line of the letters, so the row is as high as with a result in it. The words beside it say
        // the same, so it is no stop of its own inside the button that the row is.
        AtlasLoadingArc(progress.part, Modifier.clearAndSetSemantics {}, size = 20.dp)
        Spacer(Modifier.width(8.dp))
        Text(text, style = style, color = color)
    }
}

/** One quiet sentence under the headline or between the rows. */
@Composable
internal fun AtlasToolNote(text: String, tag: String) = Text(text,
    Modifier.padding(horizontal = AtlasSpace.Gutter).padding(top = 14.dp).testTag(tag),
    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** The one filled button, as wide as the page. */
@Composable
internal fun AtlasToolPrimary(label: String, tag: String, onClick: () -> Unit, enabled: Boolean = true) =
    AtlasQuietAction(label, onClick,
        Modifier.fillMaxWidth().padding(horizontal = AtlasSpace.Gutter, vertical = 12.dp), enabled, tag)

/** What the page is busy with: the arc, and a few words. */
@Composable
internal fun AtlasToolWorking(text: String, progress: Float?, tag: String, arcTag: String = "$tag-arc") = Row(
    Modifier.fillMaxWidth().heightIn(min = AtlasSpace.MinimumTarget).padding(horizontal = AtlasSpace.Gutter)
        // A running count is not read aloud each time it grows; the arc carries how far it is.
        .semantics(mergeDescendants = true) { if (progress == null) liveRegion = LiveRegionMode.Polite }.testTag(tag),
    verticalAlignment = Alignment.CenterVertically
) {
    AtlasLoadingArc(progress, size = 28.dp, tag = arcTag)
    Spacer(Modifier.width(10.dp))
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
