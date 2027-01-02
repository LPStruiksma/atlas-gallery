package nl.atlas.gallery.featurevisual

import android.app.ActivityManager
import android.graphics.Bitmap
import android.util.Log
import java.io.File
import java.io.IOException

/**
 * #2613: with how many threads the scene model learns photos. No fixed number is right. In the
 * background Android decides on which cores an app may run; four small ones want more threads
 * than two large ones, and with something else beside it four threads are slower than two.
 *
 * So it is tried out on photos that have to be learned anyway: a few with each number, and then
 * the fewest threads that are nearly as fast as the fastest. Each set of cores has its own
 * answer, which is tried again after [TRY_AGAIN_AFTER] photos. With Atlas on the screen, and
 * with fewer than three cores, it stays at [FEWEST].
 */
internal class SceneModelThreads(private val place: () -> Place = Place::now) {
    /** On which cores this process may run, as Linux writes it ("0-3"), and whether its screen shows. */
    data class Place(val cores: String, val onScreen: Boolean) {
        /** None when [cores] is not such a list. */
        val count: Int = cores.split(',').sumOf { part ->
            val ends = part.split('-').mapNotNull(String::toIntOrNull)
            if (ends.isEmpty()) 0 else ends.last() - ends.first() + 1
        }

        companion object {
            private const val CORES = "Cpus_allowed_list:"

            fun now(): Place {
                val state = ActivityManager.RunningAppProcessInfo().also(ActivityManager::getMyMemoryState)
                val cores = try {
                    File("/proc/thread-self/status").useLines { lines -> lines.first { it.startsWith(CORES) } }
                        .removePrefix(CORES).trim()
                } catch (e: IOException) { "not known (${e.javaClass.name})" }
                catch (e: NoSuchElementException) { "not known (${e.javaClass.name})" }
                return Place(cores, state.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE)
            }
        }
    }

    private class Round(val tried: List<Int>) {
        /** What one photo took with each number of threads. */
        val took = tried.associateWith { ArrayList<Long>(TRIES) }
        var kept: Int? = null
        var since = 0
    }

    private val rounds = HashMap<Place, Round>()
    private var at: Place? = null
    private var words: String? = null

    /** For the next photo. */
    @Synchronized fun next(): Int {
        val now = place().also { at = it }
        val round = rounds.getOrPut(now) {
            Round(if (now.onScreen) listOf(FEWEST) else listOf(FEWEST) + MORE.filter { it <= now.count })
        }
        return round.kept ?: round.tried.first { round.took.getValue(it).size < TRIES }
    }

    /** One photo went through the model in [ns] with [threads] of them. */
    @Synchronized fun ran(threads: Int, ns: Long) {
        val now = at ?: return
        val round = rounds[now] ?: return
        if (round.kept != null) {
            if (++round.since >= TRY_AGAIN_AFTER) rounds -= now
            return
        }
        val took = round.took[threads]?.takeIf { it.size < TRIES } ?: return
        took += ns
        if (round.took.values.any { it.size < TRIES }) return
        val middle = round.took.mapValues { (_, all) -> all.sorted()[TRIES / 2] }
        val best = middle.values.min()
        val kept = round.tried.first { middle.getValue(it) <= best + best / 10 }
        round.kept = kept
        words = "cores ${now.cores}${if (now.onScreen) " with Atlas on the screen" else ""}: " +
            round.tried.joinToString { "$it threads ${middle.getValue(it) / 1_000_000} ms" } + ", kept $kept"
    }

    /** What was found last: numbers and fixed words only. Null until something was. */
    @Synchronized fun words(): String? = words

    companion object {
        const val FEWEST = 2
        private val MORE = listOf(3, 4)
        const val TRIES = 16
        const val TRY_AGAIN_AFTER = 1_000

        /** Of this process: a model that is closed and opened again goes on with what was found. */
        val shared = SceneModelThreads()
    }
}

/**
 * The scene model with the number of threads [threads] asks for; a model keeps the number it was
 * opened with, so another one means closing it first and opening it again. [open] gets the number
 * and whom to tell how long the model itself took. The vectors are the same with every number.
 */
internal class TunedImageEmbedder(
    private val threads: SceneModelThreads,
    private val open: (threads: Int, ran: (ns: Long) -> Unit) -> ImageEmbedder
) : ImageEmbedder {
    private var with = 0
    private var model: ImageEmbedder? = null
    private var closed = false
    /** The first photos after opening are slower: the model still makes its working memory. */
    private var warming = 0

    override val modelVersion: String
    override val dimension: Int

    init {
        val first = openWith(threads.next())
        modelVersion = first.modelVersion
        dimension = first.dimension
    }

    @Synchronized override fun embed(bitmap: Bitmap): FloatArray {
        check(!closed) { "Image embedder closed" }
        val wanted = threads.next()
        val ready = model?.takeIf { with == wanted } ?: try {
            openWith(wanted)
        } catch (e: Exception) {
            // Not the fault of this photo: an IllegalStateException holds the step, and it is tried again later.
            Log.w("ATLAS_VISUAL", "scene model not opened again with $wanted threads", e)
            throw IllegalStateException("Scene model not opened again", e)
        }
        return ready.embed(bitmap)
    }

    private fun openWith(wanted: Int): ImageEmbedder {
        // Never two of them in memory: one is about 100 MB.
        model?.close()
        model = null
        warming = WARM_UP
        return open(wanted) { ns -> if (warming > 0) warming-- else threads.ran(wanted, ns) }.also {
            model = it
            with = wanted
        }
    }

    @Synchronized override fun close() {
        closed = true
        model?.close()
        model = null
    }

    private companion object { const val WARM_UP = 2 }
}
