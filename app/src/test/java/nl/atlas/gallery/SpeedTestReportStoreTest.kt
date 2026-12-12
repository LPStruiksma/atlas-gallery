package nl.atlas.gallery

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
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

    @Test fun failedReplacementDoesNotEraseLastCompletedReport() {
        val directory = Files.createTempDirectory("atlas-speed-report-failed-write").toFile()
        try {
            val store = SpeedTestReportStore.inDirectory(directory)
            store.write("Previous completed report", 1790000000000L)
            val pending = directory.resolve("last-speed-test.pending")
            check(pending.mkdir())
            try {
                assertThrows(java.io.FileNotFoundException::class.java) {
                    store.write("Uncommitted replacement", 1790000001000L)
                }
                assertEquals("Previous completed report", requireNotNull(store.read()).report)
                assertEquals(1790000000000L, requireNotNull(store.read()).completedAtMs)
            } finally {
                pending.delete()
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun occupiedPendingDirectoryAndItsContentsAreNotDeleted() {
        val directory = Files.createTempDirectory("atlas-speed-report-pending-directory").toFile()
        try {
            val store = SpeedTestReportStore.inDirectory(directory)
            store.write("Last successful run", 1790000000000L)
            val pending = directory.resolve("last-speed-test.pending")
            check(pending.mkdir())
            val sentinel = pending.resolve("retain.txt")
            sentinel.writeText("Unrelated diagnostic contents")
            assertThrows(java.io.FileNotFoundException::class.java) {
                store.write("New run that cannot be saved", 1790000001000L)
            }
            assertTrue(sentinel.isFile)
            assertEquals("Unrelated diagnostic contents", sentinel.readText())
            assertEquals("Last successful run", requireNotNull(store.read()).report)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun directoryInPlaceOfCompletedReportIsNotSilentlyTreatedAsMissing() {
        val directory = Files.createTempDirectory("atlas-speed-report-target-directory").toFile()
        try {
            val store = SpeedTestReportStore.inDirectory(directory)
            val target = directory.resolve("last-speed-test.txt")
            check(target.mkdir())
            val sentinel = target.resolve("retain.txt")
            sentinel.writeText("Do not delete this diagnostic")
            val error = assertThrows(java.io.IOException::class.java) { store.read() }
            assertTrue(error.message.orEmpty().contains("last-speed-test.txt"))
            assertTrue(sentinel.isFile)
            assertEquals("Do not delete this diagnostic", sentinel.readText())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun missingReportDirectoryIsCreatedForCompletedReport() {
        val root = Files.createTempDirectory("atlas-speed-report-missing-root").toFile()
        try {
            val missing = root.resolve("not-yet-created")
            val store = SpeedTestReportStore.inDirectory(missing)
            store.write("Completed benchmark", 1790000000000L)
            assertTrue(missing.isDirectory)
            assertEquals("Completed benchmark", requireNotNull(store.read()).report)
            assertEquals(1790000000000L, requireNotNull(store.read()).completedAtMs)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun orphanedPendingReportIsNeverShownAsCompleted() {
        val directory = Files.createTempDirectory("atlas-speed-report-orphan").toFile()
        try {
            val store = SpeedTestReportStore.inDirectory(directory)
            store.write("Last complete report", 1790000000000L)
            val pending = directory.resolve("last-speed-test.pending")
            pending.writeText("1790000001000\\nIncomplete replacement")
            val restored = requireNotNull(SpeedTestReportStore.inDirectory(directory).read())
            assertEquals("Last complete report", restored.report)
            assertEquals(1790000000000L, restored.completedAtMs)
            assertEquals("1790000001000\\nIncomplete replacement", pending.readText())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun invalidTimestampIsNotPresentedAsCompletedReport() {
        val directory = Files.createTempDirectory("atlas-speed-report-corrupt").toFile()
        try {
            directory.resolve("last-speed-test.txt").writeText("invalid timestamp\npartial report")
            val store = SpeedTestReportStore.inDirectory(directory)
            val error = assertThrows(java.io.IOException::class.java) { store.read() }
            assertEquals("Completed speed-test report has invalid timestamp", error.message)
        } finally {
            directory.deleteRecursively()
        }
    }
}
