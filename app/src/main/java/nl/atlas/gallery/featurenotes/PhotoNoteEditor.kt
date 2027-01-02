package nl.atlas.gallery.featurenotes

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featuredesign.AtlasSpace
import nl.atlas.gallery.featuredesign.AtlasWindowStaysPut
import nl.atlas.gallery.featureorganization.SelectionResultAction
import nl.atlas.gallery.featureorganization.SelectionResultMessages

/** Lines of a long memory in Details before "More". */
private const val MEMORY_LINES = 6

/** A keyboard that is gone this long was put away; one that changes its height or its layout is back sooner. */
private const val KEYBOARD_GONE_MS = 300L

/**
 * NOTE-1 (#2414): the memory of the photo in Details, between who is in it and what can be done with it.
 * Only the text, no label; a tap changes it. Without a memory it is "Add memory".
 */
@Composable
internal fun PhotoMemorySlot(memories: PhotoMemories, record: MediaRecord, place: Int, read: Boolean) {
    val revision = memories.revision
    LaunchedEffect(memories, PhotoMemories.keyOf(record), read, revision) { if (read) memories.follow(record) }
    val known = memories.of(record)
    // Its place is kept while the store is asked, so the rows under it do not move for "Add memory".
    Column(Modifier.fillMaxWidth().padding(top = 4.dp).heightIn(min = AtlasSpace.MinimumTarget)) {
        if (known != null && known.isEmpty()) TextButton(onClick = { memories.write(record, place) },
            // The word stands on the sheet's own margin, its target around it.
            modifier = Modifier.offset(x = (-12).dp).heightIn(min = AtlasSpace.MinimumTarget)
                .testTag("atlas-memory-add")) {
            Text("Add memory", style = MaterialTheme.typography.labelLarge)
        }
        // Keyed by the photo: a memory opened in full is not open on the next one.
        known?.forEach { memory ->
            key(record.uri) { PhotoMemoryText(memory.text) { memories.write(record, place, memory) } }
        }
    }
}

@Composable
private fun PhotoMemoryText(text: String, onChange: () -> Unit) {
    var all by rememberSaveable(text) { mutableStateOf(false) }
    var cut by remember(text) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().heightIn(min = AtlasSpace.MinimumTarget)
        .clickable(onClickLabel = "Change memory", onClick = onChange).padding(vertical = 8.dp)
        .testTag("atlas-memory-text"), contentAlignment = Alignment.CenterStart) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface,
            maxLines = if (all) Int.MAX_VALUE else MEMORY_LINES, overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!all) cut = it.hasVisualOverflow })
    }
    if (cut && !all) TextButton(onClick = { all = true },
        modifier = Modifier.offset(x = (-12).dp).heightIn(min = AtlasSpace.MinimumTarget)
            .testTag("atlas-memory-more")) {
        Text("More", style = MaterialTheme.typography.labelLarge)
    }
}

/**
 * The sheet while a memory is typed: only the text, over the keyboard. There is nothing to confirm: Back,
 * closing the keyboard, and leaving the photo keep what was typed.
 */
@Composable
internal fun PhotoMemoryField(memories: PhotoMemories, draft: PhotoMemoryDraft, modifier: Modifier = Modifier) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val activity = LocalContext.current.activity()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    AtlasWindowStaysPut(active = true)
    LaunchedEffect(draft) {
        focus.requestFocus()
        keyboard?.show()
    }
    FinishWithTheKeyboard(draft) { memories.finish(draft) }
    DisposableEffect(memories, draft, lifecycle) {
        val away = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) memories.keep() }
        lifecycle.addObserver(away)
        memories.fieldShown(draft)
        onDispose {
            lifecycle.removeObserver(away)
            memories.fieldGone(draft, turning = activity?.isChangingConfigurations == true)
        }
    }
    val style = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface)
    BasicTextField(draft.field,
        modifier.fillMaxSize().windowInsetsPadding(WindowInsets.ime.only(WindowInsetsSides.Bottom))
            .focusRequester(focus).semantics { contentDescription = "Memory" }.testTag("atlas-memory-field"),
        textStyle = style,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        decorator = { field ->
            Box(Modifier.fillMaxSize()) {
                if (draft.field.text.isEmpty()) Text("What do you remember?", style = style,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                field()
            }
        })
}

/** Android takes the first Back to close the keyboard, so a keyboard that was put away is the end of typing. */
@Composable
private fun FinishWithTheKeyboard(draft: PhotoMemoryDraft, onFinish: () -> Unit) {
    val density = LocalDensity.current
    val ime = rememberUpdatedState(WindowInsets.ime)
    val window = LocalWindowInfo.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val finish by rememberUpdatedState(onFinish)
    LaunchedEffect(draft, density) {
        fun open() = ime.value.getBottom(density) > 0
        snapshotFlow { open() }.first { it }
        // Another app or a system window takes the keyboard too, and gives it back.
        snapshotFlow { open() || !window.isWindowFocused }.collectLatest { there ->
            if (there) return@collectLatest
            delay(KEYBOARD_GONE_MS)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) finish()
        }
    }
}

/** Says what happened to a memory on the one message line, with Undo for one that was removed. */
@Composable
internal fun PhotoMemoryMessages(memories: PhotoMemories, on: () -> SelectionResultMessages) {
    val message = memories.message ?: return
    LaunchedEffect(message) {
        on().show(message.text, action = message.undo?.let { undo ->
            SelectionResultAction("Undo", "atlas-memory-undo") { undo() }
        })
        memories.messageShown(message)
    }
}

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}
