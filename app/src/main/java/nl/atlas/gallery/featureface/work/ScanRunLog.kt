package nl.atlas.gallery.featureface.work

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import nl.atlas.gallery.featurevisual.SceneModelThreads
import java.io.File
import java.time.Instant
import java.time.temporal.ChronoUnit

/** The stages of the shared background batch, as [ScanRunLog] names them. */
internal enum class ScanWork(val words: String) {
    FACES("faces"), SCENES("scenes"), COVERS("covers"), GROUPS("people groups"),
    /** #2539: the time it stood still because Atlas was being used. */
    WAITS("waits while Atlas was used"),
    /** #2344: closer looks at the eyes in the photos of "Through the years". */
    EYES("eyes for Stories")
}

/** What the batches of this process did since it started; [ScanRunLog] keeps the differences. */
internal object ScanTally {
    class Reading(val ms: List<Long>, val items: List<Long>)

    private val ms = LongArray(ScanWork.entries.size)
    private val items = LongArray(ScanWork.entries.size)

    @Synchronized fun add(work: ScanWork, elapsedMs: Long, done: Int) {
        ms[work.ordinal] += elapsedMs.coerceAtLeast(0L)
        items[work.ordinal] += done.coerceAtLeast(0).toLong()
    }

    @Synchronized fun read() = Reading(ms.toList(), items.toList())
}

/** The phone's own numbers: [status] is BatteryManager's, [heat] PowerManager's; -1 is not known. */
internal data class ScanPower(val percent: Int, val plugged: Boolean, val status: Int, val heat: Int) {
    fun encode() = "$percent/${if (plugged) 1 else 0}/$status/$heat"

    companion object {
        fun decode(text: String): ScanPower? {
            val n = text.split('/').map { it.toIntOrNull() ?: return null }
            return if (n.size == 4) ScanPower(n[0], n[1] == 1, n[2], n[3]) else null
        }

        fun now(context: Context): ScanPower {
            val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            fun extra(name: String) = battery?.getIntExtra(name, -1) ?: -1
            val level = extra(BatteryManager.EXTRA_LEVEL)
            val scale = extra(BatteryManager.EXTRA_SCALE)
            return ScanPower(
                percent = if (level >= 0 && scale > 0) level * 100 / scale else -1,
                plugged = extra(BatteryManager.EXTRA_PLUGGED) > 0,
                status = extra(BatteryManager.EXTRA_STATUS),
                heat = (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)
                    ?.currentThermalStatus ?: -1)
        }
    }
}

/** How one execution ended. */
internal enum class ScanEnd(val words: String) {
    TIME_USED("its time was used"),
    HEAT("heat"),
    UNPLUGGED("not plugged in"),
    HELD("a step held"),
    NOTHING_LEFT("nothing left to do"),
    NO_SESSION("no scan to run"),
    STOPPED("stopped by Android"),
    FAILED("an error")
}

/** One stretch of background work: executions that followed each other within [ScanRunLog.GAP_MS]. */
internal data class ScanStretch(
    val startedAt: Long,
    val lastAt: Long,
    val workedMs: Long,
    val runs: Int,
    val batches: Int,
    val ms: List<Long>,
    val items: List<Long>,
    val atStart: ScanPower,
    val atEnd: ScanPower,
    /** How often each [ScanEnd] came; the stretch went on after all but the last. */
    val ends: Map<ScanEnd, Int> = emptyMap(),
    /** Null while an execution runs, and for ever when its process ended first. */
    val end: ScanEnd? = null,
    /** WorkManager's stop reason with [ScanEnd.STOPPED], the error's class with [ScanEnd.FAILED]. */
    val why: String? = null,
    /** #2613: the cores and threads of the scene model, as SceneModelThreads says it. */
    val model: String? = null
) {
    fun encode(): String = buildList {
        add("v1")
        add("start=$startedAt"); add("last=$lastAt"); add("worked=$workedMs")
        add("runs=$runs"); add("batches=$batches")
        for (work in ScanWork.entries) add("${work.name}=${ms[work.ordinal]}/${items[work.ordinal]}")
        add("from=${atStart.encode()}"); add("to=${atEnd.encode()}")
        for ((why, times) in ends) add("${why.name}=$times")
        end?.let { add("end=${it.name}") }
        why?.let { add("why=" + it.replace(' ', '_')) }
        model?.let { add("model=" + it.replace(' ', '_')) }
    }.joinToString(" ")

    /** Times, counts and fixed words only. */
    fun line(running: Boolean): String = buildList {
        val spanMs = (lastAt - startedAt).coerceAtLeast(workedMs)
        add("${minutes(spanMs)}, at work ${minutes(workedMs)} in $runs ${if (runs == 1) "run" else "runs"} and $batches batches")
        for (work in ScanWork.entries) {
            val at = work.ordinal
            if (ms[at] > 0 || items[at] > 0) add("${work.words} ${items[at]} in ${minutes(ms[at])}")
        }
        add("other ${minutes((workedMs - ms.sum()).coerceAtLeast(0L))}")
        model?.let { add("scene model on $it") }
        add("battery ${atStart.percent} % to ${atEnd.percent} %")
        val before = ends.toMutableMap()
        end?.let { before.merge(it, -1, Int::plus) }
        before.filterValues { it > 0 }.takeIf { it.isNotEmpty() }?.let { went ->
            add("went on after " + went.entries.joinToString { "${it.key.words} ${it.value}x" })
        }
        add("ended: " + when {
            end != null -> end.words + (why?.let { " ($it)" } ?: "")
            running -> "still running"
            else -> "no record, the process ended first"
        } + ", ${if (atEnd.plugged) "plugged in" else "not plugged in"}, battery status ${atEnd.status}, heat ${atEnd.heat}")
    }.joinToString(" · ")

    private fun minutes(ms: Long) = if (ms < 120_000L) "${ms / 1000} s" else "${ms / 60_000} min"

    companion object {
        private val WHY = Regex("code -?[0-9]{1,6}|code null|[A-Za-z0-9.$]{1,160}")
        private val MODEL = Regex("cores [A-Za-z0-9 ,:.()-]{1,240}")

        fun decode(line: String): ScanStretch? {
            val parts = line.split(' ')
            if (parts.first() != "v1") return null
            val at = parts.drop(1).associate { it.substringBefore('=') to it.substringAfter('=', "") }
            val work = ScanWork.entries.map { w ->
                // A record from before #2539 has no waits, one from before #2344 no eyes.
                (at[w.name] ?: if (w == ScanWork.WAITS || w == ScanWork.EYES) "0/0" else null)?.split('/')?.map { it.toLongOrNull() ?: return null }?.takeIf { it.size == 2 } ?: return null
            }
            return ScanStretch(
                startedAt = at["start"]?.toLongOrNull() ?: return null,
                lastAt = at["last"]?.toLongOrNull() ?: return null,
                workedMs = at["worked"]?.toLongOrNull() ?: return null,
                runs = at["runs"]?.toIntOrNull() ?: return null,
                batches = at["batches"]?.toIntOrNull() ?: return null,
                ms = work.map { it[0] }, items = work.map { it[1] },
                atStart = at["from"]?.let(ScanPower::decode) ?: return null,
                atEnd = at["to"]?.let(ScanPower::decode) ?: return null,
                ends = ScanEnd.entries.mapNotNull { why -> at[why.name]?.toIntOrNull()?.let { why to it } }.toMap(),
                end = at["end"]?.let { name -> ScanEnd.entries.find { it.name == name } },
                why = at["why"]?.replace('_', ' ')?.takeIf(WHY::matches),
                model = at["model"]?.replace('_', ' ')?.takeIf(MODEL::matches))
        }
    }
}

/**
 * #2610: what the background scan did with the time the phone gave it. The
 * diagnostics knew how fast a batch is and how many items are done, not why a
 * night on the charger ended with a few thousand of them.
 *
 * Kept in a small file, across processes: written when an execution starts,
 * about twice a minute and when it ends, so a stretch that was cut off by the
 * end of its process shows as well. Never a URI, a name or an ID.
 */
internal class ScanRunLog(
    private val file: File,
    private val wallMs: () -> Long = System::currentTimeMillis,
    private val clockMs: () -> Long = SystemClock::elapsedRealtime,
    private val tally: () -> ScanTally.Reading = ScanTally::read,
    private val model: () -> String? = SceneModelThreads.shared::words
) {
    private var kept: ArrayList<ScanStretch>? = null
    /** The stretch before this execution added to it, and where the execution began. */
    private var base: ScanStretch? = null
    private var baseTally = ScanTally.Reading(emptyList(), emptyList())
    private var beganAt = 0L
    private var writtenAt = 0L

    @Synchronized fun begin(power: ScanPower) {
        val all = all()
        val now = wallMs()
        val last = all.lastOrNull()
        val goesOn = last?.end != null && now - last.lastAt in 0..GAP_MS
        if (goesOn) all.removeAt(all.lastIndex)
        else while (all.size >= KEPT) all.removeAt(0)
        val none = List(ScanWork.entries.size) { 0L }
        base = if (goesOn) last!!.copy(runs = last.runs + 1, lastAt = now, end = null, why = null, atEnd = power)
            else ScanStretch(now, now, 0L, 1, 0, none, none, power, power)
        baseTally = tally()
        beganAt = clockMs()
        all += base!!
        write(all)
    }

    @Synchronized fun batch(power: () -> ScanPower) {
        update { it.copy(batches = it.batches + 1) } ?: return
        if (clockMs() - writtenAt < WRITE_EVERY_MS) return
        update { it.copy(atEnd = power()) }
        write(all())
    }

    @Synchronized fun end(end: ScanEnd, power: ScanPower, why: String? = null) {
        update {
            it.copy(atEnd = power, end = end, why = why, ends = it.ends + (end to (it.ends[end] ?: 0) + 1))
        } ?: return
        base = null
        write(all())
    }

    /** Newest first. */
    @Synchronized fun lines(): List<Pair<Instant, String>> = all().asReversed().mapIndexed { at, stretch ->
        Instant.ofEpochMilli(stretch.startedAt).truncatedTo(ChronoUnit.SECONDS) to stretch.line(running = at == 0 && base != null)
    }

    private fun update(change: (ScanStretch) -> ScanStretch): ScanStretch? {
        val from = base ?: return null
        val all = all()
        val done = tally()
        val open = all.last().copy(
            lastAt = wallMs(), workedMs = from.workedMs + (clockMs() - beganAt).coerceAtLeast(0L),
            ms = from.ms.indices.map { from.ms[it] + done.ms[it] - baseTally.ms[it] },
            items = from.items.indices.map { from.items[it] + done.items[it] - baseTally.items[it] },
            model = model() ?: from.model)
        return change(open).also { all[all.lastIndex] = it }
    }

    private fun all(): ArrayList<ScanStretch> = kept ?: ArrayList<ScanStretch>().also { read ->
        try {
            if (file.isFile) file.readLines().mapNotNullTo(read, ScanStretch::decode)
        } catch (e: java.io.IOException) {
            Log.w("ATLAS_FACE", "scan log not read", e)
        }
        kept = read
    }

    /** A record that cannot be written never stops the scan; the reason goes to the log. */
    private fun write(all: List<ScanStretch>) {
        writtenAt = clockMs()
        try {
            val next = File(file.path + ".tmp")
            next.writeText(all.joinToString("\n", postfix = "\n") { it.encode() })
            if (!next.renameTo(file)) throw java.io.IOException("cannot move ${next.name} into place")
        } catch (e: java.io.IOException) {
            Log.w("ATLAS_FACE", "scan log not written", e)
        }
    }

    companion object {
        const val KEPT = 40
        /** The wait after a hold is five minutes, and WorkManager may take its time. */
        const val GAP_MS = 15L * 60_000
        const val WRITE_EVERY_MS = 30_000L

        @Volatile private var shared: ScanRunLog? = null

        fun of(context: Context): ScanRunLog = shared ?: synchronized(this) {
            shared ?: ScanRunLog(File(context.applicationContext.filesDir, "atlas_scan_log")).also { shared = it }
        }
    }
}
