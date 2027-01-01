package nl.atlas.gallery

import android.app.Application
import android.content.Context
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import java.security.MessageDigest
import android.database.Cursor
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.CancellationException
import android.os.Looper
import android.os.CancellationSignal
import android.os.Handler
import android.database.ContentObserver
import android.os.Build
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshots.Snapshot
import nl.atlas.gallery.featuremedia.SharpThumbnails
import nl.atlas.gallery.featuremedia.ThumbnailPipeline
import nl.atlas.gallery.featuremedia.WorkOverlap
import nl.atlas.gallery.featureorganization.SelectionRotationState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal data class GalleryMediaCheckpoint(
    val versions: Map<String, String?>,
    val generations: Map<String, Long?>
)
internal data class GalleryMediaScan(
    val items: List<MediaRecord>, val checkpoint: GalleryMediaCheckpoint,
    /**
     * #676: generations moved while the scan read; [checkpoint] is then the
     * scan's START, and the caller must run the generation delta from it.
     */
    val trailingChanges: Boolean = false,
    /** A read that answered with exactly the previous inventory's own rows (#2280). */
    val nothingChanged: Boolean = false
)
internal class GalleryDeltaUnavailable(detail: String? = null) : RuntimeException(
    "Incremental provider query unavailable" + detail?.let { ": $it" }.orEmpty())

/** Where one collection's read spent its time; durations and counts only. */
internal class GalleryReadTiming {
    var pages = 0
    var waitNanos = 0L
    var providerNanos = 0L
    var rowNanos = 0L
    val accountedNanos: Long get() = waitNanos + rowNanos
    fun logFields(prefix: String): String =
        "${prefix}query_ms=${waitNanos / 1_000_000} ${prefix}provider_ms=${providerNanos / 1_000_000} " +
            "${prefix}cursor_processing_ms=${rowNanos / 1_000_000} ${prefix}pages=$pages"
}

/** Only an item URI, never a collection URI or ambiguous numeric ID, is a deletion hint. */
internal data class GalleryItemHint(val uri: Uri, val video: Boolean, val id: Long, val volume: String)
internal fun galleryItemHintOrNull(uri: Uri): GalleryItemHint? {
    if (uri.scheme != "content" || uri.authority != "media") return null
    val segments = uri.pathSegments
    if (segments.size != 4 || segments[2] != "media") return null
    val video = when (segments[1]) {
        "images" -> false
        "video" -> true
        else -> return null
    }
    val id = segments[3].toLongOrNull()?.takeIf { it > 0L } ?: return null
    val volume = segments[0].takeIf { it.isNotBlank() } ?: return null
    return GalleryItemHint(uri, video, id, volume)
}

class GalleryRepository(private val context: Context) {
    /** Aggregate count from the most recent completed scan, not media identity. */
    @Volatile var lastReusedCount: Int? = null
        private set
    /** Read-only MediaStore inventory. In particular, does not use all-files access. */
    fun load(
        cancellationSignal: CancellationSignal? = null,
        /**
         * The inventory on screen while this scan runs. Rows that did not
         * change are answered with its objects, so the heap does not hold the
         * library twice ([GalleryScanRecordReuse]).
         */
        previous: List<MediaRecord> = emptyList(),
        checkActive: () -> Unit = {}
    ): List<MediaRecord> =
        loadWithCheckpoint(cancellationSignal, previous, checkActive = checkActive).items

    internal fun loadWithCheckpoint(
        cancellationSignal: CancellationSignal? = null,
        previous: List<MediaRecord> = emptyList(),
        /**
         * #676: accept a scan during which generations only moved forward,
         * checkpointed at its start ([GalleryMediaScan.trailingChanges]).
         * Only for a caller that runs the generation delta right after.
         */
        allowTrailingChanges: Boolean = false,
        checkActive: () -> Unit = {}
    ): GalleryMediaScan = failGalleryScanOnHeapExhaustion {
        lastReusedCount = null
        loadInventory(cancellationSignal, previous, allowTrailingChanges, checkActive)
    }

    private fun loadInventory(
        cancellationSignal: CancellationSignal?,
        previous: List<MediaRecord>,
        allowTrailingChanges: Boolean,
        checkActive: () -> Unit
    ): GalleryMediaScan {
        val startedNanos = android.os.SystemClock.elapsedRealtimeNanos()
        val imageTiming = GalleryReadTiming()
        val videoTiming = GalleryReadTiming()
        val result = ArrayList<MediaRecord>(maxOf(4096, previous.size))
        val reuse = GalleryScanRecordReuse(previous)
        // Snapshot versions once per mounted *specific* volume, never once per row.
        // An unknown provider version disables persistent presentation caching.
        val versionsAtStart = mediaProviderVersions()
        // Normal edits may increment generation without resetting version.
        // Snapshot each mounted volume ONCE, never per media row.
        val generationsAtStart = mediaProviderGenerations(versionsAtStart.keys)
        // A single timezone snapshot is consistent and avoids 150k lookups.
        val scanZone = java.time.ZoneId.systemDefault()
        // The provider query itself can be expensive, even before the first
        // cursor row. Cancellation checks are cheap and do not touch media.
        checkActive()
        appendMediaTypeOrRollbackOnDenial(result) {
            readMedia(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false, result,
                cancellationSignal, checkActive, versionsAtStart, scanZone, reuse,
                timing = imageTiming)
        }
        checkActive()
        appendMediaTypeOrRollbackOnDenial(result) {
            readMedia(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, result,
                cancellationSignal, checkActive, versionsAtStart, scanZone, reuse,
                timing = videoTiming)
        }
        checkActive()
        // Refuse an internally mixed catalogue: ordinary edits change
        // generation, provider resets change version, and mount/eject changes
        // the volume key set. No partial results are ever published.
        val versionsAtEnd = mediaProviderVersions()
        val generationsAtEnd = mediaProviderGenerations(versionsAtEnd.keys)
        val coherent = sameMediaProviderScanSnapshot(
            versionsAtStart, versionsAtEnd, generationsAtStart, generationsAtEnd)
        val trailing = !coherent && allowTrailingChanges &&
            mediaProviderOnlyAdvancedDuringScan(
                versionsAtStart, versionsAtEnd, generationsAtStart, generationsAtEnd)
        if (!coherent && !trailing) throw GalleryProviderSnapshotChanged()
        lastReusedCount = reuse.reused
        // Counts only: how much of the previous inventory this scan shared.
        android.util.Log.i("ATLAS_SCAN", "event=scan_rows rows=${result.size} " +
            "reused=${reuse.reused} trailing=$trailing ${heapUseLogFields()}")
        val totalNanos = android.os.SystemClock.elapsedRealtimeNanos() - startedNanos
        val otherNanos = totalNanos - imageTiming.accountedNanos - videoTiming.accountedNanos
        // query_ms is time spent waiting for the provider; provider_ms also counts
        // the pages it prepared while rows were processed (#1547).
        android.util.Log.i("ATLAS_SCAN", "event=scan_profile rows=${result.size} " +
            imageTiming.logFields("") + " " + videoTiming.logFields("video_") + " " +
            "other_ms=${otherNanos.coerceAtLeast(0) / 1_000_000} total_ms=${totalNanos / 1_000_000}")
        val nothingChanged = reuse.isPrevious(result)
        return if (trailing) GalleryMediaScan(result,
            GalleryMediaCheckpoint(versionsAtStart, generationsAtStart), trailingChanges = true,
            nothingChanged = nothingChanged)
        else GalleryMediaScan(result, GalleryMediaCheckpoint(versionsAtEnd, generationsAtEnd),
            nothingChanged = nothingChanged)
    }

    /**
     * Generation-indexed MediaStore changes, plus exact notified item probes
     * for deletes. No whole-library cursor is opened. On API 29, missing
     * generations, provider replacement or ambiguous deletions the caller
     * must use the existing authoritative full scan.
     */
    internal fun loadIncremental(
        previous: List<MediaRecord>,
        checkpoint: GalleryMediaCheckpoint,
        hints: List<GalleryItemHint>,
        checkActive: () -> Unit = {}
    ): GalleryMediaScan = failGalleryScanOnHeapExhaustion {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R ||
            checkpoint.versions.isEmpty() ||
            checkpoint.generations.keys != checkpoint.versions.keys)
            throw GalleryDeltaUnavailable("the checkpoint has no generations")
        val versions = mediaProviderVersions()
        val generations = mediaProviderGenerations(versions.keys)
        if (versions != checkpoint.versions || generations.keys != versions.keys ||
            generations.any { (volume, current) ->
                current == null || current < (checkpoint.generations[volume] ?: Long.MAX_VALUE)
            }) throw GalleryDeltaUnavailable(checkpointMismatch(checkpoint, versions, generations))
        val changes = LinkedHashMap<GalleryMediaDeltaKey, GalleryMediaDeltaChange>()
        // The delta merge itself preserves unchanged record objects. Avoid
        // sorting all 150k previous records just to canonicalize a tiny cursor.
        val reuse = GalleryScanRecordReuse()
        val zone = java.time.ZoneId.systemDefault()
        val maxChanges = 256
        for ((volume, since) in checkpoint.generations) {
            val generation = since ?: throw GalleryDeltaUnavailable("a volume without a generation")
            for (video in listOf(false, true)) {
                checkActive()
                val rows = ArrayList<MediaRecord>()
                val collection = if (video) MediaStore.Video.Media.getContentUri(volume)
                    else MediaStore.Images.Media.getContentUri(volume)
                readMedia(collection, video, rows, null, checkActive, versions, zone, reuse,
                    "${MediaStore.MediaColumns.GENERATION_ADDED} > ? OR " +
                        "${MediaStore.MediaColumns.GENERATION_MODIFIED} > ?",
                    arrayOf(generation.toString(), generation.toString()), maxChanges)
                for (row in rows) {
                    val key = GalleryMediaDeltaKey.of(row)
                    changes[key] = GalleryMediaDeltaChange(key, row)
                    if (changes.size > maxChanges)
                        throw GalleryDeltaUnavailable("more than $maxChanges changed rows")
                }
            }
        }
        // Item callbacks can describe an absent row (deleted) that no
        // generation query can return. Never infer its volume from an ID if
        // several mounted volumes reuse that number.
        for (hint in hints) {
            checkActive()
            val rows = ArrayList<MediaRecord>(1)
            readMedia(hint.uri, hint.video, rows, null, checkActive, versions, zone, reuse,
                maxRows = 1)
            if (rows.isNotEmpty()) {
                val row = rows.single()
                if (row.id != hint.id ||
                    (hint.volume != "external" && hint.volume != row.volumeName))
                    throw GalleryDeltaUnavailable("the notified item is another one")
                val key = GalleryMediaDeltaKey.of(row)
                changes[key] = GalleryMediaDeltaChange(key, row)
            } else {
                val possible = previous.filter {
                    it.id == hint.id && it.isVideo == hint.video &&
                        (hint.volume == "external" || it.volumeName == hint.volume)
                }
                if (possible.size > 1)
                    throw GalleryDeltaUnavailable("a removed item's number is on ${possible.size} volumes")
                possible.singleOrNull()?.let { deleted ->
                    val key = GalleryMediaDeltaKey.of(deleted)
                    changes[key] = GalleryMediaDeltaChange(key, null)
                }
            }
            if (changes.size > maxChanges)
                throw GalleryDeltaUnavailable("more than $maxChanges changed rows")
        }
        val endVersions = mediaProviderVersions()
        val endGenerations = mediaProviderGenerations(endVersions.keys)
        if (!sameMediaProviderScanSnapshot(versions, endVersions, generations, endGenerations))
            throw GalleryProviderSnapshotChanged()
        GalleryMediaScan(
            mergeGalleryMediaDelta(previous, changes.values.toList()),
            GalleryMediaCheckpoint(endVersions, endGenerations)
        )
    }

    /**
     * #602: a cold start (an app update always is one) resumes from the
     * checkpoint saved with the cached catalogue instead of rereading every
     * row, and every later look (#2575) from the checkpoint of the list on
     * screen: nothing at all when Android's generation has not moved, else one presence pass per collection (`_ID`, volume and generations,
     * in the full scan's `DATE_ADDED DESC` order) finds deleted and changed
     * rows and the order to publish; full-projection rows are read only for
     * the volumes and collections that changed. The result equals the full
     * scan's list, order included ([assembleColdDelta]). Any doubt (API 29,
     * a provider reset, a mounted or removed volume, a generation going back,
     * more than
     * [COLD_DELTA_MAX_CHANGES] changed rows) throws [GalleryDeltaUnavailable]
     * and the caller runs the full scan. Generations that move during this
     * read are accepted only with [allowTrailingChanges], as for the full scan.
     */
    internal fun loadSinceCheckpoint(
        previous: List<MediaRecord>,
        checkpoint: GalleryMediaCheckpoint,
        allowTrailingChanges: Boolean = false,
        checkActive: () -> Unit = {}
    ): GalleryMediaScan = failGalleryScanOnHeapExhaustion {
        lastReusedCount = null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !coldDeltaCheckpointUsable(checkpoint))
            throw GalleryDeltaUnavailable("the checkpoint has no generations")
        val versions = mediaProviderVersions()
        val generations = mediaProviderGenerations(versions.keys)
        if (!coldDeltaMayResume(checkpoint, versions, generations))
            throw GalleryDeltaUnavailable(checkpointMismatch(checkpoint, versions, generations))
        // The same generation is the same list. Android 11 and later raise it with every
        // write, removals too: "We force wrap in a transaction to ensure that all mutations
        // increment the generation counter" (MediaProvider, SQLiteQueryBuilder).
        if (generations == checkpoint.generations) {
            lastReusedCount = previous.size
            android.util.Log.i("ATLAS_SCAN", "event=same_generation rows=${previous.size}")
            return@failGalleryScanOnHeapExhaustion GalleryMediaScan(previous, checkpoint, nothingChanged = true)
        }
        val zone = java.time.ZoneId.systemDefault()
        // One cheap pass per collection, in the full scan's order: identity,
        // volume and generations only. It finds deletions (absent rows),
        // changes (generation above the checkpoint) and the order to publish.
        val volumes = checkpoint.generations.keys.toList()
        val presence = listOf(GalleryPresence(video = false, volumes, expectedRows = previous.size),
            GalleryPresence(video = true, volumes))
        var changedCount = 0
        for (rows in presence) {
            checkActive()
            changedCount += readColdPresence(rows, checkpoint.generations,
                COLD_DELTA_MAX_CHANGES - changedCount, checkActive)
        }
        // Full-projection rows only where the presence pass saw a change.
        val changedVolumes = LinkedHashSet<Pair<String, Boolean>>()
        for (rows in presence) for (row in 0 until rows.size)
            if (rows.changed(row)) changedVolumes += rows.volume(row) to rows.video
        val reuse = GalleryScanRecordReuse(previous)
        val changed = LinkedHashMap<GalleryMediaDeltaKey, MediaRecord>()
        for ((volume, video) in changedVolumes) {
            checkActive()
            val since = checkpoint.generations[volume]
                ?: throw GalleryDeltaUnavailable("a volume without a generation")
            val rows = ArrayList<MediaRecord>()
            val collection = if (video) MediaStore.Video.Media.getContentUri(volume)
                else MediaStore.Images.Media.getContentUri(volume)
            readMedia(collection, video, rows, null, checkActive, versions, zone, reuse,
                "${MediaStore.MediaColumns.GENERATION_ADDED} > ? OR " +
                    "${MediaStore.MediaColumns.GENERATION_MODIFIED} > ?",
                arrayOf(since.toString(), since.toString()),
                COLD_DELTA_MAX_CHANGES)
            rows.forEach { changed[GalleryMediaDeltaKey.of(it)] = it }
        }
        val endVersions = mediaProviderVersions()
        val endGenerations = mediaProviderGenerations(endVersions.keys)
        val coherent = sameMediaProviderScanSnapshot(versions, endVersions, generations, endGenerations)
        val trailing = !coherent && allowTrailingChanges &&
            mediaProviderOnlyAdvancedDuringScan(versions, endVersions, generations, endGenerations)
        if (!coherent && !trailing) throw GalleryProviderSnapshotChanged()
        // A present row without a record (changed between the two reads and
        // not re-read): any doubt, the authoritative full scan.
        val items = assembleColdDelta(previous, reuse, presence, changed)
            ?: throw GalleryProviderSnapshotChanged()
        lastReusedCount = (items.size - changed.size).coerceAtLeast(0)
        android.util.Log.i("ATLAS_SCAN", "event=cold_delta rows=${items.size} " +
            "changed=${changed.size} deleted=${(previous.size + changed.size - items.size)
                .coerceAtLeast(0)} trailing=$trailing")
        val nothingChanged = items === previous || reuse.isPrevious(items)
        if (trailing) GalleryMediaScan(items, GalleryMediaCheckpoint(versions, generations),
            trailingChanges = true, nothingChanged = nothingChanged)
        else GalleryMediaScan(items, GalleryMediaCheckpoint(endVersions, endGenerations),
            nothingChanged = nothingChanged)
    }

    /**
     * #602: the cold delta's presence pass over one collection. Returns how many rows changed since [since]; more than
     * [maxChanged] makes the full scan simpler.
     */
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private fun readColdPresence(
        target: GalleryPresence, since: Map<String, Long?>, maxChanged: Int, checkActive: () -> Unit
    ): Int {
        val video = target.video
        val uri = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.VOLUME_NAME,
            MediaStore.MediaColumns.GENERATION_ADDED, MediaStore.MediaColumns.GENERATION_MODIFIED,
            MediaStore.MediaColumns.DATE_ADDED)
        var changed = 0
        var rowIndex = 0
        var lastId = Long.MIN_VALUE
        try {
            MediaIdPages { after ->
                queryIdPage(uri, projection, after, GALLERY_PRESENCE_PAGE_ROWS, null)
            }.forEach {
                val idxId = it.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val idxVolume = it.getColumnIndexOrThrow(MediaStore.MediaColumns.VOLUME_NAME)
                val idxAdded = it.getColumnIndexOrThrow(MediaStore.MediaColumns.GENERATION_ADDED)
                val idxModified = it.getColumnIndexOrThrow(MediaStore.MediaColumns.GENERATION_MODIFIED)
                val idxDate = it.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                while (it.moveToNext()) {
                    checkGalleryScanCancellation(rowIndex++, checkActive)
                    val id = requireMediaStoreItemId(it.getLong(idxId))
                    lastId = requireAscendingMediaId(lastId, id)
                    val volume = requireMountedMediaVolume(it.stringOr(idxVolume, ""), since.keys)
                    val saved = since[volume]
                        ?: throw GalleryDeltaUnavailable("a volume without a generation")
                    val isChanged = it.getLong(idxAdded) > saved || it.getLong(idxModified) > saved
                    if (isChanged && ++changed > maxChanged)
                        throw GalleryDeltaUnavailable("more than $COLD_DELTA_MAX_CHANGES changed rows")
                    target.add(id, volume, isChanged, it.longOr(idxDate))
                }
            }
        } catch (unsupported: GalleryPagingUnsupported) {
            android.util.Log.w("ATLAS_SCAN", "event=paged_read_unsupported read=presence video=$video", unsupported)
            throw GalleryDeltaUnavailable(unsupported.message)
        }
        return changed
    }

    /** One page of a collection by ascending `_ID` ([MediaIdPages]). */
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private fun queryIdPage(
        uri: android.net.Uri, projection: Array<String>, afterId: Long, rows: Int,
        cancellationSignal: CancellationSignal?
    ): Cursor = requireMediaCatalogueCursor(context.contentResolver.query(uri, projection,
        android.os.Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.MediaColumns._ID} > ?")
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(afterId.toString()))
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${MediaStore.MediaColumns._ID} ASC")
            putString(ContentResolver.QUERY_ARG_SQL_LIMIT, rows.toString())
        }, cancellationSignal))

    /** O(mounted volumes) provider IPCs; no full MediaStore cursor. */
    internal fun currentCheckpoint(): GalleryMediaCheckpoint {
        val versions = mediaProviderVersions()
        return GalleryMediaCheckpoint(versions, mediaProviderGenerations(versions.keys))
    }

    private fun mediaProviderVersions(): Map<String, String?> =
        // Failure to enumerate volumes must fail the whole scan. Returning an
        // empty map on provider IPC failure used to silently publish an empty
        // gallery even when photos still existed.
        MediaStore.getExternalVolumeNames(context).associateWith { volume ->
            // Android documents null version when the volume is unmounted.
            // Swallowing that failure into two equal null snapshots allowed
            // a false successful catalogue. Let IPC exceptions propagate.
            val version = MediaStore.getVersion(context, volume)
            if (version.isNullOrBlank())
                throw GalleryProviderVersionUnavailable()
            version
        }

    private fun mediaProviderGenerations(volumeNames: Set<String>): Map<String, Long?> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            volumeNames.associateWith { name ->
                // A generation IPC failure invalidates the scan. Treating it
                // as zero/null would make a torn catalogue look consistent.
                MediaStore.getGeneration(context, name)
            }
        else emptyMap()

    private fun readMedia(
        uri: android.net.Uri, video: Boolean, target: MutableList<MediaRecord>,
        cancellationSignal: CancellationSignal?, checkActive: () -> Unit,
        providerVersions: Map<String, String?>,
        scanZone: java.time.ZoneId,
        reuse: GalleryScanRecordReuse,
        selection: String? = null,
        selectionArgs: Array<String>? = null,
        maxRows: Int = Int.MAX_VALUE,
        timing: GalleryReadTiming = GalleryReadTiming()
    ) {
        val projection = mutableListOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.VOLUME_NAME,
            MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT,
            MediaStore.MediaColumns.ORIENTATION,
            "datetaken"
        )
        if (video) projection.add(MediaStore.Video.Media.DURATION)
        if (Build.VERSION.SDK_INT >= 30) {
            projection.add(MediaStore.MediaColumns.GENERATION_MODIFIED)
            projection.add(MediaStore.MediaColumns.IS_FAVORITE)
        }
        // The external collection is a union of mounted volumes. Resolve
        // every row to its actual volume-specific item URI, otherwise a
        // repeated numeric _ID can address the wrong storage device.
        // Precompute one collection URI per volume, not per catalogue row.
        val specificCollections = providerVersions.keys.associateWith { volume ->
            // As ContentUris.withAppendedId builds it, without a Uri per row.
            "${if (video) MediaStore.Video.Media.getContentUri(volume)
                else MediaStore.Images.Media.getContentUri(volume)}/"
        }
        var rowIndex = 0
        // Set while a paged read runs: the order to restore, and the last `_ID` seen.
        var order: NewestAddedOrder? = null
        var lastId = Long.MIN_VALUE
        fun appendRows(cursor: Cursor) {
            val began = android.os.SystemClock.elapsedRealtimeNanos()
            val idxId = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val idxName = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val idxPath = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
            val idxSize = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val idxModified = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
            val idxDate = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
            val idxTaken = cursor.getColumnIndex("datetaken")
            val idxVolume = cursor.getColumnIndex(MediaStore.MediaColumns.VOLUME_NAME)
            val idxWidth = cursor.getColumnIndex(MediaStore.MediaColumns.WIDTH)
            val idxHeight = cursor.getColumnIndex(MediaStore.MediaColumns.HEIGHT)
            val idxOrientation = cursor.getColumnIndex(MediaStore.MediaColumns.ORIENTATION)
            val idxGeneration = if (Build.VERSION.SDK_INT >= 30)
                cursor.getColumnIndex(MediaStore.MediaColumns.GENERATION_MODIFIED) else -1
            val idxFavorite = if (Build.VERSION.SDK_INT >= 30)
                cursor.getColumnIndex(MediaStore.MediaColumns.IS_FAVORITE) else -1
            val idxDuration = if (video) cursor.getColumnIndex(MediaStore.Video.Media.DURATION) else -1
            while (cursor.moveToNext()) {
                if (rowIndex >= maxRows) throw GalleryDeltaUnavailable("more than $maxRows changed rows")
                checkGalleryScanCancellation(rowIndex++, checkActive)
                // NULL getLong() becomes zero; zero/negative IDs are not
                // addressable MediaStore items. Reject the entire cursor
                // rather than publish a fabricated URI or People identity.
                val id = requireMediaStoreItemId(cursor.getLong(idxId))
                if (order != null) lastId = requireAscendingMediaId(lastId, id)
                val name = cursor.stringOr(idxName, "")
                val folder = reuse.shared(cursor.stringOr(idxPath, ""))
                val modified = cursor.longOr(idxModified)
                val volume = reuse.shared(requireMountedMediaVolume(
                    cursor.stringOr(idxVolume, ""), providerVersions.keys))
                // A missing/migrating mounted-volume mapping invalidates the
                // entire scan. Never silently publish a partial People album.
                val itemCollection = specificCollections[volume]
                    ?: throw IllegalStateException("Media volume unavailable during catalogue scan")
                val added = cursor.longOr(idxDate)
                val dates = resolveMediaDate(cursor.longOr(idxTaken), name, modified, added, scanZone)
                // A provider's absent/NULL orientation is unknown, not 0°.
                // Do not fabricate landscape ratio rows from missing metadata.
                val orientationPresent =
                    idxOrientation >= 0 && !cursor.isNull(idxOrientation)
                target.add(reuse.canonical(MediaRecord(
                    id = id,
                    uri = itemCollection + id,
                    name = name, relativePath = folder,
                    sizeBytes = cursor.longOr(idxSize), takenAtMillis = dates.millis,
                    isVideo = video, durationMillis = cursor.longOr(idxDuration),
                    modifiedAtSeconds = modified,
                    volumeName = volume,
                    providerVersion = providerVersions[volume],
                    generationModified = cursor.longOr(idxGeneration),
                    widthPixels = mediaPixelDimensionOrUnknown(cursor.longOr(idxWidth)),
                    heightPixels = mediaPixelDimensionOrUnknown(cursor.longOr(idxHeight)),
                    orientationDegrees = mediaOrientationDegreesOrUnknown(
                        if (orientationPresent) cursor.getLong(idxOrientation) else 0L,
                        orientationPresent),
                    isFavorite = cursor.longOr(idxFavorite) != 0L,
                    favoriteKnown = idxFavorite >= 0 && !cursor.isNull(idxFavorite),
                    dateSource = dates.source
                )))
                order?.add(added)
            }
            timing.rowNanos += android.os.SystemClock.elapsedRealtimeNanos() - began
        }
        // #1547: a whole collection is read in `_ID` pages. A change read (a
        // selection, at most a few hundred rows) and API 29, whose query has no
        // LIMIT argument, keep one cursor.
        if (selection == null && maxRows == Int.MAX_VALUE && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val from = target.size
            val columns = projection.toTypedArray()
            val pages = MediaIdPages { after ->
                queryIdPage(uri, columns, after, GALLERY_PAGE_ROWS, cancellationSignal)
            }
            try {
                val newestFirst = NewestAddedOrder()
                order = newestFirst
                pages.forEach(::appendRows)
                newestFirst.applyTo(target, from)
                return
            } catch (unsupported: GalleryPagingUnsupported) {
                android.util.Log.w("ATLAS_SCAN", "event=paged_read_unsupported read=full video=$video", unsupported)
                target.subList(from, target.size).clear()
                order = null
                rowIndex = 0
            } finally {
                timing.pages += pages.pages
                timing.waitNanos += pages.waitNanos
                timing.providerNanos += pages.providerNanos
            }
        }
        val queryStarted = android.os.SystemClock.elapsedRealtimeNanos()
        val cursor = requireMediaCatalogueCursor(
            context.contentResolver.query(uri, projection.toTypedArray(), selection, selectionArgs,
                "${MediaStore.MediaColumns.DATE_ADDED} DESC", cancellationSignal))
        val queryNanos = android.os.SystemClock.elapsedRealtimeNanos() - queryStarted
        timing.waitNanos += queryNanos
        timing.providerNanos += queryNanos
        cursor.use(::appendRows)
    }

    // A NULL cell reads as 0 or null (Cursor window contract), so no separate
    // isNull call: a scan makes these calls four million times.
    private fun Cursor.longOr(index: Int): Long = if (index < 0) 0L else getLong(index)

    private fun Cursor.stringOr(index: Int, fallback: String): String =
        if (index < 0) fallback else getString(index) ?: fallback
}

/**
 * Keep a completed, same-scope catalogue's identity across a no-op provider
 * refresh. The scanner already reuses unchanged record objects; comparing
 * references is O(n) off the Compose path and rejects even one changed row.
 * Epoch/provenance still advance independently. A different grant NEVER reuses
 * the old source, including selected-photo grant transitions.
 */
internal fun retainUnchangedGalleryCatalogue(
    previous: GalleryPublishedInventory,
    scanned: List<MediaRecord>,
    grant: GalleryMediaGrant
): List<MediaRecord> {
    if (!grant.hasAny || previous.observedGrant != grant ||
        previous.items.size != scanned.size) return scanned
    for (index in scanned.indices) {
        if (previous.items[index] !== scanned[index]) return scanned
    }
    return previous.items
}

// Keep ownership of the request, but suspend outside cursors and before
// the final grant/observer checks. An empty screen needs its first inventory now.
internal suspend fun <T> refreshRead(hasInventory: Boolean, read: suspend () -> T): T {
    suspend fun awaitWindow() {
        while (hasInventory && ThumbnailPipeline.gridScrolling) delay(32L)
    }
    awaitWindow()
    val result = withContext(Dispatchers.IO) {
        WorkOverlap.shared.stepped(WorkOverlap.REFRESH) { read() }
    }
    awaitWindow()
    return result
}

private const val V4_NOT_LINKED = "No V4 live export linked"
private const val V4_LINKED = "V4 live export linked"

class GalleryViewModel(application: Application): AndroidViewModel(application) {
    init { startupTrace?.mark(StartupPhase.VM) }

    // NAV-1 (#1808): the app's one back stack (NavPageState.kt). Kept here
    // across rotation; MainActivity saves its route flags for process death.
    // A person, results and a deck stay in memory only: never saved state.
    internal val navBase = mutableStateOf(navRootOf(NavPageState()))
    /** Flags written since the last settle; null when none are pending. */
    internal val navDraft = mutableStateOf<NavPageState?>(null)
    internal val navHow = mutableStateOf(NavCommit.FOLLOW)
    /** What the app shows: the stack with the pending writes committed. */
    internal val navView = derivedStateOf {
        navDraft.value?.let { navBase.value.commit(it, navHow.value) } ?: navBase.value
    }
    internal var navRestoreChecked = false
    /** A6 (#1018): the publication whose first frame is still to be measured. */
    internal val publicationFrames = PublicationFrameTimer()
    /** A10/A11 (#1020): when the person page or Search now opening was tapped. */
    internal val pageEntries = PageEntryTimer()
    /** FLOW-7A (#1592): told just before a write changes the shown page, while it is still drawn. */
    internal var onNavWillMove: (() -> Unit)? = null
    private var navMoveNoted = false
    /** Slab taps so far: a reset cuts instead of animating a pop. */
    internal var navResets = 0
    private fun noteNavMove() {
        if (navMoveNoted) return
        navMoveNoted = true
        onNavWillMove?.invoke()
    }
    private var navHost: Any? = null
    internal fun <T> navField(get: (NavPageState) -> T, set: (NavPageState, T) -> NavPageState) =
        NavField(this, get, set)
    internal fun editNav(change: (NavPageState) -> NavPageState) {
        val from = navDraft.value ?: navBase.value.state
        val to = change(from)
        if (to == from) return
        if (to.page(true) != from.page(true) || to.level != from.level) noteNavMove()
        pageEntries.moved(from, to, navHow.value, android.os.SystemClock.elapsedRealtimeNanos())
        navDraft.value = to
    }
    /** Ends one event's batch of writes: the stack takes what it shows. */
    internal fun settleNav() {
        navMoveNoted = false
        if (navDraft.value == null && navHow.value == NavCommit.FOLLOW) return
        val shown = navView.value
        Snapshot.withMutableSnapshot {
            navBase.value = shown
            navDraft.value = null
            navHow.value = NavCommit.FOLLOW
        }
    }
    /** Back: the entry under the current one, exactly as it was. */
    internal fun popNav(): Boolean {
        settleNav()
        val popped = navBase.value.popped() ?: return false
        noteNavMove()
        navBase.value = popped
        return true
    }
    /** The writes that follow go to another place: Back comes back here. */
    internal fun jumpNav() { settleNav(); noteNavMove(); navHow.value = NavCommit.JUMP; navDraft.value = navBase.value.state }
    /** The writes that follow start over at a slab root. */
    internal fun resetNav() { settleNav(); if (navBase.value.depth > 0) rotation.forgetSearches(); navResets++; navHow.value = NavCommit.RESET; navDraft.value = navBase.value.state }
    /**
     * A new Activity took over (rotation). The open pages carry over, an imported person's (#2266)
     * only on the People list it was opened from: in another one its id may be somebody else.
     */
    internal fun adoptNavHost(host: Any) {
        if (navHost === host) return
        if (navHost != null) {
            settleNav()
            // ROT-1 (#1192): the Declutter deck rides along; the new Activity checks its grant and
            // publication (RotationRoutes.declutterGate) before showing it.
            // ROT-1b (#1944): so do search by face and Find similar, judged here on the live
            // Android grant, before the new Activity draws a first frame.
            val grant = readGalleryMediaGrant(getApplication<Application>())
            val published = publishedInventory.value
            val keepSearch = rotation.resultGateHolds(grant, published.epoch, published.showable(grant))
            if (!keepSearch) rotation.logSearchClosed("new_activity", grant, published)
            navBase.value = navBase.value.mapEntries {
                it.withoutComposeOnly(keepDeclutter = true, keepSearch = keepSearch,
                    keepPerson = rotation.shows(_people.value))
            }
            if (keepSearch) rotation.results?.rehostGrids() else rotation.clearResults()
        }
        navHost = host
        navRestoreChecked = true
    }
    // Pending photo/album selection only survives configuration changes; never Bundle saves.
    internal val pendingSelectionRotationState = mutableStateOf<SelectionRotationState?>(null)
    // Person selections share that configuration-only lifetime, never Android saved state.
    internal val pendingPersonSelectionRotationState = mutableStateOf<PersonSelectionRotationSnapshot?>(null)
    // ROT-1 (#1192): open viewer, search, person page and Declutter review; same lifetime.
    internal val rotation = RotationRoutes()
    private val repo = GalleryRepository(application)
    private val peopleRepo = PeopleRepository(application)
    // #435: opened and read on IO only; the first Photos grid never waits on its load.
    private val v4LinkPrefs by lazy {
        application.getSharedPreferences("atlas_v4_live_sync", Context.MODE_PRIVATE)
    }
    private val peopleCsvGate = PeopleCsvSyncCoordinator()
    private var v4SyncRunning = false
    private val _v4SyncState = MutableStateFlow(V4_NOT_LINKED)
    val v4SyncState = _v4SyncState.asStateFlow()
    init {
        viewModelScope.launch(Dispatchers.IO) {
            // Only the untouched initial text is replaced: a link or import
            // that already finished has published the newer state itself.
            if (v4LinkPrefs.contains("uri")) _v4SyncState.compareAndSet(V4_NOT_LINKED, V4_LINKED)
        }
    }
    private val _people = MutableStateFlow<List<PersonEntry>>(emptyList())
    val people = _people.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private val refreshQueue = GalleryRefreshQueue()
    private val activeScan = GalleryScanSupersession()
    private var clearing = false
    private var mediaAccessRevoked = false
    private val _publishedInventory = MutableStateFlow(
        GalleryPublishedInventory(epoch = 0L, items = emptyList())
    )
    internal val publishedInventory = _publishedInventory.asStateFlow()
    // ORG-1 (#1567): albums follow their photos off the main thread. Idle, and
    // nothing opened, until an album exists; never runs on the disk cache.
    internal val collections = nl.atlas.gallery.featurecollections.CollectionsRuntime(
        nl.atlas.gallery.featurecollections.AndroidCollectionsEnvironment(application), viewModelScope
    ).also { runtime ->
        runtime.follow(_publishedInventory.map { published ->
            nl.atlas.gallery.featurecollections.collectionsCatalogueOf(published) {
                nl.atlas.gallery.featurecollections.mountedMediaVolumes(application)
            }
        })
    }
    /** NOTE-1 (#2414): what the person wrote about photos; opened only once there is a memory. */
    internal val memories = nl.atlas.gallery.featurenotes.PhotoMemories(application, publishedInventory)
    private val _failedInventoryEpoch = MutableStateFlow(0L)
    val failedInventoryEpoch = _failedInventoryEpoch.asStateFlow()
    // #505: cold start opens straight into the last catalogue from disk.
    private val inventoryCache = GalleryInventoryCacheFile {
        java.io.File(application.noBackupFilesDir, GALLERY_INVENTORY_CACHE_FILE)
    }
    private var inventoryCacheWrite: Job? = null
    @Volatile private var inventoryDirty = true
    private val mediaChangeVersion = AtomicLong(0L)
    // Bound to the exact most recently published full/delta scan, never the
    // last completed but rejected IO query or an unvalidated disk cache.
    private var publishedCheckpoint: GalleryMediaCheckpoint? = null
    /**
     * #2575: the newest checkpoint at which Atlas asked which photos there are. A delta reads only the
     * items Android named, so it can pass the removal of a photo Android has not spoken of yet; the
     * checkpoint it ends at then proves nothing about that photo. Looks for changes and the saved list
     * therefore start from this one. Together with [publishedCheckpoint] null or not.
     */
    private var presenceCheckpoint: GalleryMediaCheckpoint? = null
    /**
     * #602: the checkpoint saved with the cached catalogue now on screen, under
     * exactly the live full grant. Only the first scan of this process may
     * resume from it; anything else clears it.
     */
    private var cachedCheckpoint: GalleryMediaCheckpoint? = null
    private val pendingChangedItems = LinkedHashMap<String, GalleryItemHint>()
    private var pendingUnknownChange = false
    private var incrementalJob: Job? = null
    private var firstBurstObservedNanos = 0L
    /** [refresh] was called and no scan has published since. */
    private var publicationAsked = false
    /** #2575: who asked since the last scan began, in order; that scan answers all of them. */
    private val scanAsks = LinkedHashSet<GalleryScanAsk>()
    /** Why the delta before the next scan gave up, in its own words. */
    private var deltaGaveUp: String? = null
    // Prevent an unbounded automatic rescan loop on a busy import/reindex.
    // A second provider change requires a later explicit refresh/resume.
    private val automaticRetryBudget = GalleryAutomaticRetryBudget()
    // Main-dispatcher-owned and cancellable; never persist failed-scan ownership.
    private var pendingSnapshotRetry: Job? = null

    // MediaStore notifications avoid querying every file on every resume.
    // The explicit Refresh button still forces a full inventory rebuild.
    private val mediaObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            mediaChanged(emptyList(), 0)
        }

        override fun onChange(selfChange: Boolean, uri: Uri?) {
            mediaChanged(if (uri == null) emptyList() else listOf(uri), 0)
        }

        override fun onChange(selfChange: Boolean, uris: Collection<Uri>, flags: Int) {
            mediaChanged(uris, flags)
        }
    }

    /** One bounded 120 ms coalescing window for a camera burst. */
    private fun mediaChanged(uris: Collection<Uri>, flags: Int) {
        mediaChangeVersion.incrementAndGet()
        inventoryDirty = true
        if (firstBurstObservedNanos == 0L) firstBurstObservedNanos = System.nanoTime()
        val knownMutation = Build.VERSION.SDK_INT >= 30 && flags and
            (ContentResolver.NOTIFY_INSERT or ContentResolver.NOTIFY_UPDATE or
                ContentResolver.NOTIFY_DELETE) != 0
        if (uris.isEmpty()) pendingUnknownChange = true
        for (uri in uris) {
            val hint = galleryItemHintOrNull(uri)
            if (hint != null) {
                // Insert/update changes are found by generation without one
                // additional query for each camera burst item. Exact item
                // probes are needed only when deletion may have occurred.
                if (!knownMutation ||
                    flags and ContentResolver.NOTIFY_DELETE != 0)
                    pendingChangedItems[uri.toString()] = hint
            } else {
                // A collection callback does not name the changed row. Even
                // NOTIFY_INSERT is not proof that a generation-filter query
                // will discover it on every provider: use the full scan.
                pendingUnknownChange = true
            }
        }
        if (pendingChangedItems.size > 64) pendingUnknownChange = true
        launchIncremental(120)
    }

    /**
     * #676: true while the running full scan will publish and then run the
     * generation delta itself (full image+video grant). A MediaStore change
     * during that scan then waits for it instead of superseding it: a
     * screenshot taken during the cold-start scan used to restart it.
     */
    private var runningScanFollowsUp = false

    private fun launchIncremental(delayMillis: Long, resumeCheck: Boolean = false) {
        incrementalJob?.cancel()
        incrementalJob = viewModelScope.launch {
            if (delayMillis > 0) delay(delayMillis)
            if (clearing || mediaAccessRevoked) return@launch
            if (_busy.value) {
                // The running scan follows up with this delta when it ends.
                if (runningScanFollowsUp) return@launch
                // Do not discard a callback while a full scan is in flight.
                // Queue exactly one authoritative follow-up via the existing
                // refresh gate; its finally block starts the queued scan.
                rescan(GalleryScanAsk.NOTICE)
                return@launch
            }
            if (pendingUnknownChange && !resumeCheck) {
                // No item to look at: the scan compares every photo with the checkpoint.
                rescan(GalleryScanAsk.NOTICE)
                return@launch
            }
            val snapshot = _publishedInventory.value
            val checkpoint = publishedCheckpoint ?: return@launch
            val grant = readGalleryMediaGrant(getApplication<Application>())
            // Selected-media access can change without an observer notification.
            // Only full image+video grants are eligible for background deltas.
            if (!grant.images || !grant.videos ||
                snapshot.fromCache || snapshot.observedGrant != grant) {
                // A resume check has no callback to wait for: without a usable
                // delta, the moved generation still needs the full scan.
                if (resumeCheck) { inventoryDirty = true; rescan(GalleryScanAsk.RESUME) }
                return@launch
            }
            val hints = pendingChangedItems.values.toList()
            val observerRevision = mediaChangeVersion.get()
            WorkOverlap.shared.start(WorkOverlap.REFRESH)
            val result = try {
                refreshRead(snapshot.items.isNotEmpty()) {
                    val context = currentCoroutineContext()
                    // #1552 resume check: a generation moved while no callback was
                    // seen (process asleep). The checkpoint delta finds deleted rows
                    // too, without the full rescan a plain resume must not cost.
                    if (resumeCheck) repo.loadSinceCheckpoint(snapshot.items, checkpoint) {
                        context.ensureActive()
                    } else repo.loadIncremental(snapshot.items, checkpoint, hints) {
                        context.ensureActive()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // Unsupported provider filters, snapshot churn and ambiguous
                // IDs fail closed to the existing fully validated inventory read.
                val why = scanFailure(failure)
                deltaGaveUp = why
                android.util.Log.i("ATLAS_SCAN", "event=delta_gave_up why=${withoutPrivateLines(why).joinToString("\n")}")
                if (!clearing && !mediaAccessRevoked) rescan(GalleryScanAsk.DELTA)
                return@launch
            } finally {
                WorkOverlap.shared.finish(WorkOverlap.REFRESH)
            }
            val unchanged = result.items === snapshot.items ||
                (resumeCheck && sameGalleryRows(result.items, snapshot.items))
            // #2312: the lists on screen first, so no page starts over when the change arrives.
            if (!unchanged) listsAhead.prepare(snapshot.items, result.items)
            val liveGrant = readGalleryMediaGrant(getApplication<Application>())
            if (clearing || mediaAccessRevoked || _busy.value ||
                _publishedInventory.value !== snapshot ||
                observerRevision != mediaChangeVersion.get() || liveGrant != grant) {
                inventoryDirty = true
                return@launch
            }
            if (unchanged) {
                publishedCheckpoint = result.checkpoint
                if (resumeCheck) presenceCheckpoint = result.checkpoint
                pendingChangedItems.clear()
                pendingUnknownChange = false
                inventoryDirty = false
                firstBurstObservedNanos = 0L
                return@launch
            }
            val ticket = refreshQueue.request()
            if (refreshQueue.begin() != ticket) {
                rescan(GalleryScanAsk.NOTICE)
                return@launch
            }
            // Main dispatcher: no suspend from the final provider/grant/
            // observer check through publication of the matched epoch+items.
            publish(GalleryPublishedInventory(
                ticket, result.items, grant, incremental = true
            ))
            publishedCheckpoint = result.checkpoint
            if (resumeCheck) presenceCheckpoint = result.checkpoint
            pendingChangedItems.clear()
            pendingUnknownChange = false
            inventoryDirty = false
            _error.value = null
            refreshQueue.finish(ticket)
            saveInventoryCache(grant, result.items, presenceCheckpoint)
            val elapsed = ((System.nanoTime() - firstBurstObservedNanos) /
                1_000_000L).coerceAtLeast(0L)
            firstBurstObservedNanos = 0L
            android.util.Log.i("ATLAS_SCAN",
                "event=delta_published changed=${hints.size} elapsed_ms=$elapsed")
        }
    }

    /** #1209: the fence decides first which decoded pictures this catalogue may still show. */
    private fun publish(inventory: GalleryPublishedInventory) {
        inventory.observedGrant?.let(decodedImageFence::publishing)
        val before = _publishedInventory.value.items
        _publishedInventory.value = inventory
        SharpThumbnails.published(before, inventory)
        startupTrace?.inventory(if (inventory.fromCache) StartupPhase.PUBLISHED else StartupPhase.FRESH, inventory)
        if (!inventory.fromCache) publicationAsked = false
    }

    private fun cancelIncremental() {
        incrementalJob?.cancel()
        incrementalJob = null
        pendingChangedItems.clear()
        pendingUnknownChange = false
        firstBurstObservedNanos = 0L
    }

    // #41: the cold-start scan waits for this before it picks the rows to
    // share, or cache and scan would each hold a full copy of the library.
    private var cachedInventoryLoad: Job? = null

    // HIDE-1 (#585): the Hidden set is read in the same IO pass as the cached
    // catalogue and published just before it, so the first cached grid frame can
    // draw already filtered. Null still means "unknown" (fail-closed in the UI).
    internal val hiddenLive = nl.atlas.gallery.featurepersistence.HiddenLiveSet()
    internal val hiddenPrefetch = hiddenLive.keys

    /** #2312: the lists on screen, made again for the next library before it is published. */
    internal val listsAhead = ListsAhead()

    init {
        application.contentResolver.registerContentObserver(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, mediaObserver
        )
        application.contentResolver.registerContentObserver(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, mediaObserver
        )
        refreshPeople()
        loadCachedInventory()
    }

    /**
     * Publishes the on-disk catalogue only while no scan has published yet
     * and Android still grants media access. The normal resume/permission
     * flow starts the real scan in parallel, which then replaces it.
     */
    private fun loadCachedInventory() {
        cachedInventoryLoad = viewModelScope.launch {
            var hidden: Set<String>? = null
            var opening: OpeningLists? = null
            val read = try {
                startupTrace?.mark(StartupPhase.ENQUEUE)
                withContext(Dispatchers.IO) {
                    startupTrace?.mark(StartupPhase.IO)
                    hidden = try {
                        nl.atlas.gallery.featurepersistence.HiddenMediaStore(getApplication<Application>())
                            .use { it.readOrNull() }
                    } catch (_: Exception) { null }
                    val readContext = currentCoroutineContext()
                    startupStage("decode", { it?.items?.size ?: -1 }) {
                        inventoryCache.read { readContext.ensureActive() }
                    }.also { cached ->
                        startupTrace?.mark(StartupPhase.READ)
                        // The screen is being made meanwhile; what it is going to ask for first is ready then.
                        val known = hidden
                        if (cached != null && known != null) opening = getApplication<Application>()
                            .openingPictures(cached.items, known) { readContext.ensureActive() }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                android.util.Log.e("ATLAS_SCAN", "cache read failed", failure)
                null
            }
            hiddenLive.seedFromDisk(hidden)
            val cached = read ?: return@launch
            val current = _publishedInventory.value
            startupTrace?.mark(StartupPhase.CHECK)
            val liveGrant = readGalleryMediaGrant(getApplication<Application>())
            startupTrace?.mark(StartupPhase.CHECKED)
            if (mayShowCachedGalleryInventory(current, liveGrant, mediaAccessRevoked,
                    cached.grant)) {
                opening?.let(listsAhead::open)
                publish(GalleryPublishedInventory(
                    current.epoch, cached.items, liveGrant, fromCache = true))
                cachedCheckpoint = cached.checkpoint?.takeIf {
                    cached.grant == liveGrant && galleryDeltaEligible(liveGrant)
                }
                android.util.Log.i("ATLAS_SCAN", "cache published items=${cached.items.size} " +
                    "checkpoint=${cachedCheckpoint != null}")
            }
        }
    }

    private fun saveInventoryCache(
        grant: GalleryMediaGrant, items: List<MediaRecord>,
        checkpoint: GalleryMediaCheckpoint? = null
    ) {
        inventoryCacheWrite?.cancel()
        inventoryCacheWrite = viewModelScope.launch(Dispatchers.IO) {
            val writeContext = currentCoroutineContext()
            // #602: items and the checkpoint they were published at, together.
            inventoryCache.write(grant, items,
                checkpoint = checkpoint?.takeIf { galleryDeltaEligible(grant) }) {
                writeContext.ensureActive()
            }
        }
    }

    fun refreshIfChanged() {
        if (clearing || mediaAccessRevoked) return
        // #676: a running delta-following scan picks the change up itself.
        if (_busy.value && runningScanFollowsUp) return
        if (inventoryDirty) {
            rescan(GalleryScanAsk.RESUME)
            return
        }
        // Resume can miss a provider notification (including changes while the
        // process was dead). Reading generations per mounted volume is cheap;
        // never infer freshness from the in-process observer's dirty bit alone.
        // Without a published baseline (cache still shown, or no scan has
        // published yet) there is nothing to compare: the pending scan owns
        // freshness. A plain resume, e.g. a rotation, must not force a rescan.
        val publication = _publishedInventory.value
        val checkpoint = publishedCheckpoint
        if (_busy.value || checkpoint == null || publication.fromCache) return
        viewModelScope.launch {
            val atStart = publication
            val result = try {
                withContext(Dispatchers.IO) {
                    repo.currentCheckpoint()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                android.util.Log.w("ATLAS_SCAN", "event=resume_freshness_failed", e)
                inventoryDirty = true
                if (!_busy.value && !clearing && !mediaAccessRevoked) rescan(GalleryScanAsk.RESUME)
                return@launch
            }
            if (clearing || mediaAccessRevoked || _publishedInventory.value !== atStart ||
                publishedCheckpoint != checkpoint) return@launch
            if (result != checkpoint && !_busy.value) {
                // A missed callback might be an insert, edit or deletion. The
                // checkpoint delta reads presence per collection (deletions
                // included) and publishes only a real change; it falls back to
                // the full scan itself on any doubt. Unrelated files bumping the
                // volume generation no longer cost a full rescan per resume.
                launchIncremental(0, resumeCheck = true)
            }
        }
    }

    /**
     * Same rows by identity and provider change stamps, in any order. A cold
     * delta with no changed and no deleted row can still assemble the list in
     * a different order than the hint delta that published it; republishing
     * that bumps the epoch, and a selection saved across a rotation restores
     * only onto its own epoch, so it was dropped (#1552 CI, SelectionMove
     * RepublicationLightJourneyTest after rotateTo(landscape = false)).
     */
    private fun sameGalleryRows(a: List<MediaRecord>, b: List<MediaRecord>): Boolean {
        if (a.size != b.size) return false
        val byKey = HashMap<Triple<String?, Boolean, Long>, MediaRecord>(b.size * 2)
        for (y in b) byKey[Triple(y.volumeName, y.isVideo, y.id)] = y
        if (byKey.size != b.size) return false
        return a.all { x ->
            val y = byKey[Triple(x.volumeName, x.isVideo, x.id)]
            y != null && x.uri == y.uri && x.generationModified == y.generationModified &&
                x.modifiedAtSeconds == y.modifiedAtSeconds && x.sizeBytes == y.sizeBytes
        }
    }

    override fun onCleared() {
        clearing = true
        cancelIncremental()
        pendingSnapshotRetry?.cancel()
        pendingSnapshotRetry = null
        // Abort a blocked provider query BEFORE clearing its coroutine scope.
        activeScan.abortAll()
        getApplication<Application>().contentResolver.unregisterContentObserver(mediaObserver)
        collections.close()
        memories.close()
        super.onCleared()
    }

    /**
     * Full access loss is not just a hidden Compose screen: drop references
     * to the previously allowed inventory, abort its provider query and
     * prevent any queued read until Android grants fresh access.
     * Called only from the UI main thread, safe to repeat on recreation.
     */
    fun revokeMediaAccess() {
        if (mediaAccessRevoked) return
        cancelIncremental()
        publishedCheckpoint = null
        presenceCheckpoint = null
        cachedCheckpoint = null
        pendingSnapshotRetry?.cancel()
        pendingSnapshotRetry = null
        mediaAccessRevoked = true
        inventoryCacheWrite?.cancel()
        inventoryCacheWrite = null
        inventoryCache.invalidate()
        // A delayed revoke cleanup must not delete bytes from a later grant.
        viewModelScope.launch(Dispatchers.IO) { inventoryCache.deleteIfRevoked() }
        val ticket = refreshQueue.pauseForAccessLoss()
        // The epoch-first snapshot equality never scans previous 150k items.
        decodedImageFence.observe(GalleryMediaGrant(images = false, videos = false, selected = false))
        _publishedInventory.value = GalleryPublishedInventory(ticket, emptyList())
        _failedInventoryEpoch.value = 0L
        _error.value = null
        inventoryDirty = true
        activeScan.abortOlderThan(ticket)
    }

    /**
     * An Activity recreated AFTER access was restored sees its new permission
     * bits as "unchanged", even if its retained ViewModel was paused by the
     * old Activity on full revocation. Restart that paused queue explicitly
     * and return the NEW ticket so Compose can gate the empty old catalog
     * until a fresh authorized read completes.
     *
     * Caller must have independently checked the live Android grant hasAny.
     * Idempotent across both ON_RESUME and the already-resumed catch-up effect.
     */
    internal fun restoreRevokedMediaAccessIfGranted(currentGrant: GalleryMediaGrant): Long? =
        if (needsRetainedGalleryRegrantRecovery(currentGrant, mediaAccessRevoked))
            refreshForAccessChange()
        else null

    /** The returned ticket identifies the earliest safe grant-scope result. */
    fun refreshForAccessChange(): Long {
        cancelIncremental()
        publishedCheckpoint = null
        presenceCheckpoint = null
        pendingSnapshotRetry?.cancel()
        pendingSnapshotRetry = null
        mediaAccessRevoked = false
        // #435: decide on Main, delete on IO; reads and writes settle it first.
        inventoryCache.beginRestore(readGalleryMediaGrant(getApplication<Application>()))
        viewModelScope.launch(Dispatchers.IO) { inventoryCache.settle() }
        scanAsks += GalleryScanAsk.ACCESS
        val ticket = refreshQueue.request()
        // Unlike ordinary refresh, a new grant invalidates the old scan.
        // Cancel both its provider IPC and its IO coroutine immediately.
        activeScan.abortOlderThan(ticket)
        startRefreshIfIdle()
        return ticket
    }

    /** Asked for by a page: always ends in a new publication, also when nothing changed. */
    fun refresh() {
        publicationAsked = true
        rescan(GalleryScanAsk.PAGE)
    }

    /** The Refresh photos button: reads every photo again, whatever the checkpoint says. */
    fun refreshEverything() {
        publicationAsked = true
        rescan(GalleryScanAsk.BUTTON)
    }

    /** The app's own look for changes: publishes only when there are any (#2280). */
    private fun rescan(ask: GalleryScanAsk) {
        if (mediaAccessRevoked) return
        scanAsks += ask
        cancelIncremental()
        pendingSnapshotRetry?.cancel()
        pendingSnapshotRetry = null
        refreshQueue.request()
        startRefreshIfIdle()
    }

    private fun startRefreshIfIdle() {
        // Called on the UI thread; the pure gate makes overlapping requests
        // coalesce into exactly one follow-up rather than disappearing.
        val ticket = refreshQueue.begin() ?: return
        val versionAtStart = mediaChangeVersion.get()
        // Only a monotonic scan duration enters diagnostics, never timestamps
        // or provider row fields. This does NOT retry a failure speculatively.
        val scanStartedNanos = System.nanoTime()
        fun scanElapsedMilliseconds(): Long =
            ((System.nanoTime() - scanStartedNanos) / 1_000_000L).coerceAtLeast(0L)
        var diagnosticOutcome = "SUPERSEDED"
        var diagnosticRows: Int? = null
        var diagnosticReused: Int? = null
        // #2575: who asked, how it was read and why not from the checkpoint.
        val asks = scanAsks.toList()
        scanAsks.clear()
        val gaveUp = deltaGaveUp
        deltaGaveUp = null
        var readFrom: GalleryScanStart? = null
        var checkpointRefused: String? = null
        var failedBecause: String? = null
        // The scope belongs to the scan, not whichever Activity grant happens
        // to be visible when an asynchronous MediaStore cursor finishes.
        val observedGrantAtStart = readGalleryMediaGrant(getApplication<Application>())
        // #676: under a full grant a change during this scan follows as a delta.
        val followsUp = galleryDeltaEligible(observedGrantAtStart)
        var followUpDelta = false
        inventoryDirty = false
        val providerCancellation = CancellationSignal()
        // Lazy start is essential with Dispatchers.Main.immediate: register
        // scan ownership BEFORE a synchronous fast-path or canceled job can
        // reach its finally cleanup.
        val scanJob: Job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            var settleFailedSnapshot = false
            runningScanFollowsUp = followsUp
            _busy.value = true
            WorkOverlap.shared.start(WorkOverlap.REFRESH)
            try {
                // The inventory on screen once the disk cache has settled;
                // unchanged rows share its objects. On a cold start the cache
                // decode and this scan start together: reading the screen
                // before the cache is published would find it empty.
                val shownAtStart = inventoryShownAfterCacheSettles(cachedInventoryLoad) {
                    _publishedInventory.value.items
                }
                // #602, #2575: a scan resumes from the checkpoint of what is
                // shown: the cache's after a cold start, the last one's later.
                val start = galleryScanStart(_publishedInventory.value, shownAtStart,
                    observedGrantAtStart, cachedCheckpoint, presenceCheckpoint,
                    everything = GalleryScanAsk.BUTTON in asks)
                readFrom = start
                cachedCheckpoint = null
                // Snapshot the authorized catalogue before the IO work, then
                // compare scanned record identities off the UI thread.
                val previousPublication = _publishedInventory.value
                val canWait = shownAtStart.isNotEmpty() &&
                    previousPublication.observedGrant == observedGrantAtStart
                val scanAndInventory = refreshRead(canWait) {
                    val scanContext = currentCoroutineContext()
                    startupTrace?.milestone(StartupPhase.SCAN, ticket)
                    picturesScanTestBoundary(ticket)
                    val resumed = start.checkpoint?.let { checkpoint ->
                        try {
                            repo.loadSinceCheckpoint(shownAtStart, checkpoint,
                                allowTrailingChanges = true) { scanContext.ensureActive() }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (refused: Exception) {
                            // Any doubt or provider error: the authoritative full scan.
                            val why = scanFailure(refused)
                            checkpointRefused = why
                            android.util.Log.i("ATLAS_SCAN",
                                "event=cold_delta_fallback why=${withoutPrivateLines(why).joinToString("\n")}")
                            null
                        }
                    }
                    val scan = resumed ?: repo.loadWithCheckpoint(
                        providerCancellation, shownAtStart,
                        allowTrailingChanges = followsUp) {
                        scanContext.ensureActive()
                    }
                    val inventory = retainUnchangedGalleryCatalogue(
                        previousPublication, scan.items, observedGrantAtStart)
                    startupTrace?.milestone(StartupPhase.SCANNED, ticket)
                    scan to inventory
                }
                val (scan, candidateInventory) = scanAndInventory
                val inventory = if (_publishedInventory.value === previousPublication)
                    candidateInventory else scan.items
                // We are back on the owning main dispatcher. There is no
                // suspension between the latest-request check and the atomic
                // epoch+catalog publication. A request queued while IO ran
                // makes the old result ineligible to become visible at all.
                // Epoch-first equality costs O(1), even for 150k photos.
                // MediaStore can notify after repo.load() has completed its
                // provider version/generation checks but BEFORE the main
                // thread publishes. Recheck the observer and live grant here
                // with no suspension between admission and publication.
                // #2312: the lists on screen first, so no page starts over when it arrives.
                if (refreshQueue.mayPublish(ticket)) listsAhead.prepare(_publishedInventory.value.items, inventory)
                val latestRequest = refreshQueue.mayPublish(ticket)
                if (latestRequest) {
                    val grantAtPublication =
                        readGalleryMediaGrant(getApplication<Application>())
                    val changeVersionAtPublication = mediaChangeVersion.get()
                    if (mayPublishCompletedGalleryScan(
                            latestRequest, mediaAccessRevoked,
                            observedGrantAtStart, grantAtPublication,
                            versionAtStart, changeVersionAtPublication,
                            changesFollowAsDelta = followsUp)) {
                        // #2280: a scan that found nothing new leaves the page alone. A new
                        // publication makes every grid plan again, and the page is empty meanwhile.
                        val keepsShown = scan.nothingChanged && !publicationAsked &&
                            publishedCheckpoint != null &&
                            _publishedInventory.value.let { shown ->
                                shown.items === shownAtStart &&
                                    shown.staysAfterUnchangedScan(observedGrantAtStart,
                                        _failedInventoryEpoch.value)
                            }
                        if (!keepsShown) publish(_publishedInventory.value
                            .refreshedWith(ticket, inventory, observedGrantAtStart))
                        publishedCheckpoint = scan.checkpoint
                        presenceCheckpoint = scan.checkpoint
                        // #676: a change during the scan (observed, or seen as
                        // moved generations) follows as the delta from the
                        // checkpoint; keep its hints for that delta.
                        followUpDelta = scan.trailingChanges ||
                            versionAtStart != changeVersionAtPublication
                        if (followUpDelta) {
                            inventoryDirty = true
                        } else {
                            pendingChangedItems.clear()
                            pendingUnknownChange = false
                            firstBurstObservedNanos = 0L
                        }
                        _error.value = null
                        if (!keepsShown && observedGrantAtStart.hasAny)
                            saveInventoryCache(observedGrantAtStart, inventory, scan.checkpoint)
                        diagnosticRows = inventory.size
                        diagnosticReused = repo.lastReusedCount
                        diagnosticOutcome = "SUCCESS"
                        // A prior failed scan followed by this exact authorized
                        // publication is now observable without logging media.
                        android.util.Log.i("ATLAS_SCAN",
                            galleryScanPublicationLogLine(
                                ticket, scanElapsedMilliseconds(), changed = !keepsShown))
                    } else {
                        // Preserve the last successfully published catalogue;
                        // the old scan must not become a new permission epoch.
                        inventoryDirty = true
                        if (shouldRetryCompletedGalleryScan(
                                latestRequest, mediaAccessRevoked,
                                observedGrantAtStart, grantAtPublication,
                                versionAtStart, changeVersionAtPublication,
                                oneRetryStillAvailable =
                                    automaticRetryBudget.availableFor(ticket) && !clearing)) {
                            scanAsks += GalleryScanAsk.RETRY
                            automaticRetryBudget.recordFollowup(refreshQueue.request())
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                // ViewModel disposal is not an inventory error. Never publish
                // a misleading retry banner or spin up another canceled scan.
                diagnosticOutcome = "CANCELLED"
                throw cancelled
            } catch (oom: OutOfMemoryError) {
                diagnosticOutcome = "OUT_OF_MEMORY"
                failedBecause = scanFailure(oom)
                throw oom
            } catch (e: Exception) {
                failedBecause = scanFailure(e)
                diagnosticOutcome = if (refreshQueue.mayPublish(ticket))
                    atlasScanFailureOutcome(e) else "SUPERSEDED"
                inventoryDirty = true
                // Ignore errors from a request superseded by a newer access
                // scope: its result is no longer authoritative either.
                if (refreshQueue.mayPublish(ticket)) {
                    // The MediaProvider may expose private file paths/SQL in
                    // exception messages. Emit ONLY a whitelisted category,
                    // observer/grant/ticket flags and monotonic scan duration.
                    // Never pass the Throwable as a Log argument.
                    val stillGranted = try {
                        readGalleryMediaGrant(getApplication<Application>()) ==
                            observedGrantAtStart
                    } catch (_: Exception) { null }
                    val evidence = galleryScanFailureEvidence(
                        e, observerChanged =
                            mediaChangeVersion.get() != versionAtStart,
                        grantAtStartStillMatches = stillGranted,
                        latestRequest = refreshQueue.mayPublish(ticket),
                        explicitlyRevoked = mediaAccessRevoked,
                        elapsedMilliseconds = scanElapsedMilliseconds())
                    android.util.Log.w("ATLAS_SCAN", evidence.safeLogLine(ticket))
                    // A scan's typed version/generation mismatch is the ONLY
                    // exception eligible for a delayed, single retry. Other
                    // provider exceptions remain terminal, with safe messages.
                    settleFailedSnapshot = shouldRetryFailedGalleryScan(
                        e, latestRequest = refreshQueue.mayPublish(ticket),
                        accessExplicitlyRevoked = mediaAccessRevoked,
                        grantAtScanStart = observedGrantAtStart,
                        grantAtFailure = if (stillGranted == true)
                            observedGrantAtStart else null,
                        oneRetryStillAvailable =
                            !clearing && automaticRetryBudget.availableFor(ticket))
                    if (!settleFailedSnapshot) {
                        _error.value = galleryScanFailureMessage(e)
                        _failedInventoryEpoch.value = ticket
                    } else {
                        // No transient error screen for a retryable first
                        // failure; only the actual second failure is terminal.
                        android.util.Log.i("ATLAS_SCAN",
                            galleryScanRetryLogLine("settling", ticket))
                    }
                }
            } finally {
                AtlasDiagnosticsRing.scan(scanElapsedMilliseconds(), diagnosticRows,
                    diagnosticOutcome, reused = diagnosticReused,
                    asked = asks.joinToString("+") { it.code },
                    from = readFrom?.let {
                        if (it.checkpoint != null && checkpointRefused == null) "checkpoint" else "every_photo"
                    },
                    because = checkpointRefused ?: readFrom?.full?.words,
                    deltaGaveUp = gaveUp, failure = failedBecause)
                // A notification during IO marks the inventory dirty. Explicit
                // new requests (not arbitrary continuous observer churn) get
                // coalesced into a guaranteed follow-up read.
                if (mediaChangeVersion.get() != versionAtStart) inventoryDirty = true
                runningScanFollowsUp = false
                _busy.value = false
                WorkOverlap.shared.finish(WorkOverlap.REFRESH)
                activeScan.finish(ticket)
                val newerRequestQueued = refreshQueue.finish(ticket)
                // An observer callback during IO marks the snapshot dirty.
                // Its debounced job either requests a follow-up while busy
                // or runs a delta once the scan has completed.
                // The current job was canceled on grant supersession, but
                // the owning ViewModel scope is still alive and MUST launch
                // the latest queued scan. Never restart after onCleared().
                if (newerRequestQueued && !clearing && viewModelScope.isActive) {
                    // Explicit request supersedes our failed scan, so its
                    // newest scope gets normal immediate processing.
                    startRefreshIfIdle()
                } else if (settleFailedSnapshot && !clearing &&
                    !mediaAccessRevoked && viewModelScope.isActive) {
                    // No new ticket has been issued yet: this avoids holding a
                    // pending owner slot across the settle delay. Any new
                    // permission request can run immediately and supersede it.
                    pendingSnapshotRetry = viewModelScope.launch {
                        val eligible = awaitGallerySnapshotRetrySettle {
                            val currentlyEligible =
                                refreshQueue.mayRetryAfterFinished(ticket) &&
                                !clearing && !mediaAccessRevoked &&
                                automaticRetryBudget.availableFor(ticket)
                            val liveGrant = if (currentlyEligible) try {
                                readGalleryMediaGrant(getApplication<Application>())
                            } catch (_: Exception) { null } else null
                            currentlyEligible &&
                                observedGrantAtStart.hasAny &&
                                liveGrant == observedGrantAtStart
                        }
                        // No suspensions from final admission to request():
                        // authorization, queue ownership and shared budget
                        // were all checked on the Main dispatcher above.
                        if (eligible) {
                            scanAsks += GalleryScanAsk.RETRY
                            val next = refreshQueue.request()
                            automaticRetryBudget.recordFollowup(next)
                            android.util.Log.i("ATLAS_SCAN",
                                galleryScanRetryLogLine("started", ticket, next))
                            startRefreshIfIdle()
                        } else {
                            android.util.Log.i("ATLAS_SCAN",
                                galleryScanRetryLogLine("aborted", ticket))
                            // A superseding request/regrant or revoke owns UI
                            // state. Only the still-current failed ticket can
                            // surface a terminal prompt after the pause.
                            if (refreshQueue.mayRetryAfterFinished(ticket) &&
                                !clearing && !mediaAccessRevoked) {
                                _error.value =
                                    "Photo access was interrupted. Check Photos permission and refresh."
                                _failedInventoryEpoch.value = ticket
                            }
                        }
                    }
                } else if (followUpDelta && !clearing && !mediaAccessRevoked &&
                    viewModelScope.isActive) {
                    // #676: the change seen during the scan, as one delta from
                    // its checkpoint (or the authoritative scan if no delta fits).
                    launchIncremental(0)
                }
            }
        }
        // The Main dispatcher serializes this registration with all grant
        // callbacks and with the canceled job's finally cleanup.
        activeScan.registerThenStart(
            ticket,
            abort = {
                try { providerCancellation.cancel() }
                finally { scanJob.cancel() }
            },
            start = { scanJob.start() }
        )
    }

    private fun refreshPeople() {
        // An earlier IO read must never paint over a later manual import.
        val epoch = peopleCsvGate.nextPeopleSnapshotEpoch()
        viewModelScope.launch {
            val snapshot = withContext(Dispatchers.IO) { peopleRepo.people() }
            if (peopleCsvGate.acceptsPeopleSnapshot(epoch)) _people.value = snapshot
        }
    }

    private suspend fun readCsv(uri: Uri): String {
        // Every manual and linked V4 import runs inside the exclusive IO
        // worker. Stop a replaced read promptly, and never deserialize an
        // unbounded cloud/SAF provider response into the People transaction.
        val readContext = currentCoroutineContext()
        val source = getApplication<Application>().contentResolver.openInputStream(uri)
            ?: error("Unable to read V4 document")
        return readBoundedV4Csv(source) { readContext.ensureActive() }
    }

    private fun contentDigest(csv: String): String =
        MessageDigest.getInstance("SHA-256").digest(csv.toByteArray(Charsets.UTF_8))
            .joinToString("") { b -> "%02x".format(b.toInt() and 255) }

    /** One-time SAF document pairing. Never changes V4 source files. */
    fun linkV4LiveCsv(uri: Uri, onResult: (String) -> Unit) {
        val app = getApplication<Application>()
        try {
            app.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (ex: SecurityException) {
            onResult(v4DocumentFailureMessage(V4DocumentOperation.LINK, ex))
            return
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    peopleCsvGate.exclusive {
                        val body = validatedLiveV4Csv(readCsv(uri))
                        val count = peopleRepo.replaceFromV4Export(body)
                        v4LinkPrefs.edit()
                            .putString("uri", uri.toString())
                            .putString("sha256", contentDigest(body))
                            .apply()
                        count
                    }
                }
            }
            result.onSuccess {
                _v4SyncState.value = "Linked V4 live export · updates on gallery resume"
                refreshPeople()
                onResult("Linked V4 export: imported $it confirmed face assignments")
            }.onFailure {
                onResult(v4DocumentFailureMessage(V4DocumentOperation.LINK, it))
            }
        }
    }

    /** Read-only SAF polling on resume, with checksum-sealed and transactional import. */
    fun refreshLinkedV4Csv() {
        if (v4SyncRunning) return
        v4SyncRunning = true
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    // #435: the "is anything linked" check reads prefs, so it runs here.
                    if (v4LinkPrefs.getString("uri", null) == null) return@withContext null
                    runCatching {
                        peopleCsvGate.exclusive {
                            // IMPORTANT: Re-read the active link *after* obtaining
                            // the lock. A completed manual import may have removed it.
                            val target = v4LinkPrefs.getString("uri", null)
                            if (target == null) null
                            else {
                                val body = validatedLiveV4Csv(readCsv(Uri.parse(target)))
                                val digest = contentDigest(body)
                                if (digest == v4LinkPrefs.getString("sha256", null)) false
                                else {
                                    peopleRepo.replaceFromV4Export(body)
                                    v4LinkPrefs.edit().putString("sha256", digest).apply()
                                    true
                                }
                            }
                        }
                    }
                } ?: return@launch
                result.onSuccess { changed ->
                    if (changed == true) refreshPeople()
                    _v4SyncState.value = when (changed) {
                        true -> "V4 People refreshed from linked export"
                        false -> "V4 live export linked · no changes"
                        null -> "Manual V4 import · live linking disabled"
                    }
                }.onFailure {
                    // NEVER clear the last successfully imported People records.
                    _v4SyncState.value = "V4 link unavailable or incomplete · keeping last good People"
                }
            } finally {
                // A cancelled refresh must never permanently disable future polls.
                v4SyncRunning = false
            }
        }
    }

    fun importV4Csv(uri: android.net.Uri, onResult: (String) -> Unit) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    peopleCsvGate.exclusive {
                        val count = peopleRepo.replaceFromV4Export(readCsv(uri))
                        // Replace assignments and disable old live link together,
                        // so a queued stale refresh cannot overwrite this choice.
                        v4LinkPrefs.edit().remove("uri").remove("sha256").apply()
                        count
                    }
                }
            }
            result.onSuccess { count ->
                _v4SyncState.value = "Manual V4 import · live linking disabled"
                refreshPeople()
                onResult("Imported $count confirmed face assignments")
            }
                .onFailure { onResult(v4DocumentFailureMessage(V4DocumentOperation.IMPORT, it)) }
        }
    }
}
