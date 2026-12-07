package nl.atlas.gallery.featurecollections

import nl.atlas.gallery.featurecollections.CollectionsFixtures.photo
import org.junit.Assert.assertEquals
import org.junit.Test

/** ORG-0 (#1565): collect what a list names, report what is unsure or absent, copy nothing. */
class ReferenceListMatcherTest {
    @Test
    fun parsesNamesPathsSizesAndComments() {
        val listed = ReferenceListMatcher.parse(
            "# uploaded\nIMG_1.jpg\n\n  Pictures/Trip/IMG_2.jpg\t2048\n\"C:\\\\x\\\\IMG_3.jpg\",77\nname, with comma.jpg\n")
        assertEquals(listOf("IMG_1.jpg", "IMG_2.jpg", "IMG_3.jpg", "name, with comma.jpg"), listed.map { it.fileName })
        assertEquals(listOf(null, 2048L, 77L, null), listed.map { it.sizeBytes })
        assertEquals(listOf(2, 4, 5, 6), listed.map { it.line })
    }

    @Test
    fun findsOriginalsReportsLookalikesAndAbsentNames() {
        val original = photo(1, name = "IMG_1.jpg")
        val copy = photo(50, name = "img_1.JPG", folder = "Pictures/ChatGPT/", size = original.sizeBytes)
        val sameNameOtherPhoto = photo(60, name = "IMG_2.jpg", folder = "Pictures/A/", size = 10)
        val sameNameOtherPhoto2 = photo(61, name = "IMG_2.jpg", folder = "Pictures/B/", size = 20)
        val report = ReferenceListMatcher.match(
            ReferenceListMatcher.parse("IMG_1.jpg\nIMG_2.jpg\nIMG_2.jpg,20\nIMG_9.jpg"),
            listOf(copy, original, sameNameOtherPhoto, sameNameOtherPhoto2))
        assertEquals(listOf(1L, 61L), report.found.map { it.record.id })
        assertEquals(listOf(listOf(60L, 61L)), report.several.map { s -> s.candidates.map { it.id } })
        assertEquals(listOf("IMG_9.jpg"), report.notFound.map { it.listed.fileName })
    }

    @Test
    fun matchesTwentyThousandNamesAgainst250kRowsInOnePass() {
        val catalogue = (1L..250_000L).map { photo(it) }
        val listed = (1L..250_000L step 12).take(20_000).map { ListedReference(it.toInt(), "IMG_$it.jpg") }
        val start = System.nanoTime()
        val report = ReferenceListMatcher.match(listed, catalogue)
        println("ORG-0 list match of ${listed.size} names over 250,000 rows: ${(System.nanoTime() - start) / 1_000_000} ms")
        assertEquals(listed.size, report.found.size)
    }
}
