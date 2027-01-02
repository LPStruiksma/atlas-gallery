package nl.atlas.gallery.featuredesign

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.flow.first

/**
 * NAME-FIELD (#1647): what a name field shows while its screen keeps the name as a plain String.
 *
 * The field opens with the whole old name selected, as Android's own rename fields do: typing
 * replaces it, a tap places the caret. After that the selection is the user's. Nothing selects
 * again on a recomposition, a new focus or a rotation. A field that opens empty is unchanged.
 */
class NameFieldText internal constructor(
    private val held: MutableState<TextFieldValue>,
    text: String
) {
    /** The screen's own text (it may refuse or shorten what was typed) with the user's selection. */
    val value: TextFieldValue = held.value.let { if (it.text == text) it else it.copy(text = text) }

    /** For onValueChange. [onText] hears a changed text only, never a moved caret. */
    fun edit(next: TextFieldValue, onText: (String) -> Unit) {
        val typed = next.text != held.value.text
        held.value = next
        if (typed) onText(next.text)
    }
}

/**
 * The [NameFieldText] of a field that shows [text]. [selected] false opens with the caret at the
 * end instead: for text the user was still typing, which must not go at the next letter.
 * Only the selection enters saved state, never the name. [saved] false for a dialog that a
 * rotation closes: its old selection would wait there for the next time it opens.
 */
@Composable
fun rememberNameFieldText(text: String, selected: Boolean = true, saved: Boolean = true): NameFieldText {
    val open = { mutableStateOf(TextFieldValue(text, TextRange(if (selected) 0 else text.length, text.length))) }
    val held = if (!saved) remember(calculation = open) else rememberSaveable(
        saver = listSaver<MutableState<TextFieldValue>, Int>(
            save = { listOf(it.value.selection.start, it.value.selection.end) },
            restore = { mutableStateOf(TextFieldValue(text, TextRange(it[0], it[1]))) }
        ), init = open)
    return NameFieldText(held, text)
}

/**
 * Puts the cursor in the name field that has [focus], and the keyboard under it, as soon as its
 * window can have them. Call it next to the field, inside the dialog's own content: the screen
 * behind a dialog runs its effects before the dialog's field exists, and Android ignores a
 * keyboard request from a window that does not have the focus yet. [onDone] once it has asked.
 */
@Composable
fun NameFieldFocus(focus: FocusRequester, onDone: () -> Unit = {}) {
    val window = LocalWindowInfo.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(focus, window) {
        focus.requestFocus()
        snapshotFlow { window.isWindowFocused }.first { it }
        focus.requestFocus()
        keyboard?.show()
        onDone()
    }
}
