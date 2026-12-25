package nl.atlas.gallery.featuregrid

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.flow.first
import nl.atlas.gallery.featuredesign.AtlasHeaderPart
import nl.atlas.gallery.featuredesign.OpenHeaderHeight
import nl.atlas.gallery.featuredesign.scrolledFromTop

/** State is scoped to the exact mounted Pictures catalogue. No fling of the
 * underlying gallery is launched for a gesture that moved the atlas. */
internal class PicturesAtlasPullController(
    initialHeight: Float,
    alreadyUsed: Boolean,
    private val authorized: () -> Boolean,
    private val markUsed: () -> Unit
) {
    var fraction by mutableFloatStateOf(0f)
        private set
    var used by mutableStateOf(alreadyUsed)
        private set
    var heightPx = initialHeight
    private var pulling = false
    private var handled = false
    private var multiTouch = false

    fun startPointer() {
        multiTouch = false
        handled = false
        pulling = false
    }

    fun drag(delta: Float): Float {
        if (multiTouch || (fraction == 0f && (delta <= 0f || !authorized()))) return 0f
        val step = atlasPull(fraction, delta, heightPx)
        if (step.consumed != 0f) {
            pulling = true
            handled = true
            fraction = step.fraction
        }
        return step.consumed
    }

    fun open() {
        if (!authorized()) { close(); return }
        fraction = 1f
        if (!used) {
            used = true
            markUsed()
        }
    }

    fun close() {
        fraction = 0f
        pulling = false
    }

    fun settle() {
        if (!pulling) return
        pulling = false
        if (atlasPullOpens(fraction)) open() else close()
    }

    fun cancelPointer() {
        if (pulling) close()
        pulling = false
    }

    fun onMultiTouch() {
        multiTouch = true
        cancelPointer()
    }

    fun consumeFling(): Boolean {
        val consume = handled
        settle()
        handled = false
        return consume
    }
}

/** Observe, but do not consume, pointer events: the grid keeps its existing
 * pinch, selection and scrub recognizers. Only unconsumed top-pull reaches us. */
@Composable
internal fun Modifier.picturesAtlasPull(
    controller: PicturesAtlasPullController,
    canStart: () -> Boolean
): Modifier {
    val canStartCurrent by rememberUpdatedState(canStart)
    val connection = remember(controller) { object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput || controller.fraction == 0f) return Offset.Zero
            return Offset(0f, controller.drag(available.y))
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput || available.y <= 0f || !canStartCurrent()) return Offset.Zero
            return Offset(0f, controller.drag(available.y))
        }

        override suspend fun onPreFling(available: Velocity): Velocity =
            if (controller.consumeFling()) Velocity(0f, available.y) else Velocity.Zero

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            controller.settle()
            return Velocity.Zero
        }
    } }
    return this.pointerInput(controller) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            controller.startPointer()
            var ended = false
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                    if (event.changes.count { it.pressed } > 1) controller.onMultiTouch()
                    ended = event.changes.none { it.pressed }
                } while (!ended)
                controller.settle()
            } finally {
                if (!ended) controller.cancelPointer()
            }
        }
    }
    .nestedScroll(connection)
}

/**
 * The hint is a part of the header, so it leaves with the photos (#2353). It comes and goes only
 * while the page is at its top: anywhere else the photos would jump, or keep room for nothing.
 */
@Composable
internal fun PicturesAtlasHintAtTop(grid: LazyGridState, header: OpenHeaderHeight, wanted: Boolean, hidden: Boolean) {
    remember(header, wanted) {
        if (!Snapshot.withoutReadObservation { grid.scrolledFromTop() }) header.hasHint = wanted
    }
    LaunchedEffect(header, wanted) {
        snapshotFlow { grid.scrolledFromTop() }.first { !it }
        header.hasHint = wanted
    }
    if (header.hasHint && !hidden) AtlasHeaderPart { PicturesAtlasHint() }
}

@Composable
private fun PicturesAtlasHint() {
    Text("Pull down for your atlas",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .testTag("pictures-atlas-hint"))
}

@Composable
internal fun PicturesAtlasMonthPanel(
    controller: PicturesAtlasPullController,
    months: AtlasMonths?,
    topInset: Dp,
    onMonth: (AtlasJumpTarget) -> Unit
) {
    val showing by remember(controller) { derivedStateOf { controller.fraction > 0f } }
    val fullyOpen by remember(controller) { derivedStateOf { controller.fraction == 1f } }
    BackHandler(enabled = showing) { controller.close() }
    if (!showing) return

    Box(Modifier.fillMaxWidth().padding(top = topInset).clipToBounds()) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = 232.dp)
                .graphicsLayer { translationY = (controller.fraction - 1f) * size.height }
                .onSizeChanged { if (it.height > 0) controller.heightPx = it.height.toFloat() }
                .clip(RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .pointerInput(controller) {
                    detectVerticalDragGestures(
                        onDragEnd = { controller.settle() },
                        onDragCancel = { controller.cancelPointer() }
                    ) { change, amount ->
                        change.consume()
                        controller.drag(amount)
                    }
                }
                .testTag("pictures-atlas-months")
                .padding(vertical = 12.dp)
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text(months?.year?.toString() ?: "Your atlas",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface)
                Text("Close", color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.heightIn(min = 48.dp)
                        .clickable(role = Role.Button) { controller.close() }
                        .padding(horizontal = 12.dp, vertical = 12.dp)
                        .testTag("pictures-atlas-close"))
            }
            if (months == null) {
                Text("Arranging months…", Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.onSurface)
            } else {
                val max = months.months.maxOf { it.photoCount }.coerceAtLeast(1)
                val locale = Locale.getDefault()
                val numbers = remember(locale) { NumberFormat.getIntegerInstance(locale) }
                for (row in months.months.chunked(6)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                        for (month in row) {
                            val name = Month.of(month.month).getDisplayName(TextStyle.FULL, locale)
                            val shortName = Month.of(month.month).getDisplayName(TextStyle.SHORT, locale)
                            val count = numbers.format(month.photoCount)
                            val target = month.target
                            val current = month.month == months.currentMonth
                            Column(
                                Modifier.weight(1f).heightIn(min = 80.dp)
                                    .semantics(mergeDescendants = true) {
                                        contentDescription = "$name, $count photos" +
                                            if (current) ", current month" else ""
                                    }
                                    .clickable(enabled = target != null && fullyOpen,
                                        role = Role.Button) { target?.let(onMonth) }
                                    .testTag("pictures-atlas-month-${month.month}")
                                    .padding(horizontal = 2.dp, vertical = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(Modifier.height(32.dp), contentAlignment = Alignment.BottomCenter) {
                                    Box(Modifier.width(10.dp)
                                        .height((2f + 30f * month.photoCount.toFloat() / max).dp)
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(if (month.photoCount == 0)
                                            MaterialTheme.colorScheme.outlineVariant else MaterialTheme.colorScheme.primary))
                                }
                                Box(Modifier.then(if (current) Modifier.clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primaryContainer)
                                    else Modifier).padding(horizontal = 2.dp, vertical = 2.dp)) {
                                    Text(shortName, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (current) MaterialTheme.colorScheme.onPrimaryContainer
                                            else MaterialTheme.colorScheme.onSurface)
                                }
                                Text(count, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}
