package nl.atlas.gallery.featurecollections

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurecollections.CollectionsFixtures.photo
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.SearchAlbumLocation
import nl.atlas.gallery.featuresearch.SearchDateWindow
import nl.atlas.gallery.featuresearch.SearchMediaKind
import nl.atlas.gallery.featuresearch.SearchPeopleMode
import nl.atlas.gallery.featuresearch.SearchQuickFacet
import nl.atlas.gallery.featuresearch.searchWithFacets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * SAVED-1A (#2363): living-rule, codec, evaluator and `livingRuleFromSearch`
 * proofs for left-out folders (`not-folders`) and left-out people (`not-people`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LivingRuleExcludeTest {
    private val mila = LivingRulePerson("person-mila", "Mila")
    private val daan = LivingRulePerson("person-daan", "Daan")
    private val bo = LivingRulePerson("person-bo", "Bo")

    private fun record(id: Long, folder: String, volume: String = "external_primary", video: Boolean = false): MediaRecord {
        val base = photo(id, folder = folder, video = video)
        return base.copy(
            uri = "content://media/$volume/${if (video) "video" else "images"}/media/$id",
            volumeName = volume
        )
    }

    private val cam1 = record(1, "DCIM/Camera/")
    private val beach2 = record(2, "Pictures/Beach/")
    private val waPrimary3 = record(3, "WhatsApp/Media/", volume = "external_primary")
    private val waSd4 = record(4, "WhatsApp/Media/", volume = "sdcard")
    private val cam5 = record(5, "DCIM/Camera/")
    private val beach6 = record(6, "Pictures/Beach/")
    private val catalogue = listOf(cam1, beach2, waPrimary3, waSd4, cam5, beach6)

    @Test
    fun onlyLeftOutPartsHaveConditionExposePersonKeysAndEvaluate() {
        val waPrimary = LivingRuleFolder("WhatsApp/Media/", "external_primary")
        val onlyFolder = LivingRule(excludedFolders = listOf(waPrimary))
        assertTrue(onlyFolder.hasCondition)
        assertTrue(onlyFolder.personKeys.isEmpty())
        assertEquals(setOf(SearchAlbumLocation("external_primary", "WhatsApp/Media/")), onlyFolder.toSearchFacets().excludedAlbumLocations)
        val folderEval = LivingAlbumEvaluator.evaluate(catalogue, onlyFolder, emptyMap(), emptyList(), emptyList())
        assertNull(folderEval.unavailableReason)
        assertEquals(listOf(1L, 2L, 4L, 5L, 6L), folderEval.shown.map { it.id })

        val onlyPerson = LivingRule(excludedPeople = listOf(daan))
        assertTrue(onlyPerson.hasCondition)
        assertEquals(setOf(daan.key), onlyPerson.personKeys)
        assertTrue(onlyPerson.toSearchFacets().nativePersonKeys.isEmpty())
        assertEquals(setOf(daan.key), onlyPerson.toSearchFacets().excludedNativePersonKeys)
        val personUris = mapOf(daan.key to setOf(beach2.uri, waPrimary3.uri))
        val personEval = LivingAlbumEvaluator.evaluate(catalogue, onlyPerson, personUris, emptyList(), emptyList())
        assertNull(personEval.unavailableReason)
        assertEquals(listOf(1L, 4L, 5L, 6L), personEval.shown.map { it.id })

        // Included + left-out people: personKeys includes both, toSearchFacets separates them.
        val combined = LivingRule(people = listOf(mila), excludedPeople = listOf(daan))
        assertEquals(setOf(mila.key, daan.key), combined.personKeys)
        assertEquals(setOf(mila.key), combined.toSearchFacets().nativePersonKeys)
        assertEquals(setOf(daan.key), combined.toSearchFacets().excludedNativePersonKeys)
    }

    @Test
    fun missingLeftOutPersonMakesRuleUnavailableByNameAndKeepsPins() {
        val pin = cam5
        val urisWithoutDaan = mapOf(mila.key to setOf(cam1.uri, beach2.uri))

        val milaNotDaan = LivingRule(people = listOf(mila), excludedPeople = listOf(daan))
        val eval = LivingAlbumEvaluator.evaluate(
            catalogue = catalogue,
            rule = milaNotDaan,
            personUris = urisWithoutDaan,
            pins = listOf(pin),
            excluded = emptyList()
        )
        assertEquals(listOf(pin.id), eval.shown.map { it.id })
        assertEquals(0, eval.matchCount)
        assertEquals(listOf("Daan"), eval.missingPeople)
        assertEquals("Daan is no longer in People", eval.unavailableReason)

        // Current name from nameOf wins over nameWhenPicked, as for included people.
        val renamedEval = LivingAlbumEvaluator.evaluate(
            catalogue = catalogue,
            rule = LivingRule(excludedPeople = listOf(daan)),
            personUris = emptyMap(),
            pins = emptyList(),
            excluded = emptyList(),
            nameOf = { if (it == daan.key) "Daan K." else null }
        )
        assertTrue(renamedEval.shown.isEmpty())
        assertEquals(listOf("Daan K."), renamedEval.missingPeople)
        assertEquals("Daan K. is no longer in People", renamedEval.unavailableReason)

        // Same person in both lists is reported once.
        val duplicated = LivingAlbumEvaluator.evaluate(
            catalogue = catalogue,
            rule = LivingRule(people = listOf(daan), excludedPeople = listOf(daan)),
            personUris = emptyMap(),
            pins = emptyList(),
            excluded = emptyList()
        )
        assertEquals(listOf("Daan"), duplicated.missingPeople)
        assertEquals("Daan is no longer in People", duplicated.unavailableReason)

        // Both an included person and a left-out person missing -> plural message with both names.
        val bothMissing = LivingAlbumEvaluator.evaluate(
            catalogue = catalogue,
            rule = milaNotDaan,
            personUris = emptyMap(),
            pins = emptyList(),
            excluded = emptyList()
        )
        assertEquals(listOf("Mila", "Daan"), bothMissing.missingPeople)
        assertEquals("Mila, Daan are no longer in People", bothMissing.unavailableReason)
    }

    @Test
    fun codecRoundTripsNotPeopleAndNotFoldersAndRefusesDamagedRules() {
        val rule = LivingRule(
            people = listOf(mila, bo),
            peopleMode = SearchPeopleMode.EITHER,
            dateWindow = SearchDateWindow(1_000L, 5_000L),
            folders = listOf(LivingRuleFolder("Pictures/Beach/", "external_primary")),
            category = SearchQuickFacet.FAVOURITES,
            mediaKind = SearchMediaKind.PHOTOS,
            excludedPeople = listOf(daan),
            excludedFolders = listOf(LivingRuleFolder("WhatsApp/Media/", "external_primary"))
        )
        val encoded = LivingRuleCodec.encode(rule)
        assertEquals(LivingRule.VERSION, encoded.getInt("v"))
        val kinds = (0 until encoded.getJSONArray("conditions").length()).map {
            encoded.getJSONArray("conditions").getJSONObject(it).getString("kind")
        }
        assertTrue("not-people" in kinds)
        assertTrue("not-folders" in kinds)
        assertEquals(rule, LivingRuleCodec.decodeText(encoded.toString()))

        val onlyExcludes = LivingRule(
            excludedPeople = listOf(daan),
            excludedFolders = listOf(LivingRuleFolder("WhatsApp/Media/", "external_primary"))
        )
        assertEquals(onlyExcludes, LivingRuleCodec.decodeText(LivingRuleCodec.encodeText(onlyExcludes)))

        // Damaged rules fail with their reason.
        val repeatPeople = assertThrows(IllegalArgumentException::class.java) {
            LivingRuleCodec.decodeText(
                """{"v":1,"conditions":[{"kind":"not-people","people":[{"key":"p1","name":"A"}]},{"kind":"not-people","people":[{"key":"p2","name":"B"}]}]}"""
            )
        }
        assertTrue(repeatPeople.message!!.contains("not-people"))

        val repeatFolders = assertThrows(IllegalArgumentException::class.java) {
            LivingRuleCodec.decodeText(
                """{"v":1,"conditions":[{"kind":"not-folders","folders":[{"path":"A/","volume":"external_primary"}]},{"kind":"not-folders","folders":[{"path":"B/","volume":"external_primary"}]}]}"""
            )
        }
        assertTrue(repeatFolders.message!!.contains("not-folders"))

        val missingVolume = assertThrows(IllegalArgumentException::class.java) {
            LivingRuleCodec.decodeText(
                """{"v":1,"conditions":[{"kind":"not-folders","folders":[{"path":"WhatsApp/Media/"}]}]}"""
            )
        }
        assertTrue(missingVolume.message!!.contains("volume"))

        val blankKey = assertThrows(IllegalArgumentException::class.java) {
            LivingRuleCodec.decodeText(
                """{"v":1,"conditions":[{"kind":"not-people","people":[{"key":"  ","name":"Blank"}]}]}"""
            )
        }
        assertTrue(blankKey.message!!.contains("blank key"))

        // LivingRule constructor also refuses a volume-less excluded folder.
        assertThrows(IllegalArgumentException::class.java) {
            LivingRule(excludedFolders = listOf(LivingRuleFolder("WhatsApp/Media/", null)))
        }
    }

    @Test
    fun oldRuleWithoutExclusionsIsWrittenByteForByteAsToday() {
        val slice1 = LivingRule(
            people = listOf(mila, daan),
            peopleMode = SearchPeopleMode.TOGETHER,
            dateWindow = SearchDateWindow(1_000L, 2_000L)
        )
        assertEquals(
            """{"v":1,"conditions":[{"kind":"people","mode":"together","people":[{"key":"person-mila","name":"Mila"},{"key":"person-daan","name":"Daan"}]},{"kind":"dates","startMillis":1000,"endMillis":2000}]}""",
            LivingRuleCodec.encodeText(slice1)
        )

        val slice2 = LivingRule(
            people = listOf(mila),
            peopleMode = SearchPeopleMode.EITHER,
            folders = listOf(
                LivingRuleFolder("Pictures/Beach/", "external_primary"),
                LivingRuleFolder("Download/", null)
            ),
            category = SearchQuickFacet.FAVOURITES,
            mediaKind = SearchMediaKind.VIDEOS
        )
        assertEquals(
            """{"v":1,"conditions":[{"kind":"people","mode":"either","people":[{"key":"person-mila","name":"Mila"}]},{"kind":"folders","folders":[{"path":"Pictures\/Beach\/","volume":"external_primary"},{"path":"Download\/"}]},{"kind":"category","id":"favourites"},{"kind":"media","media":"videos"}]}""",
            LivingRuleCodec.encodeText(slice2)
        )
    }

    @Test
    fun unknownConditionKindAlongsideExclusionsStillTurnsUnavailable() {
        val raw = """{"v":1,"conditions":[{"kind":"not-people","people":[{"key":"person-daan","name":"Daan"}]},{"kind":"not-folders","folders":[{"path":"WhatsApp/Media/","volume":"external_primary"}]},{"kind":"scenes","ids":["water"]}]}"""
        val decoded = LivingRuleCodec.decodeText(raw)
        assertEquals(listOf(daan), decoded.excludedPeople)
        assertEquals(listOf(LivingRuleFolder("WhatsApp/Media/", "external_primary")), decoded.excludedFolders)
        assertEquals(1, decoded.unsupported.size)

        // Preserved verbatim on re-encode.
        val redecoded = LivingRuleCodec.decodeText(LivingRuleCodec.encodeText(decoded))
        assertEquals(decoded, redecoded)

        // Evaluator marks it unavailable and never matches everything.
        val eval = LivingAlbumEvaluator.evaluate(
            catalogue = catalogue,
            rule = decoded,
            personUris = mapOf(daan.key to setOf(beach2.uri)),
            pins = listOf(cam1),
            excluded = emptyList()
        )
        assertNotNull(eval.unavailableReason)
        assertEquals(0, eval.matchCount)
        assertEquals(listOf(cam1.id), eval.shown.map { it.id })
    }

    @Test
    fun livingRuleFromSearchCarriesExclusionsAndNeverDiffersFromSearch() {
        val uris = mapOf(
            mila.key to setOf(cam1.uri, beach2.uri, waPrimary3.uri),
            daan.key to setOf(beach2.uri, waSd4.uri),
            bo.key to setOf(cam5.uri, waSd4.uri, beach6.uri)
        )
        val names = mapOf(mila.key to "Mila", daan.key to "Daan", bo.key to "Bo")
        val waPrimary = SearchAlbumLocation("external_primary", "WhatsApp/Media/")
        val beachLoc = SearchAlbumLocation("external_primary", "Pictures/Beach/")

        val cases = listOf(
            LocalSearchFacets(excludedAlbumLocations = setOf(waPrimary)),
            LocalSearchFacets(excludedNativePersonKeys = setOf(daan.key)),
            LocalSearchFacets(albumLocations = setOf(beachLoc, waPrimary), excludedAlbumLocations = setOf(waPrimary)),
            LocalSearchFacets(albumLocations = setOf(waPrimary), excludedAlbumLocations = setOf(waPrimary)),
            LocalSearchFacets(nativePersonKeys = setOf(mila.key), excludedNativePersonKeys = setOf(daan.key)),
            LocalSearchFacets(
                nativePersonKeys = setOf(mila.key, bo.key),
                peopleMode = SearchPeopleMode.EITHER,
                excludedNativePersonKeys = setOf(daan.key),
                excludedAlbumLocations = setOf(waPrimary)
            )
        )

        cases.forEach { facets ->
            val searched = searchWithFacets(
                media = catalogue,
                people = emptyList(),
                filters = facets,
                mediaVolumeOf = { it.volumeName },
                nativePersonUris = uris
            )
            val rule = livingRuleFromSearch(facets, names::get)!!
            val evaluated = LivingAlbumEvaluator.evaluate(catalogue, rule, uris, emptyList(), emptyList())
            assertNull(evaluated.unavailableReason)
            assertEquals("rule matches search for $facets", searched.map { it.uri }, evaluated.shown.map { it.uri })

            // Round-trip through codec still produces the exact same photos.
            val stored = LivingRuleCodec.decodeText(LivingRuleCodec.encodeText(rule))
            val evaluatedAfterStore = LivingAlbumEvaluator.evaluate(catalogue, stored, uris, emptyList(), emptyList())
            assertEquals("stored rule matches search for $facets", searched.map { it.uri }, evaluatedAfterStore.shown.map { it.uri })
        }

        // Scoped on Mila's page with left-out Daan and left-out WhatsApp.
        val scopedFacets = LocalSearchFacets(
            excludedNativePersonKeys = setOf(daan.key),
            excludedAlbumLocations = setOf(waPrimary)
        )
        val scopedRule = livingRuleFromSearch(scopedFacets, names::get, scope = mila)!!
        assertEquals(listOf(mila), scopedRule.people)
        assertEquals(listOf(daan), scopedRule.excludedPeople)
        assertEquals(listOf(LivingRuleFolder("WhatsApp/Media/", "external_primary")), scopedRule.excludedFolders)
        val scopedSearch = searchWithFacets(
            media = catalogue,
            people = emptyList(),
            filters = scopedFacets.copy(nativePersonKeys = setOf(mila.key)),
            mediaVolumeOf = { it.volumeName },
            nativePersonUris = uris
        )
        val scopedEval = LivingAlbumEvaluator.evaluate(catalogue, scopedRule, uris, emptyList(), emptyList())
        assertEquals(listOf(cam1.uri), scopedSearch.map { it.uri })
        assertEquals(scopedSearch.map { it.uri }, scopedEval.shown.map { it.uri })

        // Typed words still keep livingRuleFromSearch null even with exclusions present.
        assertNull(
            livingRuleFromSearch(
                LocalSearchFacets(text = "holiday", excludedAlbumLocations = setOf(waPrimary)),
                names::get
            )
        )
    }
}
