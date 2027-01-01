package nl.atlas.gallery.featuregrid

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.zip.CRC32
import kotlin.math.max
import kotlin.math.roundToInt
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.displayAspectRatioOrNull
import nl.atlas.gallery.featureinsights.isScreenshot

/** A face on an upright photo, from its top (0) to its bottom (1), and how good a picture of it is (null: not measured). */
data class HeroFace(val top: Float, val bottom: Float, val quality: Float?)

/** The part of a photo's height its main faces take, with room for hair and chin; people far behind them do not count. */
internal fun mainFacesSpan(faces: List<HeroFace>): ClosedFloatingPointRange<Float>? {
    val largest = faces.maxOfOrNull { it.bottom - it.top }?.takeIf { it > 0f } ?: return null
    val main = faces.filter { it.bottom - it.top >= largest / 2 }
    val top = main.minOf { it.top - (it.bottom - it.top) * .35f }
    val bottom = main.maxOf { it.bottom + (it.bottom - it.top) * .15f }
    return top.coerceIn(0f, 1f)..bottom.coerceIn(0f, 1f)
}

/** Width : height of the lowest frame a hero gets (180 dp on an ordinary phone): what fits there fits in the higher one too. */
private const val HERO_FRAME_RATIO = 2.1f

/** A face of this quality or more makes a photo a better opening than one without faces. */
private const val HERO_FACE_QUALITY = .5f

internal fun liesOnItsSide(ratio: Float?): Boolean = ratio != null && ratio >= 1.2f && ratio <= 2.4f

/** May open a day: a photo, not a screenshot. */
internal fun mayBeHero(record: MediaRecord): Boolean = !record.isVideo && !isScreenshot(record)

/**
 * The photos of one day that are worth comparing: those lying on their side, or all of them on a day
 * without any. Their faces decide between them ([bestHero]).
 */
internal fun heroCandidates(day: List<MediaRecord>): List<MediaRecord> {
    val photos = day.filter(::mayBeHero)
    return photos.filter { liesOnItsSide(it.displayAspectRatioOrNull()) }.ifEmpty { photos }
}

/**
 * EDITORIAL-1 (#2028): the best of [candidates]. First of all nobody's head may be cut off by the
 * hero's low frame; then a photo with a heart, then the one with the best picture of a face, then
 * the first one.
 */
internal fun bestHero(candidates: List<MediaRecord>, facesOf: (MediaRecord) -> List<HeroFace>): DayHero? {
    class Rated(val record: MediaRecord, val span: ClosedFloatingPointRange<Float>?, val fits: Boolean, val quality: Float)
    return candidates.map { record ->
        val faces = facesOf(record)
        val span = mainFacesSpan(faces)
        val seen = ((record.displayAspectRatioOrNull() ?: 1f) / HERO_FRAME_RATIO).coerceAtMost(1f)
        Rated(record, span, span == null || span.endInclusive - span.start <= seen,
            faces.maxOfOrNull { it.quality ?: 0f }?.takeIf { it >= HERO_FACE_QUALITY } ?: 0f)
    }.maxWithOrNull(compareBy<Rated> { it.fits }.thenBy { it.record.isFavorite }.thenBy { it.quality })
        ?.let { DayHero(it.record.id, heroStamp(it.record), it.span?.run { (start + endInclusive) / 2 }) }
}

/** Another one when the photo's file changed, or when the id is one of another volume. */
private fun heroStamp(record: MediaRecord): Long =
    (record.volumeName.hashCode().toLong() shl 32) xor (record.modifiedAtSeconds * 31 + record.sizeBytes)

/** A chosen photo; [focusY] is the height on it (0..1) its faces stand at, null without faces. */
internal data class DayHero(val id: Long, val stamp: Long, val focusY: Float?)

/** The chosen photos, found by id without allocating. */
internal class DayHeroTable(heroes: Collection<DayHero>) {
    val heroes: List<DayHero> = heroes.sortedBy { it.id }
    private val ids = LongArray(this.heroes.size) { this.heroes[it].id }

    fun of(record: MediaRecord): DayHero? {
        val at = ids.binarySearch(record.id)
        return if (at < 0) null else heroes[at].takeIf { it.stamp == heroStamp(record) }
    }

    companion object { val NONE = DayHeroTable(emptyList()) }
}

/**
 * The photos chosen to open the big days ([nl.atlas.gallery.KeepDayHeroes] chooses them, in the
 * background). A choice shows from the next time Atlas starts, so a page never changes under the
 * reader's eyes. The file is the app's own and never backed up; it holds ids and heights, no names.
 */
internal class DayHeroes(private val file: File) {
    private val loaded by lazy { read() }
    /** What this run of the app shows; the planner reads it from the file, off the main thread. */
    @Volatile private var table: DayHeroTable? = null
    /** Chosen in this run, or found to be the same as before. */
    @Volatile var chosen = false
        private set

    fun load(): DayHeroTable = table ?: loaded.also { table = it }

    /** For the main thread: null before [load], which the start of the app asks for ahead of the photos. */
    val ready: DayHeroTable? get() = table

    /** Null for a photo that was not chosen, one without faces, and before [load]. */
    fun focusOf(record: MediaRecord): Float? = table?.of(record)?.focusY

    fun keep(heroes: List<DayHero>) {
        val next = DayHeroTable(heroes)
        if (next.heroes != read().heroes) write(next)
        chosen = true
    }

    /** Without access to all photos nothing is kept. */
    fun clear() = AtomicFile(file).delete()

    private fun read(): DayHeroTable {
        val bytes = try { AtomicFile(file).readFully() }
        catch (_: FileNotFoundException) { return DayHeroTable.NONE }
        catch (failure: IOException) {
            Log.w(TAG, "the chosen photos could not be read: each big day opens with its first landscape photo", failure)
            return DayHeroTable.NONE
        }
        return try {
            DataInputStream(ByteArrayInputStream(bytes)).run {
                val version = readInt()
                if (version != VERSION) throw IOException("version $version")
                val size = readInt()
                if (bytes.size != HEADER + size * ENTRY + Long.SIZE_BYTES) throw IOException("$size photos in ${bytes.size} bytes")
                val sum = CRC32().apply { update(bytes, 0, bytes.size - Long.SIZE_BYTES) }.value
                val heroes = List(size) { DayHero(readLong(), readLong(), readFloat().takeUnless(Float::isNaN)) }
                if (readLong() != sum) throw IOException("checksum")
                DayHeroTable(heroes)
            }
        } catch (failure: IOException) {
            Log.w(TAG, "the chosen photos are not readable and are chosen again", failure)
            DayHeroTable.NONE
        }
    }

    private fun write(table: DayHeroTable) {
        val bytes = ByteArrayOutputStream(HEADER + table.heroes.size * ENTRY + Long.SIZE_BYTES)
        DataOutputStream(bytes).run {
            writeInt(VERSION)
            writeInt(table.heroes.size)
            for (hero in table.heroes) {
                writeLong(hero.id)
                writeLong(hero.stamp)
                writeFloat(hero.focusY ?: Float.NaN)
            }
            writeLong(CRC32().apply { update(bytes.toByteArray()) }.value)
        }
        val target = AtomicFile(file)
        try {
            val stream = target.startWrite()
            try {
                bytes.writeTo(stream)
                target.finishWrite(stream)
            } catch (failure: IOException) {
                target.failWrite(stream)
                throw failure
            }
        } catch (failure: IOException) {
            Log.w(TAG, "the chosen photos could not be kept", failure)
        }
    }

    companion object {
        private const val TAG = "AtlasDayHeroes"
        /** Another number when [bestHero] chooses in another way or the file looks different. */
        private const val VERSION = 1
        private const val HEADER = 2 * Int.SIZE_BYTES
        private const val ENTRY = 2 * Long.SIZE_BYTES + Float.SIZE_BYTES
        private var app: Pair<Context, DayHeroes>? = null

        /** One for the process. */
        @Synchronized fun forApp(context: Context): DayHeroes {
            val owner = context.applicationContext
            app?.takeIf { it.first === owner }?.let { return it.second }
            return DayHeroes(File(owner.noBackupFilesDir, "day-heroes")).also { app = owner to it }
        }

        /** Tests: what a new start of the app does. */
        @Synchronized fun forget() { app = null }
    }
}

/** How much of a photo [full] pixels high lies above a frame [shown] pixels high that has [focusY] in its middle. */
internal fun heroCropTop(full: Int, shown: Int, focusY: Float): Int =
    (full * focusY - shown / 2f).roundToInt().coerceIn(0, max(0, full - shown))

/** Fills the width with a photo of [ratio] and moves it up or down so that [focusY] is seen; the caller clips. */
internal fun Modifier.cropAround(ratio: Float, focusY: Float): Modifier = layout { measurable, constraints ->
    val width = constraints.maxWidth
    val shown = constraints.maxHeight
    val full = max(shown, (width / ratio).roundToInt())
    val photo = measurable.measure(Constraints.fixed(width, full))
    layout(width, shown) { photo.place(0, -heroCropTop(full, shown, focusY)) }
}
