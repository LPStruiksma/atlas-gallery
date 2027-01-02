package nl.atlas.gallery

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Looper
import android.os.Process
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import kotlin.system.exitProcess

/**
 * #33: a deliberately lossy crash summary. Never write Throwable.toString(),
 * message, source file, thread name, URI, user input or Android's raw stack trace.
 * Only known framework/ATLAS class and method identifiers and line numbers survive, plus the
 * runtime's own numbers about a full heap (#2349).
 */
private val REPORT_NAME = Regex("[A-Za-z0-9_.\u0024]{1,180}")
private val VERSION_NAME = Regex("[A-Za-z0-9_.-]{1,64}")
private val HEAP_FIELDS = Regex("heap_used_mb=[0-9]{1,7} heap_max_mb=[0-9]{1,7}")

/**
 * Java heap in use and its limit, in MiB. Numbers only, so safe in a log line
 * or a crash report; they tell an out-of-memory crash apart from other ones.
 */
internal fun heapUseLogFields(
    usedBytes: Long = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() },
    maxBytes: Long = Runtime.getRuntime().maxMemory()
): String {
    val mib = 1024L * 1024L
    return "heap_used_mb=${usedBytes.coerceAtLeast(0L) / mib} " +
        "heap_max_mb=${maxBytes.coerceAtLeast(0L) / mib}"
}

/**
 * One earlier end of the app's process, as Android recorded it. A fixed word
 * for the reason and plain numbers; never Android's free-text description.
 */
internal data class ProcessExitFact(
    val timestampMillis: Long,
    val reason: String,
    val pssKb: Long,
    val rssKb: Long
)

/** Fixed names for [ApplicationExitInfo] reason codes; anything else is "other". */
internal fun processExitReasonName(code: Int): String = when (code) {
    1 -> "exit_self"            // REASON_EXIT_SELF
    2 -> "signaled"             // REASON_SIGNALED
    3 -> "low_memory"           // REASON_LOW_MEMORY
    4 -> "crash"                // REASON_CRASH
    5 -> "crash_native"         // REASON_CRASH_NATIVE
    6 -> "not_responding"       // REASON_ANR
    7 -> "initialization_failure"
    8 -> "permission_change"
    9 -> "excessive_resource_usage"
    10 -> "user_requested"
    11 -> "user_stopped"
    12 -> "dependency_died"
    13 -> "other_kill"          // REASON_OTHER
    14 -> "freezer"
    15 -> "package_state_change"
    16 -> "package_updated"
    else -> "other"
}

/**
 * #33: the ends of the last few app processes. The uncaught-exception trace
 * above only sees Java crashes; a native crash, Android reclaiming memory or
 * an unresponsive app end the process without one, and show up only here.
 */
internal fun formatProcessExits(exits: List<ProcessExitFact>): String {
    if (exits.isEmpty()) return ""
    val result = StringBuilder(64 + exits.size * 80)
    result.append("Recent app exits (newest first)\n")
    for (exit in exits.take(MAX_REPORTED_EXITS)) {
        result.append("  ").append(Instant.ofEpochMilli(exit.timestampMillis))
            .append(' ').append(exit.reason.takeIf(REPORT_NAME::matches) ?: "other")
            .append(" pss_mb=").append(exit.pssKb.coerceAtLeast(0L) / 1024L)
            .append(" rss_mb=").append(exit.rssKb.coerceAtLeast(0L) / 1024L)
            .append('\n')
    }
    return result.toString()
}

private const val MAX_REPORTED_EXITS = 8

internal fun formatCrashReport(
    timestampMillis: Long,
    version: String,
    threadCategory: String,
    failure: Throwable,
    /** [heapUseLogFields] at the time of the crash; null leaves the line out. */
    heap: String? = null,
    /** #42: caught and shown in the app instead of ending the process. */
    handled: Boolean = false,
    /** #2349: what else was going on; null writes the crash alone. */
    context: CrashContext? = null
): String {
    val result = StringBuilder(4096)
    result.append("ATLAS last crash\nTime: ")
        .append(Instant.ofEpochMilli(timestampMillis))
        .append("\nVersion: ")
        .append(version.takeIf(VERSION_NAME::matches) ?: "unknown")
        .append("\nThread: ")
        .append(if (threadCategory == "main") "main" else "background")
        .append(if (handled) "\nOutcome: handled, app kept running" else "")
        .append("\nException: ")
        .append(CrashRecordLines.safeClass(failure.javaClass.name) ?: "OtherThrowable")
        .append('\n')
    CrashRecordLines.message(failure)?.let { result.append(it).append('\n') }
    if (heap != null && HEAP_FIELDS.matches(heap)) result.append("Heap: ").append(heap).append('\n')
    context?.facts?.filter(CrashRecordLines::allowed)?.forEach { result.append(it).append('\n') }
    result.appendFrames(failure.stackTrace, MAX_CRASH_FRAMES)
    var above = failure
    var cause = failure.cause
    var depth = 0
    while (cause != null && depth < MAX_CAUSES) {
        result.append("Caused by: ")
            .append(CrashRecordLines.safeClass(cause.javaClass.name) ?: "OtherThrowable").append('\n')
        CrashRecordLines.message(cause)?.let { result.append(it).append('\n') }
        val frames = cause.stackTrace
        val shared = sharedFrames(frames, above.stackTrace)
        result.appendFrames(frames.copyOf(frames.size - shared).requireNoNulls(), MAX_CRASH_FRAMES)
        if (shared > 0) result.append("  ... ").append(shared).append(" frames as above\n")
        above = cause
        cause = cause.cause
        depth++
    }
    context?.mainThread?.takeIf { it.isNotEmpty() }?.let {
        result.append(CrashRecordLines.MAIN_THREAD).append('\n').appendFrames(it, MAX_MAIN_FRAMES)
    }
    context?.workingThreads?.forEach {
        result.append(CrashRecordLines.WORKING_THREAD).append('\n').appendFrames(it, MAX_WORKING_FRAMES)
    }
    if (result.length <= MAX_RECORD) return result.toString()
    val end = result.lastIndexOf("\n", MAX_RECORD) + 1
    return result.substring(0, end) + "  ... cut at $end characters\n"
}

private const val MAX_CAUSES = 6
private const val MAX_CRASH_FRAMES = 48
private const val MAX_MAIN_FRAMES = 32
private const val MAX_WORKING_FRAMES = 6
private const val MAX_RECORD = 32_000

/**
 * The first [max] frames, and after those only Atlas's own, up to as many again: a crash deep
 * inside a library still shows where Atlas called it. Says how many frames were left out.
 */
internal fun StringBuilder.appendFrames(frames: Array<StackTraceElement>, max: Int) {
    var written = 0
    var foreign = 0
    var more = 0
    for (frame in frames) {
        val line = CrashRecordLines.frame(frame)
        when {
            line == null -> foreign++
            written < max || written < 2 * max && frame.className.startsWith(CrashRecordLines.OWN) -> {
                append(line).append('\n')
                written++
            }
            else -> more++
        }
    }
    if (foreign > 0) append("  ... ").append(foreign).append(" frames of other libraries\n")
    if (more > 0) append("  ... ").append(more).append(" more frames\n")
}

/** How many frames at the bottom of [frames] are also at the bottom of [above]. */
private fun sharedFrames(frames: Array<StackTraceElement>, above: Array<StackTraceElement>): Int {
    var shared = 0
    while (shared < frames.size && shared < above.size &&
        frames[frames.size - 1 - shared] == above[above.size - 1 - shared]) shared++
    return shared
}

/**
 * Durable crash slots. The fatal slot keeps its original path for existing
 * installations; a handled failure has its own atomic file and cannot evict it.
 * File-only implementation so the fatal/handled sequence is JVM-testable.
 */
internal class CrashReportStore(private val fatalFile: File) {
    private val handledFile: File get() = File(fatalFile.parentFile, "handled.txt")

    fun read(): String? {
        val fatal = runCatching {
            fatalFile.takeIf { it.isFile }?.readText(Charsets.UTF_8)
        }.getOrNull()
        val handled = runCatching {
            handledFile.takeIf { it.isFile }?.readText(Charsets.UTF_8)
        }.getOrNull()
        return when {
            fatal == null -> handled
            handled == null -> fatal
            else -> fatal.trimEnd('\n') + "\n\nLatest handled failure\n" + handled
        }
    }

    fun writeFatal(report: String) = write(fatalFile, report)

    fun writeHandled(report: String) = write(handledFile, report)

    private fun write(dest: File, report: String) {
        if (dest.parentFile?.mkdirs() == true || dest.parentFile?.isDirectory == true) {
            val temp = File(dest.parentFile, dest.nameWithoutExtension + ".tmp")
            FileOutputStream(temp).use { output ->
                output.write(report.toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            if (!temp.renameTo(dest)) temp.delete()
        }
    }
}

internal object LastCrashRecorder {
    private const val ROOM_BYTES = 512 * 1024

    private fun file(context: Context): File = File(context.filesDir, "crash/last.txt")

    /** The last Java crash, then how the last few app processes ended; null when neither exists. */
    fun read(context: Context): String? {
        val crash = CrashReportStore(file(context)).read()
        val exits = formatProcessExits(recentExits(context))
        return when {
            crash == null && exits.isEmpty() -> null
            crash == null -> exits
            exits.isEmpty() -> crash
            else -> crash.trimEnd('\n') + "\n\n" + exits
        }
    }

    /** Android's own record of this app's ended processes (API 30+); empty when unavailable. */
    private fun recentExits(context: Context): List<ProcessExitFact> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        return runCatching {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return emptyList()
            manager.getHistoricalProcessExitReasons(context.packageName, 0, MAX_REPORTED_EXITS)
                .map { info: ApplicationExitInfo ->
                    ProcessExitFact(info.timestamp, processExitReasonName(info.reason),
                        info.pss, info.rss)
                }
        }.getOrDefault(emptyList())
    }

    private fun version(appContext: Context): String = runCatching {
        appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName
    }.getOrNull() ?: "unknown"

    /**
     * #42: a failure the app caught and survived (Photo DNA planning) is
     * still readable in Last crash, marked as handled, without replacing a fatal.
     * Never throws.
     */
    fun recordHandled(context: Context, failure: Throwable) {
        try {
            val appContext = context.applicationContext
            val heap = runCatching { heapUseLogFields() }.getOrNull()
            CrashReportStore(file(appContext)).writeHandled(formatCrashReport(System.currentTimeMillis(),
                version(appContext), "background", failure, heap, handled = true,
                context = CrashContext.capture(appContext, crashed = null)))
        } catch (_: Throwable) {
            // Out of disk space/OOM: the app already shows the failure.
        }
    }

    fun install(context: Context) {
        val appContext = context.applicationContext
        Thread.setDefaultUncaughtExceptionHandler(
            Recorder(appContext, version(appContext), Thread.getDefaultUncaughtExceptionHandler()))
    }

    /**
     * Puts the handler from before [install] back. Android never ends an application object this way on a
     * phone. The JVM tests do after every test, and all of them share one process: without this each
     * finished test's application stayed in memory behind the next one, until the last tests ran out of it.
     */
    fun uninstall() {
        (Thread.getDefaultUncaughtExceptionHandler() as? Recorder)
            ?.let { Thread.setDefaultUncaughtExceptionHandler(it.previous) }
    }

    /** Writes one redacted trace, then hands the crash to [previous], Android's own handler. */
    private class Recorder(
        private val appContext: Context, private val version: String, val previous: Thread.UncaughtExceptionHandler?
    ) : Thread.UncaughtExceptionHandler {
        /** Let go of first in a crash, so that writing the record has room in a full heap. */
        @Volatile private var room: ByteArray? = ByteArray(ROOM_BYTES)

        override fun uncaughtException(thread: Thread, throwable: Throwable) {
            room = null
            try {
                val kind = if (thread === Looper.getMainLooper().thread) "main" else "background"
                val heap = runCatching { heapUseLogFields() }.getOrNull()
                val at = System.currentTimeMillis()
                // The crash alone goes to disk first: looking around costs more memory and may fail.
                CrashReportStore(file(appContext)).writeFatal(formatCrashReport(
                    at, version, kind, throwable, heap))
                CrashReportStore(file(appContext)).writeFatal(formatCrashReport(
                    at, version, kind, throwable, heap, context = CrashContext.capture(appContext, thread)))
            } catch (_: Throwable) {
                // Out of disk space/OOM must not conceal the original fatal crash.
            } finally {
                previous?.uncaughtException(thread, throwable) ?: run {
                    Process.killProcess(Process.myPid())
                    exitProcess(10)
                }
            }
        }
    }
}
