package nl.atlas.gallery.featurepeopleui

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import org.junit.Assert.*
import org.junit.Test

class NativePeopleCollectionProjectionTest {
    private fun photo(id: Long) = MediaRecord(id,
        "content://media/external/images/media/$id", "fixture_$id.jpg",
        "DCIM/", 200, id * 1000, false).copy(takenAtMillis = id * 1000)

    @Test fun onlyVisibleNamedMembershipSuppliesDistinctFullPhotos() {
        val named = PersonKey("synthetic-named")
        val hidden = PersonKey("synthetic-hidden")
        val records = (1L..8L).map(::photo)
        val blocked = records[6].copy(relativePath = "Private/")
        val video = records[7].copy(isVideo = true)
        val source = records.take(6) + listOf(records[0], blocked, video)
        val roster = PeopleHomeSummary("face-grant", "generation",
            mapOf(named to PeopleHomePerson("Synthetic", 8, "cover")))
        val hiddenAlbums = setOf(AlbumBucketKey(blocked.volumeName, blocked.relativePath))
        val snapshot = buildNativePeopleCollectionProjection(source, roster, "gallery-grant",
            hiddenAlbums, authorizedUris = { key ->
                assertEquals(named, key)
                source.map { it.uri }.toSet() + "content://media/external/images/media/999"
            })!!
        val row = currentNativePeopleCollectionRowsOrNull(snapshot, source, roster,
            "gallery-grant", hiddenAlbums)!!.single()
        assertEquals(named, row.person)
        assertNotEquals(hidden, row.person)
        assertEquals(6, row.accessiblePhotos)
        assertEquals(6000L, row.latestAtMillis)
        assertEquals(listOf(6L, 5L, 4L, 3L), row.photos.map { it.id })
        assertNull(currentNativePeopleCollectionRowsOrNull(snapshot, source.toList(), roster,
            "gallery-grant", hiddenAlbums))
        // COLL-LOAD-1 (#1798): a rebuilt home cache of the same generation is
        // the same roster; a new generation or another epoch is not.
        assertEquals(row, currentNativePeopleCollectionRowsOrNull(snapshot, source,
            roster.copy(people = LinkedHashMap(roster.people)),
            "gallery-grant", hiddenAlbums)!!.single())
        assertNull(currentNativePeopleCollectionRowsOrNull(snapshot, source,
            roster.copy(sourceGeneration = "generation-2"), "gallery-grant", hiddenAlbums))
        assertNull(currentNativePeopleCollectionRowsOrNull(snapshot, source,
            roster.copy(permissionEpoch = "other-face-grant"), "gallery-grant", hiddenAlbums))
        assertNull(currentNativePeopleCollectionRowsOrNull(snapshot, source, null,
            "gallery-grant", hiddenAlbums))
        assertNull(currentNativePeopleCollectionRowsOrNull(snapshot, source, roster,
            "new-grant", hiddenAlbums))
        assertNull(currentNativePeopleCollectionRowsOrNull(snapshot, source, roster,
            "gallery-grant", emptySet()))
        assertNull(buildNativePeopleCollectionProjection(source, roster, "gallery-grant",
            hiddenAlbums, authorizedUris = { null }))
    }

    @Test fun fiveHundredPeopleShareOneInventoryLookupAndCancellation() {
        val source = (1L..1000L).map(::photo)
        val roster = PeopleHomeSummary("face-grant", "generation",
            (1..500).associate { PersonKey("synthetic-$it") to
                PeopleHomePerson("Synthetic $it", 1, "cover") })
        var reads = 0
        var checks = 0
        val rows = buildNativePeopleCollectionProjection(source, roster, "gallery-grant",
            emptySet(), authorizedUris = { reads++; setOf(source.last().uri) },
            cancellationCheckpoint = { checks++ })!!.rows
        assertEquals(500, reads)
        assertEquals(500, rows.size)
        assertTrue(rows.all { it.photos == listOf(source.last()) })
        assertTrue(checks > 2)
    }

    /** COLL-LOAD-1 rev 2 (#1798): keep the last good rows while a reload runs. */
    @Test fun displayedRowsSurviveANewSourceAndRosterTickButNotPrivacyChanges() {
        val ada = PersonKey("synthetic-ada")
        val bea = PersonKey("synthetic-bea")
        val source = (1L..4L).map(::photo)
        val roster = PeopleHomeSummary("face-grant", "generation-1", linkedMapOf(
            ada to PeopleHomePerson("Ada", 4, "cover-a"),
            bea to PeopleHomePerson("Bea", 4, "cover-b")))
        val projection = buildNativePeopleCollectionProjection(source, roster, "gallery-grant",
            emptySet(), authorizedUris = { source.map { it.uri }.toSet() })!!
        // A newer library list and a newer roster generation: rows stay on screen,
        // under the current names.
        val ticked = roster.copy(sourceGeneration = "generation-2",
            people = linkedMapOf(ada to PeopleHomePerson("Ada Renamed", 5, "cover-a"),
                bea to PeopleHomePerson("Bea", 4, "cover-b")))
        assertNull(currentNativePeopleCollectionRowsOrNull(projection, source.toList(), ticked,
            "gallery-grant", emptySet()))
        val shown = displayedNativePeopleCollectionRowsOrNull(projection, ticked,
            "gallery-grant", emptySet())!!
        assertEquals(listOf("Ada Renamed", "Bea"), shown.map { it.name })
        assertEquals(4, shown.first().photos.size)
        // A person hidden or removed since disappears at once.
        val beaHidden = ticked.copy(people = linkedMapOf(ada to ticked.people.getValue(ada)))
        assertEquals(listOf(ada), displayedNativePeopleCollectionRowsOrNull(projection,
            beaHidden, "gallery-grant", emptySet())!!.map { it.person })
        // Grant, hidden albums and permission epoch never carry over.
        assertNull(displayedNativePeopleCollectionRowsOrNull(projection, ticked,
            "new-grant", emptySet()))
        assertNull(displayedNativePeopleCollectionRowsOrNull(projection, ticked,
            "gallery-grant", setOf(AlbumBucketKey(source[0].volumeName, source[0].relativePath))))
        assertNull(displayedNativePeopleCollectionRowsOrNull(projection,
            ticked.copy(permissionEpoch = "other-face-grant"), "gallery-grant", emptySet()))
        assertNull(displayedNativePeopleCollectionRowsOrNull(projection, null,
            "gallery-grant", emptySet()))
        assertNull(displayedNativePeopleCollectionRowsOrNull(null, ticked,
            "gallery-grant", emptySet()))
    }

    /** PEOPLE-OPEN-1 (#1805): largest people first, partials are display-only. */
    @Test fun progressivePartialsLeadWithTheLargestPeopleAndNeverCountAsCurrent() {
        val source = (1L..20L).map(::photo)
        val people = (1..10).associate { PersonKey("synthetic-$it") to
            PeopleHomePerson("Synthetic $it", it, "cover", mediaCount = it * 10) }
        val roster = PeopleHomeSummary("face-grant", "generation", LinkedHashMap(people))
        val partials = mutableListOf<NativePeopleCollectionProjection>()
        val complete = buildNativePeopleCollectionProjection(source, roster, "gallery-grant",
            emptySet(), authorizedUris = { source.map { it.uri }.toSet() },
            onPartial = { partials += it }, partialEvery = 4)!!
        // After 4 and 8 of 10 people; none after the last (the complete result follows).
        assertEquals(listOf(4, 8), partials.map { it.rows.size })
        assertEquals(listOf("synthetic-10", "synthetic-9", "synthetic-8", "synthetic-7"),
            partials.first().rows.map { it.person.value })
        assertTrue(partials.none { it.complete })
        assertTrue(complete.complete)
        // The complete result keeps the roster's order.
        assertEquals(people.keys.toList(), complete.rows.map { it.person })
        // A partial is shown but never treated as current, so the load runs on.
        assertNull(currentNativePeopleCollectionRowsOrNull(partials.first(), source, roster,
            "gallery-grant", emptySet()))
        assertEquals(4, displayedNativePeopleCollectionRowsOrNull(partials.first(), roster,
            "gallery-grant", emptySet())!!.size)
        assertNotNull(currentNativePeopleCollectionRowsOrNull(complete, source, roster,
            "gallery-grant", emptySet()))
    }

    /**
     * PEOPLE-OPEN-1 (#1805) cost at the owner's scale: a 150k library and 30
     * people with 6k photos each. Prints the times for the PR; the budget check
     * is generous so a slow CI host does not flake it.
     */
    @Test fun firstPartialArrivesLongBeforeTheCompleteResultAt150k() {
        val source = (1L..150_000L).map(::photo)
        val people = (1..30).associate { PersonKey("synthetic-$it") to
            PeopleHomePerson("Synthetic $it", 1, "cover", mediaCount = 6_000) }
        val roster = PeopleHomeSummary("face-grant", "generation", LinkedHashMap(people))
        val uris = (0 until 30).associate { p -> PersonKey("synthetic-${p + 1}") to
            (0 until 6_000).map { source[(p * 4_999 + it * 7) % source.size].uri }.toSet() }
        val start = System.nanoTime()
        var firstMs = -1L
        val complete = buildNativePeopleCollectionProjection(source, roster, "gallery-grant",
            emptySet(), authorizedUris = { uris.getValue(it) },
            onPartial = { if (firstMs < 0) firstMs = (System.nanoTime() - start) / 1_000_000 })!!
        val totalMs = (System.nanoTime() - start) / 1_000_000
        println("PEOPLE-OPEN-1 150k/30x6000: firstPartialMs=$firstMs totalMs=$totalMs")
        assertEquals(30, complete.rows.size)
        assertTrue("first partial must arrive", firstMs >= 0)
        assertTrue("first partial $firstMs ms vs total $totalMs ms", firstMs <= totalMs)
        assertTrue("projection over budget: $totalMs ms", totalMs < 10_000)
    }

    /** #2349: the lookup without a map of every URI gives what the map gave, for equal URIs and equal hashes too. */
    @Test fun lookupIsTheOneOfAMapOfEveryUri() {
        val random = kotlin.random.Random(2349)
        val hiddenAlbum = AlbumBucketKey("external_primary", "Private/")
        // "Aa" and "BB" have the same hash.
        val uris = (1..60).map { "content://media/external_primary/images/media/$it" } +
            listOf("AaAa", "AaBB", "BBAa", "BBBB").map { "content://other/$it" }
        repeat(50) { round ->
            val source = List(120) { n ->
                photo(1L + random.nextInt(60)).let { it.copy(uri = uris.random(random), name = "$n.jpg",
                    volumeName = "external_primary", relativePath = if (random.nextInt(8) == 0) "Private/" else "DCIM/",
                    isVideo = random.nextInt(8) == 0, takenAtMillis = random.nextLong(5) * 1000) }
            }
            val order = compareByDescending<MediaRecord> { it.takenAtMillis }
                .thenByDescending { it.id }.thenBy { it.uri }
            val expected = source.groupBy { it.uri }
                .filterValues { all -> all.none { it.isVideo || it.relativePath == "Private/" } }
                .mapValues { (_, all) -> all.sortedWith(order).first() }
            val asked = uris.associate { PersonKey("p" + uris.indexOf(it)) to it }
            val rows = buildNativePeopleCollectionProjection(source, PeopleHomeSummary("e", "g",
                asked.mapValues { PeopleHomePerson("Synthetic", 1, "cover") }), "grant", setOf(hiddenAlbum),
                authorizedUris = { setOf(asked.getValue(it)) })!!.rows
            for (row in rows) assertEquals("round $round", listOfNotNull(expected[asked.getValue(row.person)]?.name),
                row.photos.map { it.name })
        }
    }
}
