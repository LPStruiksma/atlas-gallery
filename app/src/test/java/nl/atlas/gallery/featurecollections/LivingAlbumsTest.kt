package nl.atlas.gallery.featurecollections

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurecollections.CollectionsFixtures.FULL
import nl.atlas.gallery.featurecollections.CollectionsFixtures.photo
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.SearchAlbumLocation
import nl.atlas.gallery.featuresearch.SearchDateWindow
import nl.atlas.gallery.featuresearch.SearchMediaKind
import nl.atlas.gallery.featuresearch.SearchPeopleMode
import nl.atlas.gallery.featuresearch.SearchQuickFacet
import nl.atlas.gallery.featuresearch.planSearchStart
import nl.atlas.gallery.featuresearch.searchWithFacets
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * ORG-LIVE (#1788): living albums on a real SQLite engine (Robolectric) and
 * the evaluator over synthetic catalogues. Synthetic rows only; nothing here
 * can read, copy, move or delete a file.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LivingAlbumsTest {
    private lateinit var ledger: CollectionLedger

    @Before fun open() { ledger = CollectionLedger(RuntimeEnvironment.getApplication(), name = null) }
    @After fun close() { ledger.close() }

    private val mila = LivingRulePerson("person-mila", "Mila")
    private val daan = LivingRulePerson("person-daan", "Daan")
    private fun key(record: MediaRecord) = MediaKey(record.volumeName, record.id)

    // Rule codec

    @Test
    fun ruleRoundTripsAndKeepsANewerConditionVerbatim() {
        val rule = LivingRule(listOf(mila, daan), SearchPeopleMode.TOGETHER, SearchDateWindow(1000L, 2000L))
        assertEquals(rule, LivingRuleCodec.decodeText(LivingRuleCodec.encodeText(rule)))

        val newer = """{"v":2,"conditions":[{"kind":"people","mode":"either","people":[{"key":"person-mila","name":"Mila"}]},
            {"kind":"scenes","ids":["water"]}],"futureField":1}"""
        val read = LivingRuleCodec.decodeText(newer)
        assertEquals(listOf(mila), read.people)
        assertEquals(1, read.unsupported.size)
        // Written back, the unknown condition is still there, unchanged.
        val again = LivingRuleCodec.decodeText(LivingRuleCodec.encodeText(read))
        assertEquals(read.unsupported, again.unsupported)
    }

    @Test
    fun aDamagedRuleIsRefusedWithItsReason() {
        val noVersion = assertThrows(IllegalArgumentException::class.java) {
            LivingRuleCodec.decodeText("""{"conditions":[]}""")
        }
        assertTrue(noVersion.message!!.contains("version"))
        val badMode = assertThrows(IllegalArgumentException::class.java) {
            LivingRuleCodec.decodeText("""{"v":1,"conditions":[{"kind":"people","mode":"sometimes","people":[]}]}""")
        }
        assertTrue(badMode.message!!.contains("sometimes"))
    }

    @Test
    fun chipsSayTheLogicInWords() {
        val rule = LivingRule(listOf(mila, daan), SearchPeopleMode.EITHER)
        assertEquals(listOf("Mila or Daan"), livingRuleChips(rule, { null }, combinePeople = true).map { it.label })
        assertEquals(listOf("Mila and Daan"),
            livingRuleChips(rule.copy(peopleMode = SearchPeopleMode.TOGETHER), { null }, combinePeople = true).map { it.label })
        // People's current name wins over the name stored when picked.
        assertEquals(listOf("Mila B.", "Daan"),
            livingRuleChips(rule, { if (it == mila.key) "Mila B." else null }, combinePeople = false).map { it.label })
    }

    // Evaluator

    private val catalogue = (1L..10L).map { photo(it) }
    private fun uris(vararg ids: Long) = ids.mapTo(HashSet()) { catalogue[(it - 1).toInt()].uri }

    @Test
    fun eitherAndTogetherMeanWhatSearchMeans() {
        val people = mapOf(mila.key to uris(1, 2, 3), daan.key to uris(3, 4))
        val either = LivingAlbumEvaluator.evaluate(catalogue, LivingRule(listOf(mila, daan), SearchPeopleMode.EITHER),
            people, emptyList(), emptyList())
        assertEquals(listOf(1L, 2L, 3L, 4L), either.shown.map { it.id })
        val together = LivingAlbumEvaluator.evaluate(catalogue, LivingRule(listOf(mila, daan), SearchPeopleMode.TOGETHER),
            people, emptyList(), emptyList())
        assertEquals(listOf(3L), together.shown.map { it.id })
    }

    @Test
    fun peopleAndDatesAndAcrossKinds() {
        val window = SearchDateWindow(catalogue[1].takenAtMillis, catalogue[4].takenAtMillis) // photos 2, 3, 4
        val result = LivingAlbumEvaluator.evaluate(catalogue, LivingRule(listOf(mila), dateWindow = window),
            mapOf(mila.key to uris(1, 2, 3)), emptyList(), emptyList())
        assertEquals(listOf(2L, 3L), result.shown.map { it.id })
        assertEquals(2, result.matchCount)
    }

    @Test
    fun handAddedStaysInAndRemovedStaysOut() {
        val result = LivingAlbumEvaluator.evaluate(catalogue, LivingRule(listOf(mila)),
            mapOf(mila.key to uris(1, 2, 3)), pins = listOf(catalogue[8]), excluded = listOf(catalogue[1]))
        assertEquals(listOf(1L, 3L, 9L), result.shown.map { it.id })
        assertEquals(3, result.matchCount)
        assertNull(result.unavailableReason)
    }

    @Test
    fun aGoneOrNewerRuleNeverMatchesEverythingAndKeepsPins() {
        val gone = LivingAlbumEvaluator.evaluate(catalogue, LivingRule(listOf(mila, daan)),
            mapOf(mila.key to uris(1)), pins = listOf(catalogue[6]), excluded = emptyList())
        assertEquals(listOf(7L), gone.shown.map { it.id })
        assertEquals(listOf("Daan"), gone.missingPeople)
        assertEquals("Daan is no longer in People", gone.unavailableReason)

        val newer = LivingAlbumEvaluator.evaluate(catalogue,
            LivingRule(unsupported = listOf("""{"kind":"scenes","ids":["water"]}""")),
            emptyMap(), pins = emptyList(), excluded = emptyList())
        assertTrue(newer.shown.isEmpty())
        assertNotNull(newer.unavailableReason)

        val empty = LivingAlbumEvaluator.evaluate(catalogue, LivingRule(), emptyMap(), emptyList(), emptyList())
        assertTrue("a rule with no condition shows nothing, not all photos", empty.shown.isEmpty())
    }

    @Test
    fun evaluatesLargeLibrariesWithinBudget() {
        for (size in listOf(150_000, 250_000)) {
            val library = ArrayList<MediaRecord>(size)
            for (id in 1L..size.toLong()) library.add(photo(id))
            val milaUris = HashSet<String>()
            val daanUris = HashSet<String>()
            library.forEachIndexed { index, record ->
                if (index % 10 == 0) milaUris.add(record.uri)
                if (index % 7 == 0) daanUris.add(record.uri)
            }
            val rule = LivingRule(listOf(mila, daan), SearchPeopleMode.EITHER,
                SearchDateWindow(library[size / 4].takenAtMillis, library[size - 1].takenAtMillis + 1))
            val pins = library.subList(0, 500)
            val excluded = library.subList(size - 500, size)
            val times = ArrayList<Long>()
            var shown = 0
            val runtime = Runtime.getRuntime()
            System.gc()
            val heapBefore = runtime.totalMemory() - runtime.freeMemory()
            repeat(3) {
                val started = System.nanoTime()
                val result = LivingAlbumEvaluator.evaluate(library, rule,
                    mapOf(mila.key to milaUris, daan.key to daanUris), pins, excluded)
                times.add((System.nanoTime() - started) / 1_000_000)
                shown = result.shown.size
            }
            val heapAfter = runtime.totalMemory() - runtime.freeMemory()
            val median = times.sorted()[1]
            // Raw timing line for the PR record (JVM on the CI runner, not a phone).
            println("ORG-LIVE evaluator size=$size shown=$shown runsMs=$times medianMs=$median " +
                "heapDeltaMb=${(heapAfter - heapBefore) / (1024 * 1024)}")
            // Same expected set computed the slow, obvious way.
            val expected = library.indices.count { index ->
                val record = library[index]
                val person = record.uri in milaUris || record.uri in daanUris
                val dated = record.takenAtMillis >= rule.dateWindow!!.startInclusiveMillis
                (person && dated && index < size - 500) || index < 500
            }
            assertEquals(expected, shown)
            // Generous ceiling for a shared CI runner; a phone search budget is checked on the emulator.
            assertTrue("median $median ms at $size items", median < 4_000)
        }
    }

    // Slice 2 and 3: folder, category and media-kind rules, and rules made from a search

    private fun mixedLibrary(size: Int): List<MediaRecord> = (1L..size.toLong()).map { id ->
        val folder = when ((id % 5).toInt()) {
            0 -> "DCIM/Camera/"
            1 -> "Pictures/Beach/"
            2 -> "Pictures/Screenshots/"
            3 -> "Download/"
            else -> "WhatsApp/Media/"
        }
        val record = photo(id, folder = folder, video = id % 9 == 0L, size = 1_000L + (id * 7919L) % 100_000L)
        if (id % 4 == 0L) MediaRecord(record.id, record.uri, record.name, record.relativePath, record.sizeBytes,
            record.takenAtMillis, record.isVideo, record.durationMillis, volumeName = record.volumeName,
            providerVersion = record.providerVersion, isFavorite = true, favoriteKnown = true,
            dateSource = record.dateSource) else record
    }

    @Test
    fun slice2RuleRoundTripsAndOldRulesStillDecode() {
        val rule = LivingRule(listOf(mila), folders = listOf(LivingRuleFolder("Pictures/Beach/", "external_primary"),
            LivingRuleFolder("Download/", null)), category = SearchQuickFacet.FAVOURITES, mediaKind = SearchMediaKind.VIDEOS)
        assertEquals(rule, LivingRuleCodec.decodeText(LivingRuleCodec.encodeText(rule)))
        // A slice-1 rule (people + dates only) reads exactly as before.
        val old = """{"v":1,"conditions":[{"kind":"people","mode":"either","people":[{"key":"person-mila","name":"Mila"}]},
            {"kind":"dates","startMillis":1000,"endMillis":2000}]}"""
        assertEquals(LivingRule(listOf(mila), SearchPeopleMode.EITHER, SearchDateWindow(1000L, 2000L)),
            LivingRuleCodec.decodeText(old))
        // Still version 1: older readers keep a new condition as unsupported (rule unavailable, never "everything").
        assertEquals(1, LivingRuleCodec.encode(rule).getInt("v"))
        // A category or media kind from a newer Atlas is kept whole, not guessed.
        val newer = LivingRuleCodec.decodeText("""{"v":1,"conditions":[{"kind":"category","id":"pets"},{"kind":"media","media":"motion"}]}""")
        assertEquals(2, newer.unsupported.size)
        assertNull(newer.category)
        assertFalse(newer.hasCondition)
    }

    @Test
    fun slice2ChipsNameEveryKind() {
        val rule = LivingRule(folders = listOf(LivingRuleFolder("Pictures/Beach/", "external_primary")),
            category = SearchQuickFacet.SCREENSHOTS, mediaKind = SearchMediaKind.PHOTOS)
        assertTrue(rule.hasCondition)
        assertEquals(listOf("Beach", "Screenshots", "Photos"), livingRuleChips(rule, { null }, combinePeople = true).map { it.label })
        assertEquals("Beach · Screenshots · Photos", livingAlbumNameFor(rule, { null }))
    }

    /** The heart of slice 2: the same chips give the same photos in Search and in a living album. */
    @Test
    fun aRuleAndASearchWithTheSameChipsReturnTheSameSet() {
        val library = mixedLibrary(3_000)
        val milaUris = library.filterIndexed { i, _ -> i % 3 == 0 }.mapTo(HashSet()) { it.uri }
        val daanUris = library.filterIndexed { i, _ -> i % 4 == 1 }.mapTo(HashSet()) { it.uri }
        val uris = mapOf(mila.key to milaUris, daan.key to daanUris)
        val beach = SearchAlbumLocation(library[1].volumeName, "Pictures/Beach/")
        val camera = SearchAlbumLocation(library[0].volumeName, "DCIM/Camera/")
        val searches = listOf(
            LocalSearchFacets(albumLocations = setOf(beach)),
            LocalSearchFacets(albumLocations = setOf(beach, camera), kind = SearchMediaKind.PHOTOS),
            LocalSearchFacets(albumPaths = setOf("Download/"), kind = SearchMediaKind.VIDEOS),
            LocalSearchFacets(quickFacet = SearchQuickFacet.FAVOURITES),
            LocalSearchFacets(quickFacet = SearchQuickFacet.SCREENSHOTS, kind = SearchMediaKind.PHOTOS),
            LocalSearchFacets(quickFacet = SearchQuickFacet.LARGEST_FILES),
            LocalSearchFacets(nativePersonKeys = setOf(mila.key), albumLocations = setOf(beach)),
            LocalSearchFacets(nativePersonKeys = setOf(mila.key, daan.key), peopleMode = SearchPeopleMode.EITHER,
                quickFacet = SearchQuickFacet.FAVOURITES),
            LocalSearchFacets(nativePersonKeys = setOf(mila.key, daan.key), kind = SearchMediaKind.PHOTOS,
                dateWindow = SearchDateWindow(library[500].takenAtMillis, library[2500].takenAtMillis))
        )
        val floor = planSearchStart(library, System.currentTimeMillis()).largestFileFloorBytes
        searches.forEach { facets ->
            val searched = searchWithFacets(library, emptyList(), facets, mediaVolumeOf = { it.volumeName },
                nativePersonUris = uris, largestFileFloorBytes = floor)
            val rule = livingRuleFromSearch(facets, { null })!!
            val ruled = LivingAlbumEvaluator.evaluate(library, rule, uris, emptyList(), emptyList())
            assertNull(ruled.unavailableReason)
            assertTrue("search $facets found nothing; the test would prove nothing", searched.isNotEmpty())
            assertEquals("same photos for $facets", searched.map { it.uri }, ruled.shown.map { it.uri })
            // And it survives storage: the decoded rule means the same.
            val stored = LivingRuleCodec.decodeText(LivingRuleCodec.encodeText(rule))
            assertEquals(searched.map { it.uri },
                LivingAlbumEvaluator.evaluate(library, stored, uris, emptyList(), emptyList()).shown.map { it.uri })
        }
    }

    @Test
    fun aSearchBecomesARuleOnlyWhenTheRuleCanMeanExactlyIt() {
        assertNull("no chips", livingRuleFromSearch(LocalSearchFacets(), { null }))
        assertNull("typed words are not chips",
            livingRuleFromSearch(LocalSearchFacets(text = "beach", kind = SearchMediaKind.PHOTOS), { null }))
        assertNull("older reviewed catalogue people",
            livingRuleFromSearch(LocalSearchFacets(confirmedPersonIds = setOf(4L)), { null }))
        assertNull("face count", livingRuleFromSearch(LocalSearchFacets(onlyTheseIndexedFaces = true,
            kind = SearchMediaKind.PHOTOS), { null }))
        // On Daan's page, a folder chip: Daan AND that folder.
        val onPage = livingRuleFromSearch(LocalSearchFacets(albumLocations = setOf(SearchAlbumLocation("external_primary",
            "Pictures/Beach/"))), { null }, scope = daan)!!
        assertEquals(listOf(daan), onPage.people)
        assertEquals(listOf(LivingRuleFolder("Pictures/Beach/", "external_primary")), onPage.folders)
        // Daan AND (Mila OR Bo) can't be one rule: not offered.
        assertNull(livingRuleFromSearch(LocalSearchFacets(nativePersonKeys = setOf(mila.key, "person-bo"),
            peopleMode = SearchPeopleMode.EITHER), { null }, scope = daan))
        val either = livingRuleFromSearch(LocalSearchFacets(nativePersonKeys = setOf(mila.key, daan.key),
            peopleMode = SearchPeopleMode.EITHER), { if (it == mila.key) "Mila" else "Daan" })!!
        assertEquals(SearchPeopleMode.EITHER, either.peopleMode)
        assertEquals("Daan or Mila", livingAlbumNameFor(either, { if (it == mila.key) "Mila" else "Daan" }))
    }

    @Test
    fun folderAndCategoryOptionsComeFromTheLibrary() {
        val library = mixedLibrary(50)
        val folders = livingFolderOptions(library)
        assertEquals(5, folders.size)
        assertEquals(50, folders.sumOf { it.photoCount })
        assertTrue(folders.zipWithNext().all { (a, b) -> a.photoCount >= b.photoCount })
        val categories = livingCategoryOptions(library, System.currentTimeMillis())
        assertTrue(SearchQuickFacet.FAVOURITES in categories)
        assertTrue(SearchQuickFacet.SCREENSHOTS in categories)
        assertFalse("no favourites, no Favourites chip", SearchQuickFacet.FAVOURITES in
            livingCategoryOptions(library.filterNot { it.isFavorite }, System.currentTimeMillis()))
    }

    @Test
    fun slice2RulesStayWithinTheSearchTimeAt150k() {
        val size = 150_000
        val library = mixedLibrary(size)
        val milaUris = library.filterIndexed { i, _ -> i % 7 == 0 }.mapTo(HashSet()) { it.uri }
        val uris = mapOf(mila.key to milaUris)
        val facets = LocalSearchFacets(nativePersonKeys = setOf(mila.key),
            albumLocations = setOf(SearchAlbumLocation(library[1].volumeName, "Pictures/Beach/"),
                SearchAlbumLocation(library[0].volumeName, "DCIM/Camera/")),
            quickFacet = SearchQuickFacet.FAVOURITES, kind = SearchMediaKind.PHOTOS)
        val rule = livingRuleFromSearch(facets, { null })!!
        val searchMs = ArrayList<Long>()
        val ruleMs = ArrayList<Long>()
        var searched = 0
        var shown = 0
        repeat(5) {
            var started = System.nanoTime()
            searched = searchWithFacets(library, emptyList(), facets, mediaVolumeOf = { it.volumeName },
                nativePersonUris = uris).size
            searchMs.add((System.nanoTime() - started) / 1_000_000)
            started = System.nanoTime()
            shown = LivingAlbumEvaluator.evaluate(library, rule, uris, emptyList(), emptyList()).shown.size
            ruleMs.add((System.nanoTime() - started) / 1_000_000)
        }
        val searchMedian = searchMs.sorted()[2]
        val ruleMedian = ruleMs.sorted()[2]
        // Raw timing line for the PR record (JVM on the CI runner, not a phone).
        println("ORG-LIVE slice2 size=$size matches=$shown searchRunsMs=$searchMs ruleRunsMs=$ruleMs " +
            "searchMedianMs=$searchMedian ruleMedianMs=$ruleMedian")
        assertEquals(searched, shown)
        assertTrue(shown > 0)
        // The rule is the search plus a hash pass for pins and removals: within the search's time, with room for noise.
        assertTrue("rule median $ruleMedian ms vs search median $searchMedian ms", ruleMedian <= searchMedian * 2 + 50)
        assertTrue("rule median $ruleMedian ms at $size items", ruleMedian < 4_000)
    }

    // Ledger

    @Test
    fun livingAlbumStoresItsRuleAndShowsInAlbums() {
        val rule = LivingRule(listOf(mila))
        val made = ledger.createLiving("Mila by the water", rule, 10)
        assertEquals(CollectionKind.LIVING, made.kind)
        val stored = ledger.livingRule(made.id)!!
        assertEquals(rule, stored.rule)
        assertTrue(stored.baselinePending)
        assertEquals(listOf(made), ledger.collections())
    }

    @Test
    fun removeRecordsAnExclusionAndUndoPutsBackExactly() {
        val made = ledger.createLiving("Mila", LivingRule(listOf(mila)), 10)
        ledger.add(made.id, listOf(catalogue[8]), 20) // hand-added
        val result = ledger.exclude(made.id, listOf(catalogue[0], catalogue[8]), 30)
        assertEquals(listOf(catalogue[8].id), result.removedPins.map { ledger.ref(it.first)!!.ref.row.mediaId })
        assertEquals(0, ledger.memberCount(made.id))
        assertEquals(setOf(1L, 9L), ledger.exclusions(made.id).map { it.stored.ref.row.mediaId }.toSet())

        ledger.undoExclude(made.id, result, 40)
        assertTrue(ledger.exclusions(made.id).isEmpty())
        assertEquals(listOf(20L), ledger.members(made.id).map { it.addedAtMillis })
    }

    @Test
    fun addingByHandCancelsAnEarlierRemovalAndUndoRestoresIt() {
        val made = ledger.createLiving("Mila", LivingRule(listOf(mila)), 10)
        ledger.exclude(made.id, listOf(catalogue[0]), 20)
        val added = ledger.add(made.id, listOf(catalogue[0]), 30)
        assertTrue(ledger.exclusions(made.id).isEmpty())
        assertEquals(1, added.clearedExclusions.size)
        ledger.remove(made.id, added.newMembers, 40)
        ledger.reexclude(made.id, added.clearedExclusions)
        assertEquals(listOf(20L), ledger.exclusions(made.id).map { it.addedAtMillis })
    }

    private fun resolveRefs(records: List<MediaRecord>) {
        val refs = ledger.refs()
        ledger.applyResolutions(refs, MediaRefResolver.resolve(refs.map { it.ref }, records, FULL))
    }

    @Test
    fun undoRemoveClearsMergedExclusionsAndKeepsTheEarliestPinTime() {
        val made = ledger.createLiving("Mila", LivingRule(listOf(mila)), 10)
        val records = catalogue.take(2)
        val older = ledger.add(made.id, records.take(1), 30).refIds.single()
        ledger.add(ledger.createList("Other", 10).id, records.drop(1), 10)
        resolveRefs(emptyList())
        ledger.add(made.id, records.take(1), 20)
        val removed = ledger.exclude(made.id, records, 40)

        resolveRefs(records)
        assertEquals(2, ledger.refs().size)
        assertEquals(2, ledger.exclusions(made.id).size)
        ledger.undoExclude(made.id, removed, 50)
        assertTrue(ledger.exclusions(made.id).isEmpty())
        assertEquals(listOf(older to 20L), ledger.members(made.id).map { it.stored.id to it.addedAtMillis })
    }

    @Test
    fun undoAddRemovesTheMergedPinAndRestoresTheOriginalExclusion() {
        val made = ledger.createLiving("Mila", LivingRule(listOf(mila)), 10)
        val records = catalogue.take(1)
        val older = ledger.add(ledger.createList("Other", 10).id, records, 10).refIds.single()
        resolveRefs(emptyList())
        ledger.exclude(made.id, records, 20)
        val added = ledger.add(made.id, records, 30)

        resolveRefs(records)
        assertEquals(older, ledger.members(made.id).single().stored.id)
        ledger.remove(made.id, added.newMembers, 40)
        ledger.reexclude(made.id, added.clearedExclusions)
        assertTrue(ledger.members(made.id).isEmpty())
        assertEquals(listOf(older to 20L), ledger.exclusions(made.id).map { it.stored.id to it.addedAtMillis })
    }

    @Test
    fun addedThisWeekCountsOnlyNewArrivalsOnce() {
        val made = ledger.createLiving("Mila", LivingRule(listOf(mila)), 10)
        val changedAt = ledger.livingRule(made.id)!!.changedAtMillis
        val first = listOf(key(catalogue[0]), key(catalogue[1]))
        val day = 24L * 60 * 60 * 1000
        // The first evaluation is the baseline: what was there when the album was made.
        assertEquals(0, ledger.recordSeen(made.id, first, changedAt, 100))
        assertFalse(ledger.livingRule(made.id)!!.baselinePending)
        // A new matching photo arrives.
        val withNew = first + key(catalogue[2])
        assertEquals(1, ledger.recordSeen(made.id, withNew, changedAt, 100 + day))
        // A rescan of the same photos counts it once, not twice.
        assertEquals(1, ledger.recordSeen(made.id, withNew, changedAt, 100 + 2 * day))
        // A week later it is no longer "this week".
        assertEquals(0, ledger.recordSeen(made.id, withNew, changedAt, 100 + 9 * day))
        // A result for an older rule writes nothing.
        assertNull(ledger.recordSeen(made.id, withNew + key(catalogue[3]), changedAt - 1, 100 + 9 * day))
        // A rule edit makes what the new rule brings in a baseline too.
        ledger.setRule(made.id, LivingRule(listOf(mila, daan)), 200 + 9 * day)
        val edited = ledger.livingRule(made.id)!!
        assertTrue(edited.baselinePending)
        assertEquals(0, ledger.recordSeen(made.id, withNew + key(catalogue[3]), edited.changedAtMillis, 300 + 9 * day))
    }

    @Test
    fun deleteAndUndoKeepRuleRemovalsAndHistory() {
        val made = ledger.createLiving("Mila", LivingRule(listOf(mila)), 10)
        ledger.add(made.id, listOf(catalogue[5]), 20)
        ledger.exclude(made.id, listOf(catalogue[0]), 30)
        val changedAt = ledger.livingRule(made.id)!!.changedAtMillis
        ledger.recordSeen(made.id, listOf(key(catalogue[1])), changedAt, 40)
        val deleted = ledger.deleteCollection(made.id)!!
        assertNull(ledger.livingRule(made.id))
        // The removed photo's reference survives pruning only while a removal names it.
        val back = ledger.restoreCollection(deleted)
        assertEquals(LivingRule(listOf(mila)), ledger.livingRule(back.id)!!.rule)
        assertEquals(1, ledger.exclusions(back.id).size)
        assertEquals(1, ledger.memberCount(back.id))
        assertEquals(0, ledger.recordSeen(back.id, listOf(key(catalogue[1])), changedAt, 50))
    }

    @Test
    fun pruningKeepsReferencesThatARemovalNames() {
        val made = ledger.createLiving("Mila", LivingRule(listOf(mila)), 10)
        ledger.exclude(made.id, listOf(catalogue[0]), 20)
        assertEquals(0, ledger.pruneUnusedRefs())
        assertEquals(1, ledger.exclusions(made.id).size)
    }

    @Test
    fun exportAndRestoreKeepTheRulePinsAndRemovals() {
        val rule = LivingRule(listOf(mila, daan), SearchPeopleMode.TOGETHER)
        val made = ledger.createLiving("Mila and Daan", rule, 10)
        ledger.add(made.id, listOf(catalogue[3]), 20)
        ledger.exclude(made.id, listOf(catalogue[4]), 30)
        val list = ledger.createList("Plain", 40)
        ledger.add(list.id, listOf(catalogue[3]), 41)
        val text = CollectionManifestCodec.encode(ledger.exportManifest(50))
        val report = CollectionManifestCodec.decodeWithReport(text)
        assertTrue(report.skippedKinds.isEmpty())

        CollectionLedger(RuntimeEnvironment.getApplication(), name = null).use { other ->
            other.importManifest(report.manifest)
            val restored = other.collections().single { it.kind == CollectionKind.LIVING }
            assertEquals(made.uid, restored.uid)
            assertEquals(rule, other.livingRule(restored.id)!!.rule)
            assertTrue("restored photos are a baseline, never 'added'", other.livingRule(restored.id)!!.baselinePending)
            assertEquals(1, other.memberCount(restored.id))
            assertEquals(1, other.exclusions(restored.id).size)
            // Importing the same file again changes nothing.
            other.importManifest(report.manifest)
            assertEquals(1, other.exclusions(restored.id).size)
            assertEquals(2, other.collections().size)
        }
    }

    @Test
    fun aReaderWithoutLivingSkipsItAndSaysSo() {
        val made = ledger.createLiving("Mila", LivingRule(listOf(mila)), 10)
        val text = CollectionManifestCodec.encode(ledger.exportManifest(20)).replace("\"living\"", "\"living-v9\"")
        val report = CollectionManifestCodec.decodeWithReport(text)
        assertEquals(listOf("living-v9"), report.skippedKinds.map { it.kind })
        assertTrue(report.manifest.collections.none { it.uid == made.uid })
    }

    @Test
    fun aVersionOneLedgerUpgradesInPlaceAndKeepsItsAlbums() {
        val context = RuntimeEnvironment.getApplication()
        val name = "living-upgrade-test.db"
        context.deleteDatabase(name)
        // A version-1 file exactly as ORG-0 wrote it, with one album.
        object : SQLiteOpenHelper(context, name, null, 1) {
            override fun onCreate(db: SQLiteDatabase) {
                db.execSQL("CREATE TABLE collections(id INTEGER PRIMARY KEY AUTOINCREMENT, uid TEXT NOT NULL UNIQUE, " +
                    "kind INTEGER NOT NULL, title TEXT NOT NULL, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE refs(id INTEGER PRIMARY KEY AUTOINCREMENT, uid TEXT NOT NULL UNIQUE, " +
                    "is_video INTEGER NOT NULL, volume TEXT NOT NULL, media_id INTEGER NOT NULL, provider_version TEXT, " +
                    "relative_path TEXT NOT NULL, display_name TEXT NOT NULL, size_bytes INTEGER NOT NULL, " +
                    "taken_at INTEGER NOT NULL, taken_is_capture INTEGER NOT NULL, width INTEGER NOT NULL, " +
                    "height INTEGER NOT NULL, duration INTEGER NOT NULL, fp_algorithm TEXT, fp_view TEXT, fp_size INTEGER, " +
                    "fp_sha256 TEXT, state TEXT NOT NULL, reason TEXT)")
                db.execSQL("CREATE TABLE members(collection_id INTEGER NOT NULL REFERENCES collections(id) ON DELETE CASCADE, " +
                    "ref_id INTEGER NOT NULL REFERENCES refs(id) ON DELETE CASCADE, added_at INTEGER NOT NULL, " +
                    "PRIMARY KEY(collection_id, ref_id)) WITHOUT ROWID")
                db.execSQL("INSERT INTO collections(uid, kind, title, created_at, updated_at) VALUES ('old', 1, 'Holiday', 1, 1)")
            }
            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }.use { it.writableDatabase }

        CollectionLedger(context, name).use { upgraded ->
            assertEquals(listOf("Holiday"), upgraded.collections().map { it.title })
            val living = upgraded.createLiving("Mila", LivingRule(listOf(mila)), 10)
            upgraded.exclude(living.id, listOf(catalogue[0]), 20)
            assertEquals(1, upgraded.exclusions(living.id).size)
        }
        context.deleteDatabase(name)
    }

    @Test
    fun albumEntriesCarryTheRuleAndShowPinsUntilEvaluated() {
        val made = ledger.createLiving("Mila", LivingRule(listOf(mila)), 10)
        ledger.add(made.id, listOf(catalogue[2]), 20)
        val members = ledger.members(made.id)
        val pins = CollectionView.of(members, MediaRefResolver.resolve(members.map { it.stored.ref }, catalogue, FULL))
        val snapshot = CollectionsSnapshot(Any(), 1, ledger.collections(), mapOf(made.id to pins), ledger.counts(), 0, 10,
            mapOf(made.id to LivingSnapshot(ledger.livingRule(made.id), CollectionView(emptyList(), emptyList(), 0, 0, 0))))
        val entry = albumEntries(snapshot).single()
        assertTrue(entry.isLiving)
        assertEquals(LivingAlbumState.Phase.UPDATING, entry.living!!.phase)
        assertEquals(listOf(3L), entry.pins.map { it.id })
        assertEquals("Living album · 1 photo", livingAlbumSubtitle(entry))
    }

    @Test
    fun countLinesNeverInventAnArrival() {
        assertNull(addedThisWeekWords(null))
        assertNull(addedThisWeekWords(0))
        assertEquals("3 added this week", addedThisWeekWords(3))
        assertEquals("Living", livingCardWords(LivingAlbumState(null, null, LivingAlbumState.Phase.READY, addedThisWeek = 0)))
        assertEquals("Living, 3 new", livingCardWords(LivingAlbumState(null, null, LivingAlbumState.Phase.READY, addedThisWeek = 3)))
    }
}
