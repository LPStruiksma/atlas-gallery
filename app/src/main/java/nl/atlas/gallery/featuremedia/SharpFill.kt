package nl.atlas.gallery.featuremedia

import android.util.Log
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Locale
import nl.atlas.gallery.MediaRecord

/**
 * #2630: the loop of [SharpThumbnails.fill] without Android, on [fillMicroStorePaged]. [make] makes and
 * keeps one copy. A sharp copy counts by itself: that a photo has a small one says nothing here.
 */
internal suspend fun fillSharpStore(
    store: SharpThumbnailStore,
    newest: MicroWarmPageReader,
    totalItems: Int,
    oldest: () -> MicroWarmPageReader,
    log: SharpFillLog,
    active: () -> Boolean,
    yieldWhile: () -> Boolean,
    gate: () -> Boolean,
    make: (MediaRecord, String) -> Boolean
) {
    // The phone's free space ends the work; [SharpThumbnailStore.evict] is what gives some back.
    var space = true
    val goes = { space && active() && gate() }
    val report = try {
        fillMicroStorePaged(store.files, newest, totalItems, oldest, active = active, yieldWhile = yieldWhile,
            gate = goes, keyOf = { if (it.worthACopy()) sharpThumbnailDiskKey(it) else null },
            fillTo = { store.settledBytes }) { media, key ->
            space = store.takes()
            space && log.timed { make(media, key) }
        }
    } finally {
        log.save()
    }
    when {
        !space -> log.ended(SharpFillLog.End.SPACE)
        !goes() -> Unit // The next time goes on from here.
        report.checked < totalItems -> log.ended(SharpFillLog.End.BUDGET)
        else -> log.ended(SharpFillLog.End.ALL)
    }
}

/**
 * What one fill did, over all the times Android let it work, in one small file beside the copies. Only
 * numbers and fixed words; the diagnostics show it.
 */
internal class SharpFillLog(private val file: File, private val now: () -> Long = System::currentTimeMillis) {
    enum class End(val words: String) {
        ALL("every photo and video has one"),
        BUDGET("the store is full with the newest ones"),
        SPACE("the phone keeps its last 2 GB free"),
    }

    data class Fill(
        val beganAt: Long, val endedAt: Long = 0L, val end: End? = null,
        val runs: Int = 0, val made: Int = 0, val failed: Int = 0, val workedMs: Long = 0L
    ) {
        fun encode(): String = "v1 $beganAt $endedAt ${end?.name ?: "-"} $runs $made $failed $workedMs"

        fun words(): String {
            val each = if (made == 0) "" else String.format(Locale.US, ", %.0f a minute", made * 60_000.0 / workedMs.coerceAtLeast(1L))
            val until = if (end == null) "not done yet" else "done ${time(endedAt)}: ${end.words}"
            return "$made made ahead in ${workedMs / 60_000} min$each, $failed could not be made, " +
                "$runs ${if (runs == 1) "run" else "runs"} since ${time(beganAt)}, $until"
        }

        private fun time(at: Long) = Instant.ofEpochMilli(at).truncatedTo(ChronoUnit.MINUTES).toString()

        companion object {
            fun decode(line: String): Fill? {
                val parts = line.trim().split(' ')
                if (parts.size != 8 || parts[0] != "v1") return null
                return Fill(parts[1].toLongOrNull() ?: return null, parts[2].toLongOrNull() ?: return null,
                    End.entries.find { it.name == parts[3] }, parts[4].toIntOrNull() ?: return null,
                    parts[5].toIntOrNull() ?: return null, parts[6].toIntOrNull() ?: return null,
                    parts[7].toLongOrNull() ?: return null)
            }
        }
    }

    private var fill: Fill? = null

    fun read(): Fill? = try {
        Fill.decode(file.readText())
    } catch (e: IOException) {
        null // none yet
    }

    /** A clock that was set back must not keep the next one away. */
    fun due(): Boolean = read()?.takeIf { it.end != null }?.let { now() - it.endedAt !in 0L until AGAIN_AFTER_MS } ?: true

    /** Goes on with a fill that has not ended, or begins a new one. */
    fun began() {
        val last = read()?.takeIf { it.end == null } ?: Fill(now())
        // What cannot be made is tried again in each run.
        fill = last.copy(runs = last.runs + 1, failed = 0)
        save()
    }

    /** One copy, made by [make]. */
    fun timed(make: () -> Boolean): Boolean {
        val from = System.nanoTime()
        val made = make()
        val was = fill ?: return made
        val ms = (System.nanoTime() - from) / 1_000_000
        fill = was.copy(made = was.made + if (made) 1 else 0, failed = was.failed + if (made) 0 else 1,
            workedMs = was.workedMs + ms)
        // Android can end the process at any moment.
        if ((was.made + was.failed) % SAVE_EVERY == SAVE_EVERY - 1) save()
        return made
    }

    fun ended(end: End) {
        fill = fill?.copy(end = end, endedAt = now())
        save()
    }

    fun save() {
        val line = fill?.encode() ?: return
        try {
            file.writeText(line)
        } catch (e: IOException) {
            Log.w("ATLAS_THUMBS", "event=sharp_fill_not_noted", e)
        }
    }

    /** The copies are gone: the next time begins anew. */
    fun forget() { file.delete() }

    private companion object {
        const val AGAIN_AFTER_MS = 20L * 3_600L * 1_000L
        const val SAVE_EVERY = 64
    }
}
