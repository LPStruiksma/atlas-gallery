package nl.atlas.gallery.featurestories

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featureorganization.SelectionResultAction
import nl.atlas.gallery.featureorganization.SelectionResultMessages

/*
 * STORY-4 (#2555): leaving something out of Stories, from the story itself, and the list of what is left out.
 */

/** Which of the two sheets is open, across a turn of the phone; and the message of the last choice. */
@Stable
internal class StoryChoicesOpen(story: String? = null, photo: String? = null, list: Boolean = false) {
    /** The story it is asked for, and the photo on screen when that story is open. */
    var story by mutableStateOf(story)
        private set
    var photo by mutableStateOf(photo)
        private set
    var list by mutableStateOf(list)
    val messages = SelectionResultMessages()

    fun choose(story: StoryCard, photo: StoryMedia? = null) { this.story = story.key; this.photo = photo?.uri }
    fun close() { story = null; photo = null; list = false }

    companion object {
        val Saver = listSaver<StoryChoicesOpen, Any?>({ listOf(it.story, it.photo, it.list) },
            { StoryChoicesOpen(it[0] as String?, it[1] as String?, it[2] as Boolean) })
    }
}

@Composable
internal fun rememberStoryChoicesOpen(): StoryChoicesOpen = rememberSaveable(saver = StoryChoicesOpen.Saver) { StoryChoicesOpen() }

/** The open sheet, if any, over the page or over an open story. [onLeftOut] closes that story. */
@Composable
internal fun StoryChoicesSheets(open: StoryChoicesOpen, choices: StoryChoicesOnPage?, stories: List<StoryCard>, onLeftOut: () -> Unit) {
    val scope = rememberCoroutineScope()
    val now = choices ?: return
    fun tell(done: Boolean, text: String, undo: (suspend () -> Boolean)? = null) {
        if (!done) open.messages.show("This could not be saved, so nothing changed")
        else open.messages.show(text, action = undo?.let { back ->
            SelectionResultAction("Undo", "atlas-story-choice-undo") { scope.launch { if (!back()) tell(false, "") } }
        })
    }
    val story = open.story?.let { key -> stories.firstOrNull { it.key == key } }
    if (story != null) {
        val rows = remember(now, story, open.photo) { now.offered(story, story.items.firstOrNull { it.uri == open.photo }) }
        StoryChoicesSheet(story.title, "Leave out of Stories", rows, null, "atlas-story-choice", open::close) { row ->
            open.close()
            scope.launch {
                val done = now.leaveOut(row.choice)
                if (done) onLeftOut()
                tell(done, "Left out of Stories: ${row.label}") { now.bringBack(row.choice) }
            }
        }
    } else if (open.list) {
        val rows = now.leftOut
        if (rows?.isEmpty() == true) LaunchedEffect(Unit) { open.close() }
        else if (rows != null) StoryChoicesSheet("Left out of Stories", null, rows, "Bring back", "atlas-story-left-out", open::close) { row ->
            scope.launch { if (!now.bringBack(row.choice)) { open.close(); tell(false, "") } }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StoryChoicesSheet(title: String, heading: String?, rows: List<StoryChoiceRow>, action: String?, tag: String,
                              onDismiss: () -> Unit, onRow: (StoryChoiceRow) -> Unit) {
    // The sheet's window has its own density; keep the font scale of the page.
    val density = LocalDensity.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetMaxWidth = 600.dp, shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
        containerColor = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onSurface) {
        CompositionLocalProvider(LocalDensity provides density) {
            StoryChoicesSheetContent(title, heading, rows, action, tag, onDismiss, onRow)
        }
    }
}

/** The sheet's body without its window. [action] stands at the end of each row. */
@Composable
internal fun StoryChoicesSheetContent(title: String, heading: String?, rows: List<StoryChoiceRow>, action: String?, tag: String,
                                      onDismiss: () -> Unit, onRow: (StoryChoiceRow) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = AtlasSpace.Gutter).padding(bottom = 16.dp).testTag("$tag-sheet")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineLarge,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            IconButton(onClick = onDismiss, modifier = Modifier.size(AtlasSpace.MinimumTarget).testTag("$tag-close")) {
                Icon(Icons.Filled.Close, "Close")
            }
        }
        if (heading != null) Text(heading, Modifier.padding(top = 12.dp, bottom = 4.dp).semantics { heading() },
            style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            for (row in rows) Row(
                Modifier.fillMaxWidth().clickable(onClickLabel = action ?: "Leave out", role = Role.Button) { onRow(row) }
                    .heightIn(min = 52.dp).padding(vertical = 8.dp).testTag("$tag-row"),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(row.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                if (action != null) Text(action, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

/** The last line of the page, there only when something is left out. */
@Composable
internal fun LeftOutLine(count: Int, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Box(modifier.clickable(role = Role.Button, onClick = onClick).heightIn(min = AtlasSpace.MinimumTarget)
        .testTag("atlas-stories-left-out"), contentAlignment = Alignment.CenterStart) {
        Text("Left out of Stories ($count)", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }

/** A tap opens a story; a long press asks what of it to leave out, unless [onChoose] is null. */
internal fun Modifier.storyPress(onClick: () -> Unit, onChoose: (() -> Unit)?): Modifier =
    if (onChoose == null) clickable(onClick = onClick)
    else combinedClickable(onClick = onClick, onLongClickLabel = "Leave out of Stories", onLongClick = onChoose)
