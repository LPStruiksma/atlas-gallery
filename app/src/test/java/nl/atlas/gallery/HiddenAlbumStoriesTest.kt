package nl.atlas.gallery

import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurealbums.HiddenAlbums
import nl.atlas.gallery.featurecuration.hashCurationBytes
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.time.LocalDate
import java.time.ZoneId

class HiddenAlbumStoriesTest {
    private val zone = ZoneId.of("UTC")
    private val today = LocalDate.of(2026, 11, 29)
    private val now = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
    private val grant = GalleryMediaGrant(true, true, false)
    private fun record(id: Long, path: String) = MediaRecord(
        id = id, uri = "content://media/external_primary/images/media/$id",
        name = "IMG_$id.jpg", relativePath = path, sizeBytes = 64L,
        takenAtMillis = today.minusYears(id).atTime(10, 0).atZone(zone).toInstant().toEpochMilli(),
        isVideo = false, modifiedAtSeconds = 1700000000L
    )
    private val source = (1L..4L).map { record(it, "DCIM/Visible/") } +
        (5L..6L).map { record(it, "DCIM/Hidden/") }
    private val hidden = setOf(AlbumBucketKey(source.last().volumeName, source.last().relativePath))

    @Test fun staleFilterResultNeverPublishesForAnotherHiddenSetOrSource() {
        val filtered = HiddenAlbums.filterPhotos(source, hidden)
        val snapshot = HiddenAlbumFilterSnapshot(source, hidden, filtered)
        assertSame(filtered, snapshot.currentOrNull(source, hidden))
        assertNull(snapshot.currentOrNull(source, emptySet()))
        assertNull(snapshot.currentOrNull(ArrayList(source), hidden))
    }

    @Test fun bothPlannersExcludeHiddenUrisAndVisibleStoryMomentsOpen() {
        val filtered = HiddenAlbums.filterPhotos(source, hidden)
        val live = HiddenAlbumFilterSnapshot(source, hidden, filtered)
            .currentOrNull(source, hidden)!!
        fun tokens(revision: Long) = storyPlanTokensOrNull(grant, 1, true,
            revision, today.toEpochDay())!!
        val before = tokens(1)
        val after = tokens(2)
        val original = planStoryDeck(source, before, now, zone)
        assertTrue(original.cards.flatMap { it.items }.any { it.uri == source.last().uri })
        assertTrue(currentStoryCards(original, after).isEmpty())
        val deck = planStoryDeck(live, after, now, zone)
        val shown = deck.cards.flatMap { it.items }.map { it.uri }.toSet()
        assertEquals(live.map { it.uri }.toSet(), shown)
        shown.forEach { assertEquals(it, authorizedStoryViewerUriOrNull(it, deck, after, live)) }
        assertNull(authorizedStoryViewerUriOrNull(source.last().uri, deck, after, live))

        val dna = planPhotoDna(live, photoDnaTokensOrNull(grant, 1, true, live)!!, { row ->
            hashCurationBytes(row.sizeBytes,
                openAuthorized = { ByteArrayInputStream(ByteArray(64)) },
                stillAuthorized = { true })
        })
        assertEquals(live.map { it.uri }.toSet(), dna.plan.exactGroups.single().members.map { it.uri }.toSet())
        assertTrue(dna.records.keys.none { it in source.takeLast(2).map { row -> row.uri } })
        assertSame(source, HiddenAlbums.filterPhotos(source, emptySet()))
    }
}
