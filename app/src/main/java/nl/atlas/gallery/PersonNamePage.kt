package nl.atlas.gallery

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasHeadlineRule
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.AtlasWindowStaysPut
import nl.atlas.gallery.featuredesign.HeroShape
import nl.atlas.gallery.featuredesign.LocalAtlasBottomChrome
import nl.atlas.gallery.featuredesign.NameFieldFocus
import nl.atlas.gallery.featuredesign.NameFieldText
import nl.atlas.gallery.featuredesign.aboveResultCards
import nl.atlas.gallery.featuredesign.atlasGroupTitleStyle
import nl.atlas.gallery.featuredesign.atlasRuleColor
import nl.atlas.gallery.featuredesign.atlasShortWindow
import nl.atlas.gallery.featurepeopleui.NativePersonAlbum

/**
 * ONE-14A (#1898): the name being typed on a person page, with its caret. It lives as long as this
 * opening of the page ([NativePersonAlbumRequest.naming]), so turning the phone keeps it; like the
 * page itself it is never in saved state.
 */
internal class PersonNameDraft(
    /** The saved name, empty for an unnamed group. */
    val original: String
) {
    var text by mutableStateOf(original)
    val field = mutableStateOf(TextFieldValue(original, TextRange(0, original.length)))
}

/** The longest name People keeps. */
private const val PERSON_NAME_LETTERS = 80

/**
 * ONE-14A (#1898): the name of a person is changed where it stands, in the headline. The face stays
 * beside it, people with a name like it stand under it, and Cancel and Save stay above the keyboard.
 * Another person's name is never taken silently: [onSave] and [onPick] lead to [PersonSameNamePage].
 */
@Composable
internal fun PersonNamePage(
    draft: PersonNameDraft,
    face: @Composable () -> Unit,
    suggestions: (String) -> List<NativePersonAlbum>,
    portrait: @Composable (NativePersonAlbum) -> Unit,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    onPick: (NativePersonAlbum) -> Unit,
    /** "128 photos"; null where the number is not known. */
    count: (NativePersonAlbum) -> String? = { null }
) {
    val c = MaterialTheme.colorScheme
    // One page, one write: Done and Save may both arrive before this page is gone.
    var sent by remember(draft) { mutableStateOf(false) }
    val name = draft.text.trim()
    fun save() {
        if (name.isEmpty() || sent) return
        if (draft.original.isNotEmpty() && name == draft.original) return onDismiss()
        sent = true
        onSave(draft.text)
    }
    val short = atlasShortWindow(LocalConfiguration.current.screenHeightDp)
    val large = LocalDensity.current.fontScale >= 1.5f
    val buttons: @Composable (Modifier, Modifier) -> Unit = { cancel, save ->
        OutlinedButton(onClick = onDismiss, shape = CircleShape,
            modifier = cancel.testTag("atlas-person-name-cancel")) { Text("Cancel", color = c.onBackground) }
        Button(onClick = ::save, enabled = name.isNotEmpty(), shape = CircleShape,
            colors = ButtonDefaults.buttonColors(c.primaryContainer, c.onPrimaryContainer),
            modifier = save.testTag("atlas-person-name-save")) { Text("Save") }
    }
    PersonTaskPage(onBack = onDismiss, tag = "atlas-person-name-dialog",
        // A phone on its side keeps its few lines for the name: the buttons stand in the bar.
        actions = if (short) ({
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                buttons(Modifier.heightIn(min = 48.dp), Modifier.heightIn(min = 48.dp))
            }
        }) else null,
        bottom = if (short) null else ({
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                buttons(Modifier.weight(1f).heightIn(min = 56.dp), Modifier.weight(1f).heightIn(min = 56.dp))
            }
        })
    ) {
        val picture: @Composable (Modifier) -> Unit = { size -> PersonSquare(size, face) }
        val label: @Composable () -> Unit = {
            // The field says its own name to TalkBack.
            Text("Name", Modifier.clearAndSetSemantics {}, color = c.onSurfaceVariant,
                style = MaterialTheme.typography.labelLarge)
        }
        if (large) {
            Row(Modifier.padding(horizontal = AtlasSpace.Gutter), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                picture(Modifier.size(56.dp))
                label()
            }
            PersonNameField(draft, { save() }, Modifier.padding(horizontal = AtlasSpace.Gutter).padding(top = 8.dp))
        } else Row(Modifier.padding(horizontal = AtlasSpace.Gutter).padding(top = 8.dp), Arrangement.spacedBy(14.dp)) {
            picture(Modifier.size(72.dp))
            Column(Modifier.weight(1f)) {
                label()
                PersonNameField(draft, { save() })
            }
        }
        val people = suggestions(draft.text)
        if (people.isNotEmpty()) Column(Modifier.fillMaxWidth().padding(top = 24.dp).testTag("atlas-person-name-results")) {
            Text("People with this name", Modifier.padding(horizontal = AtlasSpace.Gutter).semantics { heading() },
                color = c.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
            people.forEachIndexed { index, person ->
                if (index > 0) HorizontalDivider(Modifier.padding(horizontal = AtlasSpace.Gutter), 1.dp, atlasRuleColor())
                Row(Modifier.fillMaxWidth().clickable { if (!sent) { sent = true; onPick(person) } }
                    .padding(horizontal = AtlasSpace.Gutter, vertical = 8.dp).testTag("atlas-person-name-suggestion"),
                    Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    PersonSquare(Modifier.size(48.dp)) { portrait(person) }
                    Column(Modifier.weight(1f)) {
                        Text(person.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        count(person)?.let {
                            Text(it, color = c.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}

/** The headline as a field: as large as it fits, over more lines when the name is long. */
@Composable
private fun PersonNameField(draft: PersonNameDraft, onDone: () -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    NameFieldFocus(focus)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val style = headlineFor(draft.text.ifEmpty { "Add name" }, constraints.maxWidth)
        val field = NameFieldText(draft.field, draft.text)
        BasicTextField(
            value = field.value,
            onValueChange = { next ->
                // A name has no line breaks; a pasted one becomes a space.
                val line = if ('\n' in next.text) next.copy(text = next.text.replace('\n', ' ')) else next
                field.edit(line) { if (it.length <= PERSON_NAME_LETTERS) draft.text = it }
            },
            textStyle = style,
            cursorBrush = SolidColor(c.primary),
            maxLines = 3,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onDone() }),
            modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}
                .focusRequester(focus).testTag("atlas-person-name-field"),
            decorationBox = { inner ->
                Column(Modifier.heightIn(min = AtlasSpace.MinimumTarget), Arrangement.Bottom) {
                    Box(Modifier.padding(top = 4.dp, bottom = 6.dp)) {
                        if (draft.text.isEmpty()) Text("Add name", style = style, color = c.onSurfaceVariant)
                        inner()
                    }
                    Box(Modifier.fillMaxWidth().height(2.dp).background(c.primaryContainer))
                }
            }
        )
    }
}

/** The headline of a sub-page, or a smaller one when a word of [text] would break in [room] pixels. */
@Composable
private fun headlineFor(text: String, room: Int): TextStyle {
    val measurer = rememberTextMeasurer()
    val headline = MaterialTheme.typography.headlineLarge.copy(color = MaterialTheme.colorScheme.onBackground)
    val fits = text.split(' ').all { word ->
        measurer.measure(word, headline, maxLines = 1, softWrap = false, constraints = Constraints()).size.width < room
    }
    return if (fits) headline else headline.copy(fontSize = 22.sp, lineHeight = 28.sp)
}

/** One side of the question of [PersonSameNamePage]: who it is and how many photos there are. */
internal class PersonSide(val name: String, val count: String?, val face: @Composable () -> Unit)

/**
 * ONE-14A (#1898): the question before two people become one. Both stand side by side. It comes from
 * "Merge with…", and from a name that somebody else has: then [onKeepBoth] gives the name without a
 * merge, and nothing happens by itself.
 */
@Composable
internal fun PersonSameNamePage(
    here: PersonSide,
    /** False for an unnamed group: its photos are added to the other person. */
    named: Boolean,
    other: PersonSide,
    onBack: () -> Unit,
    onMerge: () -> Unit,
    onCancel: () -> Unit,
    onKeepBoth: (() -> Unit)? = null
) {
    val c = MaterialTheme.colorScheme
    val short = atlasShortWindow(LocalConfiguration.current.screenHeightDp)
    var sent by remember { mutableStateOf(false) }
    fun once(act: () -> Unit) { if (!sent) { sent = true; act() } }
    val buttons: @Composable (Modifier) -> Unit = { size ->
        Button(onClick = { once(onMerge) }, shape = CircleShape,
            colors = ButtonDefaults.buttonColors(c.primaryContainer, c.onPrimaryContainer),
            modifier = size.testTag("atlas-person-merge-confirm")) {
            PersonButtonText(if (named) "Merge with ${other.name}" else "Add to ${other.name}")
        }
        if (onKeepBoth != null) OutlinedButton(onClick = { once(onKeepBoth) }, shape = CircleShape,
            modifier = size.testTag("atlas-person-keep-both")) {
            PersonButtonText(if (named) "Rename and keep both" else "Create another ${other.name}", c.onBackground)
        }
        TextButton(onClick = onCancel, modifier = size.testTag("atlas-person-merge-cancel")) { PersonButtonText("Cancel") }
    }
    PersonTaskPage(onBack = onBack, tag = "atlas-person-merge-dialog",
        bottom = {
            if (short) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                buttons(Modifier.weight(1f).heightIn(min = 48.dp))
            } else Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                buttons(Modifier.fillMaxWidth().heightIn(min = 52.dp))
            }
        }
    ) {
        val question = when {
            onKeepBoth != null -> "There’s already a person called ${other.name}"
            named -> "Merge with ${other.name}?"
            else -> "Add to ${other.name}?"
        }
        BoxWithConstraints(Modifier.padding(horizontal = AtlasSpace.Gutter, vertical = if (short) 0.dp else 8.dp)) {
            Text(question, Modifier.semantics { heading() },
                style = if (short) atlasGroupTitleStyle() else headlineFor(question, constraints.maxWidth))
        }
        AtlasHeadlineRule()
        Row(Modifier.padding(horizontal = AtlasSpace.Gutter, vertical = 12.dp), Arrangement.spacedBy(12.dp)) {
            listOf(here, other).forEachIndexed { index, side ->
                val who: @Composable () -> Unit = {
                    Text(side.name, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        color = c.onBackground, style = MaterialTheme.typography.titleMedium)
                    side.count?.let { Text(it, color = c.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
                }
                val place = Modifier.weight(1f).semantics(mergeDescendants = true) {}.testTag("atlas-person-merge-side-$index")
                // A phone on its side has the width for the name, not the height.
                if (short) Row(place, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    PersonSquare(Modifier.size(64.dp), side.face)
                    Column(Modifier.weight(1f)) { who() }
                } else Column(place) {
                    PersonSquare(Modifier.widthIn(max = 180.dp).fillMaxWidth().aspectRatio(1f), side.face)
                    Spacer(Modifier.height(8.dp))
                    who()
                }
            }
        }
        Text(when {
            onKeepBoth == null && named -> "${here.name} and ${other.name} will become one person."
            onKeepBoth == null -> "These photos will be added to ${other.name}."
            named -> "Merge puts both in one person. Rename keeps two people with the same name."
            else -> "Add puts these photos with ${other.name}. Create another keeps two people with the same name."
        }, Modifier.padding(horizontal = AtlasSpace.Gutter).padding(bottom = 12.dp),
            color = c.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun PersonButtonText(text: String, color: Color = Color.Unspecified) =
    Text(text, color = color, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center)

/** A face as everywhere on People: a square with the corners of a photo. */
@Composable
private fun PersonSquare(modifier: Modifier, face: @Composable () -> Unit) =
    Box(modifier.clip(HeroShape).background(MaterialTheme.colorScheme.surfaceContainerHigh).clearAndSetSemantics {},
        contentAlignment = Alignment.Center) { face() }

/**
 * The frame of both pages: it covers the person page it belongs to, scrolls, and keeps its buttons
 * above the keyboard, or above the slab when there is no keyboard.
 */
@Composable
private fun PersonTaskPage(
    onBack: () -> Unit,
    tag: String,
    actions: (@Composable () -> Unit)? = null,
    bottom: (@Composable () -> Unit)?,
    content: @Composable ColumnScope.() -> Unit
) {
    BackHandler(onBack = onBack)
    AtlasWindowStaysPut(true)
    Surface(Modifier.fillMaxSize().testTag(tag), color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground) {
        Column(Modifier.fillMaxSize().statusBarsPadding().windowInsetsPadding(WindowInsets.navigationBars
            .union(WindowInsets(bottom = LocalAtlasBottomChrome.current)).aboveResultCards().union(WindowInsets.ime))) {
            AtlasGalleryHeader(title = "", onBack = onBack, backTag = "atlas-person-task-back",
                actions = { actions?.invoke() })
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), content = content)
            if (bottom != null) Box(Modifier.fillMaxWidth().padding(horizontal = AtlasSpace.Gutter, vertical = 12.dp)) { bottom() }
        }
    }
}
