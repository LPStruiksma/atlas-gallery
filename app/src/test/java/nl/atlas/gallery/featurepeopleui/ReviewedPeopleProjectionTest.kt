package nl.atlas.gallery.featurepeopleui

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.PersonEntry
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewedPeopleProjectionTest {
    private fun image(id: Long, filename: String, video: Boolean = false) =
        MediaRecord(id, "content://media/external/images/media/$id",
            filename, "DCIM/", 200, 123, video)

    @Test fun exactConfirmedPathsOnlyAndNoFilenameGuessing() {
        val a = image(1, "a.jpg")
        val b = image(2, "b.jpg")
        val p = PersonEntry(7, "Fictional Ana",
            setOf(a.absolutePath, "/storage/emulated/0/DCIM/missing.jpg"))
        val result = buildReviewedPeopleProjection(listOf(a, b), listOf(p), "grant1",
            isAuthorizedPrimaryImage = { true })
        assertEquals(1, result.profiles.single().accessiblePhotos)
        assertEquals(2, result.profiles.single().confirmedPhotoReferences)
        assertEquals(a.uri, result.profiles.single().coverUri)
    }

    @Test fun conflictingMediaUrisCannotCreateMisattributedPortrait() {
        val source = image(1, "same.jpg")
        val competing = source.copy(id = 9,
            uri = "content://media/external/images/media/9")
        val p = PersonEntry(1, "Fictional Person", setOf(source.absolutePath))
        val result = buildReviewedPeopleProjection(listOf(source, competing),
            listOf(p), "grant1", isAuthorizedPrimaryImage = { true })
        assertEquals(1, result.ambiguousPathCount)
        assertEquals(0, result.profiles.single().accessiblePhotos)
        assertNull(result.profiles.single().coverUri)
    }

    @Test fun conflictingReviewedPersonIdCannotPublishMislabelledPeopleCards() {
        val a = image(1, "a.jpg")
        val b = image(2, "b.jpg")
        val first = PersonEntry(7L, "Fictional Ana", setOf(a.absolutePath))
        val conflicting = PersonEntry(7L, "Fictional Bea", setOf(b.absolutePath))
        val roster = listOf(first, conflicting)
        val source = listOf(a, b)
        val result = buildReviewedPeopleProjection(
            source, roster, "grant1", isAuthorizedPrimaryImage = { true }
        )
        assertTrue(result.profiles.isEmpty())
        // No silent last-wins portrait ownership; publication is still
        // bound to the same exact roster and authorized source generation.
        assertTrue(currentReviewedPeopleProjectionOrNull(
            result, source, roster, "grant1")!!.isEmpty())
        assertNull(currentReviewedPeopleProjectionOrNull(
            result, source, roster, "grant2"))
        // Two separately confirmed IDs with identical names ARE valid.
        val homonyms = listOf(first, conflicting.copy(id = 8L, name = first.name))
        assertEquals(2, buildReviewedPeopleProjection(
            source, homonyms, "grant1", isAuthorizedPrimaryImage = { true }
        ).profiles.size)
    }

    @Test fun sameMediaUriDuplicateRowsDoNotCreateFalseAmbiguity() {
        val a = image(1, "a.jpg")
        val p = PersonEntry(1, "Fictional Person", setOf(a.absolutePath))
        val result = buildReviewedPeopleProjection(listOf(a, a),
            listOf(p), "grant1", isAuthorizedPrimaryImage = { true })
        assertEquals(0, result.ambiguousPathCount)
        assertEquals(1, result.profiles.single().accessiblePhotos)
    }

    @Test fun unauthorizedOtherVolumeOrVideoIsNotAReviewedImage() {
        val a = image(1, "a.jpg")
        val foreign = image(2, "b.jpg")
        val clip = image(3, "c.mp4", video = true)
        val p = PersonEntry(1, "Fictional Person",
            setOf(a.absolutePath, foreign.absolutePath, clip.absolutePath))
        val result = buildReviewedPeopleProjection(
            listOf(a, foreign, clip), listOf(p), "grant1",
            isAuthorizedPrimaryImage = { it.id == 1L || it.id == 3L }
        )
        assertEquals(1, result.profiles.single().accessiblePhotos)
        assertEquals(a.uri, result.profiles.single().coverUri)
    }

    @Test fun onlyExactCurrentGrantAndObjectIdentityMayPublish() {
        val a = image(1, "a.jpg")
        val p = PersonEntry(1, "Fictional Person", setOf(a.absolutePath))
        val source = listOf(a)
        val persons = listOf(p)
        val result = buildReviewedPeopleProjection(source, persons, "grant1",
            isAuthorizedPrimaryImage = { true })
        assertEquals(1, currentReviewedPeopleProjectionOrNull(
            result, source, persons, "grant1")?.size)
        assertNull(currentReviewedPeopleProjectionOrNull(
            result, source.toList(), persons, "grant1"))
        assertNull(currentReviewedPeopleProjectionOrNull(
            result, source, persons.toList(), "grant1"))
        assertNull(currentReviewedPeopleProjectionOrNull(
            result, source, persons, "grant2"))
        assertNull(currentReviewedPeopleProjectionOrNull(
            result, source, persons, null))
    }

    @Test fun largeSyntheticInventoryRemainsCancellableAndBounded() {
        val person = PersonEntry(1, "Fictional Person",
            setOf("/storage/emulated/0/DCIM/last.jpg"))
        val catalog = (1..150000).map { image(it.toLong(), "fixture_$it.jpg") } +
            image(150001, "last.jpg")
        var checks = 0
        val snapshot = buildReviewedPeopleProjection(
            catalog, listOf(person), "grant1",
            isAuthorizedPrimaryImage = { true },
            cancellationCheckpoint = { checks++ }
        )
        assertEquals(1, snapshot.profiles.single().accessiblePhotos)
        assertTrue(checks >= 292)
    }

    @Test fun collectionStripUsesFourNewestDistinctAuthorizedFullPhotos() {
        val records = (1L..7L).map { id ->
            image(id, "fixture_$id.jpg").copy(takenAtMillis = id * 1000)
        }
        val denied = image(8, "denied.jpg").copy(takenAtMillis = 9000)
        val video = image(9, "video.mp4", video = true).copy(takenAtMillis = 10000)
        val ambiguous = records.last().copy(id = 10,
            uri = "content://media/external/images/media/10")
        val duplicate = records[5].copy(name = "alias.jpg")
        val source = records.reversed() + listOf(denied, video, ambiguous, duplicate)
        val person = PersonEntry(1, "Synthetic person",
            source.map { it.absolutePath }.toSet())
        val roster = listOf(person)
        val projection = buildReviewedPeopleProjection(source, roster, "grant1",
            isAuthorizedPrimaryImage = { it.id != 8L })
        assertEquals(listOf(6L, 5L, 4L, 3L),
            projection.recentPhotosByPersonId.getValue(1L).map { it.id })
        assertEquals(4, projection.recentPhotosByPersonId.getValue(1L)
            .map { it.uri }.distinct().size)
        assertEquals(projection.recentPhotosByPersonId,
            currentReviewedPeopleCollectionStripsOrNull(projection, source, roster, "grant1"))
        assertNull(currentReviewedPeopleCollectionStripsOrNull(projection, source, roster, "grant2"))
        assertNull(currentReviewedPeopleCollectionStripsOrNull(projection, source.toList(), roster, "grant1"))
        val reduced = listOf(records.first())
        val refreshed = buildReviewedPeopleProjection(reduced, roster, "grant2",
            isAuthorizedPrimaryImage = { true })
        assertEquals(reduced, refreshed.recentPhotosByPersonId.getValue(1L))
        val revoked = buildReviewedPeopleProjection(emptyList(), roster, "grant3",
            isAuthorizedPrimaryImage = { false })
        assertTrue(revoked.recentPhotosByPersonId.getValue(1L).isEmpty())
    }

    @Test fun collectionStripsStayBoundedForFiveHundredNamedPeople() {
        val records = (1L..20L).map { id ->
            image(id, "fixture_$id.jpg").copy(takenAtMillis = id * 1000)
        }
        val roster = (1L..500L).map { id ->
            PersonEntry(id, "Synthetic person $id", records.map { it.absolutePath }.toSet())
        }
        val result = buildReviewedPeopleProjection(records, roster, "grant",
            isAuthorizedPrimaryImage = { true })
        assertEquals(500, result.recentPhotosByPersonId.size)
        assertTrue(result.recentPhotosByPersonId.values.all { photos ->
            photos.map { it.id } == listOf(20L, 19L, 18L, 17L)
        })
    }

    @Test fun collectionsHideAlbumReferencesCountsAndDatesWithoutChangingPeopleHome() {
        val visible = image(1, "visible.jpg").copy(takenAtMillis = 1000)
        val alias = visible.copy(name = "alias.jpg")
        val hidden = image(2, "hidden.jpg").copy(
            relativePath = "Private/", takenAtMillis = 9000)
        val source = listOf(visible, alias, hidden)
        val roster = listOf(PersonEntry(1, "Synthetic person",
            source.map { it.absolutePath }.toSet()))
        val hiddenAlbums = setOf(AlbumBucketKey(hidden.volumeName, hidden.relativePath))
        val snapshot = buildReviewedPeopleProjection(source, roster, "grant",
            isAuthorizedPrimaryImage = { true }, collectionHiddenAlbums = hiddenAlbums)
        // The existing People detail/grid still follows its existing policy.
        assertEquals(3, snapshot.profiles.single().accessiblePhotos)
        val row = currentReviewedPeopleCollectionRowsOrNull(
            snapshot, source, roster, "grant", hiddenAlbums)!!.single()
        assertEquals(1L, row.personId)
        assertEquals(1, row.accessiblePhotos)
        assertEquals(1000L, row.latestAtMillis)
        assertEquals(listOf(visible.uri), row.photos.map { it.uri })
        assertNull(currentReviewedPeopleCollectionRowsOrNull(
            snapshot, source, roster, "grant", emptySet()))
        assertNull(currentReviewedPeopleCollectionRowsOrNull(
            snapshot, source, roster, "new-grant", hiddenAlbums))
        assertNull(currentReviewedPeopleCollectionRowsOrNull(
            snapshot, source.toList(), roster, "grant", hiddenAlbums))
        assertNull(currentReviewedPeopleCollectionRowsOrNull(
            snapshot, source, roster.toList(), "grant", hiddenAlbums))
        assertNull(currentReviewedPeopleCollectionStripsOrNull(
            snapshot, source, roster, "grant"))
        val allHidden = hiddenAlbums + AlbumBucketKey(visible.volumeName, visible.relativePath)
        val reduced = buildReviewedPeopleProjection(source, roster, "grant",
            isAuthorizedPrimaryImage = { true }, collectionHiddenAlbums = allHidden)
        val empty = currentReviewedPeopleCollectionRowsOrNull(
            reduced, source, roster, "grant", allHidden)!!.single()
        assertEquals(0, empty.accessiblePhotos)
        assertNull(empty.latestAtMillis)
        assertTrue(empty.photos.isEmpty())
    }

    @Test fun blankGrantRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            buildReviewedPeopleProjection(emptyList(), emptyList(), "",
                isAuthorizedPrimaryImage = { true })
        }
    }
}
