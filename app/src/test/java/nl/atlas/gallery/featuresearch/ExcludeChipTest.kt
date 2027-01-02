package nl.atlas.gallery.featuresearch

import nl.atlas.gallery.LIVING_FROM_SEARCH
import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurecollections.LivingAlbumEvaluator
import nl.atlas.gallery.featurecollections.LivingRuleCodec
import nl.atlas.gallery.featurecollections.livingAlbumNameFor
import nl.atlas.gallery.featurecollections.livingRuleChips
import nl.atlas.gallery.featurecollections.livingRuleFromSearch
import nl.atlas.gallery.livingFromSearchSheet
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** SAVED-1B (#578): what turning a chip does to the search, to what it finds and to the album saved from it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ExcludeChipTest {
    private val harbour = SearchAlbumLocation("external_primary", "Pictures/Harbour/")
    private val card = SearchAlbumLocation("1a2b-3c4d", "Pictures/Harbour/")
    private val named = listOf(SearchPerson("ada", "Ada"), SearchPerson("bo", "Bo"))

    private fun photo(id: Long, folder: String) = MediaRecord(id, "content://media/external_primary/images/media/$id",
        "p$id.jpg", folder, 42L, 1_700_000_000_000L - id, false, volumeName = "external_primary")
    private val photos = (1L..4L).map { photo(it, "Pictures/Harbour/") } + (5L..8L).map { photo(it, "Pictures/Hills/") }
    /** Ada on 1, 2, 5 and 6; Bo on 2 and 6. */
    private val uris = mapOf("ada" to setOf(1L, 2L, 5L, 6L), "bo" to setOf(2L, 6L))
        .mapValues { (_, ids) -> photos.filter { it.id in ids }.mapTo(HashSet()) { it.uri } }

    private fun chips(facets: LocalSearchFacets) = scopedFacetChips(facets, emptyList(), named = named)
    private fun found(facets: LocalSearchFacets, uris: Map<String, Set<String>> = this.uris) =
        scopedMediaMatches(photos, photos, emptyList(), "", facets = facets, nativePersonUris = uris).map { it.id }

    @Test fun anAlbumChipTurnsAndTurnsBackAndGoes() {
        val asked = LocalSearchFacets(albumLocations = setOf(harbour))
        assertEquals(listOf(1L, 2L, 3L, 4L), found(asked))
        val out = chips(asked).single().turn!!(asked)
        assertEquals(LocalSearchFacets(excludedAlbumLocations = setOf(harbour)), out)
        assertEquals(listOf(5L, 6L, 7L, 8L), found(out))
        val chip = chips(out).single()
        assertTrue(chip.leftOut)
        assertEquals("Harbour", chip.label)
        assertEquals(asked, chip.turn!!(out))
        assertEquals(LocalSearchFacets(), chip.remove(out))
        assertTrue("what is left out keeps the search open", out.hasScopedChips())
        assertFalse(chip.remove(out).hasScopedChips())
    }

    @Test fun twoPeopleOfWhomOneIsLeftOut() {
        val either = LocalSearchFacets(nativePersonKeys = setOf("ada", "bo"), peopleMode = SearchPeopleMode.EITHER)
        val out = chips(either).single { it.label == "Bo" }.turn!!(either)
        assertEquals("one person has no Together or Either", LocalSearchFacets(nativePersonKeys = setOf("ada"),
            excludedNativePersonKeys = setOf("bo")), out)
        assertEquals(listOf(1L, 5L), found(out))
        assertEquals(listOf("Ada" to false, "Bo" to true), chips(out).map { it.label to it.leftOut })
    }

    @Test fun twoAlbumsOfOneNameStillSayWhichIsLeftOut() {
        val facets = LocalSearchFacets(albumLocations = setOf(harbour), excludedAlbumLocations = setOf(card))
        assertEquals(setOf("Harbour · Device storage" to false, "Harbour · Storage 1a2b-3c4d" to true),
            chips(facets).map { it.label to it.leftOut }.toSet())
    }

    @Test fun onlyAlbumsAndPeopleNamedInAtlasTurn() {
        val facets = LocalSearchFacets(confirmedPersonIds = setOf(7L), dateWindow = SearchDateWindow(1L, 10L),
            groupIds = setOf("group:name:ada"), placeIds = setOf("place:1:Paris"))
        assertEquals(4, chips(facets).size)
        chips(facets).forEach { assertNull(it.label, it.turn) }
    }

    @Test fun askingForWhatWasLeftOutTakesItBackIn() {
        val out = LocalSearchFacets(excludedNativePersonKeys = setOf("bo"), excludedAlbumLocations = setOf(harbour))
        assertEquals(LocalSearchFacets(nativePersonKeys = setOf("bo"), excludedAlbumLocations = setOf(harbour)),
            out.withSuggestion(SearchSuggestionSource(SearchSuggestionKind.CONFIRMED_PERSON, "Bo", personKey = "bo")))
        assertEquals(LocalSearchFacets(excludedNativePersonKeys = setOf("bo"), albumLocations = setOf(harbour)),
            out.withSuggestion(SearchSuggestionSource(SearchSuggestionKind.ALBUM, "Harbour",
                albumRelativePath = harbour.relativePath, albumVolume = harbour.volumeName)))
        assertSame(out, out.chosenNotLeftOut())
    }

    /** People turned off while a search leaves Bo out: his photos may not come back by themselves. */
    @Test fun withoutKnowingTheirPhotosNothingIsShown() {
        val out = LocalSearchFacets(excludedNativePersonKeys = setOf("bo"))
        val known = runBlocking { ScopedNamedPeople(named, { uris[it] }).awaitPhotos(out) }
        assertEquals(listOf(1L, 3L, 4L, 5L, 7L, 8L), found(out, known))
        val unknown = runBlocking { ScopedNamedPeople(named, { null }).awaitPhotos(out) }
        assertEquals(emptyList<Long>(), found(out, unknown))
    }

    @Test fun somebodyWhoIsGoneIsNotLeftOutAnyMore() {
        val search = ScopedSearchState()
        search.facets = LocalSearchFacets(nativePersonKeys = setOf("ada"), excludedNativePersonKeys = setOf("bo"))
        search.follow(ScopedNamedPeople(named, { null }, roster = NamedRoster.PENDING))
        assertEquals(setOf("bo"), search.facets.excludedNativePersonKeys)
        search.follow(ScopedNamedPeople(named, { null }))
        assertEquals(setOf("bo"), search.facets.excludedNativePersonKeys)
        assertEquals("the chip keeps the name", "Bo",
            search.chipNames(emptyList()).single { it.key == "bo" }.name)
        search.follow(ScopedNamedPeople(named.take(1), { null }))
        assertEquals(LocalSearchFacets(nativePersonKeys = setOf("ada")), search.facets)
    }

    /** People off is not "Bo was forgotten": his chip, and with it his photos, would otherwise change unasked. */
    @Test fun whoIsLeftOutStaysSoWhilePeopleIsOff() {
        val search = ScopedSearchState()
        search.facets = LocalSearchFacets(nativePersonKeys = setOf("ada"), excludedNativePersonKeys = setOf("bo"))
        search.follow(ScopedNamedPeople(named, { null }))
        val off = ScopedNamedPeople(emptyList(), { null }, roster = NamedRoster.OFF)
        search.follow(off)
        assertEquals(LocalSearchFacets(excludedNativePersonKeys = setOf("bo")), search.facets)
        assertEquals("Bo", search.chipNames(off.named).single().name)
        search.follow(ScopedNamedPeople(named, { null }))
        assertEquals("on again", setOf("bo"), search.facets.excludedNativePersonKeys)
        search.follow(ScopedNamedPeople(named.take(1), { null }))
        assertEquals("forgotten", LocalSearchFacets(), search.facets)
    }

    @Test fun anAlbumSavedFromItLeavesTheSameOut() {
        val facets = LocalSearchFacets(nativePersonKeys = setOf("ada"), excludedNativePersonKeys = setOf("bo"),
            excludedAlbumLocations = setOf(harbour))
        val names = named.associate { it.key to it.name }
        val rule = LivingRuleCodec.decodeText(LivingRuleCodec.encodeText(livingRuleFromSearch(facets, { null })!!))
        assertEquals(facets, rule.toSearchFacets())
        assertEquals(listOf(5L), found(rule.toSearchFacets()))
        assertEquals(listOf("Ada", "Not Bo", "Not Harbour"), livingRuleChips(rule, names::get, combinePeople = true).map { it.label })
        assertEquals("Ada · Not Bo · Not Harbour", livingAlbumNameFor(rule, names::get))
        // Picked in the rule after all: then it is not left out any more.
        assertEquals(emptyList<Any>(), rule.withPerson(rule.excludedPeople.single()).excludedPeople)
        assertEquals(emptyList<Any>(), rule.withFolder(rule.excludedFolders.single()).excludedFolders)
    }

    /** The name that is kept is all an album has to say once the person has left People. */
    @Test fun anAlbumSavedFromItStillNamesWhoIsLeftOutWhenTheyAreGone() {
        val facets = LocalSearchFacets(nativePersonKeys = setOf("ada"), excludedNativePersonKeys = setOf("bo"))
        val names = named.associate { it.key to it.name }
        val sheet = livingFromSearchSheet(livingRuleFromSearch(facets, names::get))!!
        assertFalse("no name in saved state: $sheet", names.values.any { it in sheet })
        // As the sheet fills them in again, and as the album keeps them.
        val rule = LivingRuleCodec.decodeText(sheet.removePrefix(LIVING_FROM_SEARCH))
            .withPeopleNamed { names[it.key] ?: it.nameWhenPicked }
        val kept = LivingRuleCodec.decodeText(LivingRuleCodec.encodeText(rule))
        assertEquals(listOf("Ada", "Not Bo"), livingRuleChips(kept, { null }, combinePeople = true).map { it.label })
        assertEquals("Bo is no longer in People", LivingAlbumEvaluator.evaluate(photos, kept,
            personUris = uris - "bo", pins = emptyList(), excluded = emptyList()).unavailableReason)
    }
}
