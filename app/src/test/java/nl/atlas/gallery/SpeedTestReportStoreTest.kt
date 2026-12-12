package nl.atlas.gallery

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeedTestReportStoreTest {
    @Test fun completedReportRoundTripsWithoutDroppingLines() {
        val directory = Files.createTempDirectory("atlas-speed-report").toFile()
        try {
            val store = SpeedTestReportStore.inDirectory(directory)
            assertNull(store.read())
            val report = "Library: 123 ms\nPeople unavailable: exact reason\nTrace: full diagnostics"
            store.write(report, 1790000000000L)
            val saved = requireNotNull(SpeedTestReportStore.inDirectory(directory).read())
            assertEquals(1790000000000L, saved.completedAtMs)
            assertEquals(report, saved.report)
        } finally {
            directory.deleteRecursively()
        }
    }
}
