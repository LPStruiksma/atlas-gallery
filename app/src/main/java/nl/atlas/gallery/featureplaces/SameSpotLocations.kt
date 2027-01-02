package nl.atlas.gallery.featureplaces

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.videoPlace
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.time.ZoneId
import kotlin.coroutines.coroutineContext

/**
 * SAME-SPOT (#1774): where each photo was taken, read on this phone only.
 *
 * Coordinates come from the photo's own EXIF through
 * [MediaStore.setRequireOriginal], which Android only honours while Atlas
 * holds ACCESS_MEDIA_LOCATION (MEDIA-LOCATION-1 #1460). Without it Android
 * hands out zeroed GPS, which [SameSpotCoordinate.of] treats as no place.
 * Nothing here asks for a permission, and nothing leaves the device.
 */
sealed interface PhotoLocationRead {
    data class Located(val coordinate: SameSpotCoordinate) : PhotoLocationRead
    /** The file was read and holds no usable position. Cached. */
    data object NoLocation : PhotoLocationRead
    /** Could not read now (no permission, revoked grant, IO). Never cached. */
    data class Unavailable(val reason: String) : PhotoLocationRead
}

fun interface PhotoLocationReader {
    fun read(record: MediaRecord): PhotoLocationRead
}

/** The production reader. Call off the main thread. */
class ExifPhotoLocationReader(private val context: Context) : PhotoLocationReader {
    override fun read(record: MediaRecord): PhotoLocationRead {
        if (record.isVideo) return PhotoLocationRead.NoLocation
        if (!hasMediaLocationAccess(context))
            return PhotoLocationRead.Unavailable("ACCESS_MEDIA_LOCATION not granted")
        val uri = Uri.parse(record.uri)
        if (uri.scheme != "content") return PhotoLocationRead.Unavailable("not a content uri: ${uri.scheme}")
        return try {
            context.contentResolver.openInputStream(MediaStore.setRequireOriginal(uri))?.use { stream ->
                val gps = FloatArray(2)
                val exif = ExifInterface(stream)
                if (!exif.getLatLong(gps)) PhotoLocationRead.NoLocation
                else SameSpotCoordinate.of(gps[0].toDouble(), gps[1].toDouble())
                    ?.let { PhotoLocationRead.Located(it) } ?: PhotoLocationRead.NoLocation
            } ?: PhotoLocationRead.Unavailable("openInputStream returned null")
        } catch (failure: SecurityException) {
            PhotoLocationRead.Unavailable("SecurityException: ${failure.message}")
        } catch (failure: IOException) {
            PhotoLocationRead.Unavailable("${failure.javaClass.name}: ${failure.message}")
        } catch (failure: RuntimeException) {
            // ExifInterface throws on some malformed files; the provider on stale URIs.
            PhotoLocationRead.Unavailable("${failure.javaClass.name}: ${failure.message}")
        }
    }
}

/** PLACE-SEARCH (#2553): the same for a video, which keeps its position elsewhere. Call off the main thread. */
class VideoLocationReader(private val context: Context) : PhotoLocationReader {
    override fun read(record: MediaRecord): PhotoLocationRead {
        if (!hasMediaLocationAccess(context))
            return PhotoLocationRead.Unavailable("ACCESS_MEDIA_LOCATION not granted")
        val uri = Uri.parse(record.uri)
        if (uri.scheme != "content") return PhotoLocationRead.Unavailable("not a content uri: ${uri.scheme}")
        val retriever = MediaMetadataRetriever()
        return try {
            context.contentResolver.openFileDescriptor(MediaStore.setRequireOriginal(uri), "r")?.use {
                retriever.setDataSource(it.fileDescriptor)
                videoPlace(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION))
                    ?.let(PhotoLocationRead::Located) ?: PhotoLocationRead.NoLocation
            } ?: PhotoLocationRead.Unavailable("openFileDescriptor returned null")
        } catch (failure: IOException) {
            PhotoLocationRead.Unavailable("${failure.javaClass.name}: ${failure.message}")
        } catch (failure: RuntimeException) {
            // SecurityException without access, IllegalArgumentException for a file that is no video.
            PhotoLocationRead.Unavailable("${failure.javaClass.name}: ${failure.message}")
        } finally {
            runCatching { retriever.release() }
        }
    }
}

fun hasMediaLocationAccess(context: Context): Boolean =
    context.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

/**
 * App-private cache of read positions, keyed by MediaStore id and a revision
 * of the file, so a photo is read once and re-read after it changes. A row
 * holds NaN for "read, no position". Dropped whole when access is lost.
 */
class PhotoLocationIndex(private val file: File?) {
    private val entries = PhotoPlaceTable()
    /** How many positions were stored since the file was written. */
    private var unsaved = 0
    private var loaded = false

    @Synchronized fun load() {
        if (loaded) return
        loaded = true
        val source = file?.takeIf { it.isFile } ?: return
        try {
            DataInputStream(source.inputStream().buffered()).use { input ->
                if (input.readInt() != FORMAT) return
                val count = input.readInt()
                if (count !in 0..(source.length() - 8) / 32)
                    throw IOException("$count places in ${source.length()} bytes")
                entries.expect(count)
                repeat(count) {
                    entries.put(input.readLong(), input.readLong(), input.readDouble(), input.readDouble())
                }
            }
        } catch (failure: IOException) {
            Log.w(TAG, "Same-spot location cache unreadable; starting again", failure)
            entries.clear()
        }
    }

    /** Whether this exact file revision was read before: [lookup] without an answer, so without an object. */
    @Synchronized fun knows(record: MediaRecord): Boolean =
        entries.find(record.id).let { it >= 0 && entries.revision(it) == revisionOf(record) }

    /** Known answer for this exact file revision: a position, NoLocation, or null when not read yet. */
    @Synchronized fun lookup(record: MediaRecord): PhotoLocationRead? {
        val slot = entries.find(record.id)
        if (slot < 0 || entries.revision(slot) != revisionOf(record)) return null
        return SameSpotCoordinate.of(entries.latitude(slot).takeIf { it.isFinite() },
            entries.longitude(slot).takeIf { it.isFinite() })
            ?.let { PhotoLocationRead.Located(it) } ?: PhotoLocationRead.NoLocation
    }

    /** The ids, in order, of the photos that were at [here] when they were last read, whatever became of them. */
    @Synchronized fun near(here: SameSpotCoordinate): LongArray {
        val ids = ArrayList<Long>()
        entries.forEachSlot { slot ->
            // A place without a position is NaN and near nothing.
            val latitude = entries.latitude(slot)
            if (SameSpotFinder.sameLatitude(here.latitude, latitude) && SameSpotCoordinate.of(latitude, entries.longitude(slot))
                    ?.let { SameSpotFinder.near(here, it) } == true) ids += entries.id(slot)
        }
        return ids.toLongArray().apply { sort() }
    }

    @Synchronized fun store(record: MediaRecord, read: PhotoLocationRead) {
        when (read) {
            is PhotoLocationRead.Located ->
                entries.put(record.id, revisionOf(record), read.coordinate.latitude, read.coordinate.longitude)
            PhotoLocationRead.NoLocation -> entries.put(record.id, revisionOf(record), Double.NaN, Double.NaN)
            is PhotoLocationRead.Unavailable -> return
        }
        unsaved++
    }

    @Synchronized fun clear() {
        if (entries.count == 0 && file?.exists() != true) return
        entries.clear()
        unsaved = 0
        file?.delete()
    }

    /**
     * [save] once the file is a sixteenth behind. Every save writes the whole file: saved for every 400 photos read,
     * a first fill of 270,000 photos wrote 2.5 GB to the phone for a file of 8 MB.
     */
    @Synchronized fun saveWhenBehind() {
        if (unsaved > entries.count / 16) save()
    }

    @Synchronized fun save() {
        val target = file ?: return
        if (unsaved == 0) return
        try {
            target.parentFile?.mkdirs()
            val temp = File(target.parentFile, target.name + ".tmp")
            DataOutputStream(temp.outputStream().buffered()).use { out ->
                out.writeInt(FORMAT)
                out.writeInt(entries.count)
                entries.forEachSlot { slot ->
                    out.writeLong(entries.id(slot)); out.writeLong(entries.revision(slot))
                    out.writeDouble(entries.latitude(slot)); out.writeDouble(entries.longitude(slot))
                }
            }
            if (!temp.renameTo(target)) throw IOException("rename ${temp.name} -> ${target.name} failed")
            unsaved = 0
        } catch (failure: IOException) {
            Log.w(TAG, "Same-spot location cache not saved", failure)
        }
    }

    companion object {
        private const val FORMAT = 0x53530001
        fun revisionOf(record: MediaRecord): Long =
            ((record.generationModified * 31 + record.modifiedAtSeconds) * 31 + record.sizeBytes) * 31 +
                record.takenAtMillis
    }
}

/** What the viewer shows: the photos standing for earlier visits, oldest first. */
class SameSpotResult(
    val currentUri: String,
    /** Every earlier visit day's photo, oldest first. */
    val visits: List<MediaRecord>,
    /** At most three of [visits], oldest first. */
    val shown: List<MediaRecord>
)

/** [read] of the [total] photos and videos have been looked at. */
data class LocationReading(val read: Int, val total: Int)

/**
 * Fills [PhotoLocationIndex] for the library in the background and answers
 * the viewer from what is known. An answer only ever contains confirmed
 * matches: a photo not read yet is simply not a visit yet.
 */
class SameSpotService(
    private val reader: PhotoLocationReader,
    private val index: PhotoLocationIndex,
    private val hasAccess: () -> Boolean,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    /** PLACE-SEARCH (#2553): the positions of videos, read after all photos; null leaves videos out. */
    private val videos: PhotoLocationReader? = null
) {
    private val _revision = MutableStateFlow(0L)
    /** Bumps whenever more positions are known, so an open viewer can ask again. */
    val revision: StateFlow<Long> = _revision
    private val _reading = MutableStateFlow<LocationReading?>(null)
    /** How far a running fill is; null when there is nothing (more) to read. */
    val reading: StateFlow<LocationReading?> = _reading
    private var fill: Job? = null
    private var filledFor: List<MediaRecord>? = null
    /** The newest library asked for by [prepareIfIdle] while a fill was running. */
    private var queued: List<MediaRecord>? = null

    /** Starts (or keeps) reading positions for [library]. Cheap to call often. */
    @Synchronized fun prepare(library: List<MediaRecord>) {
        if (!hasAccess()) { forget(); return }
        if (filledFor === library && fill?.isActive == true) return
        if (filledFor === library && fill?.isCompleted == true) return
        fill?.cancel()
        filledFor = library
        if (queued === library) queued = null
        _reading.value = null
        fill = scope.launch {
            index.load()
            var sinceBump = 0
            val first = library.filter { !it.isVideo }
            val order = if (videos == null) first else first + library.filter { it.isVideo }
            order.forEachIndexed { at, record ->
                coroutineContext.ensureActive()
                if (index.knows(record)) return@forEachIndexed
                if (!hasAccess()) { forget(); return@launch }
                if (_reading.value == null) _reading.value = LocationReading(at, order.size)
                val read = if (record.isVideo) videos!!.read(record) else reader.read(record)
                if (read is PhotoLocationRead.Unavailable) {
                    // Raw reason kept for diagnostics; the photo is tried again next time.
                    Log.w(TAG, "Same-spot position not read for id ${record.id}: ${read.reason}")
                    return@forEachIndexed
                }
                index.store(record, read)
                if (++sinceBump >= FILL_BATCH) {
                    sinceBump = 0
                    index.saveWhenBehind()
                    _reading.value = LocationReading(at + 1, order.size)
                    _revision.value = _revision.value + 1
                }
            }
            index.save()
            _reading.value = null
            _revision.value = _revision.value + 1
            startQueued()
        }
    }

    /** After a fill finishes, read the library that was asked for meanwhile. */
    @Synchronized private fun startQueued() {
        val next = queued ?: return
        queued = null
        if (next !== filledFor) prepare(next)
    }

    /**
     * TRIP-ROUTE (#1786): start reading positions for [library] unless a fill
     * is already running, so Stories never restarts the viewer's fill; then the
     * newest such library is read when that fill completes.
     */
    @Synchronized fun prepareIfIdle(library: List<MediaRecord>) {
        if (fill?.isActive == true) {
            // Kept, newest wins, and read once the running fill completes.
            if (library !== filledFor) queued = library
            return
        }
        prepare(library)
    }

    /**
     * Returns once every position in [library] that can be read is known, whoever else asks for a reading
     * meanwhile; false without access.
     */
    suspend fun readAll(library: List<MediaRecord>): Boolean {
        while (true) {
            val running = synchronized(this) {
                if (!hasAccess()) { forget(); return false }
                if (filledFor === library && fill?.run { isCompleted && !isCancelled } == true) return true
                prepareIfIdle(library)
                fill
            }
            running?.join()
            coroutineContext.ensureActive()
        }
    }

    /** [knownLocation], of a video too. */
    fun knownPlace(record: MediaRecord): SameSpotCoordinate? {
        index.load()
        return (index.lookup(record) as? PhotoLocationRead.Located)?.coordinate
    }

    /** The known position of [record], or null when unknown, not read yet or access is lost. Any thread. */
    fun knownLocation(record: MediaRecord): SameSpotCoordinate? {
        if (record.isVideo) return null
        index.load()
        return (index.lookup(record) as? PhotoLocationRead.Located)?.coordinate
    }

    /** Earlier visits for [current], or null. Call from a coroutine; runs on IO. */
    suspend fun find(current: MediaRecord, library: List<MediaRecord>): SameSpotResult? =
        withContext(Dispatchers.IO) {
            if (current.isVideo) return@withContext null
            if (!hasAccess()) { forget(); return@withContext null }
            index.load()
            val here = when (val known = index.lookup(current) ?: reader.read(current).also { index.store(current, it) }) {
                is PhotoLocationRead.Located -> known.coordinate
                is PhotoLocationRead.Unavailable -> {
                    Log.w(TAG, "Same-spot: current photo position not read: ${known.reason}")
                    return@withContext null
                }
                PhotoLocationRead.NoLocation -> return@withContext null
            }
            // #2592: asked after every swipe, so the photos taken elsewhere are left out first, without an object
            // for each of them: in a library of 270,000 photos that was 50 MB a time.
            val near = index.near(here)
            val byId = HashMap<Long, MediaRecord>()
            val candidates = ArrayList<SameSpotCandidate>()
            if (near.isNotEmpty()) for (record in library) {
                coroutineContext.ensureActive()
                if (record.isVideo || near.binarySearch(record.id) < 0) continue
                val read = index.lookup(record) as? PhotoLocationRead.Located ?: continue
                byId[record.id] = record
                candidates += SameSpotCandidate(record.id, record.takenAtMillis, read.coordinate,
                    identity = identityOf(record))
            }
            val visits = SameSpotFinder.find(current.id, current.takenAtMillis, here, candidates,
                zone(), currentIdentity = identityOf(current)) ?: return@withContext null
            val all = visits.all.mapNotNull { byId[it.id] }
            val shown = visits.shown.mapNotNull { byId[it.id] }
            if (all.isEmpty()) null else SameSpotResult(current.uri, all, shown)
        }

    /** Access lost: drop every stored position and answer nothing. */
    @Synchronized fun forget() {
        fill?.cancel()
        fill = null
        filledFor = null
        queued = null
        _reading.value = null
        index.clear()
    }

    companion object {
        private const val FILL_BATCH = 400
        fun identityOf(record: MediaRecord): String = "${record.name}|${record.sizeBytes}|${record.takenAtMillis}"

        @Volatile private var shared: SameSpotService? = null

        /**
         * The process-wide service. One index file has one writer: the viewer
         * (SAME-SPOT #1774) and Stories trips (TRIP-ROUTE #1786) share it.
         */
        fun create(context: Context): SameSpotService = shared ?: synchronized(this) {
            shared ?: run {
                val app = context.applicationContext
                SameSpotService(
                    ExifPhotoLocationReader(app),
                    PhotoLocationIndex(File(app.noBackupFilesDir, "same-spot/locations.bin")),
                    hasAccess = { hasMediaLocationAccess(app) },
                    videos = VideoLocationReader(app))
            }.also { shared = it }
        }
    }
}

private const val TAG = "AtlasSameSpot"

/** Cancellation must never be logged as a failure. */
internal inline fun <T> sameSpotQuietly(block: () -> T): T? = try {
    block()
} catch (stop: CancellationException) {
    throw stop
} catch (failure: Exception) {
    Log.w(TAG, "Same-spot lookup failed", failure)
    null
}
