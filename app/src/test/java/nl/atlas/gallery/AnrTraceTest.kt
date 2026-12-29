package nl.atlas.gallery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** DIAG-ANR-1 (#2324): a freeze on the phone tells which code was running, and nothing private. */
class AnrTraceTest {
    private fun report(vararg exits: AtlasProcessExitDiagnostic) =
        formatAtlasDiagnostics(AtlasDiagnosticsSnapshot(exits = exits.toList()))

    private val worker = (1..12).joinToString("\n") { "  at okio.Buffer.read$it(Buffer.kt:$it)" }
    private val trace = """
        |----- pid 4242 at 2026-12-23 09:15:02.123456789+0100 -----
        |Cmd line: nl.atlas.gallery
        |
        |DALVIK THREADS (4):
        |"main" prio=5 tid=1 Blocked
        |  | group="main" sCount=1 ucsCount=0 flags=1 obj=0x7239c2f8 self=0xb400007a1c
        |  | held mutexes=
        |  at nl.atlas.gallery.MainActivity.openAlbum(MainActivity.kt:912)
        |  - waiting to lock <0x0a1b2c3d> (a java.lang.Object) held by thread 14
        |  at android.os.Handler.dispatchMessage(Handler.java:106)
        |
        |"DefaultDispatcher-worker-3" daemon prio=5 tid=14 Native
        |  | group="main" sCount=1
        |  native: #00 pc 00000000000a1b2c  /apex/com.android.runtime/lib64/bionic/libc.so (read+4)
        |  native: #01 pc 00000000000f0f0f  /data/app/~~aB1==/nl.atlas.gallery-xY2==/lib/arm64/libonnxruntime.so (???)
        |$worker
        |  - locked <0x0f0f0f0f> (a okio.Buffer)
        |  at nl.atlas.gallery.featureface.FaceIndexStore.people(FaceIndexStore.kt:88)
        |  - locked <0x0a1b2c3d> (a java.lang.Object)
        |
        |"Rome trip.jpg" prio=5 tid=15 Waiting
        |  at java.lang.Object.wait(Native method)
        |  - waiting on </storage/emulated/0/DCIM/Rome trip/a b.jpg> (a java.io.File)
        |
        |----- end 4242 -----
        |"outside" text after an empty line that starts no frame
    """.trimMargin()

    private val anr = AtlasProcessExitDiagnostic(ANR_EXIT, 1, 416_768, 1_766_477_702_000, "0.40.1", 100,
        "Input dispatching timed out: content://media/external/images/42 is not responding", trace)

    @Test fun theMainThreadIsWholeAndTheThreadItWaitsForIsNamed() {
        val text = report(anr)
        val expected = trace.lines().dropWhile { !it.startsWith("\"main\"") }.takeWhile { it.isNotBlank() }
        assertTrue(text, text.contains(expected.joinToString("\n") { "    $it" }))
        assertTrue(text, text.contains(
            "Process exit: reason=6 (not_responding) time=2025-12-23T08:15:02Z version=0.40.1 importance=100 pss_kb=1 rss_kb=416768"))
    }

    @Test fun otherThreadsKeepTheirFirstFramesAndEveryAtlasFrameAndCountTheRest() {
        val lines = anrTraceLines(trace)
        val from = lines.indexOfFirst { it.startsWith("\"DefaultDispatcher-worker-3\"") }
        assertEquals(listOf(
            "  at okio.Buffer.read8(Buffer.kt:8)",
            "  ... 4 more frames",
            "  at nl.atlas.gallery.featureface.FaceIndexStore.people(FaceIndexStore.kt:88)",
            "  - locked <0x0a1b2c3d> (a java.lang.Object)"
        ), lines.subList(from + 10, from + 14))
        assertTrue(lines.any { it.endsWith("nl.atlas.gallery-xY2==/lib/arm64/libonnxruntime.so (???)") })
        assertTrue(lines.any { it.contains("/apex/com.android.runtime/lib64/bionic/libc.so (read+4)") })
    }

    @Test fun addressesPathsAndMediaNamesAreReplacedByTheirKind() {
        val text = report(anr)
        for (private in listOf("content://", "/storage/", "Rome", "a b.jpg", "images/42")) assertFalse(private, private in text)
        assertTrue(text, text.contains("  Description: Input dispatching timed out: <address> is not responding"))
        assertTrue(text, text.contains("\"<media file name>\" prio=5 tid=15 Waiting"))
        assertEquals("open <app file>", withoutPrivateText("open /data/user/0/nl.atlas.gallery/files/x y.db"))
    }

    /** #2331: a folder may be called anything, and what stands behind the path is not private. */
    @Test fun aPathIsReplacedWholeWhateverItsFoldersAreCalled() {
        for (folder in listOf("Tom's trip", "Rome (2024) family", "[private] family", "a \"b\" family", "a > b: c, family")) {
            val path = "/storage/emulated/0/DCIM/$folder/secret name.jpg"
            assertEquals("  - waiting on <<storage path>> (a java.io.File)",
                withoutPrivateText("  - waiting on <$path> (a java.io.File)"))
            assertEquals("  - waiting to lock <<storage path>> (a java.io.File) held by thread 14",
                withoutPrivateText("  - waiting to lock <$path> (a java.io.File) held by thread 14"))
            assertEquals("\"<storage path>\" daemon prio=5 tid=15 Waiting",
                withoutPrivateText("\"$path\" daemon prio=5 tid=15 Waiting"))
            assertEquals("<storage path>: open failed: ENOENT (No such file or directory)",
                withoutPrivateText("$path: open failed: ENOENT (No such file or directory)"))
            for (line in listOf("open '$path' now", "file://$path", "content://files/root$path"))
                assertFalse(line, Regex("trip|family|secret|2024").containsMatchIn(withoutPrivateText(line)))
            assertEquals("open <app file>", withoutPrivateText("open /data/user/0/nl.atlas.gallery/files/$folder/x.db"))
        }
    }

    @Test fun aClassInAPackageCalledLikeAMediaTypeKeepsItsName() {
        for (code in listOf(
            "androidx.media3.extractor.mp4.Mp4Extractor.read",
            "  at androidx.media3.extractor.mp4.Mp4Extractor.read(Mp4Extractor.java:301)",
            "  at com.bumptech.glide.load.resource.gif.GifDrawable\$State.<init>(GifDrawable.java:12)",
            "  - locked <0x0a1b2c3d> (a androidx.media3.extractor.mp4.Mp4Extractor)",
            "  native: #03 pc 00000000000f0f0f  /data/app/x/base.odex (androidx.media3.extractor.mp4.Mp4Extractor.read+120)"
        )) assertEquals(code, withoutPrivateText(code))
        assertEquals("<media file name>", withoutPrivateText("rome.trip.mp4"))
        assertEquals("<media file name>.Backup", withoutPrivateText("rome.trip.jpg.Backup"))
        assertEquals("<media file name>", withoutPrivateText("com.rome.gif.Trip.jpg"))
        assertEquals("(a androidx.media3.extractor.mp4.Mp4Extractor)<media file name>",
            withoutPrivateText("(a androidx.media3.extractor.mp4.Mp4Extractor) rome trip.mp4"))
    }

    @Test fun anExitWithoutADumpSaysWhy() {
        val text = report(anr.copy(trace = null, traceMissing = "Android kept no dump for this exit", version = null))
        assertTrue(text, text.contains("version=not_recorded"))
        assertTrue(text, text.contains("  Threads: Android kept no dump for this exit"))
    }

    @Test fun aDumpWithoutAMainThreadIsShownFromItsStart() {
        val lines = anrTraceLines("libdebuggerd: failed to dump process 4242\n/sdcard/x.jpg")
        assertEquals("libdebuggerd: failed to dump process 4242", lines[1])
        assertEquals("<storage path>", lines[2])
    }

    @Test fun everyExitIsNamedAndOnlyAnAnrHasThreads() {
        val update = AtlasProcessExitDiagnostic(16, 0, 0, description = "a b", trace = trace)
        val text = report(*Array(7) { update }, anr)
        assertEquals(7, Regex("reason=16 \\(package_updated\\)").findAll(text).count())
        assertEquals(1, Regex("  Threads: ").findAll(text).count())
        assertFalse(text, "a b" in text)
    }
}
