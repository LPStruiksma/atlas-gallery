package nl.atlas.gallery

import android.app.Application
import java.io.File
import nl.atlas.gallery.usageupload.UsageUploadPrivacy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * #2349: after an out-of-memory crash the record names the place, what caused it and what else
 * was running, and Export diagnostics carries all of it. No photo, person or file name.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CrashRecordTest {
    private val before = Thread.getDefaultUncaughtExceptionHandler()

    @After fun putBack() = Thread.setDefaultUncaughtExceptionHandler(before)

    private val artMessage = "Failed to allocate a 65552 byte allocation with 5242880 free bytes and 5120KB " +
        "until OOM, target footprint 536870912, growth limit 536870912; giving up on allocation because " +
        "<1% of heap free after GC."

    private fun at(type: String, method: String, line: Int) = StackTraceElement(type, method, "Jane.jpg", line)

    private val worker = arrayOf(
        at("kotlinx.coroutines.scheduling.CoroutineScheduler", "runWorker", 80),
        at("java.lang.Thread", "run", 1012))

    private fun outOfMemory(): Throwable {
        val root = OutOfMemoryError(artMessage).apply {
            stackTrace = arrayOf(at("java.util.HashMap", "resize", 700),
                at("nl.atlas.gallery.featurepeople.cluster.FaceClusterer", "restore", 210),
                at("nl.atlas.gallery.PeopleDiscoveryHost", "peopleHome", 1500), *worker)
        }
        val middle = IllegalStateException("could not open /sdcard/DCIM/Jane.jpg", root).apply {
            stackTrace = arrayOf(at("nl.atlas.gallery.PeopleDiscoveryHost", "peopleHome", 1510), *worker)
        }
        return RuntimeException(middle).apply {
            stackTrace = arrayOf(at("nl.atlas.gallery.MainActivityKt", "loadPeople", 2536),
                at("com.example.Jane", "secret", 1), *worker)
        }
    }

    private val around = CrashContext(
        facts = listOf("Memory: " + memoryFields(300L shl 20, 24L shl 20, 272_024, 338_624, 5),
            "Screen: D8 visible for_s=12", "People step: update STARTED epoch_ms=1798159600000",
            "Recent: ATLAS_PEOPLE phase=GROUPING", "Recent: ATLAS_PEOPLE name=Jane", "Screen: Jane"),
        mainThread = arrayOf(at("android.os.MessageQueue", "nativePollOnce", -2),
            at("nl.atlas.gallery.MainActivity", "onCreate", 90)),
        workingThreads = listOf(arrayOf(at("nl.atlas.gallery.VisualIndexStore", "page", 12))))

    private val expected = """
        Exception: java.lang.RuntimeException
        Message: withheld, 69 characters
        Heap: heap_used_mb=511 heap_max_mb=512
        Memory: native_heap_mb=300 micro_thumbnails_mb=24 inventory_rows=272024 inventory_min_mb=41 people_faces=338624 people_undo_steps=5
        Screen: D8 visible for_s=12
        People step: update STARTED epoch_ms=1798159600000
        Recent: ATLAS_PEOPLE phase=GROUPING
          at nl.atlas.gallery.MainActivityKt.loadPeople:2536
          at kotlinx.coroutines.scheduling.CoroutineScheduler.runWorker:80
          at java.lang.Thread.run:1012
          ... 1 frames of other libraries
        Caused by: java.lang.IllegalStateException
        Message: withheld, 36 characters
          at nl.atlas.gallery.PeopleDiscoveryHost.peopleHome:1510
          ... 2 frames as above
        Caused by: java.lang.OutOfMemoryError
        Message: $artMessage
          at java.util.HashMap.resize:700
          at nl.atlas.gallery.featurepeople.cluster.FaceClusterer.restore:210
          at nl.atlas.gallery.PeopleDiscoveryHost.peopleHome:1500
          ... 2 frames as above
        Main thread:
          at android.os.MessageQueue.nativePollOnce:-2
          at nl.atlas.gallery.MainActivity.onCreate:90
        Working thread:
          at nl.atlas.gallery.VisualIndexStore.page:12
    """.trimIndent().lines()

    private fun record() = formatCrashReport(1_798_159_606_000L, "0.42.3", "background", outOfMemory(),
        "heap_used_mb=511 heap_max_mb=512", context = around)

    @Test fun anOutOfMemoryCrashKeepsItsWholeStory() {
        assertEquals(listOf("ATLAS last crash", "Time: 2026-12-25T00:46:46Z", "Version: 0.42.3",
            "Thread: background") + expected, record().trimEnd('\n').lines())
        assertFalse(record().contains("Jane"))
    }

    @Test fun theExportAndTheDailyUploadCarryEveryLineOfIt() {
        val export = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(lastCrash = record() +
            "\n\nRecent app exits (newest first)\n  2026-12-25T00:46:46Z crash pss_mb=1 rss_mb=1378\n"))
        val prefix = "Crash record | "
        val kept = export.lines().filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }
        assertEquals(record().trimEnd('\n').lines(), kept)
        assertEquals("the upload withholds nothing of it", export, UsageUploadPrivacy.text(export))
    }

    /** The phone already holds the crash of 0.42.3 in the earlier form: the next export shows its stack. */
    @Test fun aRecordWrittenByAnEarlierVersionIsExportedToo() {
        val export = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(lastCrash =
            "ATLAS last crash\nTime: 2026-12-25T00:46:46Z\nVersion: 0.42.3\nThread: background\n" +
                "Exception: java.lang.OutOfMemoryError\nHeap: heap_used_mb=511 heap_max_mb=512\n" +
                "  at java.util.Arrays.copyOf:3766\n  at nl.atlas.gallery.PeopleDiscoveryHost.peopleHome:1500\n"))
        assertTrue(export, "Crash record |   at nl.atlas.gallery.PeopleDiscoveryHost.peopleHome:1500\n" in export)
        assertFalse(export, "left out" in export)
    }

    @Test fun aDamagedRecordCannotCarryOtherTextOut() {
        val export = formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(lastCrash = record() +
            "Message: Jane at the beach\n  at com.example.Jane.name:1\nCaused by: com.example.Jane\n"))
        assertFalse(export, "Jane" in export)
        assertTrue(export, "Crash record | 3 lines left out: not in the form Atlas writes\n" in export)
    }

    /** The real path: a crash on another thread, written by the installed handler. */
    @Test fun theInstalledHandlerRecordsWhatWasGoingOn() {
        val app = RuntimeEnvironment.getApplication()
        PeopleOptInMemory.preferences(app).saveStep(PeopleStepRecord("update", PeopleStepRecord.STARTED, 5))
        AtlasDiagnosticsRing.people("GROUPING", 0, 0)
        UsageRecorder.dwell.enter(UsageScreen.D8, 0)
        Thread.setDefaultUncaughtExceptionHandler { _, _ -> }
        LastCrashRecorder.install(app)
        val crashing = Thread { throw outOfMemory() }
        try {
            crashing.start()
            crashing.join()
        } finally {
            UsageRecorder.dwell.enter(null, 0)
        }
        val stored = File(app.filesDir, "crash/last.txt").readText()
        for (part in listOf("Thread: background\n", "Caused by: java.lang.OutOfMemoryError\nMessage: $artMessage\n",
            "Memory: native_heap_mb=", "Screen: D8 visible for_s=", "People step: update STARTED epoch_ms=5\n",
            "Recent: ATLAS_PEOPLE phase=GROUPING\n", "Main thread:\n")) {
            assertTrue("$part missing in\n$stored", part in stored)
        }
        assertEquals(emptyList<String>(), stored.trimEnd('\n').lines().filterNot(CrashRecordLines::allowed))
    }
}
