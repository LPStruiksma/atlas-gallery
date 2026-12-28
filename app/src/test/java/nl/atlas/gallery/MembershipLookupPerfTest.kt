package nl.atlas.gallery

import nl.atlas.gallery.perf.threadAllocatedBytes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PERF-MAIN-1 (#1225): finding one photo by its address in the library no longer builds an address
 * per photo. Every answer must be the one of the old expression, written out here. Invented rows only.
 */
class MembershipLookupPerfTest {
    private val images = "content://media/external_primary/images/media/"
    private val videos = "content://media/external_primary/video/media/"

    private fun row(id: Long, uri: String = images + id, video: Boolean = false, volume: String = "external_primary") =
        MediaRecord(id = id, uri = uri, name = "synthetic-$id", relativePath = "DCIM/Synthetic/", sizeBytes = 1_000L,
            takenAtMillis = id * 1_000L, isVideo = video, volumeName = volume)

    @Test fun everyAnswerIsTheOneOfTheOldExpression() {
        val rows = listOf(
            row(1), row(12), row(112), row(0), row(Long.MAX_VALUE),
            row(12, videos + 12, video = true), // the same number in the other table
            row(12, "content://media/sd_card/images/media/12", volume = "sd_card"),
            row(12), row(12, video = true), // the same address twice, once as a video
            // Addresses a record keeps whole, because they do not end in its own number.
            row(7, images + "007"), row(7, images + "8"), row(-3, images + "-3"), row(5, "content://other/item"),
            row(6, "6"), row(9, images), row(4, images + "4?x=4"), row(3, "")
        )
        val asked = rows.map { it.uri } + listOf(images + "2", images + "012", images + "+12", images + "12/", images + "1 ",
            videos + "1", "12", "/12", "x$images" + "12", images.dropLast(1) + "12", images + "9223372036854775808",
            images + "99999999999999999999", "content://media/usb/images/media/12", "nothing", images + "১২")
        for (list in listOf(rows, rows.reversed(), emptyList())) for (uri in asked) {
            assertSame(uri, list.firstOrNull { it.uri == uri }, list.firstWithUri(uri))
            assertSame(uri, list.firstOrNull { it.uri == uri && !it.isVideo }, list.firstWithUri(uri) { !it.isVideo })
            assertEquals(uri, list.any { it.uri == uri }, list.holdsUri(uri))
            assertEquals(uri, list.any { it.uri == uri && it.volumeName == "sd_card" },
                list.holdsUri(uri) { it.volumeName == "sd_card" })
            assertEquals(uri, list.indexOfFirst { it.uri == uri }, list.indexOfUri(uri))
        }
    }

    @Test fun aLibraryOf250kIsReadWithoutAStringPerPhoto() {
        val library = (1L..250_000L).map { row(it) }
        fun measure(find: () -> Boolean, expected: Boolean): Pair<Long, Long> {
            val a0 = threadAllocatedBytes()
            val t = System.nanoTime()
            val found = find()
            val ns = System.nanoTime() - t
            val a1 = threadAllocatedBytes()
            assertEquals(expected, found)
            return ns to (if (a0 != null && a1 != null) a1 - a0 else -1L)
        }
        val lines = ArrayList<String>()
        for ((name, uri, there) in listOf(Triple("last photo", images + 250_000, true), Triple("absent", videos + 5, false))) {
            val old = { library.any { it.uri == uri } }
            val new = { library.holdsUri(uri) }
            repeat(5) { measure(old, there); measure(new, there) }
            val before = (1..RUNS).map { measure(old, there) }
            val after = (1..RUNS).map { measure(new, there) }
            fun ms(runs: List<Pair<Long, Long>>) = runs.map { it.first }.sorted()[RUNS / 2] / 1e6
            fun bytes(runs: List<Pair<Long, Long>>) = runs.map { it.second }.sorted()[RUNS / 2]
            lines += "%s: before p50=%.2f ms alloc=%d B; after p50=%.2f ms alloc=%d B".format(
                name, ms(before), bytes(before), ms(after), bytes(after))
            // One small object for the address asked for, whatever the size of the library.
            assertTrue("$name allocated ${bytes(after)} B", bytes(after) < 10_000)
        }
        println("PERF-MAIN-1 one address in 250k photos (JVM, n=$RUNS): " + lines.joinToString("; "))
    }

    private companion object { const val RUNS = 9 }
}
