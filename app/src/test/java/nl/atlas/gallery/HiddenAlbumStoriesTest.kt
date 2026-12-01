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

    @Test fun sortAndShuffleKeepCurationMembershipWhileHiddenAndPublicationChangesInvalidate() {
        val snapshot = HiddenAlbumFilterSnapshot(source, hidden, HiddenAlbums.filterPhotos(source, hidden))
        val records = snapshot.currentOrNull(source, hidden)!!
        val story = storyPlanTokensOrNull(grant, 1, true, 1, today.toEpochDay())!!
        val dna = photoDnaTokensOrNull(grant, 1, true, records, 1)!!
        val deck = planStoryDeck(records, story, now, zone)
        val orders = listOf(MediaSort.default,
            MediaSort(MediaSortKey.SIZE, SortDirection.ASCENDING),
            MediaSort(MediaSortKey.RANDOM, SortDirection.ASCENDING))
        for (sort in orders) for (seed in listOf(7L, 19L)) {
            val sorted = sortMedia(source, sort, seed)
            assertEquals(HiddenAlbums.filterPhotos(sorted, hidden), snapshot.orderedPhotos(sorted))
            val current = snapshot.currentOrNull(source, hidden)!!
            assertSame(records, current)
            assertEquals(dna, photoDnaTokensOrNull(grant, 1, true, current, 1))
            assertFalse(storyDeckNeedsPlan(deck, story))
        }
        assertNull(snapshot.currentOrNull(source, emptySet()))
        assertNull(snapshot.currentOrNull(ArrayList(source), hidden))
        val unhidden = HiddenAlbumFilterSnapshot(source, emptySet(), source)
        assertSame(source, unhidden.currentOrNull(source, emptySet()))
        assertNotEquals(dna, photoDnaTokensOrNull(grant, 1, true, source, 2))
        assertTrue(storyDeckNeedsPlan(deck,
            storyPlanTokensOrNull(grant, 1, true, 2, today.toEpochDay())))
        assertNotEquals(dna, photoDnaTokensOrNull(grant, 2, true, records, 1))
        assertNull(photoDnaTokensOrNull(grant, 1, false, records, 1))
    }

    /** Same-JVM synthetic before/after of the #1186 source path, not the historical planner. */
    @Test fun paired250kSourceProjectionAndPlanningTimings() {
        val times = LongArray(365 * 5) { now - it * 86_400_000L }
        val rows = List(250_000) { i ->
            MediaRecord(id = i.toLong(), uri = "content://atlas/perf1186/$i",
                name = "IMG_$i.jpg", relativePath = if (i % 10 == 0) "DCIM/Hidden/" else "DCIM/Visible/",
                sizeBytes = i.toLong(), takenAtMillis = times[i % times.size], isVideo = false)
        }
        val hiddenKey = setOf(AlbumBucketKey(rows.first().volumeName, rows.first().relativePath))
        val tokens = storyPlanTokensOrNull(grant, 1, true, 1, today.toEpochDay())!!
        val sort = MediaSort.default
        data class Sample(val curation: Long, val combined: Long, val photos: List<MediaRecord>,
            val deck: nl.atlas.gallery.featurestories.StoryDeck)
        fun before(keys: Set<AlbumBucketKey>): Sample {
            val start = System.nanoTime()
            val deck = planStoryDeck(rows, tokens, now, zone)
            val planned = System.nanoTime()
            val photos = HiddenAlbums.filterPhotos(sortMedia(rows, sort, 7L), keys)
            return Sample(planned - start, System.nanoTime() - start, photos, deck)
        }
        fun after(keys: Set<AlbumBucketKey>): Sample {
            val start = System.nanoTime()
            val projection = HiddenAlbumFilterSnapshot(rows, keys, HiddenAlbums.filterPhotos(rows, keys))
            val deck = planStoryDeck(projection.currentOrNull(rows, keys)!!, tokens, now, zone)
            val planned = System.nanoTime()
            val photos = projection.orderedPhotos(sortMedia(rows, sort, 7L))
            return Sample(planned - start, System.nanoTime() - start, photos, deck)
        }
        fun stats(values: List<Long>): String {
            val sorted = values.sorted()
            return "p50=${sorted[(sorted.size - 1) / 2]}ns p95=${sorted[(sorted.size * 95 + 99) / 100 - 1]}ns"
        }
        for ((name, keys) in listOf("none" to emptySet<AlbumBucketKey>(), "10pct" to hiddenKey)) {
            fun checkPair(b: Sample, a: Sample) {
                assertEquals(b.photos, a.photos)
                if (keys.isEmpty()) assertEquals(b.deck, a.deck)
                else assertTrue(a.deck.cards.flatMap { it.items }.none { item ->
                    item.uri.substringAfterLast('/').toInt() % 10 == 0
                })
            }
            repeat(2) { checkPair(before(keys), after(keys)) }
            val b = mutableListOf<Sample>()
            val a = mutableListOf<Sample>()
            repeat(9) { iteration ->
                val pair = if (iteration % 2 == 0) before(keys) to after(keys) else {
                    val candidate = after(keys)
                    before(keys) to candidate
                }
                checkPair(pair.first, pair.second)
                b += pair.first.copy(photos = emptyList())
                a += pair.second.copy(photos = emptyList())
            }
            println("PERF1186 $name rows=250000 paired=9 warmup=2 same-JVM=true")
            println("PERF1186 BEFORE curation(${stats(b.map { it.curation })}) combined(${stats(b.map { it.combined })})")
            println("PERF1186 AFTER curation(${stats(a.map { it.curation })}) combined(${stats(a.map { it.combined })})")
        }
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
