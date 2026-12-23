package nl.atlas.gallery

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import nl.atlas.gallery.featuredesign.NameFieldFocus
import nl.atlas.gallery.featuredesign.rememberNameFieldText

/**
 * ALBUM-M1d: "Rename file" in the viewer. Only the name before the extension is edited.
 * #1647: it opens with that name selected and the keyboard up; Done saves, and an unchanged
 * name closes without a write.
 */
@Composable
internal fun FileRenameDialog(
    currentName: String,
    base: String,
    onBase: (String) -> Unit,
    busy: Boolean,
    error: String?,
    onSave: () -> Unit,
    onClose: () -> Unit
) {
    val draft = planFileNameRename(currentName, base, emptySet())
    // "photo .jpg": the name as it is, spaces included, is unchanged too.
    val unchanged = fileRenameStem(currentName).let { base == it || base.trim() == it }
    val field = rememberNameFieldText(base)
    val focus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Rename file") },
        text = {
            Column {
                OutlinedTextField(
                    value = field.value, onValueChange = { field.edit(it, onBase) },
                    label = { Text("File name") }, singleLine = true,
                    suffix = { Text(fileRenameExtension(currentName)) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        when {
                            unchanged -> onClose()
                            !busy && draft is FileNameRenameDecision.Ready -> onSave()
                            else -> defaultKeyboardAction(ImeAction.Done)
                        }
                    }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus)
                        .testTag("atlas-file-rename-input")
                )
                NameFieldFocus(focus)
                // The name the dialog opened with is no mistake: nothing to warn about yet.
                val problem = error ?: (draft as? FileNameRenameDecision.Refused)?.reason?.takeUnless { unchanged }
                if (problem != null) Text(problem,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("atlas-file-rename-error"))
            }
        },
        confirmButton = {
            TextButton(onClick = onSave,
                enabled = !busy && !unchanged && draft is FileNameRenameDecision.Ready,
                modifier = Modifier.testTag("atlas-file-rename-save")) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onClose, enabled = !busy) { Text("Cancel") }
        },
        modifier = Modifier.testTag("atlas-file-rename-dialog")
    )
}
