package nl.atlas.gallery

import android.content.Context
import android.os.Debug
import android.os.Looper
import android.os.SystemClock
import nl.atlas.gallery.featuremedia.MicroThumbnails
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState

/**
 * #2349: what the app was doing when it crashed, next to the crash's own stack. An
 * OutOfMemoryError is thrown by whichever thread asks last, not by the one that filled the
 * heap, so the record also keeps what the other threads were working on.
 */
internal class CrashContext(
    /** One line each in the [CrashRecordLines] grammar; any other line is left out. */
    val facts: List<String> = emptyList(),
    /** Empty when the main thread itself crashed: its stack is the crash's own. */
    val mainThread: Array<StackTraceElement> = emptyArray(),
    val workingThreads: List<Array<StackTraceElement>> = emptyList()
) {
    companion object {
        private const val MAX_THREADS = 12

        /** Each part stands on its own: with a full heap one may fail while the next succeeds. */
        fun capture(context: Context, crashed: Thread?): CrashContext {
            val main = Looper.getMainLooper().thread
            return CrashContext(
                facts = listOfNotNull(
                    part("Memory") { memory() },
                    part("Screen") { UsageRecorder.dwell.now() },
                    part("People step") { peopleStep(context) }
                ) + part("Recent work") { AtlasDiagnosticsRing.logs().takeLast(4) }.orEmpty().map { "Recent: $it" },
                mainThread = if (main === crashed) emptyArray() else
                    part("Main thread") { main.stackTrace } ?: emptyArray(),
                workingThreads = part("Working threads") { working(setOf(main, crashed)) }.orEmpty()
            )
        }

        private inline fun <T> part(name: String, read: () -> T?): T? = try {
            read()
        } catch (e: Throwable) {
            // The record itself matters more; the reason stays readable in logcat.
            runCatching { android.util.Log.w("ATLAS_CRASH", "$name not recorded", e) }
            null
        }

        private fun memory(): String {
            val rows = AtlasDiagnosticsRing.scans().lastOrNull { it.rows != null }?.rows
            return "Memory: " + memoryFields(Debug.getNativeHeapAllocatedSize(),
                MicroThumbnails.memory.sizeBytes(), rows, PeopleHeld.faces, PeopleHeld.undoSteps)
        }

        private fun peopleStep(context: Context): String? =
            PeopleOptInMemory.preferences(context).loadStep()?.let {
                "People step: ${it.step} ${it.state} epoch_ms=${it.atMs}"
            }

        private fun working(except: Set<Thread?>): List<Array<StackTraceElement>> =
            Thread.getAllStackTraces().entries
                .filter { (thread, frames) ->
                    thread !in except && frames.any { it.className.startsWith(CrashRecordLines.OWN) }
                }
                .take(MAX_THREADS).map { it.value }
    }
}

/** Numbers only. The inventory is estimated from its row count, so that nothing has to be walked now. */
internal fun memoryFields(
    nativeBytes: Long, thumbnailBytes: Long, inventoryRows: Int?, peopleFaces: Int = 0, peopleUndoSteps: Int = 0
): String {
    val mib = 1024L * 1024L
    return "native_heap_mb=${nativeBytes.coerceAtLeast(0L) / mib} " +
        "micro_thumbnails_mb=${thumbnailBytes.coerceAtLeast(0L) / mib}" +
        (inventoryRows?.let {
            " inventory_rows=$it inventory_min_mb=" +
                it * (HeapEstimate.RECORD_BYTES + HeapEstimate.STRING_BYTES) / mib
        } ?: "") + " people_faces=$peopleFaces people_undo_steps=$peopleUndoSteps"
}

/** #2349: what the People review last put in memory: how many faces, and how many earlier states for Undo. */
internal object PeopleHeld {
    @Volatile var faces = 0
        private set
    @Volatile var undoSteps = 0
        private set

    fun note(review: PeopleClusterReviewState?) {
        faces = review?.clusters?.faceCount ?: 0
        undoSteps = review?.undoHistory?.size ?: 0
    }
}

private fun UsageDwellTracker.now(): String? = current(SystemClock.elapsedRealtime())?.let { (screen, seconds, visible) ->
    "Screen: ${screen.id} ${if (visible) "visible" else "in_background"} for_s=$seconds"
}

/**
 * The lines a crash record may hold. The diagnostics export copies the stored record through
 * [exported], so a file that was changed or damaged cannot carry other text out of the phone.
 */
internal object CrashRecordLines {
    const val OWN = "nl.atlas.gallery."
    const val MAIN_THREAD = "Main thread:"
    const val WORKING_THREAD = "Working thread:"
    const val HANDLED = "Latest handled failure"
    private const val EXITS = "Recent app exits (newest first)"
    private const val NUMBER = "-?[0-9]{1,19}"

    val SAFE_PACKAGES = listOf(
        OWN, "android.", "androidx.", "java.", "javax.", "kotlin.", "kotlinx.",
        "com.microsoft.onnxruntime.", "com.android.", "com.google.", "dalvik.", "libcore.",
        "coil3.", "okio."
    )

    private val CLASS = Regex("[A-Za-z0-9_.$]{1,180}")
    private val METHOD = Regex("[A-Za-z0-9_$<>-]{1,80}")
    private val FRAME = Regex(" {2}at ([A-Za-z0-9_.$]{1,180})\\.([A-Za-z0-9_$<>-]{1,80}):$NUMBER")
    private val THROWN = Regex("(?:Exception|Caused by): ([A-Za-z0-9_.$]{1,180})")

    /** The runtime's own words for a full heap: sizes and limits, never anything from the library. */
    private val MEMORY_MESSAGE = Regex(
        "Failed to allocate a [0-9]+ byte allocation with [0-9]+ free bytes and [0-9]+[KMG]?B until OOM" +
            "(?:, target footprint [0-9]+, growth limit [0-9]+)?" +
            "(?:; giving up on allocation because <[0-9]+% of heap free after GC\\.?)?" +
            "(?: \\(recursive case\\))?" +
            "|Java heap space|Metaspace|GC overhead limit exceeded|OutOfMemoryError thrown while trying to throw " +
            "OutOfMemoryError; no stack trace available" +
            "|pthread_create \\([0-9]+KB stack\\) failed: [A-Za-z ]{1,60}" +
            "|Could not allocate JNI Env(?:: [A-Za-z ]{1,60})?|unable to create (?:new )?native thread")

    private val FIXED = setOf(MAIN_THREAD, WORKING_THREAD, HANDLED, "ATLAS last crash",
        "Thread: main", "Thread: background", "Outcome: handled, app kept running",
        "Exception: OtherThrowable", "Caused by: OtherThrowable")
    private val NUMBERS = listOf(
        Regex("Time: \\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(?:\\.\\d{1,9})?Z"),
        Regex("Version: [0-9]+(?:\\.[0-9]+){1,5}(?:-[a-z0-9]{1,20}){0,4}|Version: unknown"),
        Regex("Heap: heap_used_mb=[0-9]{1,7} heap_max_mb=[0-9]{1,7}"),
        Regex("Memory:(?: (?:native_heap_mb|micro_thumbnails_mb|inventory_rows|inventory_min_mb|" +
            "people_faces|people_undo_steps)=[0-9]{1,10}){1,6}"),
        Regex("Screen: D[0-9]{1,2} (?:visible|in_background) for_s=[0-9]{1,10}"),
        Regex("People step: (?:${PeopleStepRecord.STEPS.joinToString("|")}) " +
            "(?:${PeopleStepRecord.STATES.joinToString("|")}) epoch_ms=[0-9]{1,16}"),
        Regex(" {2}\\.\\.\\. [0-9]{1,6} (?:more frames|frames of other libraries|frames as above)"),
        Regex("  \\.\\.\\. cut at [0-9]{1,6} characters"),
        Regex("Message: withheld, [0-9]{1,9} characters")
    )

    fun safeClass(name: String): String? =
        name.takeIf { CLASS.matches(it) && SAFE_PACKAGES.any(name::startsWith) }

    fun frame(element: StackTraceElement): String? {
        val type = safeClass(element.className) ?: return null
        val method = element.methodName.takeIf(METHOD::matches) ?: return null
        // A line number is data only, never a source filename or path.
        return "  at $type.$method:${element.lineNumber}"
    }

    /** Null without a message. Any but the runtime's own can name a photo or a person. */
    fun message(failure: Throwable): String? {
        val text = failure.message ?: return null
        return if (failure is OutOfMemoryError && MEMORY_MESSAGE.matches(text)) "Message: $text"
            else "Message: withheld, ${text.length} characters"
    }

    fun allowed(line: String): Boolean = line in FIXED ||
        FRAME.matchEntire(line)?.let { safeClass(it.groupValues[1]) } != null ||
        THROWN.matchEntire(line)?.let { safeClass(it.groupValues[1]) } != null ||
        NUMBERS.any { it.matches(line) } ||
        line.startsWith("Message: ") && MEMORY_MESSAGE.matches(line.removePrefix("Message: ")) ||
        line.startsWith("Recent: ") && safeLog(line.removePrefix("Recent: ")) != null

    /** [stored] without the process exits, which the export lists itself; says how many lines it refused. */
    fun exported(stored: String): List<String> {
        val lines = stored.lines().takeWhile { it != EXITS }.filter { it.isNotBlank() }
        val (kept, refused) = lines.partition(::allowed)
        return if (refused.isEmpty()) kept
            else kept + "${refused.size} lines left out: not in the form Atlas writes"
    }
}
