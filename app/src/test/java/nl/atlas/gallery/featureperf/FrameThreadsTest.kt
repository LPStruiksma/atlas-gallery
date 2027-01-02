package nl.atlas.gallery.featureperf

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** #2689: work and waiting in line of the two threads that make a picture, as the kernel counts them. */
class FrameThreadsTest {
    @get:Rule val folder = TemporaryFolder()

    private fun task(id: Int, name: String, workNs: Long, lineNs: Long) = File(folder.root, "$id").run {
        mkdirs()
        File(this, "comm").writeText("$name\n")
        File(this, "schedstat").writeText("$workNs $lineNs 77\n")
    }

    private fun read(work: Long, line: Long): FrameThreads? {
        task(100, "atlas.gallery", 5_000_000, 0)
        task(117, "RenderThread", work, line)
        return FrameThreads.read(folder.root, 100)
    }

    @Test fun workAndWaitingAreToldPerFrame() {
        val before = read(1_000_000, 0)
        val after = read(1_241_000_000, 120_000_000)
        assertEquals("per frame: main thread 0.0 ms at work, render thread 12.4 ms at work and 1.2 ms in line",
            after?.since(before, 100))
    }

    @Test fun aKernelThatDoesNotSayAndAStepWithoutFramesSayNothing() {
        assertNull(FrameThreads.read(File(folder.root, "gone"), 100))
        task(100, "atlas.gallery", 5_000_000, 0)
        assertNull("nothing drawn yet", FrameThreads.read(folder.root, 100))
        assertNull(read(1, 0)?.since(read(1, 0), 0))
        assertNull(read(1, 0)?.since(null, 10))
    }
}
