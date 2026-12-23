package nl.atlas.gallery.featurealbums

import android.content.ContentResolver
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import nl.atlas.gallery.CatalogSourceKey
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.MediaSort
import nl.atlas.gallery.MediaSortKey
import nl.atlas.gallery.SortDirection
import nl.atlas.gallery.featuredesign.AtlasEmptyState
import nl.atlas.gallery.featuredesign.AtlasGalleryLoading
import nl.atlas.gallery.featuredesign.CollectionLandingMember
import nl.atlas.gallery.featuredesign.CollectionSourceState
import nl.atlas.gallery.featuredesign.CollectionTypeBand
import nl.atlas.gallery.featuredesign.CollectionTypeRow
import nl.atlas.gallery.featuremedia.FileMarkProgress
import nl.atlas.gallery.featuremedia.FileMarkStore
import nl.atlas.gallery.featuresearch.MediaTypeClassifier
import nl.atlas.gallery.featuresearch.MediaTypeFacts
import nl.atlas.gallery.featuresearch.UtilityType
import nl.atlas.gallery.requireMediaCatalogueCursor
import nl.atlas.gallery.sortMedia

/*
 * COLLECT-1 (#576): the rows and pages "By type" in Collections. A row opens an ordinary album page
 * with a route no folder can have, as Favourites does (FavouritesCollection.kt).
 *
 * Videos, Screenshots and Large files follow from the library as Pictures shows it. Recently added
 * and Slow motion need a column of Android's that the library does not hold: one narrow question
 * per publication. Selfies and Panoramas need the photo's own file: each is read once, in the
 * background (FileMarkStore.kt). What is not known is left out.
 */

/** Like [FavouritesRoute]: no MediaStore path holds a NUL. The type's name is also in the saved sort. */
private const val TYPE_ROUTE = "\u0000media-type"

internal val UtilityType.album: AlbumRoute
    get() = AlbumRoute("$TYPE_ROUTE:$name", AlbumMediaFilter.ALL, TYPE_ROUTE)

/** The type whose page [route] is; null for every other page. */
internal fun mediaTypeOf(route: AlbumRoute?): UtilityType? = if (route?.volumeName != TYPE_ROUTE) null
    else UtilityType.entries.firstOrNull { it.album.relativePath == route.relativePath }

/** The title of a page that Atlas fills by itself, Favourites or a type; null for every other page. */
internal fun filledPageTitle(route: AlbumRoute?): String? =
    if (route == FavouritesRoute.album) "Favourites" else mediaTypeOf(route)?.label

/** These two come from the photos' own files, so there can be more of them later. */
private val UtilityType.fromFiles get() = this == UtilityType.SELFIE || this == UtilityType.PANORAMA

/** One number for some of the library's photos or videos, kept flat: on a new phone that can be all of them. */
internal class MediaNumbers {
    private class Volume(var ids: LongArray = LongArray(64), var numbers: LongArray = LongArray(64), var size: Int = 0)
    private val volumes = HashMap<String, Volume>()

    /** In the order of [id]. */
    fun add(volume: String, id: Long, number: Long) {
        val rows = volumes.getOrPut(volume, ::Volume)
        check(rows.size == 0 || rows.ids[rows.size - 1] < id) { "id $id after ${rows.ids[rows.size - 1]} on $volume" }
        if (rows.size == rows.ids.size) {
            rows.ids = rows.ids.copyOf(rows.size * 2)
            rows.numbers = rows.numbers.copyOf(rows.size * 2)
        }
        rows.ids[rows.size] = id
        rows.numbers[rows.size++] = number
    }

    operator fun get(record: MediaRecord): Long? = volumes[record.volumeName]?.let { rows ->
        rows.ids.binarySearch(record.id, 0, rows.size).let { if (it < 0) null else rows.numbers[it] }
    }
}

/** What Android answered at [nowMillis]; [failed] are the types it gave no answer for. */
internal class MediaTypeAnswers(
    val nowMillis: Long,
    private val photosAdded: MediaNumbers?, private val videosAdded: MediaNumbers?, private val captureFps: MediaNumbers?,
    val failed: Set<UtilityType>
) {
    fun facts(fileMarks: (MediaRecord) -> Int?) = MediaTypeFacts(nowMillis,
        addedAtMillis = { (if (it.isVideo) videosAdded else photosAdded)?.get(it) },
        captureFps = { if (it.isVideo) captureFps?.get(it) else null },
        fileMarks = fileMarks)
}

/** Blocking; IO only. An error is logged with its cause and leaves out only the type that needs the answer. */
internal fun askMediaTypes(resolver: ContentResolver, nowMillis: Long, checkActive: () -> Unit): MediaTypeAnswers {
    val failed = HashSet<UtilityType>()
    fun <T> ask(type: UtilityType, question: () -> T): T? = try {
        question()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Log.w("AtlasCollections", "${type.name} could not be asked", failure)
        failed += type
        null
    }
    fun numbers(collection: Uri, column: String, atLeast: Long, scale: Long): MediaNumbers {
        val answer = MediaNumbers()
        requireMediaCatalogueCursor(resolver.query(collection,
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.VOLUME_NAME, column),
            "$column >= ?", arrayOf(atLeast.toString()), MediaStore.MediaColumns._ID)).use { rows ->
            var index = 0
            while (rows.moveToNext()) {
                if ((index++ and 511) == 0) checkActive()
                if (!rows.isNull(1) && !rows.isNull(2)) answer.add(rows.getString(1), rows.getLong(0), rows.getLong(2) * scale)
            }
        }
        return answer
    }
    val images = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val videos = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    val since = (nowMillis - MediaTypeClassifier.RECENT_WINDOW_MILLIS) / 1000L
    val added = ask(UtilityType.RECENTLY_ADDED) {
        numbers(images, MediaStore.MediaColumns.DATE_ADDED, since, 1000L) to
            numbers(videos, MediaStore.MediaColumns.DATE_ADDED, since, 1000L)
    }
    // Android 10 does not know the camera's frame rate: no row there.
    val fps = if (Build.VERSION.SDK_INT < 30) null else ask(UtilityType.SLOW_MOTION) {
        numbers(videos, MediaStore.MediaColumns.CAPTURE_FRAMERATE, MediaTypeClassifier.SLOW_MOTION_FPS, 1L)
    }
    return MediaTypeAnswers(nowMillis, added?.first, added?.second, fps, failed)
}

/** What one row says; a type without items has none. */
internal class MediaTypeRow(
    val type: UtilityType, val photoCount: Int, val videoCount: Int,
    val recentMedia: List<MediaRecord>, val latestAtMillis: Long
)

/** One pass over [source], which is what Pictures may show, off the main thread. */
internal fun buildMediaTypeRows(
    source: List<MediaRecord>, facts: MediaTypeFacts, checkActive: () -> Unit = {}
): List<MediaTypeRow> {
    val types = UtilityType.entries
    val rows = types.map { type ->
        if (type == UtilityType.RECENTLY_ADDED) RowTally { a, b -> addedOrder(a, facts) > addedOrder(b, facts) } else RowTally()
    }
    source.forEachIndexed { index, media ->
        if ((index and 511) == 0) checkActive()
        types.forEachIndexed { at, type -> if (MediaTypeClassifier.isOfType(type, media, facts)) rows[at].add(media) }
    }
    checkActive()
    return types.zip(rows).filter { (_, row) -> row.recent.isNotEmpty() }.map { (type, row) ->
        val latest = row.recent.first()
        MediaTypeRow(type, row.photoCount, row.videoCount, row.recent.toList(),
            if (type == UtilityType.RECENTLY_ADDED) addedOrder(latest, facts) else latest.takenAtMillis)
    }
}

private fun addedOrder(record: MediaRecord, facts: MediaTypeFacts) = facts.addedAtMillis(record) ?: 0L

/**
 * [type]'s page out of [shown], in the order that page opens in: Large files the largest first,
 * Recently added the last one first, every other type as [shown] comes, which is Pictures' order.
 */
internal fun mediaOfType(
    shown: List<MediaRecord>, type: UtilityType, facts: MediaTypeFacts, checkActive: () -> Unit = {}
): List<MediaRecord> {
    val found = shown.filterIndexed { index, item ->
        if ((index and 511) == 0) checkActive()
        MediaTypeClassifier.isOfType(type, item, facts)
    }
    return when (type) {
        UtilityType.LARGE_FILE -> sortMedia(found, LARGEST_FIRST, 0L, cancellationCheckpoint = checkActive)
        // Stable: photos that came in together keep Pictures' order.
        UtilityType.RECENTLY_ADDED -> found.map { it to addedOrder(it, facts) }.also { checkActive() }
            .sortedByDescending { it.second }.map { it.first }
        else -> found
    }
}

internal val LARGEST_FIRST = MediaSort(MediaSortKey.SIZE, SortDirection.DESCENDING)

/** Rows and pages by type, or why there are none. */
internal class MediaTypeCollections(
    /** What the pages are filled by; null until it is known under this access. */
    val facts: MediaTypeFacts?,
    val rows: List<MediaTypeRow>,
    val state: CollectionSourceState,
    val failed: Set<UtilityType>,
    /** Not every photo has been read yet. */
    private val looking: State<Boolean>,
    /** How far that is, once it takes longer than a moment. */
    private val progress: State<FileMarkProgress?>
) {
    /** Photos are still being looked through. Changes twice, where [progress] changes every second. */
    val reading: Boolean by derivedStateOf { progress.value != null }

    /** "38 photos so far" while more can come. */
    fun countWords(route: AlbumRoute?, words: String?): String? =
        if (words != null && reading && mediaTypeOf(route)?.fromFiles == true) "$words so far" else words

    fun band(dateLabel: (Long?) -> String?, onOpen: (AlbumRoute) -> Unit) = CollectionTypeBand(
        rows = rows.map { row ->
            CollectionTypeRow(row.type.name.lowercase(), CollectionLandingMember(
                name = row.type.label, kindLabel = "",
                countLabel = favouritesCountLine(row.photoCount, row.videoCount, dateLabel(row.latestAtMillis)),
                latestDateLabel = null, photos = row.recentMedia, onOpen = { onOpen(row.type.album) }))
        },
        failed = UtilityType.entries.filter { it in failed }.map { it.name.lowercase() to it.label },
        allFailed = state == CollectionSourceState.FAILED,
        reading = reading, progress = progress)

    /** The page of a type that has nothing (any more): it stays, with Back above it. */
    @Composable
    fun EmptyPage(type: UtilityType, onRetry: () -> Unit) {
        val at = progress.value
        when {
            type in failed -> AtlasEmptyState(title = "${type.label} could not load",
                actionLabel = "Retry", onAction = onRetry, titleTag = "atlas-type-failed")
            looking.value && type.fromFiles -> AtlasGalleryLoading("Looking for ${type.label.lowercase()}",
                done = at?.done, total = at?.total)
            else -> AtlasEmptyState(
                title = if (type == UtilityType.RECENTLY_ADDED) "Nothing recently added" else "No ${type.label.lowercase()}",
                explanation = when (type) {
                    UtilityType.RECENTLY_ADDED -> "Photos and videos that came onto this phone in the last 30 days show\u00a0here."
                    UtilityType.LARGE_FILE -> "Photos and videos of 100 MB or more show\u00a0here."
                    else -> ""
                },
                titleTag = "atlas-type-empty")
        }
    }
}

private class CountedTypes(
    val source: List<MediaRecord>, val accessEpoch: Long, val scope: FavouritesScope?,
    val facts: MediaTypeFacts, val failed: Set<UtilityType>,
    /** Null when they could not be counted; the pages can still be filled. */
    val rows: List<MediaTypeRow>?
)

/**
 * Counts the types in [source] off the main thread: once per publication, on another [day] (30 days
 * is a moving window) and when the photos' files gave new selfies or panoramas. As with Favourites
 * the last rows stay while a new library is counted, but only under the same [scope].
 */
@Composable
internal fun rememberMediaTypes(
    source: List<MediaRecord>?, accessEpoch: Long, retryEpoch: Int, day: Int, enabled: Boolean, scope: FavouritesScope?,
    marks: FileMarkStore = FileMarkStore.forApp(LocalContext.current),
    republishMillis: Long = 3_000L,
    ask: (ContentResolver, Long, () -> Unit) -> MediaTypeAnswers = ::askMediaTypes
): MediaTypeCollections {
    var completed by remember { mutableStateOf<CountedTypes?>(null, referentialEqualityPolicy()) }
    val looking = remember { mutableStateOf(false) }
    val progress = remember { mutableStateOf<FileMarkProgress?>(null) }
    val resolver = LocalContext.current.contentResolver
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val key = source?.let { CatalogSourceKey(it) }
    LaunchedEffect(key, accessEpoch, retryEpoch, day, enabled) {
        fun stopLooking() { looking.value = false; progress.value = null }
        if (!enabled) { completed = null; stopLooking() } // Access is gone, as for Favourites.
        if (!enabled || source == null) return@LaunchedEffect
        looking.value = true
        val job = currentCoroutineContext()
        val answers = withContext(Dispatchers.IO) { ask(resolver, System.currentTimeMillis()) { job.ensureActive() } }
        try {
            marks.load()
            // New facts each time: the pages follow the rows.
            fun count() {
                val facts = answers.facts(marks::marksOf)
                val rows = buildMediaTypeRows(source, facts) { job.ensureActive() }
                job.ensureActive()
                completed = CountedTypes(source, accessEpoch, scope, facts, answers.failed, rows)
            }
            withContext(Dispatchers.Default) { count() }
            var counted = System.nanoTime()
            var more = false
            marks.readMissing(source, awaitTurn = {
                lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.STARTED) }
            }) { at, found ->
                progress.value = at
                more = more || found
                if (more && (at.done == at.total || System.nanoTime() - counted >= republishMillis * 1_000_000L)) {
                    count()
                    more = false
                    counted = System.nanoTime()
                }
            }
            stopLooking()
        } catch (cancelled: CancellationException) {
            throw cancelled // A newer library replaced this one; it says itself how far it is.
        } catch (failure: Exception) {
            Log.w("AtlasCollections", "media types load failed (" + source.size + " items)", failure)
            job.ensureActive()
            completed = CountedTypes(source, accessEpoch, scope, answers.facts(marks::marksOf), answers.failed, rows = null)
            stopLooking()
        }
    }
    val shown = completed?.takeIf {
        enabled && (it.source === source && it.accessEpoch == accessEpoch || scope != null && it.scope == scope)
    }
    return MediaTypeCollections(shown?.facts, shown?.rows.orEmpty(), when {
        shown == null -> CollectionSourceState.LOADING
        shown.rows == null -> CollectionSourceState.FAILED
        else -> CollectionSourceState.READY
    }, shown?.failed.orEmpty(), looking, progress)
}

/**
 * The collections Atlas fills by itself. One object on purpose: a lambda in AtlasApp becomes a
 * method with a parameter for everything it uses, and the JVM and Android stop at 255.
 */
internal class FilledCollections(
    val favourites: FavouritesCollection, val types: MediaTypeCollections, val scope: FavouritesScope?
) {
    /** The first count of both is in: the Collections list has the rows it will have. */
    val counted get() = favourites.state != CollectionSourceState.LOADING && types.state != CollectionSourceState.LOADING
}

/** Both, over the same [source]. [typesEnabled] is also true while the page of a type is open. */
@Composable
internal fun rememberFilledCollections(
    source: List<MediaRecord>?, accessEpoch: Long, retryEpoch: Int, day: Int,
    enabled: Boolean, typesEnabled: Boolean, scope: FavouritesScope?
) = FilledCollections(
    favourites = rememberFavouritesCollection(source, accessEpoch, retryEpoch, enabled, scope),
    types = rememberMediaTypes(source, accessEpoch, retryEpoch, day, typesEnabled, scope),
    scope = scope)

@Composable
internal fun FilledEmptyPage(route: AlbumRoute?, types: MediaTypeCollections, onRetry: () -> Unit) {
    val type = mediaTypeOf(route)
    if (type == null) FavouritesEmptyPage() else types.EmptyPage(type, onRetry)
}
