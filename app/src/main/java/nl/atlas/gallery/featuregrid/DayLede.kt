package nl.atlas.gallery.featuregrid

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.ceil
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurecollections.albumCountWords
import nl.atlas.gallery.featuredesign.AtlasDayLede
import nl.atlas.gallery.featureorganization.SelectionCheckCircle

/*
 * EDITORIAL-1 (#2028): the words of the Pictures day page. The headline over the page names the
 * month on screen; each day opens with its number, its weekday and a plain count.
 */

/** The lede over one day: what is drawn, and the one sentence TalkBack reads. */
internal data class DayLedeText(val number: String, val line: String, val count: String, val spoken: String)

/**
 * [showMonth]: nothing above this day says which month it is in (an album's page, or the first day of
 * another month further down Pictures). The year is said only outside the current one. [place] is where
 * the day was ("Sunday, Santorini"), null when that is not known or nothing special.
 */
internal fun dayLedeText(
    epochDay: Long, group: DayGroup, showMonth: Boolean, today: LocalDate, locale: Locale,
    place: String? = null
): DayLedeText {
    val date = LocalDate.ofEpochDay(epochDay)
    val name = when (date) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> date.dayOfWeek.getDisplayName(TextStyle.FULL_STANDALONE, locale).startingLarge(locale)
    }
    val count = albumCountWords(group.photos, group.videos)
    val month = if (!showMonth) null
        else DateTimeFormatter.ofPattern(if (date.year == today.year) "LLLL" else "LLLL yyyy", locale)
            .format(date).startingLarge(locale)
    return DayLedeText(date.dayOfMonth.toString(), listOfNotNull(name, place).joinToString(", "),
        listOfNotNull(month, count).joinToString(" \u00b7 "),
        spoken = listOfNotNull(dayHeadingLabel(epochDay, today, locale), place, count).joinToString(", "))
}

private fun String.startingLarge(locale: Locale) =
    replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }

/** Above and below the lede's text inside its band: more above, so a day stands apart from the one before. */
private val LEDE_ABOVE = 20.dp
private val LEDE_BELOW = 12.dp
/** From this text size on the count may take a second line, and the band is that much higher. */
private const val LEDE_LARGE_TEXT = 1.3f

private fun Density.largeLede() = fontScale > LEDE_LARGE_TEXT

/**
 * Height of the band a day's lede stands in; 0 in an order without dates. Line by line, because Android
 * enlarges small text more than large text.
 */
internal fun dayHeadingPx(density: Density, dated: Boolean): Int = if (!dated) 0 else with(density) {
    // As Compose does it: the size of the letters is enlarged, and the line grows in proportion.
    fun line(sizeSp: Float, heightSp: Float) = ceil(sizeSp.sp.toPx() * heightSp / sizeSp).toInt()
    maxOf(line(44f, 48f), line(14f, 20f) + (if (largeLede()) 2 else 1) * line(15f, 22f)) +
        LEDE_ABOVE.roundToPx() + LEDE_BELOW.roundToPx()
}

/** [selected] is null outside selection; then the band ends in the circle that takes the whole day. */
@Composable
internal fun DayLede(text: DayLedeText, height: Dp, inset: Dp, selected: Boolean?, modifier: Modifier = Modifier) {
    AtlasDayLede(text.number, text.line, text.count, modifier.height(height),
        contentPadding = PaddingValues(start = inset, end = inset, top = LEDE_ABOVE, bottom = LEDE_BELOW),
        countLines = if (LocalDensity.current.largeLede()) 2 else 1,
        spoken = text.spoken) {
        if (selected != null) SelectionCheckCircle(selected, Modifier.padding(start = 12.dp), onPage = true)
    }
}

/** The headline of Pictures' day page: the month on screen, its year and what it holds. */
internal data class PicturesMonth(val name: String, val year: String, val count: String) {
    /** In the slim bar, once the headline has scrolled away. */
    val inBar: String get() = "$name $year"
}

/** Set by the day rows around the header that lies over them; null where the page has its own title. */
internal val LocalPicturesMonth = compositionLocalOf<State<PicturesMonth?>?> { null }

/** The month photo [index] is in, counted over the photos beside it: [items] must be in the order of [dateOf]. */
internal fun picturesMonthAt(
    items: List<MediaRecord>, index: Int, dateOf: (MediaRecord) -> Long, zone: ZoneId, locale: Locale
): PicturesMonth? {
    val millis = items.getOrNull(index)?.let(dateOf) ?: return null
    val first = epochDayOrNull(millis, zone)?.let { LocalDate.ofEpochDay(it).withDayOfMonth(1) } ?: return null
    val from = first.atStartOfDay(zone).toInstant().toEpochMilli()
    val until = first.plusMonths(1).atStartOfDay(zone).toInstant().toEpochMilli()
    var photos = 0
    var videos = 0
    fun counts(at: Int): Boolean {
        val media = items[at]
        if (dateOf(media).let { it < from || it >= until }) return false
        if (media.isVideo) videos++ else photos++
        return true
    }
    var at = index
    while (at >= 0 && counts(at)) at--
    at = index + 1
    while (at < items.size && counts(at)) at++
    return PicturesMonth(DateTimeFormatter.ofPattern("LLLL", locale).format(first).startingLarge(locale),
        first.year.toString(), albumCountWords(photos, videos))
}

/**
 * The headline for the photo at [indexOnScreen] (-1: not known yet), counted once per month. Who reads
 * [value] hears of another month only, not of every row that passes.
 */
internal class MonthOnScreen(
    private val items: List<MediaRecord>, private val indexOnScreen: () -> Int,
    private val dateOf: (MediaRecord) -> Long, private val zone: ZoneId, private val locale: Locale
) : State<PicturesMonth?> {
    private var index = -1
    private var counted: Pair<YearMonth, PicturesMonth?>? = null
    private val month = derivedStateOf {
        index = indexOnScreen()
        items.getOrNull(index)?.let { epochDayOrNull(dateOf(it), zone) }?.let { YearMonth.from(LocalDate.ofEpochDay(it)) }
    }

    override val value: PicturesMonth?
        get() {
            val now = month.value ?: return null
            counted?.takeIf { it.first == now }?.let { return it.second }
            return picturesMonthAt(items, index, dateOf, zone, locale).also { counted = now to it }
        }
}
