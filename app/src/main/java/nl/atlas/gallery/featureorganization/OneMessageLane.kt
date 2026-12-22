package nl.atlas.gallery.featureorganization

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember

/**
 * ONE-2 (#1210), FOLD A: one message lane. The selection result line and the
 * Hide/Unhide Undo line share the Scaffold's snackbar slot; a new message
 * replaces the old one there too, so the two never stack. Draws nothing.
 * Only the newer message's own generation is kept; the older one is dismissed
 * by its own generation, so a stale action can never run.
 */
@Composable
fun OneMessageLane(selection: SelectionResultMessages, hidden: HiddenUndoMessages) {
    val selectionShown = selection.current?.generation
    val hiddenShown = hidden.current?.generation
    val seen = remember { longArrayOf(NONE, NONE) }
    SideEffect {
        val selectionIsNew = selectionShown != null && selectionShown != seen[0]
        val hiddenIsNew = hiddenShown != null && hiddenShown != seen[1]
        oneMessageLaneLoser(selectionIsNew, hiddenIsNew)?.let { loser ->
            if (loser == MessageLaneSide.SELECTION) selectionShown?.let(selection::dismiss)
            else hiddenShown?.let(hidden::dismiss)
        }
        seen[0] = selectionShown ?: NONE
        seen[1] = hiddenShown ?: NONE
    }
}

enum class MessageLaneSide { SELECTION, HIDDEN }

/**
 * Which visible message gives way: the side that did not just change. When both
 * arrive in one frame, the Hide/Unhide result wins, since it alone may carry Undo.
 * Null: nothing new, or only one message is up.
 */
fun oneMessageLaneLoser(selectionIsNew: Boolean, hiddenIsNew: Boolean): MessageLaneSide? = when {
    hiddenIsNew -> MessageLaneSide.SELECTION
    selectionIsNew -> MessageLaneSide.HIDDEN
    else -> null
}

private const val NONE = -1L
