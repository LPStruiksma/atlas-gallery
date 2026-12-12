package nl.atlas.gallery.featuredesign

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

/**
 * Initial selection belongs to the opening of a name editor, not every focus
 * event or recomposition. Subsequent IME/touch selection remains authoritative.
 */
@Composable
fun rememberSelectedNameText(initial: String): Pair<TextFieldValue, (TextFieldValue) -> Unit> {
    var field by remember(initial) {
        mutableStateOf(TextFieldValue(initial, selection = TextRange(0, initial.length)))
    }
    return field to { next -> field = next }
}
