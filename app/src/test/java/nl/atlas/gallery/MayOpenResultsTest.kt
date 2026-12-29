package nl.atlas.gallery

import nl.atlas.gallery.featurepersistence.HiddenMedia
import nl.atlas.gallery.featureface.search.FaceMatchTier
import nl.atlas.gallery.featuresearch.face.FaceSearchHit
import nl.atlas.gallery.featuresearch.face.FaceSearchState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #177: what a tap in found photos asks before the viewer opens, for search by face and Find similar. */
class MayOpenResultsTest {
    private fun photo(id: Int) = MediaRecord(id = id.toLong(), uri = "content://media/external/images/media/$id",
        name = "$id.jpg", relativePath = "", sizeBytes = 1L, takenAtMillis = id.toLong(), isVideo = false)

    private fun found(photos: List<MediaRecord>) = FaceSearchState.Results("epoch-1",
        photos.map { FaceSearchHit(it, FaceMatchTier.SAME_PERSON, 0.9f, emptyList()) }, null, null, truncated = false)

    @Test fun theListMustHoldThePhotoOnlyResultsAndNothingHidden() {
        val photos = (1..4).map(::photo)
        val results = found(photos)
        val sorted = photos.reversed()
        assertTrue(mayOpenResults(sorted, photos[2], emptySet(), results::holds))
        assertTrue("some of them", mayOpenResults(sorted.drop(1), photos[0], emptySet(), results::holds))
        assertFalse("another photo", mayOpenResults(sorted, photo(9), emptySet(), results::holds))
        assertFalse("a list from elsewhere", mayOpenResults(sorted + photo(9), photos[0], emptySet(), results::holds))
        assertFalse("one was hidden", mayOpenResults(sorted, photos[2], setOf(HiddenMedia.keyOf(photos[0])), results::holds))
        assertFalse("nothing", mayOpenResults(emptyList(), photos[0], emptySet(), results::holds))
    }

    /** Every photo against every photo read 25 million of them for 5,000 results, and the tap froze. */
    @Test fun aTapReadsEachResultAFewTimesHoweverManyThereAre() {
        val photos = (1..5_000).map(::photo)
        val results = found(photos)
        var reads = 0L
        val counted = object : AbstractList<MediaRecord>() {
            override val size get() = photos.size
            override fun get(index: Int): MediaRecord { reads++; return photos[photos.size - 1 - index] }
        }
        assertTrue(mayOpenResults(counted, photos.first(), setOf("external_primary/999999"), results::holds))
        assertTrue("$reads reads for ${photos.size} photos", reads <= 10L * photos.size)
    }
}
