package nl.atlas.gallery

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.StateFlow
import nl.atlas.gallery.featuredesign.AtlasTokens
import nl.atlas.gallery.featureplaces.SameSpotResult
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/**
 * SAME-SPOT (#1774): "You stood here before". The host answers, off the main
 * thread, which earlier days have a photo taken at the same spot, and opens
 * a visit above this viewer. Null hides the feature (external, secure and
 * same-spot viewers never get one, so a visit never chains to another set).
 */
class ViewerSameSpot(
    /** Bumps when more photo positions are known; the viewer asks again. */
    val revision: StateFlow<Long>,
    val find: suspend (MediaRecord) -> SameSpotResult?,
    val openVisit: (SameSpotResult, MediaRecord) -> Unit
)

/** "You stood here before": the one title, in the chrome line and the Details section. */
internal const val SAME_SPOT_TITLE = "You stood here before"

/** "3 visits", "1 visit". */
internal fun sameSpotCountLabel(count: Int): String = if (count == 1) "1 visit" else "$count visits"

/** "In 2019, 2022 and 2024": the distinct years of the shown visits, oldest first. */
internal fun sameSpotYearsLine(takenAtMillis: List<Long>, zone: ZoneId = ZoneId.systemDefault()): String {
    val years = takenAtMillis.map { Instant.ofEpochMilli(it).atZone(zone).year }.distinct().sorted()
    if (years.isEmpty()) return ""
    val words = years.map(Int::toString)
    return "In " + if (words.size == 1) words[0]
        else words.dropLast(1).joinToString(", ") + " and " + words.last()
}

internal fun sameSpotYear(takenAtMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    Instant.ofEpochMilli(takenAtMillis).atZone(zone).year.toString()

/** Day and month in the phone's locale ("14 August", "August 14", "14 augustus"). */
internal fun sameSpotDayLabel(takenAtMillis: Long, locale: Locale = Locale.getDefault(),
                              zone: ZoneId = ZoneId.systemDefault()): String {
    val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, "dMMMM")
    return java.time.format.DateTimeFormatter.ofPattern(pattern, locale)
        .format(Instant.ofEpochMilli(takenAtMillis).atZone(zone))
}

/** TalkBack for one visit: "14 August 2019, earlier visit". */
internal fun sameSpotVisitDescription(takenAtMillis: Long, locale: Locale = Locale.getDefault(),
                                      zone: ZoneId = ZoneId.systemDefault()): String =
    "${sameSpotDayLabel(takenAtMillis, locale, zone)} ${sameSpotYear(takenAtMillis, zone)}, earlier visit"

/** The visit viewer's label: "Same spot" over "August 2019". */
internal fun sameSpotMonthLabel(takenAtMillis: Long, locale: Locale = Locale.getDefault(),
                                zone: ZoneId = ZoneId.systemDefault()): String {
    val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, "MMMMyyyy")
    return java.time.format.DateTimeFormatter.ofPattern(pattern, locale)
        .format(Instant.ofEpochMilli(takenAtMillis).atZone(zone))
}

private val VISIT_THUMB_RADIUS = 4.dp
private const val VISIT_THUMB_PIXELS = 144
private const val VISIT_TILE_PIXELS = 360

/**
 * The chrome line above the filmstrip (frame 01): type on the existing
 * scrim and up to three visit photos, no box, card or icon. The words open
 * Details; each photo opens its visit. At large font the words take the
 * whole width and the photos move to a second line with the years.
 */
@Composable
internal fun SameSpotChromeRow(
    result: SameSpotResult,
    onOpenDetails: () -> Unit,
    onOpenVisit: (MediaRecord) -> Unit,
    modifier: Modifier = Modifier
) {
    val years = remember(result) { sameSpotYearsLine(result.shown.map { it.takenAtMillis }) }
    val large = LocalDensity.current.fontScale > 1.3f
    val titleStyle = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp,
        lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)
    val yearsStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp, lineHeight = 17.sp)
    @Composable
    fun Words(withYears: Boolean, wordsModifier: Modifier) {
        Column(wordsModifier
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClickLabel = "Open details", onClick = onOpenDetails)
            .semantics(mergeDescendants = true) {
                contentDescription = "$SAME_SPOT_TITLE, ${years.replaceFirstChar { it.lowercase() }}"
            }
            .padding(vertical = 4.dp)
            .testTag("atlas-same-spot-chrome-words"),
            verticalArrangement = Arrangement.Center) {
            Text(SAME_SPOT_TITLE, style = titleStyle, color = Color.White)
            if (withYears) Text(years, style = yearsStyle,
                color = AtlasTokens.Colors.Dark.OnBrandSecondary)
        }
    }
    @Composable
    fun Thumbs() {
        Row {
            result.shown.forEachIndexed { index, visit ->
                Box(Modifier.size(48.dp)
                    .semantics { contentDescription = sameSpotVisitDescription(visit.takenAtMillis) }
                    .clickable(role = Role.Button) { onOpenVisit(visit) }
                    .testTag("atlas-same-spot-chrome-visit-$index"),
                    contentAlignment = Alignment.Center) {
                    MediaPreview(visit, Modifier.size(40.dp).clip(RoundedCornerShape(VISIT_THUMB_RADIUS))
                        .clearAndSetSemantics {}, ContentScale.Crop, VISIT_THUMB_PIXELS)
                }
            }
        }
    }
    if (!large) {
        Row(modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(min = 56.dp)
            .testTag("atlas-same-spot-chrome"),
            verticalAlignment = Alignment.CenterVertically) {
            Words(withYears = true, wordsModifier = Modifier.weight(1f).padding(start = 4.dp))
            Spacer(Modifier.width(8.dp))
            Thumbs()
        }
    } else {
        Column(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            .testTag("atlas-same-spot-chrome")) {
            Words(withYears = false, wordsModifier = Modifier.fillMaxWidth().padding(start = 4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Thumbs()
                Spacer(Modifier.width(12.dp))
                Text(years, style = yearsStyle, color = AtlasTokens.Colors.Dark.OnBrandSecondary,
                    modifier = Modifier.weight(1f).clearAndSetSemantics {})
            }
        }
    }
}

/**
 * The Details section (frames 02, 03): a rule, the title with the real count,
 * then the visits oldest first. Three or two columns at normal font, one row
 * per visit at large font so long localized dates never squeeze.
 */
@Composable
internal fun SameSpotDetailsSection(
    result: SameSpotResult,
    onOpenVisit: (MediaRecord) -> Unit,
    enabled: Boolean
) {
    val large = LocalDensity.current.fontScale > 1.3f
    val ink = MaterialTheme.colorScheme.onSurface
    val ink2 = MaterialTheme.colorScheme.onSurfaceVariant
    val titleStyle = MaterialTheme.typography.headlineSmall.copy(fontSize = 18.sp,
        lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
    val yearStyle = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp,
        lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)
    val dayStyle = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp, lineHeight = 17.sp)
    val count = sameSpotCountLabel(result.visits.size)
    Column(Modifier.fillMaxWidth().testTag("atlas-details-same-spot")) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(16.dp))
        val headingModifier = Modifier.semantics(mergeDescendants = true) {
            heading(); contentDescription = "$SAME_SPOT_TITLE, $count"
        }.testTag("atlas-details-same-spot-title")
        if (!large) {
            Row(headingModifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                Text(SAME_SPOT_TITLE, style = titleStyle, color = ink, modifier = Modifier.weight(1f))
                Text(count, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                    color = ink2, modifier = Modifier.padding(start = 12.dp, bottom = 2.dp))
            }
        } else {
            Column(headingModifier.fillMaxWidth()) {
                Text(SAME_SPOT_TITLE, style = titleStyle, color = ink)
                Text(count, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp), color = ink2)
            }
        }
        Spacer(Modifier.height(10.dp))
        fun visitModifier(index: Int, visit: MediaRecord): Modifier = Modifier
            .clickable(enabled = enabled, role = Role.Button) { onOpenVisit(visit) }
            .semantics(mergeDescendants = true) {
                contentDescription = sameSpotVisitDescription(visit.takenAtMillis)
            }
            .testTag("atlas-details-same-spot-visit-$index")
        if (!large) {
            val n = result.shown.size
            val columns = if (n >= 3) 3 else 2
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                result.shown.forEachIndexed { index, visit ->
                    Column(visitModifier(index, visit).weight(1f).heightIn(min = 48.dp)) {
                        MediaPreview(visit, Modifier.fillMaxWidth()
                            .aspectRatio(if (columns == 3) 4f / 3f else 1.6f)
                            .clip(RoundedCornerShape(VISIT_THUMB_RADIUS)).clearAndSetSemantics {},
                            ContentScale.Crop, VISIT_TILE_PIXELS)
                        Spacer(Modifier.height(8.dp))
                        Text(sameSpotYear(visit.takenAtMillis), style = yearStyle, color = ink)
                        Text(sameSpotDayLabel(visit.takenAtMillis), style = dayStyle, color = ink2)
                    }
                }
                // One visit keeps the two-column width; it is never stretched full width.
                repeat(columns - n) { Spacer(Modifier.weight(1f)) }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                result.shown.forEachIndexed { index, visit ->
                    Row(visitModifier(index, visit).fillMaxWidth().heightIn(min = 78.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        MediaPreview(visit, Modifier.size(width = 104.dp, height = 78.dp)
                            .clip(RoundedCornerShape(VISIT_THUMB_RADIUS)).clearAndSetSemantics {},
                            ContentScale.Crop, VISIT_TILE_PIXELS)
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text(sameSpotYear(visit.takenAtMillis), style = yearStyle, color = ink)
                            Text(sameSpotDayLabel(visit.takenAtMillis), style = dayStyle, color = ink2)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}
