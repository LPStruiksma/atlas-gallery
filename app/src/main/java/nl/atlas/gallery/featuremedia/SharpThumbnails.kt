package nl.atlas.gallery.featuremedia

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Process
import android.util.Log
import coil3.Extras
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.getExtra
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.request.Options
import coil3.request.SuccessResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.atlas.gallery.GalleryPublishedInventory
import nl.atlas.gallery.MediaRecord
import okio.Buffer
import okio.FileSystem
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * #1229: sharp copies of photos and videos on disk, so a tile that comes back is read from a file of some
 * 50 KB instead of decoding the camera's original again (70 to 450 times the time in
 * `docs/perf/BASELINE.md`).
 *
 * - One copy per photo revision, its shortest side [PIXELS]. Every request up to that size is
 *   served from it: the grid at three, four, seven and more columns and the viewer's film strip.
 *   The day view, the viewer and the editor ask for more and read the original as before.
 * - It is a layer under Coil and changes no request key: a picture in memory is found first, then
 *   the copy ([SharpThumbnailFetcher]), then the original. Requests that want the same picture at
 *   once (the tile and the read ahead of a scroll) take turns, so it is decoded once.
 * - A miss shows the original first. The copy is then made on one background-priority thread from
 *   pixels decoded in software, never from the picture on screen: newest wish first, waiting while
 *   the grid moves, and all of it dropped once the grid flings fast ([SharpCopyQueue]).
 * - While the phone charges [fill] makes them ahead, newest photos first (#2630).
 * - It only works while the small copies do ([MicroThumbnails.active]), and goes with them when
 *   access narrows ([MicroThumbnails.applyGrant]).
 */
internal object SharpThumbnails {
    /** Shortest side of a copy: what a tile asks for at three columns on a screen of 1,080 pixels. */
    const val PIXELS = 544

    /** Denser grids read a copy that is there but make none: the small copies already fill their cells. */
    private const val MAKES_FROM_PIXELS = 128

    /** Off only for the arm of the benchmark that shows how it was without. */
    @Volatile var enabled = true

    /** Whether copies are made and swept. Off under instrumentation, as [ThumbnailPipeline.autoWarm]. */
    @Volatile var making = true

    @Volatile var store: SharpThumbnailStore? = null
        private set
    @Volatile private var app: Context? = null
    val stats = SharpThumbnailStats()

    /** Marks a request that a copy may serve; see [copyFor]. */
    val extra = Extras.Key<SharpCopy?>(default = null)

    val active: Boolean get() = enabled && store != null && MicroThumbnails.active

    private val waiting = SharpCopyQueue(limit = 64)

    /** Revisions whose photo was handed to an editor: the key may stay while the picture changes. */
    private val edited: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Revisions no copy can be made of. */
    private val unmakeable: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val worker = ThreadPoolExecutor(1, 1, 30L, TimeUnit.SECONDS, LinkedBlockingQueue()) { runnable ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            runnable.run()
        }, "atlas-sharp-copies")
    }.apply { allowCoreThreadTimeOut(true) }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + worker)

    /** The folder of the store. Called once, by [MicroThumbnails.install]. */
    fun install(context: Context): MicroThumbnailStore {
        val folder = context.noBackupFilesDir
        app = context.applicationContext
        swept = File(folder, "atlas-copies-swept")
        filled = SharpFillLog(File(folder, "atlas-sharp-filled"))
        val total = runCatching { android.os.StatFs(folder.absolutePath).totalBytes }.getOrDefault(0L)
        return SharpThumbnailStore(File(folder, "atlas-sharp-v1"), sharpThumbnailDiskBudgetBytes(total)) {
            freeBytesAt(folder)
        }.also { store = it }.files
    }

    /**
     * What may serve a request of [pixels] for [media], and be made after it; null when only the
     * original will do. Only for the photo as the library has it: callers leave out a photo fresh
     * from an editor, another URI than its own and a revision the provider does not vouch for.
     */
    fun copyFor(media: MediaRecord, pixels: Int): SharpCopy? =
        if (pixels > PIXELS || !media.worthACopy()) null
        else SharpCopy(media, keeps = pixels >= MAKES_FROM_PIXELS)

    /** The bytes of the copy, on a reading thread; null sends the request to the original. */
    fun read(copy: SharpCopy): ByteArray? {
        val files = store?.files ?: return null
        if (!active) return null
        val key = copy.key?.takeIf { it !in edited } ?: return null
        val bytes = try {
            files.read(key)
        } catch (e: IOException) {
            Log.w(TAG, "event=sharp_copy_unreadable", e)
            null
        } ?: return null
        if (!isWholePicture(bytes)) {
            Log.w(TAG, "event=sharp_copy_broken bytes=${bytes.size}")
            discard(copy)
            return null
        }
        // Access and an edit can come in between.
        if (!active || key in edited) return null
        copy.served = true
        return bytes
    }

    /** A copy that cannot be shown: the next miss makes it again. */
    fun discard(copy: SharpCopy) {
        stats.broken.incrementAndGet()
        copy.key?.let { store?.files?.remove(it) }
    }

    /** The picture of [copy]'s request is there, from [source], after [nanos]. Called on Main: it only notes a wish. */
    fun shown(copy: SharpCopy, source: DataSource, nanos: Long) {
        when {
            copy.served -> {
                stats.read.incrementAndGet()
                stats.readNanos.addAndGet(nanos)
            }
            source == DataSource.MEMORY_CACHE || source == DataSource.MEMORY -> Unit
            else -> {
                stats.originals.incrementAndGet()
                stats.originalNanos.addAndGet(nanos)
                if (copy.keeps && making && active) offer(copy)
            }
        }
    }

    private fun offer(copy: SharpCopy) {
        if (ThumbnailPipeline.fastScroll.value) {
            stats.dropped.incrementAndGet()
            return
        }
        val added = waiting.add(copy)
        stats.dropped.addAndGet(added.dropped.toLong())
        if (added.start) scope.launch { makeWaiting() }
    }

    /** Access narrowed: nothing seen before it is made any more. */
    fun dropWaiting() {
        stats.dropped.addAndGet(waiting.clear().toLong())
    }

    private suspend fun makeWaiting() {
        while (true) {
            val copy = waiting.next() ?: return
            try {
                if (stillGrid()) make(copy) else stats.dropped.addAndGet(1L + waiting.clear())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed(copy, e)
            } catch (e: OutOfMemoryError) {
                failed(copy, e)
            }
        }
    }

    private fun failed(copy: SharpCopy, e: Throwable) {
        stats.failed.incrementAndGet()
        if (unmakeable.size < MAX_UNMAKEABLE) copy.key?.let(unmakeable::add)
        Log.w(TAG, "event=sharp_copy_failed", e)
    }

    /** Waits while the grid moves; false once it flings so fast that what was seen is long gone. */
    private suspend fun stillGrid(): Boolean {
        while (true) {
            if (ThumbnailPipeline.fastScroll.value) return false
            if (!ThumbnailPipeline.gridScrolling) return true
            delay(YIELD_MS)
        }
    }

    /** For work on the whole store: waits while the grid moves, false when the tier is off. */
    private suspend fun goOn(): Boolean {
        while (active && ThumbnailPipeline.gridScrolling) delay(YIELD_MS)
        return active
    }

    /** Makes and keeps one copy, unless it is there, its photo is out of reach or there is no room. */
    internal suspend fun make(copy: SharpCopy) {
        val store = store ?: return
        val key = copy.key ?: return
        if (!active || key in edited || key in unmakeable) return
        // The size of the store is unknown until its first copy of this process.
        if (store.files.bytesUsed < 0L && !store.files.scan(::goOn)) return
        if (store.files.contains(key)) return
        if (!store.takes()) {
            tidy(TIDY_AFTER_MS)
            return
        }
        makeAndKeep(store, copy.media, key)
        if (store.overfull()) tidy(TIDY_AFTER_MS)
    }

    /** False when there is no copy afterwards. */
    private fun makeAndKeep(store: SharpThumbnailStore, media: MediaRecord, key: String): Boolean {
        val from = app ?: return false
        val since = store.files.epoch
        val started = System.nanoTime()
        val bytes = if (media.isVideo) makeSharpVideoCopy(from, Uri.parse(media.uri))
            else makeSharpCopy(from.contentResolver, Uri.parse(media.uri))
        if (bytes == null) {
            if (unmakeable.size < MAX_UNMAKEABLE) unmakeable += key
            return false
        }
        if (!active || key in edited || !store.write(key, bytes, since)) return false
        // [forget] notes the edit first and then deletes: one of the two sees the other.
        if (key in edited) {
            store.files.remove(key)
            return false
        }
        stats.made(System.nanoTime() - started, bytes.size)
        return true
    }

    /** What the last [fill] did, for the diagnostics. */
    @Volatile var filled: SharpFillLog? = null
        private set

    /** Whether [fill] has anything to do: at most once a day once it came to its end. Reads a file. */
    internal fun fillDue(): Boolean = active && making && filled?.due() == true

    /** [fillDue] for who may not wait; [then] runs on the background thread. */
    fun askFillDue(then: (Boolean) -> Unit) { scope.launch { then(fillDue()) } }

    /**
     * #2630: makes the copies of [source] that are not there yet, newest photos and videos first, until the
     * store has what [SharpThumbnailStore.evict] leaves in it or the phone would have less than its free
     * space left. A newer photo takes the place of the oldest one that has a copy, never the other way round.
     * On the thread that makes what the user looks at; those go first. Ends when [gate] says no, and
     * goes on from there the next time.
     */
    suspend fun fill(
        source: MicroWarmMediaSource, gate: () -> Boolean,
        yieldWhile: () -> Boolean = { ThumbnailPipeline.gridScrolling }
    ): SharpFillLog.Fill? = withContext(worker) {
        val store = store ?: return@withContext null
        val log = filled ?: return@withContext null
        if (!fillDue() || !gate()) return@withContext null
        log.began()
        source.openNewest().use { newest ->
            fillSharpStore(store, newest, source.totalItems, source::openOldest, log,
                active = { active && making }, yieldWhile = yieldWhile, gate = gate) { media, key ->
                key !in edited && key !in unmakeable && try {
                    makeAndKeep(store, media, key)
                } catch (e: SecurityException) {
                    throw e // access ended
                } catch (e: Exception) {
                    failed(SharpCopy(media, keeps = true), e)
                    false
                } catch (e: OutOfMemoryError) {
                    failed(SharpCopy(media, keeps = true), e)
                    false
                }
            }
        }
        log.read().also { Log.i(TAG, "event=sharp_filled ${it?.encode()}") }
    }

    /**
     * [media] goes to an editor, or comes back from one. The provider may keep the old revision for a
     * while, in this process or the next, so its copies go now and none is made under that revision.
     */
    fun forget(media: MediaRecord) {
        val key = sharpThumbnailDiskKey(media)
        if (key != null && edited.size < MAX_UNMAKEABLE) edited += key
        scope.launch { removeCopies(listOf(media)) }
    }

    private fun removeCopies(of: List<MediaRecord>) {
        val sharp = store
        val micro = MicroThumbnails.store
        for (media in of) {
            sharp?.remove(media)
            microThumbnailDiskKey(media)?.let { micro?.remove(it) }
        }
    }

    // What may be shown now, for [SharpThumbnailStore.evict]. The library belongs to its screen.
    @Volatile private var library = WeakReference<List<MediaRecord>>(null)
    @Volatile private var swept: File? = null

    /**
     * A catalogue is published after [before]. The copies of photos that are gone since, and of
     * revisions that are no more, go at once: the small ones and the sharp ones.
     */
    fun published(before: List<MediaRecord>, inventory: GalleryPublishedInventory) {
        val now = inventory.items
        // The list kept from the last time says what may be shown, not what is gone.
        if (inventory.fromCache || inventory.observedGrant?.selectionScoped != false) return
        library = WeakReference(now)
        if (!making) return
        if (before !== now && before.isNotEmpty() && now.isNotEmpty())
            scope.launch { if (active) removeCopies(goneSince(before, now)) }
        sweepWhenDue()
    }

    /** At a start and every time Atlas comes back, at most once a day. */
    fun sweepWhenDue() {
        val mark = swept ?: return
        if (!making || !sweeping.compareAndSet(false, true)) return
        scope.launch {
            try {
                // A clock that was set back must not keep the sweep away.
                if (System.currentTimeMillis() - mark.lastModified() in 0L until SWEEP_EVERY_MS) return@launch
                if (library.get() == null) return@launch
                delay(SWEEP_AFTER_MS)
                if (!goOn()) return@launch
                // As it is by now.
                val all = library.get()?.takeIf { it.isNotEmpty() } ?: return@launch
                val gone = sweep(all)
                if (!active) return@launch
                runCatching { mark.createNewFile() }
                mark.setLastModified(System.currentTimeMillis())
                Log.i(TAG, "event=copies_swept gone=$gone")
            } finally {
                sweeping.set(false)
            }
        }
    }
    private val sweeping = AtomicBoolean()

    /** Deletes the small and sharp copies of everything that is not in [all]. */
    internal suspend fun sweep(all: List<MediaRecord>): Int {
        var gone = store?.retainOnly(all, ::goOn) ?: 0
        MicroThumbnails.store?.let { micro ->
            if (!goOn()) return gone
            gone += micro.retainOnly(all.asSequence().mapNotNull(::microThumbnailDiskKey).asIterable(), ::goOn)
            if (active) micro.sweptNow()
        }
        return gone
    }

    private val tidying = AtomicBoolean()

    /** Back under the budget, later and never in the way of a copy that is being made or read. */
    private fun tidy(afterMillis: Long) {
        if (!tidying.compareAndSet(false, true)) return
        scope.launch {
            try {
                delay(afterMillis)
                val all = library.get() ?: return@launch
                if (!goOn()) return@launch
                stats.evicted.addAndGet((store?.evict(all, ::goOn) ?: 0).toLong())
            } finally {
                tidying.set(false)
            }
        }
    }

    private const val TAG = "ATLAS_THUMBS"
    private const val YIELD_MS = 120L
    private const val TIDY_AFTER_MS = 2_000L
    private const val SWEEP_AFTER_MS = 30_000L
    private const val SWEEP_EVERY_MS = 24L * 3_600L * 1_000L
    private const val MAX_UNMAKEABLE = 4_096
}

/** The copy behind one request. [keeps]: a miss makes it. */
internal class SharpCopy(val media: MediaRecord, val keeps: Boolean) {
    /** Hashing and a long string: read only where the file is. */
    val key: String? by lazy { sharpThumbnailDiskKey(media) }

    /** The request running now got its bytes from the copy. Requests for one picture take turns. */
    @Volatile var served = false
}

/** First of Coil's fetchers: the copy's bytes, or null for the fetcher of the original. */
internal object SharpThumbnailFetcher : Fetcher.Factory<coil3.Uri> {
    override fun create(data: coil3.Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
        val copy = options.getExtra(SharpThumbnails.extra) ?: return null
        return Fetcher {
            SharpThumbnails.read(copy)?.let { bytes ->
                SourceFetchResult(ImageSource(Buffer().write(bytes), FileSystem.SYSTEM), null, DataSource.DISK)
            }
        }
    }
}

/** Around the whole of a marked request: one at a time per picture, and the original when a copy fails. */
internal object SharpThumbnailInterceptor : Interceptor {
    private val turns = OneAtATime()

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val copy = chain.request.getExtra(SharpThumbnails.extra) ?: return chain.proceed()
        val key = chain.request.memoryCacheKey
        if (key == null || !SharpThumbnails.enabled) return chain.proceed()
        return turns.run(key) {
            copy.served = false
            val started = System.nanoTime()
            val result = chain.proceed()
            when {
                result is SuccessResult -> result.also {
                    SharpThumbnails.shown(copy, it.dataSource, System.nanoTime() - started)
                }
                copy.served -> {
                    SharpThumbnails.discard(copy)
                    copy.served = false
                    val plain = chain.request.newBuilder().apply { extras[SharpThumbnails.extra] = null }.build()
                    chain.withRequest(plain).proceed()
                        .also {
                            if (it is SuccessResult) SharpThumbnails.shown(copy, it.dataSource, System.nanoTime() - started)
                        }
                }
                else -> result
            }
        }
    }
}

/** What waits to be copied: never more than [limit], the newest wish first. */
internal class SharpCopyQueue(private val limit: Int) {
    private val copies = ArrayDeque<SharpCopy>()
    private var busy = false

    /** [start]: nobody works on the queue yet. [dropped]: older wishes that made room. */
    data class Added(val start: Boolean, val dropped: Int)

    @Synchronized fun add(copy: SharpCopy): Added {
        copies.addLast(copy)
        var dropped = 0
        while (copies.size > limit) { copies.removeFirst(); dropped++ }
        return Added(!busy, dropped).also { busy = true }
    }

    /** Null, and nobody works on it any more, when it is empty. */
    @Synchronized fun next(): SharpCopy? = copies.removeLastOrNull().also { if (it == null) busy = false }

    /** How many there were. */
    @Synchronized fun clear(): Int = copies.size.also { copies.clear() }
}

/** Counters of the sharp copies, for the speed test, the diagnostics and the benchmark. */
internal class SharpThumbnailStats {
    /** Pictures read from a copy, and pictures that had to come from the original; the time each took to be there. */
    val read = AtomicLong()
    val readNanos = AtomicLong()
    val originals = AtomicLong()
    val originalNanos = AtomicLong()
    private val made = AtomicLong()
    private val madeNanos = AtomicLong()
    private val madeBytes = AtomicLong()
    val dropped = AtomicLong()
    val failed = AtomicLong()
    val broken = AtomicLong()
    val evicted = AtomicLong()

    val copiesMade: Long get() = made.get()

    fun made(nanos: Long, bytes: Int) {
        made.incrementAndGet()
        madeNanos.addAndGet(nanos)
        madeBytes.addAndGet(bytes.toLong())
    }

    private val all = listOf(read, readNanos, originals, originalNanos, made, madeNanos, madeBytes,
        dropped, failed, broken, evicted)
    fun snapshot(): LongArray = LongArray(all.size) { all[it].get() }
    fun reset() = all.forEach { it.set(0L) }

    /**
     * E.g. `sharp pictures: 320 from a copy (2.4 ms each), 41 from the photo (61.3 ms each); 38 copies
     * made (52.0 ms each) of 48 kB, 3 dropped, 0 failed, 0 broken`.
     */
    fun describeSince(before: LongArray): String {
        val now = snapshot()
        fun d(i: Int) = now[i] - before[i]
        fun each(nanos: Int, count: Int) = if (d(count) == 0L) "" else
            String.format(java.util.Locale.US, " (%.1f ms each)", d(nanos) / 1e6 / d(count))
        val size = if (d(4) == 0L) "" else " of ${d(6) / d(4) / 1_000} kB"
        return "sharp pictures: ${d(0)} from a copy${each(1, 0)}, ${d(2)} from the photo${each(3, 2)}; " +
            "${d(4)} copies made${each(5, 4)}$size, ${d(7)} dropped, ${d(8)} failed, ${d(9)} broken"
    }
}

/** Finding a frame in a video costs more than reading a copy, however small the video is. */
internal fun MediaRecord.worthACopy(): Boolean = isVideo || worthACopy(widthPixels, heightPixels)

/**
 * A photo not much larger than its copy is quick to decode as it is, and the copy of a long panorama
 * would be as heavy as a photo. Unknown sizes are looked at when the copy is made.
 */
internal fun worthACopy(width: Int, height: Int): Boolean {
    if (width <= 0 || height <= 0) return true
    val shortest = min(width, height)
    return shortest > SharpThumbnails.PIXELS * 5 / 4 && max(width, height) / shortest < 6
}

/** As Coil sizes a picture that fills a square of [SharpThumbnails.PIXELS]; null when no copy is worth it. */
internal fun sharpCopySize(width: Int, height: Int): Pair<Int, Int>? {
    if (width <= 0 || height <= 0 || !worthACopy(width, height)) return null
    val scale = SharpThumbnails.PIXELS.toDouble() / min(width, height)
    return max(1, (width * scale).roundToInt()) to max(1, (height * scale).roundToInt())
}

private class NotWorthACopy : RuntimeException() {
    override fun fillInStackTrace(): Throwable = this
}

/**
 * The copy of one photo, decoded in software from the original: JPEG, or WebP when the picture has
 * transparency. Null when no copy is worth it. Android's own thumbnail is no source: it is made to
 * fit half the screen's width, 540 x 405 on a screen of 1,080 pixels (`docs/perf/BASELINE.md`).
 */
internal fun makeSharpCopy(resolver: ContentResolver, uri: Uri): ByteArray? {
    val decoded = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
            val (width, height) = sharpCopySize(info.size.width, info.size.height) ?: throw NotWorthACopy()
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSize(width, height)
        }
    } catch (_: NotWorthACopy) {
        return null
    }
    return encodeAndRecycle(decoded)
}

/**
 * The copy of a video: the frame Coil shows of it, its first one, as large as a tile asks for and never
 * blown up. Android's own thumbnail is another frame, from the middle, and too small (`docs/perf/BASELINE.md`).
 */
internal fun makeSharpVideoCopy(context: Context, uri: Uri): ByteArray? {
    val video = MediaMetadataRetriever()
    val frame = try {
        video.setDataSource(context, uri)
        fun number(key: Int) = video.extractMetadata(key)?.toIntOrNull() ?: 0
        val turned = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0
        val across = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
        val down = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
        val (width, height) = sharpFrameSize(if (turned) down else across, if (turned) across else down) ?: return null
        val option = MediaMetadataRetriever.OPTION_CLOSEST_SYNC
        if (Build.VERSION.SDK_INT >= 30) video.getScaledFrameAtTime(0L, option, width, height,
            MediaMetadataRetriever.BitmapParams().apply { preferredConfig = Bitmap.Config.ARGB_8888 })
        else video.getScaledFrameAtTime(0L, option, width, height)
    } finally {
        video.release()
    } ?: return null
    return encodeAndRecycle(frame)
}

/** As [sharpCopySize], but a small video keeps its own size. */
internal fun sharpFrameSize(width: Int, height: Int): Pair<Int, Int>? {
    if (width <= 0 || height <= 0) return null
    val scale = min(1.0, SharpThumbnails.PIXELS.toDouble() / min(width, height))
    return max(1, (width * scale).roundToInt()) to max(1, (height * scale).roundToInt())
}

private fun encodeAndRecycle(decoded: Bitmap): ByteArray? {
    try {
        // A picture with more than eight bits a colour is decoded to a type the encoders may not take.
        val plain = if (decoded.config == Bitmap.Config.ARGB_8888) decoded
            else decoded.copy(Bitmap.Config.ARGB_8888, false) ?: return null
        try {
            return encodeSharpCopy(plain)
        } finally {
            if (plain !== decoded) plain.recycle()
        }
    } finally {
        decoded.recycle()
    }
}

private fun encodeSharpCopy(bitmap: Bitmap): ByteArray? {
    // An Ultra HDR photo carries a second picture for bright screens; tiles are not shown that way.
    if (Build.VERSION.SDK_INT >= 34 && bitmap.hasGainmap()) bitmap.gainmap = null
    val format = when {
        !bitmap.hasAlpha() -> Bitmap.CompressFormat.JPEG
        Build.VERSION.SDK_INT >= 30 -> Bitmap.CompressFormat.WEBP_LOSSY
        else -> @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
    }
    return ByteArrayOutputStream(64 * 1024).use { out ->
        if (bitmap.compress(format, SHARP_COPY_QUALITY, out)) out.toByteArray() else null
    }
}

internal const val SHARP_COPY_QUALITY = 85

/**
 * Whether [bytes] are a JPEG or WebP to its very end. A phone that loses power keeps the name of a
 * new file but not always what was in it, and a decoder shows half a picture without complaint.
 */
internal fun isWholePicture(bytes: ByteArray): Boolean {
    fun at(i: Int) = bytes[i].toInt() and 0xFF
    if (bytes.size < 16) return false
    if (at(0) == 0xFF && at(1) == 0xD8) return at(bytes.size - 2) == 0xFF && at(bytes.size - 1) == 0xD9
    if (String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF" || String(bytes, 8, 4, Charsets.US_ASCII) != "WEBP") return false
    val length = at(4) or (at(5) shl 8) or (at(6) shl 16) or (at(7) shl 24)
    return length + 8 == bytes.size
}

/** The records of [before] that [now] does not have any more, or only in another revision. */
internal fun goneSince(before: List<MediaRecord>, now: List<MediaRecord>): List<MediaRecord> {
    // A publication after one change shares every other record, in the same order.
    val shorter = min(before.size, now.size)
    var head = 0
    while (head < shorter && before[head] === now[head]) head++
    var tail = 0
    while (tail < shorter - head && before[before.size - 1 - tail] === now[now.size - 1 - tail]) tail++
    if (head + tail == before.size) return emptyList()
    val kept = LongArray(now.size - head - tail) { revisionPrint(now[head + it]) }
    kept.sort()
    return before.subList(head, before.size - tail)
        .filter { java.util.Arrays.binarySearch(kept, revisionPrint(it)) < 0 }
}
