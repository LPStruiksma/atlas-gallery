package nl.atlas.gallery.featurepersistence

import android.database.CharArrayBuffer
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** #2389 */
@RunWith(RobolectricTestRunner::class)
class FaceRowNumbersTest {
    private fun buffer(text: String) = CharArrayBuffer(0).apply { data = text.toCharArray(); sizeCopied = text.length }

    @Test fun everyUidKeepsTheNumberItGotFirst() {
        val random = Random(4)
        // Alike in the first or the last half, as numbered uids of tests are, or not at all.
        val uids = List(3_000) { "%032x".format(it) } + List(3_000) { "%016x".format(it) + "0".repeat(16) } +
            List(3_000) { "%016x%016x".format(random.nextLong(), random.nextLong()) }
        val expected = LinkedHashMap<String, Int>()
        val numbers = FaceRowNumbers(1)
        repeat(20_000) {
            val uid = uids.random(random)
            assertEquals(expected[uid] ?: FaceRowNumbers.NONE, numbers[buffer(uid)])
            assertEquals(expected.getOrPut(uid) { expected.size }, numbers.add(buffer(uid)))
        }
        assertEquals(expected.size, numbers.size)
        for (uid in uids) assertEquals(expected[uid] ?: FaceRowNumbers.NONE, numbers[buffer(uid)])
    }

    @Test fun whatIsNoUidIsRefused() {
        for (text in listOf("", "0".repeat(31), "0".repeat(33), "0".repeat(31) + "G", "0".repeat(31) + "A"))
            assertThrows(text, IllegalArgumentException::class.java) { FaceRowNumbers(4).add(buffer(text)) }
    }
}
