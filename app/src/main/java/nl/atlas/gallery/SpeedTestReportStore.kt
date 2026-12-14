package nl.atlas.gallery

import android.content.Context
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets

/**
 * One app-private completed speed-test report. No MediaStore writes, and no
 * report file is considered a request to resume a test after process death.
 * Atomic rename avoids displaying an incomplete report after a crash.
 */
internal class SpeedTestReportStore private constructor(private val directory: File) {
    constructor(context: Context) : this(context.applicationContext.filesDir)

    // JVM tests use a temporary directory, without requiring an Android runtime.
    internal companion object {
        fun inDirectory(directory: File): SpeedTestReportStore = SpeedTestReportStore(directory)
    }

    private val target = File(directory, "last-speed-test.txt")

    private val marker = File(directory, "speed-test-running.marker")

    /**
     * Records that a run started. Only a run that ended normally clears it, so a
     * marker found at next launch means the process died mid-run. It is never a
     * request to restart the benchmark: the test drives the visible UI.
     */
    @Synchronized fun markRunning(startedAtMs: Long) {
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("Could not create the speed-test directory at ${directory.absolutePath}")
        }
        marker.writeText(startedAtMs.toString(), StandardCharsets.UTF_8)
    }

    @Synchronized fun clearRunning() {
        if (marker.isFile && !marker.delete()) {
            throw IOException("Could not clear the speed-test running marker at ${marker.absolutePath}")
        }
    }

    /** Start time of a run that never finished, or null. */
    @Synchronized fun readInterrupted(): Long? =
        if (marker.isFile) marker.readText(StandardCharsets.UTF_8).trim().toLongOrNull() ?: 0L else null

    data class Saved(val completedAtMs: Long, val report: String)

    @Synchronized fun write(report: String, completedAtMs: Long) {
        val temp = File(directory, "last-speed-test.pending")
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("Could not create the speed-test report directory at ${directory.absolutePath}")
        }
        try {
            temp.outputStream().buffered().use { out ->
                out.write("$completedAtMs\n".toByteArray(StandardCharsets.UTF_8))
                out.write(report.toByteArray(StandardCharsets.UTF_8))
                out.flush()
            }
            if (!temp.renameTo(target)) {
                throw IOException("Could not replace the completed speed-test report at ${target.absolutePath}")
            }
        } finally {
            // The pending path may have been occupied by a directory before this
            // write. Never delete an unrelated directory or its contents.
            if (temp.isFile) temp.delete()
        }
    }

    @Synchronized fun read(): Saved? {
        // An orphaned pending write is not a committed report. It may be left
        // after process death; only the published target is ever restored.
        if (!target.exists()) return null
        if (!target.isFile) {
            throw IOException("Completed speed-test report path is not a regular file: ${target.absolutePath}")
        }
        val content = target.readText(StandardCharsets.UTF_8)
        val separator = content.indexOf('\n')
        if (separator <= 0) throw IOException("Completed speed-test report has no timestamp")
        val timestamp = content.substring(0, separator).toLongOrNull()
            ?: throw IOException("Completed speed-test report has invalid timestamp")
        return Saved(timestamp, content.substring(separator + 1))
    }
}
