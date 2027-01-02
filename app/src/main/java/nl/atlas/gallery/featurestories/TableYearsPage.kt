package nl.atlas.gallery.featurestories

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.Log
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.transformations
import coil3.size.Scale
import coil3.size.Size
import coil3.transform.Transformation
import java.time.MonthDay
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt
import nl.atlas.gallery.CoverableBackHandler
import nl.atlas.gallery.featuredesign.AtlasGalleryHeader
import nl.atlas.gallery.featuredesign.AtlasHeadline
import nl.atlas.gallery.featuredesign.AtlasSpace

/** One person as photographed at one gathering: the photo, and where in it they are. */
data class TableCell(val uri: String, val takenAtMillis: Long, val face: YearsFace, val aspect: Float?)

/** One year of a gathering; [cells] in the order of [TableYears.people], null where there is no photo. */
data class TableYear(val year: Int, val cells: List<TableCell?>)

/** TABLE-1 (#2413): a gathering that comes back: a row for each year, and everybody always in the same column. */
data class TableYears(val date: MonthDay, val people: List<TablePerson>, val years: List<TableYear>) {
    val title: String get() = "Around ${date.format(TABLE_DATE)}"

    /** "2016 to 2025, eight years". */
    val span: String get() = "${years.first().year} to ${years.last().year}, " +
        "${NUMBERS.getOrNull(years.size - FEWEST) ?: years.size} years"

    val cells: List<TableCell> get() = years.flatMap { it.cells.filterNotNull() }

    /** Still a gathering worth a card: three years and three people with a photo. */
    val enough: Boolean get() = years.count { row -> row.cells.any { it != null } } >= FEWEST &&
        people.indices.count { at -> years.any { it.cells[at] != null } } >= FEWEST

    /**
     * What may be seen of it now. A photo that is not [shown] leaves its place empty; somebody without a
     * [name] is not in it any more. Nobody else moves.
     */
    fun visible(name: (String) -> String?, shown: (person: String, uri: String) -> Boolean): TableYears {
        val names = people.map { name(it.key) }
        val kept = people.indices.filter { names[it] != null }
        return TableYears(date, kept.map { TablePerson(people[it].key, names[it]!!) }, years.map { row ->
            TableYear(row.year, kept.map { at -> row.cells[at]?.takeIf { shown(people[at].key, it.uri) } })
        })
    }

    private companion object {
        const val FEWEST = 3
        val TABLE_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM", Locale.UK)
        val NUMBERS = listOf("three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve")
    }
}

/**
 * The open page of a gathering, above the viewer: Back from a photo finds the same year and the same person.
 * It keeps the table it was opened with, so nobody moves when the library changes; what of it may be seen is
 * asked again each time ([StoryDeck.table]). A turned phone finds it by [key], which names nobody.
 */
@Stable
class OpenTable(
    val key: String,
    card: StoryCard? = null,
    year: Int = 0, yearOffset: Int = 0, across: Int = 0,
    /** The column to begin at, once, when a search opened it for one photo. */
    internal var column: Int? = null
) {
    /** Null after a turn of the phone, until the gatherings are found again. */
    var card by mutableStateOf(card)
    internal val years = LazyListState(year, yearOffset)
    internal val people = ScrollState(across)
}

/** Opens [this] gathering, at [moment] when a search found that one of its photos. */
internal fun StoryCard.openTable(moment: String? = null): OpenTable {
    val rows = checkNotNull(table).years
    val year = rows.indexOfFirst { row -> row.cells.any { it?.uri == moment } }.takeIf { moment != null && it >= 0 }
    return OpenTable(key, this, year = year ?: 0,
        column = year?.let { rows[it].cells.indexOfFirst { cell -> cell?.uri == moment } })
}

private val GAP = 2.dp
private val SMALLEST_CELL = 64.dp
private val LARGEST_CELL = 96.dp
/** With large text, so that a name has room above it. */
private val SMALLEST_CELL_LARGE_TEXT = 92.dp
private val YEAR_GAP = 14.dp

/**
 * The side of a photo where [room] is left beside the years. Everybody fits, or the last column in sight is
 * cut, so that it shows there are more.
 */
internal fun tableCell(room: Dp, people: Int, largeText: Boolean = false): Dp {
    val smallest = if (largeText) SMALLEST_CELL_LARGE_TEXT else SMALLEST_CELL
    val all = (room - GAP * (people - 1)) / people
    if (all >= smallest) return minOf(all, LARGEST_CELL)
    val whole = (room / (smallest + GAP)).toInt().coerceAtLeast(1)
    return (room / (whole + 0.2f) - GAP).coerceIn(smallest, LARGEST_CELL)
}

/** Years go down and people go across. The names and the years stay while the photos are scrolled either way. */
@Composable
internal fun TableYearsPage(table: TableYears, open: OpenTable, onBack: () -> Unit, onOpenPhoto: (String) -> Unit,
                            modifier: Modifier = Modifier) {
    CoverableBackHandler(onBack = onBack)
    val large = LocalDensity.current.fontScale > 1.3f
    val yearStyle = MaterialTheme.typography.displayMedium.copy(fontWeight = FontWeight.Light, fontSize = 32.sp,
        lineHeight = 36.sp, letterSpacing = (-0.5).sp, color = MaterialTheme.colorScheme.primary)
    Surface(modifier.fillMaxSize().testTag("atlas-table"), color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground) {
        Column(Modifier.fillMaxSize()) {
            AtlasGalleryHeader(title = table.title, subtitle = table.span, headline = AtlasHeadline.Sub,
                onBack = onBack, backDescription = "Back to Stories", backTag = "atlas-table-back")
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val density = LocalDensity.current
                val measurer = rememberTextMeasurer()
                val gutter = remember(table.years.map { it.year }, yearStyle, density) {
                    with(density) { table.years.maxOf { measurer.measure(it.year.toString(), yearStyle).size.width }.toDp() }
                } + YEAR_GAP
                val room = maxWidth - AtlasSpace.Gutter * 2 - gutter
                val cell = tableCell(room, table.people.size, large)
                val pitch = with(density) { (cell + GAP).toPx() }
                LaunchedEffect(open, pitch) {
                    open.column?.let { open.people.scrollTo((it * pitch).roundToInt()) }
                    open.column = null
                }
                // The columns in sight: a long table never reads the photos of everybody at once.
                val columns by remember(table.people.size, pitch, room) { derivedStateOf {
                    val from = open.people.value / pitch
                    from.toInt()..minOf(((open.people.value + with(density) { room.toPx() }) / pitch).toInt(),
                        table.people.lastIndex)
                } }
                val side = with(density) { cell.roundToPx() }
                // One size for every face, so that only time and people differ.
                val faceSize = remember(table, side) {
                    YearsFaceAlignment.faceSize(table.cells.mapNotNull { it.alignable }, side.toFloat(), side.toFloat(),
                        YearsFaceAlignment.SMALLEST_FACE_THUMBNAIL)
                }
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = AtlasSpace.Gutter).padding(top = 12.dp, bottom = 8.dp)) {
                        Spacer(Modifier.width(gutter))
                        Row(Modifier.weight(1f).testTag("atlas-table-names").horizontalScroll(open.people),
                            horizontalArrangement = Arrangement.spacedBy(GAP), verticalAlignment = Alignment.Bottom) {
                            table.people.forEach { person ->
                                Text(person.name, Modifier.width(cell), textAlign = TextAlign.Center,
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = if (large) 2 else 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("atlas-table-years"), state = open.years,
                        contentPadding = PaddingValues(start = AtlasSpace.Gutter, end = AtlasSpace.Gutter, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(GAP)) {
                        items(table.years, key = { it.year }) { row ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(row.year.toString(), Modifier.width(gutter), style = yearStyle, maxLines = 1)
                                Box(Modifier.weight(1f).horizontalScroll(open.people)) {
                                    Box(Modifier.size(width = (cell + GAP) * table.people.size - GAP, height = cell)) {
                                        for (at in columns) row.cells[at]?.let { shot ->
                                            TablePhoto(shot, faceSize, side, Modifier.offset(x = (cell + GAP) * at).size(cell)
                                                .clip(RoundedCornerShape(4.dp))
                                                .clickable(role = Role.Button, onClickLabel = "Open photo") { onOpenPhoto(shot.uri) }
                                                .semantics { contentDescription = "${table.people[at].name}, ${row.year}" }
                                                .testTag("atlas-table-${row.year}-$at"))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private val TableCell.alignable: YearsFaceAlignment.Photo?
    get() = aspect?.takeIf { it > 0f }?.let { YearsFaceAlignment.Photo(it, face) }

/** The person's own part of the photo. A quiet tile stands there until it is read, with a mark when it cannot be. */
@Composable
private fun TablePhoto(shot: TableCell, faceSize: Float, side: Int, modifier: Modifier) {
    var unreadable by remember(shot.uri) { mutableStateOf(false) }
    val context = LocalContext.current
    val request = remember(shot, faceSize, side, context) {
        val frame = side.toFloat()
        val at = shot.alignable?.let { YearsFaceAlignment.place(it, faceSize, frame, frame) }
            ?: YearsFaceAlignment.cover(shot.aspect ?: 1f, frame, frame)
        ImageRequest.Builder(context).data(shot.uri).scale(Scale.FILL)
            .size(at.width.roundToInt().coerceAtLeast(1), at.height.roundToInt().coerceAtLeast(1))
            .transformations(TableCut(at, side)).build()
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
        AsyncImage(request, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
            onSuccess = { unreadable = false },
            onError = { failed ->
                unreadable = true
                Log.w("AtlasTable", "photo not shown: ${shot.uri}", failed.result.throwable)
            })
        if (unreadable) Icon(Icons.Outlined.BrokenImage, contentDescription = null,
            Modifier.size(20.dp).testTag("atlas-table-unreadable"), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Keeps only the square with the person in it. A face far away needs a large read of its photo, and a page
 * of those would hold a hundred megabytes; the squares of a full page are a few.
 */
private class TableCut(private val at: YearsPlacement, private val side: Int) : Transformation() {
    override val cacheKey: String = "atlas-table:$side:${at.left}:${at.top}:${at.width}:${at.height}"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val cut = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        // Covers the place, never stretched: a photo's stored shape is not always its real one.
        val scale = max(at.width / input.width, at.height / input.height)
        val width = input.width * scale
        val height = input.height * scale
        val left = at.left + (at.width - width) / 2
        val top = at.top + (at.height - height) / 2
        Canvas(cut).drawBitmap(input, null, RectF(left, top, left + width, top + height),
            Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        return cut
    }
}
