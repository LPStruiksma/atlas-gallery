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
    fun reportsUniqueSizeMatchesLookalikesAndAbsentNames() {
        val original = photo(1, name = "IMG_1.jpg")
        val copy = photo(50, name = "img_1.JPG", folder = "Pictures/ChatGPT/", size = original.sizeBytes)
        val sameNameOtherPhoto = photo(60, name = "IMG_2.jpg", folder = "Pictures/A/", size = 10)
        val sameNameOtherPhoto2 = photo(61, name = "IMG_2.jpg", folder = "Pictures/B/", size = 20)
        val report = ReferenceListMatcher.match(
            ReferenceListMatcher.parse("IMG_1.jpg\nIMG_2.jpg\nIMG_2.jpg,20\nIMG_9.jpg"),
            listOf(copy, original, sameNameOtherPhoto, sameNameOtherPhoto2))
        assertEquals(listOf(61L), report.found.map { it.record.id })
        assertEquals(
            listOf(listOf(1L, 50L), listOf(60L, 61L)),
            report.several.map { s -> s.candidates.map { it.id } })
        assertEquals(listOf("IMG_9.jpg"), report.notFound.map { it.listed.fileName })
    }

    @Test
    fun sameNameAndSizeUnrelatedBytesAcrossFoldersReportsSeveralInsteadOfFound() {
        val folderA = photo(10, name = "vacation.jpg", folder = "DCIM/Camera/", size = 4096L, taken = 1_700_000_001_000L)
        val folderB = photo(20, name = "VACATION.JPG", folder = "Pictures/Downloads/", size = 4096L, taken = 1_700_000_002_000L)
        val listed = ReferenceListMatcher.parse("vacation.jpg\t4096")

        val reportForward = ReferenceListMatcher.match(listed, listOf(folderA, folderB))
        val reportReversed = ReferenceListMatcher.match(listed, listOf(folderB, folderA))

        assertEquals(0, reportForward.found.size)
        assertEquals(1, reportForward.several.size)
        assertEquals(listOf(10L, 20L), reportForward.several[0].candidates.map { it.id })
        assertEquals(reportForward.several[0].candidates, reportReversed.several[0].candidates)
    }

    @Test
    fun identicalByteCopiesAcrossFoldersStillReportSeveralInNameOnlyImport() {
        val sharedBytes = CollectionsFixtures.fingerprint(seed = 7L, size = 8192L)
        val original = photo(101, name = "IMG_500.jpg", folder = "DCIM/Camera/", size = sharedBytes.sizeBytes, taken = 1_700_000_500_000L)
        val byteIdenticalCopy = photo(202, name = "img_500.jpg", folder = "Pictures/Backup/", size = sharedBytes.sizeBytes, taken = 1_700_000_500_000L)

        val report = ReferenceListMatcher.match(
            ReferenceListMatcher.parse("IMG_500.jpg,8192"),
            listOf(byteIdenticalCopy, original))

        assertEquals(0, report.found.size)
        assertEquals(1, report.several.size)
        assertEquals(listOf(101L, 202L), report.several[0].candidates.map { it.id })
        assertEquals(listOf("DCIM/Camera/", "Pictures/Backup/"), report.several[0].candidates.map { it.relativePath })
    }

    @Test
    fun deterministicCandidateOrderAcrossVolumesAndCompleteIdentifiers() {
        val sdLater = photo(5, name = "clip.mp4", folder = "Movies/A/", size = 9000L, volume = "volume_sd", video = true)
        val primaryHigh = photo(99, name = "CLIP.MP4", folder = "DCIM/Camera/", size = 9000L, volume = "external_primary", video = true)
        val primaryLow = photo(12, name = "Clip.mp4", folder = "Download/", size = 9000L, volume = "external_primary", video = true)

        val report = ReferenceListMatcher.match(
            ReferenceListMatcher.parse("clip.mp4\t9000"),
            listOf(sdLater, primaryHigh, primaryLow))

        assertEquals(0, report.found.size)
        assertEquals(1, report.several.size)
        val candidates = report.several[0].candidates
        assertEquals(listOf("external_primary" to 12L, "external_primary" to 99L, "volume_sd" to 5L),
            candidates.map { it.volumeName to it.id })
        assertEquals(listOf("Download/", "DCIM/Camera/", "Movies/A/"), candidates.map { it.relativePath })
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
