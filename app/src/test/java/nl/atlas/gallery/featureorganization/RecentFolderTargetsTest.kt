package nl.atlas.gallery.featureorganization

import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurealbums.AlbumSummary
import org.junit.Assert.assertEquals
import org.junit.Test

/** TIDY-1C (#944): which folders the deck offers for quick filing. */
class RecentFolderTargetsTest {
    private fun album(path: String, latest: Long, volume: String = "external_primary") = AlbumSummary(
        path, path.trimEnd('/').substringAfterLast('/'), 3, 3, 0, null, false, latest, volume)
    private fun key(path: String, volume: String = "external_primary") = AlbumBucketKey(volume, path)

    private val albums = listOf(
        album("DCIM/Camera/", 900), album("Pictures/Family/", 500), album("Pictures/Travel/", 400),
        album("Pictures/Receipts/", 300), album("Pictures/Old/", 100), album("Download/", 800))

    @Test fun recentlyUsedFoldersComeFirstNewestUseFirst() {
        val recent = listOf(key("Pictures/Receipts/"), key("Pictures/Old/"))
        val shown = recentFilingFolders(recent, albums, exclude = key("DCIM/Camera/"))
        assertEquals(listOf("Receipts", "Old", "Download", "Family"), shown.map { it.title })
    }

    @Test fun ownFolderIsNeverOfferedAndAtMostFourAreShown() {
        val shown = recentFilingFolders(emptyList(), albums, exclude = key("Download/"))
        assertEquals(listOf("Camera", "Family", "Travel", "Receipts"), shown.map { it.title })
        // The excluded folder stays out even when it was the last one used ("external" = primary).
        val usedOwn = recentFilingFolders(listOf(key("Download/", "external")), albums, exclude = key("Download/"))
        assertEquals(4, usedOwn.size)
        assertEquals(false, usedOwn.any { it.relativePath == "Download/" })
    }

    @Test fun vanishedRecentFoldersAreSkippedAndFewFoldersStayFew() {
        val shown = recentFilingFolders(listOf(key("Pictures/Gone/"), key("Pictures/Travel/")),
            albums.take(2) + album("Pictures/Travel/", 1), exclude = null)
        assertEquals(listOf("Travel", "Camera", "Family"), shown.map { it.title })
        assertEquals(emptyList<AlbumSummary>(), recentFilingFolders(emptyList(), emptyList(), null))
    }

    @Test fun rememberingMovesAFolderToTheFrontWithoutDuplicatesAndCapsTheList() {
        var keys = emptyList<AlbumBucketKey>()
        (1..10).forEach { keys = rememberedRecentFolders(keys, key("Pictures/F$it/")) }
        assertEquals(RECENT_FILING_MEMORY, keys.size)
        assertEquals("Pictures/F10/", keys.first().relativePath)
        keys = rememberedRecentFolders(keys, key("pictures/f5/"))
        assertEquals("pictures/f5/", keys.first().relativePath)
        assertEquals(1, keys.count { it.relativePath.equals("Pictures/F5/", ignoreCase = true) })
    }

    @Test fun storeRoundTripsAndIgnoresDamagedRows() {
        val keys = listOf(key("Pictures/A b/"), key("DCIM/x|y/", "1234-5678"))
        assertEquals(keys, decodeRecentFolders(encodeRecentFolders(keys)))
        assertEquals(emptyList<AlbumBucketKey>(), decodeRecentFolders(null))
        assertEquals(listOf(key("Pictures/A/")), decodeRecentFolders("junk\u001Eexternal_primary\u001FPictures/A/"))
        val store = InMemoryRecentFolderStore()
        store.record(key("Pictures/A/"))
        store.record(key("Pictures/B/"))
        assertEquals(listOf("Pictures/B/", "Pictures/A/"), store.load().map { it.relativePath })
    }
}
