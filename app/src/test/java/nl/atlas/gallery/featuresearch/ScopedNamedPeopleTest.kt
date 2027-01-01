package nl.atlas.gallery.featuresearch

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.PersonEntry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** FIND-COMBO-3 (#1920): people named in Atlas as chips, a page's own identity and the counts. Synthetic data. */
class ScopedNamedPeopleTest {
    private fun photo(id: Long, folder: String, video: Boolean = false) = MediaRecord(id,
        "content://media/external/${if (video) "video" else "images"}/media/$id", "p$id", folder, 1_000L + id, 42, video)

    private val harbour = "Pictures/Harbour/"
    private val a = photo(1, harbour)
    private val b = photo(2, harbour)
    private val clip = photo(3, harbour, video = true)
    private val c = photo(4, "Pictures/Hills/")
    private val screen = listOf(c, clip, b, a)
    private val ada = SearchPerson("k-ada", "Ada Lovelace")
    private val adam = SearchPerson("k-adam", "Adam Smith")
    private val none = LocalSearchFacets()

    @Test fun aNamedPersonIsOfferedOnlyWithAPhotoOnThisScreen() {
        val elsewhere = "content://media/external/images/media/99"
        val offered = scopedFacetSuggestions(screen, emptyList(), none, "ada",
            named = listOf(adam to setOf(elsewhere), ada to setOf(a.uri, clip.uri, elsewhere)))
        assertEquals(listOf("k-ada"), offered.map { it.source.personKey })
        assertEquals("only what this screen holds is counted", SuggestionInside(1, 1, cover = clip), offered.single().inside)
        assertEquals("1 photo and 1 video", suggestionCount(offered.single().inside!!, Locale.ENGLISH))
    }

    @Test fun peopleWithoutAPhotoHereDoNotCrowdOutTheOneWhoHasOne() {
        val many = (1..8).map { SearchPerson("k-$it", "Ada $it") to emptySet<String>() }
        val offered = scopedFacetSuggestions(screen, emptyList(), none, "ada", named = many + (ada to setOf(b.uri)))
        assertEquals(listOf("k-ada"), offered.map { it.source.personKey })
    }

    @Test fun theChipNarrowsIsNamedAndRestoresTheSetWhenRemoved() {
        val uris = mapOf("k-ada" to setOf(a.uri, c.uri))
        val source = scopedFacetSuggestions(screen, emptyList(), none, "ada", named = listOf(ada to uris.getValue("k-ada")))
            .single().source
        val chosen = none.withSuggestion(source)
        assertTrue(chosen.hasScopedChips())
        fun shown(facets: LocalSearchFacets) =
            scopedMediaMatches(screen, screen, emptyList(), "", facets = facets, nativePersonUris = uris)
        assertEquals(listOf(c, a), shown(chosen))
        val harbourLeft = scopedFacetSuggestions(screen, emptyList(), chosen, "harb",
            left = scopedLeft(screen, emptyList(), chosen, uris)).single()
        assertEquals("only Ada's photo in Harbour is left", 1, harbourLeft.inside!!.photos)
        val inHarbour = chosen.withSuggestion(harbourLeft.source)
        assertEquals(listOf(a), shown(inHarbour))
        val chips = scopedFacetChips(inHarbour, emptyList(), named = listOf(ada))
        assertEquals(listOf("Harbour" to "Album", "Ada Lovelace" to "Person"), chips.map { it.label to it.kindLabel })
        val restored = chips.fold(inHarbour) { facets, chip -> chip.remove(facets) }
        assertFalse(restored.hasScopedChips())
        assertEquals(screen, shown(restored))
        assertTrue("a chosen person is not offered again",
            ScopedNamedPeople(listOf(ada), { null }).matching("ada", chosen).isEmpty())
    }

    @Test fun matchingPutsTheNameThatStartsWithTheWordsFirstAndReadsFewStores() {
        val roster = (1..40).map { SearchPerson("m-$it", "Lady Ada $it") } + ada + SearchPerson("k-b", "Bo")
        val found = ScopedNamedPeople(roster, { null }).matching("ada", none, limit = 8)
        assertEquals(8, found.size)
        assertEquals("k-ada", found.first().key)
        assertTrue(ScopedNamedPeople(roster, { null }).matching("  ", none).isEmpty())
    }

    /** A small album and a large roster: most names that match have no photo here. */
    @Test fun theOneWithAPhotoHereIsFoundBehindManyWhoHaveNone() = runBlocking {
        val elsewhere = setOf("content://media/external/images/media/99")
        val roster = (1..60).map { SearchPerson("m-$it", "Ada $it") } + SearchPerson("z", "Zeta Ada") +
            (1..20).map { SearchPerson("n-$it", "Zz Ada $it") }
        val asked = ArrayList<String>()
        val people = ScopedNamedPeople(roster, { key -> synchronized(asked) { asked.add(key) }
            if (key == "z" || key.startsWith("n-")) setOf(b.uri) else elsewhere })
        val suggester = ScopedSuggester(screen, emptyList(), none, people)
        val offered = suggester.suggestions("ada")
        assertEquals("the best six who are on a photo here", MAX_SCOPED_SUGGESTIONS, offered.size)
        assertEquals("z", offered.first().source.personKey)
        assertEquals("it stops at enough", 60 + MAX_SCOPED_SUGGESTIONS, asked.size)
        // The next letter asks nobody a second time; an emptied field starts over.
        suggester.suggestions("ada ")
        suggester.suggestions("ad")
        assertEquals(asked.distinct(), asked)
        assertEquals(emptyList<SearchSuggestion>(), suggester.suggestions(""))
        suggester.suggestions("zeta")
        assertEquals(2, asked.count { it == "z" })
    }

    @Test fun aStoreThatCannotAnswerNowIsAskedAgainWithTheNextLetter() = runBlocking {
        var readable = false
        val people = ScopedNamedPeople(listOf(ada), { if (readable) setOf(a.uri) else null })
        val suggester = ScopedSuggester(screen, emptyList(), none, people)
        assertTrue(suggester.suggestions("ad").isEmpty())
        readable = true
        assertEquals(listOf("k-ada"), suggester.suggestions("ada").map { it.source.personKey })
    }

    @Test fun eachCountIsWhatItsChipLeavesNextToTheOthers() = runBlocking {
        val uris = mapOf("k-ada" to setOf(a.uri, c.uri), "k-adam" to setOf(b.uri, c.uri))
        val people = ScopedNamedPeople(listOf(ada, adam), uris::get)
        val mila = PersonEntry(7L, "Mila", setOf(a.absolutePath, b.absolutePath))
        val album = { path: String -> SearchAlbumLocation("external", path) }
        val chosen = listOf(
            none.copy(nativePersonKeys = setOf("k-ada")),
            none.copy(nativePersonKeys = setOf("k-ada"), albumLocations = setOf(album(harbour))),
            none.copy(confirmedPersonIds = setOf(7L)),
            none.copy(albumLocations = setOf(album("Pictures/Hills/"))),
            none.copy(nativePersonKeys = setOf("k-ada"), confirmedPersonIds = setOf(7L), peopleMode = SearchPeopleMode.EITHER),
            none.copy(dateWindow = SearchDateWindow(42L, 43L)))
        var offeredAtAll = 0
        for (chips in chosen) for (typed in listOf("ada", "mila", "harbour", "hills")) {
            val before = scopedMediaMatches(screen, screen, listOf(mila), "", facets = chips, nativePersonUris = uris)
            val offered = ScopedSuggester(screen, listOf(mila), chips, people).suggestions(typed)
            for (one in offered) {
                val after = scopedMediaMatches(screen, screen, listOf(mila), "",
                    facets = chips.withSuggestion(one.source), nativePersonUris = uris)
                // Albums add up and so do people under Either: there the row counts its own share.
                val adds = if (one.source.kind == SearchSuggestionKind.ALBUM) chips.albumLocations.isNotEmpty()
                    else chips.peopleMode == SearchPeopleMode.EITHER
                val inside = one.inside!!
                assertTrue("$typed under $chips", inside.photos + inside.videos > 0)
                if (adds) assertTrue(after.containsAll(before))
                else assertEquals("$typed under $chips", after.size, inside.photos + inside.videos)
                assertTrue(one.inside!!.cover in after)
                offeredAtAll++
            }
            // Whoever is left out would leave the page empty.
            for (person in listOf(ada, adam)) if (typed == "ada" && person.key !in chips.nativePersonKeys &&
                offered.none { it.source.personKey == person.key })
                assertTrue(scopedMediaMatches(screen, screen, listOf(mila), "", nativePersonUris = uris,
                    facets = chips.copy(nativePersonKeys = chips.nativePersonKeys + person.key)).isEmpty())
        }
        assertTrue("$offeredAtAll", offeredAtAll > 10)
    }

    @Test fun aPageNeverOffersWhatItAlreadyIs() {
        val mila = PersonEntry(7L, "Mila Harbour", setOf(a.absolutePath))
        val onAlbum = scopedFacetSuggestions(screen, listOf(mila), none, "harbour",
            own = ScopedOwn(album = SearchAlbumLocation("external", harbour)))
        assertEquals(listOf(SearchSuggestionKind.CONFIRMED_PERSON), onAlbum.map { it.source.kind })
        val onHerPage = scopedFacetSuggestions(screen, listOf(mila), none, "harbour", own = ScopedOwn(personId = 7L))
        assertEquals(listOf(SearchSuggestionKind.ALBUM), onHerPage.map { it.source.kind })
    }

    @Test fun theCountIsWhatTheChipWillShow() {
        val twin = photo(5, harbour).copy(name = a.name) // the same path as a: neither proves a reviewed photo
        val withTwin = screen + twin
        val mila = PersonEntry(7L, "Mila", setOf(a.absolutePath, b.absolutePath, clip.absolutePath))
        for (typed in listOf("mila", "harbour", "hills")) {
            val offered = scopedFacetSuggestions(withTwin, listOf(mila), none, typed).single()
            val shown = scopedMediaMatches(withTwin, withTwin, listOf(mila), "", facets = none.withSuggestion(offered.source))
            assertEquals(typed, shown.count { !it.isVideo } to shown.count { it.isVideo },
                offered.inside!!.photos to offered.inside!!.videos)
            assertEquals(typed, shown.first(), offered.inside!!.cover)
        }
    }
}
