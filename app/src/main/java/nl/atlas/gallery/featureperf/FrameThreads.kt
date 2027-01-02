package nl.atlas.gallery.featureperf

import android.os.Process
import java.io.File
import java.util.Locale

/**
 * #2689: how long the two threads that make a picture were at work for it, and how long they stood in line for
 * a processor. Android's own stage times cannot tell work from waiting: "commands" is as long when the drawing is
 * heavy as when the screen has no free buffer yet. The kernel counts both per thread, in nanoseconds.
 */
internal class FrameThreads(private val main: Long, private val mainWaited: Long,
                            private val render: Long, private val renderWaited: Long) {
    /** e.g. `per frame: main thread 3.1 ms at work, render thread 12.4 ms at work and 1.2 ms in line`. */
    fun since(before: FrameThreads?, frames: Int): String? {
        if (before == null || frames == 0) return null
        fun each(now: Long, then: Long) = (now - then).coerceAtLeast(0L) / 1e6 / frames
        fun words(name: String, work: Double, line: Double) = String.format(Locale.US, "%s %.1f ms at work", name, work) +
            if (line >= 0.1) String.format(Locale.US, " and %.1f ms in line", line) else ""
        return "per frame: " + words("main thread", each(main, before.main), each(mainWaited, before.mainWaited)) + ", " +
            words("render thread", each(render, before.render), each(renderWaited, before.renderWaited))
    }

    companion object {
        /** Null where the kernel does not say, or before anything was drawn. */
        fun read(tasks: File = File("/proc/self/task"), main: Int = Process.myPid()): FrameThreads? = runCatching {
            fun times(task: File) = File(task, "schedstat").readText().trim().split(' ').let { it[0].toLong() to it[1].toLong() }
            val render = checkNotNull(tasks.listFiles()).first { File(it, "comm").readText().trim() == "RenderThread" }
            val (mainWork, mainLine) = times(File(tasks, "$main"))
            val (renderWork, renderLine) = times(render)
            FrameThreads(mainWork, mainLine, renderWork, renderLine)
        }.getOrNull()
    }
}
