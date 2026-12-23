package nl.atlas.gallery.featuredesign

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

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
 * Only the selection enters saved state, never the name.
 */
@Composable
fun rememberNameFieldText(text: String, selected: Boolean = true): NameFieldText {
    val held = rememberSaveable(saver = listSaver<MutableState<TextFieldValue>, Int>(
        save = { listOf(it.value.selection.start, it.value.selection.end) },
        restore = { mutableStateOf(TextFieldValue(text, TextRange(it[0], it[1]))) }
    )) {
        mutableStateOf(TextFieldValue(text, TextRange(if (selected) 0 else text.length, text.length)))
    }
    return NameFieldText(held, text)
}
