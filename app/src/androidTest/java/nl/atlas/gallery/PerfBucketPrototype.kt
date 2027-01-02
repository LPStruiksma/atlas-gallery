package nl.atlas.gallery

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.atlas.gallery.featuregrid.fastScrollFractionForTouch
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.roundToInt

/**
 * PERF-BUCKET (#591): test-only counts-first timeline prototype. Nothing here is production code.
 *
 * Counts first: ONE grouped provider query returns the photo count of each month. The
 * timeline is laid out from those counts alone (every month a header and ceil(count / columns)
 * skeleton rows), and a window of real rows is read from the provider only for rows near the
 * viewport. No full catalogue is ever materialised.
 *
 * Deliberate differences from production Pictures, reported with the results: uniform square
 * tiles in four columns (production MEDIUM is justified real-shape rows, which need the
 * aspect ratio of every row on screen, not just a count), newest-first only, no selection,
 * no search, no day headings, no cache read.
 */
internal data class BucketMonth(val key: String, val startMillis: Long, val endMillis: Long, val count: Int) {
    companion object {
        fun of(key: String, count: Int): BucketMonth {
            val month = YearMonth.parse(key)
            fun millis(m: YearMonth) = m.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            return BucketMonth(key, millis(month), millis(month.plusMonths(1)), count)
        }
    }
}

/** The provider's answer to the grouped month-count question. */
internal sealed class BucketCounts {
    /** [mode] is "grouped" (one grouped query) or "projection_scan" (every date, bucketed here). */
    class Counts(val months: List<BucketMonth>, val mode: String, val queryMs: Double) : BucketCounts()

    /**
     * The provider refused or ignored the grouped query.
     * [fullTrace] preserves the complete original exception trace or raw provider response (R-SAFE-05);
     * [summary] is a one-line header pointing to [fullTrace].
     */
    class Unsupported(val summary: String, val fullTrace: String) : BucketCounts()
}

internal fun logFullDiagnosticLines(tag: String, event: String, fields: String, fullTrace: String) {
    Log.e(tag, "event=$event $fields line_count=${fullTrace.lineSequence().count()}")
    fullTrace.lineSequence().forEachIndexed { index, line ->
        Log.e(tag, "event=${event}_line $fields idx=$index text=$line")
    }
}

internal object PerfBucketQueries {
    const val FOLDER = "Pictures/ATLAS-PerfA1A/"
    const val NAME_LIKE = "IMG_PERFA1A_%"
    /** ContentResolver.QUERY_ARG_SQL_GROUP_BY: not public API, so the literal key is used. */
    const val GROUP_BY_ARG = "android:query-arg-sql-group-by"
    const val ROWS_PER_WINDOW = 12
    const val COLUMNS = 4
    const val WINDOW_ITEMS = ROWS_PER_WINDOW * COLUMNS

    private val images = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    private val taken = MediaStore.Images.Media.DATE_TAKEN
    private val bucketExpression = "strftime('%Y-%m', $taken / 1000, 'unixepoch')"
    private val baseSelection =
        "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?"
    private val baseArgs = arrayOf(FOLDER, NAME_LIKE)

    private fun errorSummary(error: Throwable): String =
        generateSequence(error) { it.cause }.joinToString(" <- ") {
            "${it.javaClass.name}: ${it.message}"
        }

    /**
     * Month counts in ONE grouped query. A provider that throws, or that answers with
     * ungrouped/malformed/duplicate rows, is reported Unsupported with its complete original
     * stack trace or raw cursor details; nothing falls back to a row scan here.
     * Callers must also validate the returned month distribution against the verified fixture
     * before logging success (e.g., a provider that ignores GROUP BY while honoring COUNT(*)
     * returns a single aggregate row).
     */
    fun groupedMonthCounts(resolver: ContentResolver): BucketCounts {
        val started = System.nanoTime()
        val query = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, baseSelection)
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, baseArgs)
            putString(GROUP_BY_ARG, bucketExpression)
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "$bucketExpression DESC")
            // A grouped answer is a few hundred rows at most: a provider that ignores
            // GROUP BY must not be allowed to stream the whole library back.
            putInt(ContentResolver.QUERY_ARG_LIMIT, 1_000)
        }
        val months = ArrayList<BucketMonth>()
        val sampleRows = ArrayList<String>(20)
        val seenKeys = LinkedHashSet<String>()
        val duplicateKeys = LinkedHashSet<String>()
        val invalidRows = ArrayList<String>()
        var rawRowCount = 0
        try {
            val cursor = resolver.query(images, arrayOf("$bucketExpression AS bucket", "COUNT(*) AS n"), query, null)
                ?: return BucketCounts.Unsupported(
                    "query returned a null cursor",
                    "ContentResolver.query($images) with GROUP BY=$bucketExpression returned null cursor"
                )
            cursor.use {
                while (it.moveToNext()) {
                    rawRowCount++
                    val rawKey = if (it.isNull(0)) null else it.getString(0)
                    val rawCount = if (it.isNull(1)) -1 else it.getInt(1)
                    if (sampleRows.size < 20) sampleRows += "${rawKey ?: "<null>"}:$rawCount"
                    if (rawKey == null || rawCount <= 0) {
                        invalidRows += "row#$rawRowCount(${rawKey ?: "<null>"}:$rawCount)"
                        continue
                    }
                    val parsed = try {
                        BucketMonth.of(rawKey, rawCount)
                    } catch (parseError: Throwable) {
                        invalidRows += "row#$rawRowCount($rawKey:$rawCount -> ${parseError.javaClass.name}: ${parseError.message})"
                        continue
                    }
                    if (!seenKeys.add(rawKey)) duplicateKeys += rawKey
                    months += parsed
                }
            }
        } catch (error: Throwable) {
            return BucketCounts.Unsupported(errorSummary(error), error.stackTraceToString())
        }
        val rawDetail = "raw_rows=$rawRowCount parsed_months=${months.size} distinct_keys=${seenKeys.size} " +
            "sample_rows=[${sampleRows.joinToString(", ")}]" +
            (if (duplicateKeys.isEmpty()) "" else " duplicate_keys=[${duplicateKeys.joinToString(", ")}]") +
            (if (invalidRows.isEmpty()) "" else " invalid_rows=[${invalidRows.joinToString(",\n")}]")
        if (rawRowCount >= 1_000) {
            return BucketCounts.Unsupported(
                "provider ignored GROUP BY: hit QUERY_ARG_LIMIT with $rawRowCount rows",
                rawDetail
            )
        }
        if (rawRowCount == 0) {
            return BucketCounts.Unsupported("provider returned 0 rows for grouped month counts", rawDetail)
        }
        if (invalidRows.isNotEmpty()) {
            return BucketCounts.Unsupported(
                "provider returned unparseable grouped row(s): ${invalidRows.first()}",
                rawDetail
            )
        }
        if (duplicateKeys.isNotEmpty()) {
            return BucketCounts.Unsupported(
                "provider ignored GROUP BY: duplicate bucket keys ($rawRowCount rows, ${seenKeys.size} distinct)",
                rawDetail
            )
        }
        return BucketCounts.Counts(months, "grouped", (System.nanoTime() - started) / 1e6)
    }

    /**
     * Explicitly labelled alternative, NOT the grouped query: one projection of every
     * date_taken, bucketed in the app. Only runs when the host asks for it by name.
     */
    fun projectionScanMonthCounts(resolver: ContentResolver): BucketCounts {
        val started = System.nanoTime()
        val perMonth = java.util.TreeMap<String, Int>(compareByDescending<String> { it })
        try {
            val query = Bundle().apply {
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION, baseSelection)
                putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, baseArgs)
            }
            val cursor = resolver.query(images, arrayOf(taken), query, null)
                ?: return BucketCounts.Unsupported(
                    "query returned a null cursor",
                    "ContentResolver.query($images) projection_scan returned null cursor"
                )
            cursor.use {
                while (it.moveToNext()) {
                    val ym = YearMonth.from(java.time.Instant.ofEpochMilli(it.getLong(0)).atZone(ZoneOffset.UTC))
                    perMonth[ym.toString()] = (perMonth[ym.toString()] ?: 0) + 1
                }
            }
        } catch (error: Throwable) {
            return BucketCounts.Unsupported(errorSummary(error), error.stackTraceToString())
        }
        return BucketCounts.Counts(perMonth.map { BucketMonth.of(it.key, it.value) }, "projection_scan",
            (System.nanoTime() - started) / 1e6)
    }

    /** Ids of one window of a month, newest first, with a stable tie-break. */
    fun monthWindow(resolver: ContentResolver, month: BucketMonth, window: Int): List<Long> {
        val query = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION,
                "$baseSelection AND $taken >= ? AND $taken < ?")
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,
                baseArgs + arrayOf(month.startMillis.toString(), month.endMillis.toString()))
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "$taken DESC, ${MediaStore.MediaColumns._ID} DESC")
            putInt(ContentResolver.QUERY_ARG_LIMIT, WINDOW_ITEMS)
            putInt(ContentResolver.QUERY_ARG_OFFSET, window * WINDOW_ITEMS)
        }
        val ids = ArrayList<Long>(WINDOW_ITEMS)
        val cursor = resolver.query(images, arrayOf(MediaStore.MediaColumns._ID), query, null)
            ?: throw IllegalStateException("MediaStore window query returned null cursor for month=${month.key} window=$window")
        cursor.use {
            while (it.moveToNext()) ids += it.getLong(0)
        }
        return ids
    }

    /** The provider's coherent-snapshot pair that the production catalogue checks keep. */
    fun versionAndGeneration(context: Context): String =
        "${MediaStore.getVersion(context)}/" + if (android.os.Build.VERSION.SDK_INT >= 30)
            MediaStore.getGeneration(context, MediaStore.VOLUME_EXTERNAL_PRIMARY).toString() else "none"
}

/** Timeline geometry from counts alone. Newest month first. */
internal class BucketTimeline(val months: List<BucketMonth>, val columns: Int = PerfBucketQueries.COLUMNS) {
    private val rows = IntArray(months.size) { (months[it].count + columns - 1) / columns }
    /** Index of each month's header in the flat list (header, then its rows). */
    val flatStart = IntArray(months.size)
    val mediaStart = IntArray(months.size)
    val flatCount: Int
    val mediaCount: Int

    init {
        var flat = 0
        var media = 0
        for (i in months.indices) {
            flatStart[i] = flat
            mediaStart[i] = media
            flat += 1 + rows[i]
            media += months[i].count
        }
        flatCount = flat
        mediaCount = media
    }

    /** Month owning flat list [index] (a header or one of its rows). */
    fun monthOfFlat(index: Int): Int {
        var lo = 0
        var hi = months.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (flatStart[mid] <= index) lo = mid else hi = mid - 1
        }
        return lo
    }

    /** Flat list index of the row holding the media at [fraction] of the whole timeline. */
    fun flatIndexForFraction(fraction: Float): Int {
        if (mediaCount == 0) return 0
        val position = (fraction.coerceIn(0f, 1f) * (mediaCount - 1)).roundToInt()
        var lo = 0
        var hi = months.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (mediaStart[mid] <= position) lo = mid else hi = mid - 1
        }
        return flatStart[lo] + 1 + (position - mediaStart[lo]) / columns
    }
}

/** Row windows near the viewport, and their decoded thumbnails. All state is Compose state. */
internal class BucketWindows(private val context: Context, val timeline: BucketTimeline) {
    val windows = mutableStateMapOf<Long, List<Long>>()
    val thumbs = mutableStateMapOf<Long, ImageBitmap>()
    val decodeFailures = CopyOnWriteArrayList<String>()
    val windowFailures = CopyOnWriteArrayList<String>()
    private val inFlight = HashSet<Long>()
    @Volatile var windowQueries = 0
        private set

    private fun key(month: Int, window: Int) = month * 10_000L + window

    fun ids(month: Int, window: Int): List<Long>? = windows[key(month, window)]

    suspend fun ensureWindow(month: Int, window: Int) {
        val k = key(month, window)
        if (windows.containsKey(k) || !synchronized(inFlight) { inFlight.add(k) }) return
        try {
            val ids = withContext(Dispatchers.IO) {
                windowQueries++
                PerfBucketQueries.monthWindow(context.contentResolver, timeline.months[month], window)
            }
            windows[k] = ids
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            val trace = error.stackTraceToString()
            windowFailures += "month=${timeline.months[month].key} window=$window\n$trace"
            logFullDiagnosticLines("ATLAS_PERF_BUCKET", "window_query_error",
                "month=${timeline.months[month].key} window=$window", trace)
        } finally {
            synchronized(inFlight) { inFlight.remove(k) }
        }
    }

    suspend fun ensureThumb(id: Long) {
        if (thumbs.containsKey(id)) return
        val bitmap = try {
            withContext(Dispatchers.IO) {
                context.contentResolver.loadThumbnail(
                    ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id),
                    Size(160, 160), null)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            val trace = error.stackTraceToString()
            decodeFailures += "id=$id\n$trace"
            logFullDiagnosticLines("ATLAS_PERF_BUCKET", "thumb_decode_error", "id=$id", trace)
            return
        }
        thumbs[id] = bitmap.asImageBitmap()
    }
}

/**
 * The prototype screen. Tags deliberately match production's so one gesture and tile reader
 * measure both: atlas-ratio-gallery, atlas-ratio-media-<id>-photo (decoded photo drawn),
 * atlas-fast-scroll-hit-active (the track) and atlas-fast-scroll-thumb-hit (the grab area).
 */
@Composable
internal fun BucketTimelineScreen(model: BucketWindows, witness: PerfBucketFrameWitness) {
    val timeline = model.timeline
    val listState: LazyListState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var fraction by remember { mutableFloatStateOf(0f) }
    var trackPx by remember { mutableFloatStateOf(0f) }
    var grabAnchor by remember { mutableStateOf<Float?>(null) }
    val thumbPx = with(androidx.compose.ui.platform.LocalDensity.current) { 48.dp.toPx() }
    Box(Modifier.fillMaxSize().background(Color.Black).windowInsetsPadding(WindowInsets.safeDrawing)) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize().testTag("atlas-ratio-gallery")) {
            items(timeline.flatCount) { flat ->
                val month = timeline.monthOfFlat(flat)
                val rowInMonth = flat - timeline.flatStart[month] - 1
                if (rowInMonth < 0) {
                    BasicText(timeline.months[month].key + "  " + timeline.months[month].count,
                        Modifier.fillMaxWidth().padding(8.dp).testTag("atlas-month-heading"),
                        style = androidx.compose.ui.text.TextStyle(color = Color.White))
                } else {
                    val window = rowInMonth / PerfBucketQueries.ROWS_PER_WINDOW
                    LaunchedEffect(month, window) { model.ensureWindow(month, window) }
                    val ids = model.ids(month, window)
                    Row(Modifier.fillMaxWidth()) {
                        for (column in 0 until timeline.columns) {
                            val inMonth = rowInMonth * timeline.columns + column
                            if (inMonth >= timeline.months[month].count) {
                                Box(Modifier.weight(1f).aspectRatio(1f))
                                continue
                            }
                            val id = ids?.getOrNull(inMonth - window * PerfBucketQueries.WINDOW_ITEMS)
                            BucketTile(model, id, Modifier.weight(1f), witness)
                        }
                    }
                }
            }
        }
        val scrub = Modifier.align(Alignment.TopEnd).width(48.dp).fillMaxHeight()
        Box(scrub.onSizeChanged { trackPx = it.height.toFloat() }) {
            Box(Modifier.align(Alignment.TopEnd).width(28.dp).fillMaxHeight()
                .testTag("atlas-fast-scroll-hit-active")
                .pointerInput(trackPx, thumbPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        fun jump(y: Float) {
                            fraction = fastScrollFractionForTouch(y, trackPx, thumbPx)
                            scope.launch { listState.scrollToItem(timeline.flatIndexForFraction(fraction)) }
                        }
                        jump(down.position.y)
                        drag(down.id) { change -> change.consume(); jump(change.position.y) }
                    }
                })
            Box(Modifier.align(Alignment.TopStart)
                .offset { IntOffset(0, (grabAnchor ?: (fraction * (trackPx - thumbPx))).roundToInt()) }
                .size(20.dp, 48.dp)
                .testTag("atlas-fast-scroll-thumb-hit")
                .pointerInput(trackPx, thumbPx) {
                    awaitEachGesture {
                        // Grab on the thumb itself. Like production, the grab area stays where the
                        // finger landed while it is down, so positions are stable container offsets.
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        witness.thumbDown = true
                        val anchor = fraction * (trackPx - thumbPx)
                        grabAnchor = anchor
                        try {
                            drag(down.id) { change ->
                                change.consume()
                                fraction = fastScrollFractionForTouch(anchor + change.position.y, trackPx, thumbPx)
                                scope.launch { listState.scrollToItem(timeline.flatIndexForFraction(fraction)) }
                            }
                        } finally {
                            grabAnchor = null
                        }
                    }
                })
            Box(Modifier.align(Alignment.TopEnd)
                .offset { IntOffset(0, (fraction * (trackPx - thumbPx)).roundToInt()) }
                .size(48.dp).testTag("atlas-fast-scroll-thumb").background(Color(0x66FFFFFF)))
        }
    }
}

@Composable
private fun BucketTile(model: BucketWindows, id: Long?, modifier: Modifier, witness: PerfBucketFrameWitness) {
    val bitmap = id?.let { model.thumbs[it] }
    if (id != null) LaunchedEffect(id) { model.ensureThumb(id) }
    if (id == null || bitmap == null) {
        Box(modifier.aspectRatio(1f).background(Color(0xFF202020))
            .testTag(if (id == null) "atlas-bucket-skeleton" else "atlas-ratio-media-$id-pending"))
    } else {
        Image(bitmap, null, modifier.aspectRatio(1f)
            .testTag("atlas-ratio-media-$id-photo")
            // The drawn decoded photo: ties this media ID directly to the vsync that drew it.
            .drawWithContent { drawContent(); witness.noteDecodedPhotoDraw(id) },
            contentScale = ContentScale.Crop)
    }
}
