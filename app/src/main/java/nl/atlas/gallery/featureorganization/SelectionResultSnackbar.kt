package nl.atlas.gallery.featureorganization

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.clickable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import nl.atlas.gallery.featuredesign.AtlasTokens
import kotlinx.coroutines.delay

/** How long a selection result stays up before the accessibility adjustment. */
enum class SelectionResultDuration(val millis: Long) { SHORT(4_000L), LONG(8_000L) }

/** One result of a batch selection action. [generation] is unique per [SelectionResultMessages.show]. */
data class SelectionResultMessage(
    val text: String,
    val duration: SelectionResultDuration,
    val generation: Long,
    val shownAtMillis: Long,
    val retryMediaLocation: Boolean = false,
    /** ORG-2 (#1568): Undo for album changes, which have an exact inverse. Never saved across recreation. */
    val action: SelectionResultAction? = null,
    /** #1854: a second way on from the same result (Undo and Open Trash). */
    val secondAction: SelectionResultAction? = null,
    /** #2198: a move to Trash. It leaves when a page that lists the Trash row opens. */
    val movedToTrash: Boolean = false,
    /** #1648: not a result but the one offer after it. Never saved: it comes once. */
    val passing: Boolean = false
)

/** One button on a result. Only offered where the inverse is real and tested. */
class SelectionResultAction(val label: String, val testTag: String, val onClick: () -> Unit)

/**
 * #365 DESIGN-10c: the single, replace-only queue for selection batch results
 * (Trash, Copy/Move, Share, Favourite). A new result replaces the visible one
 * at once and restarts its timer; there is never a queue or a second message.
 * Results are statements of what already happened. File operations carry no
 * Undo (no tested inverse); album list changes (ORG-2) carry an exact Undo.
 * A location warning (#1460) offers only a future-copy consent retry.
 */
@Stable
class SelectionResultMessages(private val now: () -> Long = { System.nanoTime() / 1_000_000L }) {
    companion object {
        /** Save one outcome with its original monotonic timestamp, never a fresh timeout. */
        val Saver: Saver<SelectionResultMessages, List<Any>> = Saver(
            save = { messages ->
                messages.current?.takeUnless { it.passing }?.let { message ->
                    listOf(message.text, message.duration.name, message.generation,
                        message.shownAtMillis, message.retryMediaLocation, message.movedToTrash)
                } ?: emptyList()
            },
            restore = { values ->
                SelectionResultMessages().apply {
                    if (values.size in 4..6) {
                        val text = values[0] as String
                        val duration = SelectionResultDuration.valueOf(values[1] as String)
                        val generation = values[2] as Long
                        val shownAtMillis = values[3] as Long
                        if (text.isNotBlank() && generation > 0 && shownAtMillis >= 0) {
                            lastGeneration = generation
                            current = SelectionResultMessage(text, duration, generation,
                                shownAtMillis, values.getOrNull(4) == true,
                                movedToTrash = values.getOrNull(5) == true)
                        }
                    }
                }
            }
        )
    }

    var current: SelectionResultMessage? by mutableStateOf(null)
        private set
    private var lastGeneration = 0L

    fun show(
        text: String,
        duration: SelectionResultDuration = SelectionResultDuration.LONG,
        action: SelectionResultAction? = null,
        retryMediaLocation: Boolean = false,
        secondAction: SelectionResultAction? = null,
        movedToTrash: Boolean = false,
        passing: Boolean = false
    ) {
        require(text.isNotBlank()) { "A selection result needs text" }
        current = SelectionResultMessage(text, duration, ++lastGeneration, now(), retryMediaLocation, action,
            secondAction, movedToTrash, passing)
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
/** Quiet Frame v3: 22 dp for secondary surfaces. */
val SelectionResultCornerRadius = 22.dp
private val SelectionResultSideMargin = 16.dp

/**
 * #2198: Collections and Albums end in the Hidden and Trash rows, and a result card sits right
 * on top of them. For its 6 to 8 seconds the card took every tap meant for the row. On a page
 * with those rows, "Moved to Trash" and "Hidden" therefore leave at once: the items are one tap
 * away there, with Restore or Unhide. Every other result, and these two on every other page,
 * keep their full time. Delete folder keeps its card too: it carries its own Open Trash.
 */
@Composable
fun ResultsGiveWayToTheirRows(selection: SelectionResultMessages, hidden: HiddenUndoMessages) {
    val trashed = selection.current?.takeIf { it.movedToTrash }?.generation
    val hid = hidden.current?.takeIf { it.hidItems }?.generation
    SideEffect {
        trashed?.let(selection::dismiss)
        hid?.let(hidden::dismiss)
    }
}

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
            containsControls = message.action != null || message.retryMediaLocation) ?: message.duration.millis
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
            // BRAND-V10 (#794, Quiet Frame v3): a quiet 22 dp mist secondary surface with ink
            // text and the one lapis text action, replacing the off-palette inverse surface.
            // A low shadow keeps it apart from photos and the white ground; it never blocks.
            shape = RoundedCornerShape(SelectionResultCornerRadius),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 0.dp,
            shadowElevation = 3.dp
        ) {
            if (message.retryMediaLocation) {
                // #1460: the retry label is long. Its action goes on its own line, so
                // neither the result nor the action is squeezed at 200 % font.
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        message.text,
                        Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp)
                            .testTag("atlas-selection-result-text"),
                        style = MaterialTheme.typography.bodyLarge,
                        textAlign = TextAlign.Start
                    )
                    TextButton(
                        onClick = { if (messages.takeLocationRetry(message.generation)) onRetryLocation() },
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.primary),
                        modifier = Modifier.padding(start = 12.dp, end = 8.dp, bottom = 4.dp)
                            .heightIn(min = AtlasTokens.Spacing.MinimumTarget)
                            .testTag("atlas-selection-location-retry")
                    ) { Text("Retry location access") }
                }
            } else if (message.action != null && message.secondAction != null) {
                // Two actions go under the text, so neither squeezes the result at 200 % font.
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        message.text,
                        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp)
                            .testTag("atlas-selection-result-text"),
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Row(Modifier.padding(start = 12.dp, end = 8.dp, bottom = 4.dp)) {
                        listOf(message.secondAction, message.action).forEach { action ->
                            TextButton(
                                onClick = { messages.dismiss(message.generation); action.onClick() },
                                colors = ButtonDefaults.textButtonColors(
                                    contentColor = MaterialTheme.colorScheme.primary),
                                modifier = Modifier.heightIn(min = AtlasTokens.Spacing.MinimumTarget)
                                    .widthIn(min = AtlasTokens.Spacing.MinimumTarget)
                                    .testTag(action.testTag)
                            ) { Text(action.label) }
                        }
                    }
                }
            } else Row(verticalAlignment = Alignment.CenterVertically) {
                // Wraps instead of ellipsizing: a cut-off partial result could read as a full success.
                Text(
                    message.text,
                    Modifier.weight(1f, fill = false)
                        .padding(start = 20.dp, end = if (message.action == null) 20.dp else 4.dp, top = 14.dp,
                            bottom = 14.dp)
                        .testTag("atlas-selection-result-text"),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = if (message.action == null) TextAlign.Center else TextAlign.Start
                )
                message.action?.let { action ->
                    TextButton(
                        onClick = { messages.dismiss(message.generation); action.onClick() },
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.primary),
                        // The node itself is 48 dp; Material's TextButton node is only 40 dp tall.
                        modifier = Modifier.padding(end = 4.dp)
                            .heightIn(min = AtlasTokens.Spacing.MinimumTarget)
                            .widthIn(min = AtlasTokens.Spacing.MinimumTarget)
                            .testTag(action.testTag)
                    ) { Text(action.label) }
                }
            }
        }
    }
}


/** Most lines a cue may take (brief rev 2 item 5: two at 200 % font when it fits). */
const val GestureTipMaxLines = 2
/** A cue may use at most this share of the height it is given, so it never covers controls. */
const val GestureTipMaxHeightShare = 1f / 3f

/**
 * True when a measured cue fits safely above the slab: at most [GestureTipMaxLines] lines
 * and at most [GestureTipMaxHeightShare] of the available height. A cue that fails is
 * deferred (never painted, never marked shown).
 */
fun gestureTipFits(lines: Int, heightPx: Int, availableHeightPx: Int): Boolean =
    lines in 1..GestureTipMaxLines &&
        (availableHeightPx == androidx.compose.ui.unit.Constraints.Infinity ||
            heightPx <= availableHeightPx * GestureTipMaxHeightShare)

/**
 * A lower-priority hint in the existing result slot, never a second overlay: the approved
 * static 20-24 dp [glyph] (#1650 item 2) and one sentence that may wrap to two lines.
 * A cue that cannot fit safely calls [onDoesNotFit] instead of painting, so it consumes
 * neither tip history nor the session quota.
 */
@Composable
fun GestureTipInSelectionSlot(
    messages: SelectionResultMessages,
    tip: String?,
    onActuallyShown: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onRetryLocation: () -> Unit = {},
    glyph: ImageVector? = null,
    onDoesNotFit: () -> Unit = {}
) {
    if (messages.current != null) {
        SelectionResultSnackbarHost(messages, modifier, onRetryLocation)
        return
    }
    if (tip == null) return
    // A composition pass alone is not proof that the shared slot was painted.
    // Draw only updates the draw acknowledgement; the state callback runs from an effect.
    var paintedGeneration by remember(tip) { mutableLongStateOf(0L) }
    var fits by remember(tip) { mutableStateOf(true) }
    val lines = remember(tip) { intArrayOf(0) }
    LaunchedEffect(paintedGeneration) {
        if (paintedGeneration > 0L) onActuallyShown()
    }
    // The value it was started for: an effect can start after the first measure has already said no.
    val tooTall = !fits
    LaunchedEffect(tooTall) {
        if (tooTall) onDoesNotFit()
    }
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(tip) {
        // TalkBack users get Android's recommended (longer) reading time.
        delay(accessibility?.calculateRecommendedTimeoutMillis(4_000L, containsIcons = glyph != null,
            containsText = true, containsControls = false) ?: 4_000L)
        onDismiss()
    }
    Layout(
        content = {
            Box(
                Modifier.fillMaxWidth().padding(
                    start = SelectionResultSideMargin, end = SelectionResultSideMargin,
                    bottom = SelectionResultBarClearance),
                contentAlignment = Alignment.BottomCenter
            ) {
                Surface(
                    modifier = Modifier.widthIn(max = SelectionResultMaxWidth)
                        .drawWithContent {
                            drawContent()
                            if (paintedGeneration == 0L) paintedGeneration = 1L
                        }
                        .testTag("atlas-gesture-tip")
                        .clickable(onClick = onDismiss)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    // The same Quiet Frame v3 mist surface as every other result in this slot.
                    shape = RoundedCornerShape(SelectionResultCornerRadius),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    tonalElevation = 0.dp,
                    shadowElevation = 3.dp
                ) {
                    Row(
                        Modifier.heightIn(min = AtlasTokens.Spacing.MinimumTarget)
                            .padding(start = if (glyph != null) 16.dp else 20.dp, end = 20.dp,
                                top = 14.dp, bottom = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (glyph != null) {
                            // Static: no entrance, pulse or loop (Quiet Frame v3, reduced motion).
                            Icon(glyph, contentDescription = null,
                                modifier = Modifier.size(GestureTipGlyphSize).testTag("atlas-gesture-tip-glyph"),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(
                            text = tip,
                            modifier = Modifier.weight(1f, fill = false).testTag("atlas-gesture-tip-text"),
                            style = MaterialTheme.typography.bodyLarge,
                            textAlign = if (glyph != null) TextAlign.Start else TextAlign.Center,
                            onTextLayout = { lines[0] = it.lineCount }
                        )
                    }
                }
            }
        },
        modifier = modifier
    ) { measurables, constraints ->
        val placeable = measurables.first().measure(constraints.copy(minHeight = 0))
        val ok = gestureTipFits(lines[0], placeable.height, constraints.maxHeight)
        if (!ok) {
            if (fits) fits = false
            layout(0, 0) {}
        } else {
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        }
    }
}

/** Brief rev 2: a static 20-24 dp glyph. */
val GestureTipGlyphSize = 22.dp
