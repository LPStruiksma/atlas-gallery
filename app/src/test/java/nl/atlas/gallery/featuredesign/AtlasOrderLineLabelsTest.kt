package nl.atlas.gallery.featuredesign

import nl.atlas.gallery.MediaSort
import nl.atlas.gallery.MediaSortKey
import nl.atlas.gallery.mediaOrderKeys
import nl.atlas.gallery.mediaSortDirection
import nl.atlas.gallery.mediaSortOptionLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** SORT-UI #1797: the order line's words for every key and direction. */
class AtlasOrderLineLabelsTest {
    @Test fun directionWordsFollowTheKey() {
        val expected = mapOf(
            AtlasOrderDirection.TIME to ("Newest first" to "Oldest first"),
            AtlasOrderDirection.SIZE to ("Largest first" to "Smallest first"),
            AtlasOrderDirection.NAME to ("Z to A" to "A to Z"),
            AtlasOrderDirection.COUNT to ("Most first" to "Fewest first"),
            AtlasOrderDirection.SHUFFLE to ("Shuffled" to "Shuffled")
        )
        for ((direction, words) in expected) {
            assertEquals(words.first, atlasOrderDirectionLabel(direction, descending = true))
            assertEquals(words.second, atlasOrderDirectionLabel(direction, descending = false))
        }
        assertNull(atlasOrderDirectionLabel(AtlasOrderDirection.FIXED, true))
        assertNull(atlasOrderDirectionLabel(AtlasOrderDirection.FIXED, false))
    }

    @Test fun picturesKeysReadAsOneLineInOnes1Vocabulary() {
        val keys = mediaOrderKeys()
        assertEquals(listOf("Date taken", "Date modified", "File name", "Size", "Random"),
            keys.map { it.label })
        assertEquals(MediaSort.standardOptions.map { "atlas-media-sort-" + it.name.lowercase() },
            keys.map { it.testTag })
        val line = { key: MediaSortKey, descending: Boolean ->
            atlasOrderDescription(keys.single { it.id == key.name.lowercase() }, descending)
        }
        assertEquals("Sort: Date taken, newest first", line(MediaSortKey.DATE_CREATED, true))
        assertEquals("Sort: Date modified, oldest first", line(MediaSortKey.DATE_MODIFIED, false))
        assertEquals("Sort: File name, A to Z", line(MediaSortKey.FILE_NAME, false))
        assertEquals("Sort: File name, Z to A", line(MediaSortKey.FILE_NAME, true))
        assertEquals("Sort: Size, largest first", line(MediaSortKey.SIZE, true))
        assertEquals("Sort: Size, smallest first", line(MediaSortKey.SIZE, false))
        assertEquals("Sort: Random, shuffled", line(MediaSortKey.RANDOM, true))
        for (key in MediaSort.standardOptions) assertEquals(mediaSortOptionLabel(key),
            keys.single { it.id == key.name.lowercase() }.label)
        assertEquals(AtlasOrderDirection.SHUFFLE, mediaSortDirection(MediaSortKey.RANDOM))
    }

    @Test fun directionPartSaysWhatATapDoes() {
        val date = AtlasOrderKey("d", "Date taken", AtlasOrderDirection.TIME, "t")
        assertEquals("Newest first. Change to oldest first", atlasOrderDirectionDescription(date, true))
        val random = AtlasOrderKey("r", "Random", AtlasOrderDirection.SHUFFLE, "t")
        assertEquals("Shuffled. Shuffle again", atlasOrderDirectionDescription(random, false))
        val fixed = AtlasOrderKey("n", "Name", AtlasOrderDirection.FIXED, "t")
        assertNull(atlasOrderDirectionDescription(fixed, false))
        assertEquals("Sort: Name", atlasOrderDescription(fixed, false))
        assertEquals("t-label", fixed.labelTag)
        assertEquals("Date taken, newest first", atlasOrderLineText(date, true))
        assertEquals("Name", atlasOrderLineText(fixed, true))
    }
}
