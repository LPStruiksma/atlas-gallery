package nl.atlas.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.TimeZone
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featuredesign.LocalAtlasDark

/*
 * DESIGN-8 (#142): the parts the Editorial sheet adds to the existing Details
 * rows (ViewerDetailsSheet.kt): the handle, the date line over the headline,
 * and "More from this evening". Facts that are not known are left out.
 */

/** The two lines at the top of the sheet; null lines are not drawn. */
internal data class ViewerSheetTitle(val dateLine: String?, val headline: String, val headlineIsDate: Boolean)

/** Place, else the date, else the file name ([name] is never blank). A line never repeats the headline. */
internal fun viewerSheetTitle(place: String?, captureMillis: Long?, name: String): ViewerSheetTitle {
    val at = captureMillis?.let(::Date)
    return when {
        !place.isNullOrBlank() -> ViewerSheetTitle(at?.let {
            DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.SHORT).format(it) }, place.trim(), false)
        at != null -> ViewerSheetTitle(DateFormat.getTimeInstance(DateFormat.SHORT).format(at),
            DateFormat.getDateInstance(DateFormat.LONG).format(at), true)
        else -> ViewerSheetTitle(null, name, false)
    }
}

/** Date and time in brand text over the 32 sp headline, which stops growing at 130 % text. */
@Composable
internal fun ViewerSheetHeader(
    title: ViewerSheetTitle,
    /** Long-press copy and tap for one shown line, from the Details rows. */
    lineModifier: Modifier.(line: String, isDate: Boolean) -> Modifier = { _, _ -> this },
    openDay: (@Composable () -> Unit)? = null
) {
    val brand = if (LocalAtlasDark.current) AtlasTokens.Colors.Dark.BrandText else AtlasTokens.Colors.Light.BrandText
    val density = LocalDensity.current
    val dateTag = Modifier.testTag("atlas-details-capture-date")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            title.dateLine?.let { line ->
                Text(line, color = brand,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp, lineHeight = 17.sp),
                    modifier = Modifier.lineModifier(line, true)
                        .then(if (title.headlineIsDate) Modifier.testTag("atlas-details-capture-time") else dateTag))
                Spacer(Modifier.height(2.dp))
            }
            CompositionLocalProvider(LocalDensity provides
                Density(density.density, density.fontScale.coerceAtMost(VIEWER_LARGE_TEXT))) {
                Text(title.headline, style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.onSurface, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.lineModifier(title.headline, title.headlineIsDate)
                        .semantics { heading() }
                        .then(if (title.headlineIsDate) dateTag else Modifier.testTag("atlas-details-headline")))
            }
        }
        openDay?.invoke()
    }
}

/** The pinned grab bar: a tap hides the sheet, a drag on it ([modifier], from the viewer) moves the sheet. */
@Composable
internal fun ViewerSheetHandle(onHide: () -> Unit, modifier: Modifier = Modifier,
    /** #580: another sheet with the same bar names its own way out. */
    label: String? = null) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(Modifier.size(96.dp, 48.dp).clip(RoundedCornerShape(24.dp))
            .clickable(role = Role.Button, onClick = onHide)
            .semantics { contentDescription = "Hide details"; label?.let { contentDescription = it } }
            .testTag("atlas-viewer-sheet-handle"), contentAlignment = Alignment.Center) {
            Box(Modifier.size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.onSurfaceVariant))
        }
    }
}

/** The text margin of the sheet. */
internal val VIEWER_SHEET_MARGIN = 24.dp

/** A row that scrolls sideways runs through the text margins to the sheet's edges. */
internal fun Modifier.toSheetEdges(): Modifier = layout { measurable, constraints ->
    val margin = VIEWER_SHEET_MARGIN.roundToPx()
    val placeable = measurable.measure(constraints.offset(horizontal = margin * 2))
    layout((placeable.width - margin * 2).coerceAtLeast(0), placeable.height) { placeable.place(-margin, 0) }
}

/** Other items of the open list from the same part of the same day, nearest [LIMIT] around the photo. */
internal class ViewerSameTime(val title: String, val indices: List<Int>) {
    companion object { const val LIMIT = 12 }
}

/** Night runs to 5, morning to 12, afternoon to 18, evening to midnight, all on one calendar day. */
private fun viewerDayPart(millis: Long, calendar: Calendar): Triple<Int, Int, String> {
    calendar.timeInMillis = millis
    val part = when (calendar.get(Calendar.HOUR_OF_DAY)) {
        in 0..4 -> "night"; in 5..11 -> "morning"; in 12..17 -> "afternoon"; else -> "evening"
    }
    return Triple(calendar.get(Calendar.YEAR), calendar.get(Calendar.DAY_OF_YEAR), part)
}

/**
 * Pure (#142): the neighbours of [index] in the viewer's own list that were
 * taken in the same part of the same day. Only the unbroken run around the
 * photo counts, so a list in another order simply has none; null hides the row.
 */
internal fun viewerSameTime(
    items: List<MediaRecord>, index: Int, zone: TimeZone = TimeZone.getDefault()
): ViewerSameTime? {
    val calendar = Calendar.getInstance(zone)
    fun part(i: Int) = items.getOrNull(i)?.takenAtMillis?.takeIf { it > 0L }?.let { viewerDayPart(it, calendar) }
    val here = part(index) ?: return null
    val before = ArrayDeque<Int>()
    val after = ArrayDeque<Int>()
    var down = index - 1
    var up = index + 1
    while (before.size + after.size < ViewerSameTime.LIMIT) {
        val previous = down >= 0 && part(down) == here
        if (previous) before.addFirst(down--)
        val next = before.size + after.size < ViewerSameTime.LIMIT && up < items.size && part(up) == here
        if (next) after.addLast(up++)
        if (!previous && !next) break
    }
    val near = before + after
    return if (near.isEmpty()) null else ViewerSameTime("More from this ${here.third}", near)
}

/**
 * "More from this evening": 72 dp photo tiles; a tap shows that item in this viewer. #2592: the next photo of that
 * evening has nearly the same row, so its tiles stay; only where the row is scrolled to belongs to one [photo].
 */
@Composable
internal fun ViewerSameTimeRow(items: List<MediaRecord>, sameTime: ViewerSameTime, photo: String, onSelect: (Int) -> Unit) {
    val place = key(photo) { rememberLazyListState() }
    Column(Modifier.fillMaxWidth().testTag("atlas-viewer-same-time")) {
        Text(sameTime.title, style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(10.dp))
        LazyRow(Modifier.toSheetEdges(), place, contentPadding = PaddingValues(horizontal = VIEWER_SHEET_MARGIN),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(sameTime.indices, key = { it }) { index ->
                val media = items[index]
                val time = remember(media) {
                    DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(media.takenAtMillis)) }
                Box(Modifier.size(72.dp).clip(RoundedCornerShape(AtlasTokens.Radii.PhotoTile))
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .clickable(role = Role.Button) { onSelect(index) }
                    .semantics { contentDescription = "${if (media.isVideo) "Video" else "Photo"}, $time" }
                    .testTag("atlas-viewer-same-time-$index")) {
                    MediaPreview(media, Modifier.matchParentSize().clearAndSetSemantics {}, ContentScale.Crop,
                        SAME_TIME_TILE_PIXELS)
                }
            }
        }
    }
}

private const val SAME_TIME_TILE_PIXELS = 240

/**
 * The light sheet runs under the navigation bar: while it is open the bar is
 * see-through with dark glyphs. Closing it gives the viewer's black bar back.
 */
@Suppress("DEPRECATION") // The bar colour only matters below Android 15 (edge-to-edge).
@Composable
internal fun ViewerSheetNavigationBar(light: Boolean) {
    val view = LocalView.current
    val window = view.context.viewerHostActivity()?.window ?: return
    DisposableEffect(window, view, light) {
        val controller = WindowCompat.getInsetsController(window, view)
        val oldColor = window.navigationBarColor
        val oldGlyphs = controller.isAppearanceLightNavigationBars
        if (light) {
            window.navigationBarColor = android.graphics.Color.TRANSPARENT
            controller.isAppearanceLightNavigationBars = true
        }
        onDispose {
            if (light) {
                window.navigationBarColor = oldColor
                controller.isAppearanceLightNavigationBars = oldGlyphs
            }
        }
    }
}
