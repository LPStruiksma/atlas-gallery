package nl.atlas.gallery

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasPageHeadline
import nl.atlas.gallery.featuredesign.AtlasSelectionSphere
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.LocalAtlasHeaderCollapsed
import nl.atlas.gallery.featuredesign.atlasGroupTitleStyle
import nl.atlas.gallery.featuredesign.atlasImeUp
import nl.atlas.gallery.featuredesign.atlasRuleColor
import nl.atlas.gallery.featuredesign.atlasShortWindow

/**
 * ONE-4 (#1213): one page of Settings. The bar with Back stays; the headline scrolls away with the
 * rows, and the page's name then stands in the bar. The rows are never under the bar. A short window
 * and an open keyboard have the name in the bar from the start. [foot] stays under the rows, above
 * the keyboard.
 */
@Composable
internal fun SettingsPage(
    title: String,
    onBack: () -> Unit,
    listTag: String,
    modifier: Modifier = Modifier,
    headline: AtlasHeadline = AtlasHeadline.Sub,
    scroll: ScrollState = rememberScrollState(),
    backTag: String = "atlas-header-back",
    backDescription: String = "Back",
    foot: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val inBar = atlasShortWindow(LocalConfiguration.current.screenHeightDp) || atlasImeUp()
    var headlineHeight by remember { mutableIntStateOf(Int.MAX_VALUE) }
    val passed by remember(scroll) { derivedStateOf { scroll.value >= headlineHeight } }
    val named = inBar || passed
    Column(modifier.fillMaxSize().imePadding()) {
        CompositionLocalProvider(LocalAtlasHeaderCollapsed provides named) {
            AtlasGalleryHeader(title = "", passedTitle = title, onBack = onBack, backTag = backTag,
                backDescription = backDescription)
        }
        SettingsRule(if (named) atlasRuleColor() else Color.Transparent)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).testTag(listTag)) {
            if (!inBar) AtlasPageHeadline(title, Modifier.onSizeChanged { headlineHeight = it.height },
                headline = headline,
                titleTag = if (named) "atlas-header-title-leaving" else "atlas-header-title",
                twoLinePage = headline == AtlasHeadline.Page)
            content()
            Spacer(Modifier.height(32.dp))
        }
        foot?.invoke()
    }
}

@Composable
private fun SettingsRule(color: Color) = HorizontalDivider(
    Modifier.padding(horizontal = AtlasSpace.Gutter), thickness = 1.dp, color = color)

/** A name, a rule and the rows under it: no card and no tint (EDITORIAL.md). */
@Composable
internal fun SettingsGroup(heading: String, tag: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 28.dp).testTag(tag)) {
        Text(heading, Modifier.padding(horizontal = AtlasSpace.Gutter).padding(bottom = 8.dp)
            .semantics { heading() }, style = atlasGroupTitleStyle())
        SettingsRule(atlasRuleColor())
        content()
    }
}

/** Go somewhere: the row opens a page (chevron). [mark] stands before the chevron. */
@Composable
internal fun SettingsPageRow(label: String, tag: String, onClick: () -> Unit, value: String? = null,
                             enabled: Boolean = true, mark: (@Composable () -> Unit)? = null) =
    SettingsRow(label, tag, Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick), value,
        labelColor = if (enabled) MaterialTheme.colorScheme.onBackground
            else MaterialTheme.colorScheme.onSurfaceVariant) {
        if (mark != null) {
            mark()
            Spacer(Modifier.width(8.dp))
        }
        SettingsChevron(Icons.AutoMirrored.Filled.KeyboardArrowRight)
    }

/** One of a few: the picked one reads by weight and the lapis sphere, as in a sheet. */
@Composable
internal fun SettingsPickRow(label: String, tag: String, picked: Boolean, onPick: () -> Unit, enabled: Boolean = true) =
    SettingsRow(label, tag, Modifier.selectable(picked, enabled, Role.RadioButton, onClick = onPick), value = null,
        labelWeight = if (picked) FontWeight.SemiBold else FontWeight.Normal) {
        if (picked) AtlasSelectionSphere() else RadioButton(selected = false, onClick = null)
    }

/** Choose: the row shows the choice and opens a sheet. */
@Composable
internal fun SettingsChoiceRow(label: String, tag: String, value: String, onClick: () -> Unit) =
    SettingsRow(label, tag, Modifier.clickable(role = Role.Button, onClick = onClick), value) {
        SettingsChevron(Icons.Filled.KeyboardArrowDown)
    }

/** Switch: the whole row is the one target. Null [onChange]: it shows a state that can't change now. */
@Composable
internal fun SettingsSwitchRow(
    label: String, tag: String, checked: Boolean, onChange: ((Boolean) -> Unit)?,
    value: String? = null, problem: String? = null
) = SettingsRow(label, tag, Modifier.toggleable(value = checked, enabled = onChange != null,
    role = Role.Switch, onValueChange = { onChange?.invoke(it) }), value, problem = problem) {
    Switch(checked = checked, onCheckedChange = null, enabled = onChange != null)
}

/** Do it now: a lapis label. Null [onClick]: it can't be done now, and [value] says why. */
@Composable
internal fun SettingsActionRow(
    label: String, tag: String, onClick: (() -> Unit)?,
    value: String? = null, valueMaxLines: Int = Int.MAX_VALUE, problem: String? = null
) = SettingsRow(label, tag,
    if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick)
    else Modifier.semantics(mergeDescendants = true) { disabled() },
    value, valueMaxLines, problem,
    labelColor = if (onClick != null) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.onSurfaceVariant)

/** A number or a text to read: no target. A long value wraps under the label at any text size (#610). */
@Composable
internal fun SettingsMetricRow(label: String, value: String, tag: String) =
    SettingsRow(label, tag, Modifier, value, labelWeight = FontWeight.Normal)

@Composable
private fun SettingsRow(
    label: String, tag: String, interaction: Modifier, value: String?,
    valueMaxLines: Int = Int.MAX_VALUE, problem: String? = null,
    labelColor: Color = MaterialTheme.colorScheme.onBackground,
    labelWeight: FontWeight = FontWeight.SemiBold,
    end: (@Composable () -> Unit)? = null
) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).then(interaction).testTag(tag)
        .padding(horizontal = AtlasSpace.Gutter, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, Modifier.testTag("$tag-label"), color = labelColor,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = labelWeight))
            if (value != null) Text(value, Modifier.padding(top = 2.dp).testTag("$tag-value"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = valueMaxLines, overflow = TextOverflow.Ellipsis)
            if (problem != null) Text(problem, Modifier.padding(top = 2.dp).testTag("$tag-problem"),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (end != null) {
            Spacer(Modifier.width(16.dp))
            end()
        }
    }
}

@Composable
private fun SettingsChevron(icon: ImageVector) = Icon(icon, contentDescription = null,
    Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)

/** A quiet or, for a [problem], red line between the rows. */
@Composable
internal fun SettingsNote(text: String, tag: String, problem: Boolean = false) = Text(text,
    Modifier.fillMaxWidth().padding(horizontal = AtlasSpace.Gutter, vertical = 8.dp).testTag(tag),
    style = MaterialTheme.typography.bodySmall,
    color = if (problem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)

/** Text to read on a page: ink, body size. */
@Composable
internal fun SettingsText(text: String, tag: String) = Text(text,
    Modifier.fillMaxWidth().padding(horizontal = AtlasSpace.Gutter, vertical = 12.dp).testTag(tag),
    style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onBackground)
