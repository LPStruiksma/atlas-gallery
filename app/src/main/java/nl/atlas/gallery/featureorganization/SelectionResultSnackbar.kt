package nl.atlas.gallery.featureorganization

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** How long a selection result stays up before the accessibility adjustment. */
enum class SelectionResultDuration(val millis: Long) { SHORT(4_000L), LONG(8_000L) }

/** One result of a batch selection action. [generation] is unique per [SelectionResultMessages.show]. */
data class SelectionResultMessage(
    val text: String,
    val duration: SelectionResultDuration,
    val generation: Long,
    val shownAtMillis: Long,
    val retryMediaLocation: Boolean = false
)

/**
 * #365 DESIGN-10c: the single, replace-only queue for selection batch results
 * (Trash, Copy/Move, Share, Favourite). A new result replaces the visible one
 * at once and restarts its timer; there is never a queue or a second message.
 * Results are statements of what already happened. Only a location warning
 * offers a future-copy consent retry, never replay or Undo.
 */
@Stable
class SelectionResultMessages(private val now: () -> Long = { System.nanoTime() / 1_000_000L }) {
    companion object {
        /** Save one outcome with its original monotonic timestamp, never a fresh timeout. */
        val Saver: Saver<SelectionResultMessages, List<Any>> = Saver(
            save = { messages ->
                messages.current?.let { message ->
                    listOf(message.text, message.duration.name, message.generation,
                        message.shownAtMillis, message.retryMediaLocation)
                } ?: emptyList()
            },
            restore = { values ->
                SelectionResultMessages().apply {
                    if (values.size == 4 || values.size == 5) {
                        val text = values[0] as String
                        val duration = SelectionResultDuration.valueOf(values[1] as String)
                        val generation = values[2] as Long
                        val shownAtMillis = values[3] as Long
                        if (text.isNotBlank() && generation > 0 && shownAtMillis >= 0) {
                            lastGeneration = generation
                            current = SelectionResultMessage(text, duration, generation,
                                shownAtMillis, values.getOrNull(4) == true)
                        }
                    }
                }
            }
        )
    }

    var current: SelectionResultMessage? by mutableStateOf(null)
        private set
    private var lastGeneration = 0L

    fun show(text: String, duration: SelectionResultDuration = SelectionResultDuration.LONG,
        retryMediaLocation: Boolean = false) {
        require(text.isNotBlank()) { "A selection result needs text" }
        current = SelectionResultMessage(text, duration, ++lastGeneration, now(), retryMediaLocation)
    }

    /** Consume only the current warning; stale or duplicate taps do nothing. */
    fun takeLocationRetry(generation: Long): Boolean {
        val message = current ?: return false
        if (message.generation != generation || !message.retryMediaLocation) return false
        current = null
        return true
    }

    /** Clears [generation] only: an older timer never removes a newer result. */
    fun dismiss(generation: Long) {
        if (current?.generation == generation) current = null
    }

    /** Time left for [message] of [timeoutMillis], so a result shown while hidden never lingers. */
    fun remainingMillis(message: SelectionResultMessage, timeoutMillis: Long): Long =
        (timeoutMillis - (now() - message.shownAtMillis)).coerceAtLeast(0L)
}

/**
 * Extra clearance on top of the bars' own 8 dp top padding, so the snackbar's
 * bottom edge sits 14 dp (inside the 12–16 dp brief) above the visible pill.
 * Material 3's Scaffold places its snackbar slot on top of whichever bottom
 * bar is measured (selection pill or nav pill) and above the system navigation
 * inset when no bar is shown, so the anchor follows the live pill by itself.
 */
val SelectionResultBarClearance = 6.dp
val SelectionResultMaxWidth = 352.dp
private val SelectionResultSideMargin = 16.dp

/** Goes in the app Scaffold's `snackbarHost` slot; draws nothing while there is no result. */
@Composable
fun SelectionResultSnackbarHost(messages: SelectionResultMessages, modifier: Modifier = Modifier,
    onRetryLocation: () -> Unit = {}) {
    val message = messages.current ?: return
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(message.generation) {
        // TalkBack users get Android's recommended (longer) reading time.
        val timeout = accessibility?.calculateRecommendedTimeoutMillis(
            message.duration.millis, containsIcons = false, containsText = true,
            containsControls = message.retryMediaLocation) ?: message.duration.millis
        delay(messages.remainingMillis(message, timeout))
        messages.dismiss(message.generation)
    }
    Box(
        modifier.fillMaxWidth()
            .padding(start = SelectionResultSideMargin, end = SelectionResultSideMargin,
                bottom = SelectionResultBarClearance),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            modifier = Modifier.widthIn(max = SelectionResultMaxWidth)
                .testTag("atlas-selection-result")
                .semantics { liveRegion = LiveRegionMode.Polite },
            // One UI: a fully rounded, compact inverse-surface message.
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            shadowElevation = 6.dp
        ) {
            // Wraps instead of ellipsizing: a cut-off partial result could read as a full success.
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    message.text,
                    Modifier.padding(horizontal = 20.dp, vertical = 14.dp)
                        .testTag("atlas-selection-result-text"),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center
                )
                if (message.retryMediaLocation) {
                    TextButton(
                        onClick = { if (messages.takeLocationRetry(message.generation)) onRetryLocation() },
                        modifier = Modifier.testTag("atlas-selection-location-retry"),
                        colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.inversePrimary)
                    ) { Text("Retry location access") }
                }
            }
        }
    }
}
