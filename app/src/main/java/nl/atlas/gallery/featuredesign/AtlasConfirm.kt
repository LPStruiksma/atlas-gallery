package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog

/**
 * Presentation for an existing app-owned irreversible question; never comes on top of Android's own.
 * ONE-14C (#1900): [modifier], [confirmTag] and [cancelTag] let a caller that folds its own
 * dialog into this shared one keep its test tags; existing callers are unchanged.
 */
@Composable
fun AtlasConfirm(question: String, consequence: String, actionLabel: String,
    onConfirm: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier,
    confirmTag: String? = null, cancelTag: String? = null, cancelLabel: String = "Cancel",
    /** A way to read more, between the words and the buttons. */
    more: (@Composable () -> Unit)? = null) {
    // The dialog window provides its own density and direction; keep the caller's (font scale, RTL).
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    Dialog(onDismissRequest = onDismiss) {
      CompositionLocalProvider(LocalDensity provides density, LocalLayoutDirection provides direction) {
        Surface(modifier = modifier, shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface) {
            Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // Long words scroll; the two answers stay in view, also with the phone on its side.
                Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(question, style = MaterialTheme.typography.headlineSmall)
                    Text(consequence, style = MaterialTheme.typography.bodyLarge)
                    more?.invoke()
                }
                Button(onClick = onConfirm, modifier = Modifier.fillMaxWidth().heightIn(min = AtlasSpace.MinimumTarget)
                    .then(if (confirmTag != null) Modifier.testTag(confirmTag) else Modifier)) {
                    Text(actionLabel)
                }
                TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = AtlasSpace.MinimumTarget)
                    .then(if (cancelTag != null) Modifier.testTag(cancelTag) else Modifier)) {
                    Text(cancelLabel)
                }
            }
        }
      }
    }
}
