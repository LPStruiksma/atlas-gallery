package nl.atlas.gallery.featuresearch

import nl.atlas.gallery.MediaRecord
import nl.atlas.gallery.featurecollections.LivingRulePerson
import nl.atlas.gallery.featurecollections.livingRuleFromSearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** PEOPLE-FILTER-1 (#2528): the faces and the kind narrow the page's own list, and the row offers no dead end. */
class PageFilterTest {
    private fun item(id: Long, video: Boolean = false) = MediaRecord(id, "content://atlas.test/2528/$id", "Still $id",
        "DCIM/Camera/", 1_000L, 1_760_000_000_000L - id, isVideo = video)

    private val page = listOf(item(1), item(2), item(3, video = true), item(4), item(5, video = true))
    private val onPhoto = mapOf(1 to "abc", 2 to "ab", 3 to "ab", 4 to "ac", 5 to "a")
        .map { (id, who) -> "content://atlas.test/2528/$id" to who.map { it.toString() }.toSet() }.toMap()
    private val names = mapOf("a" to "Ada", "b" to "Bo", "c" to "Mila")

    private fun filter(filter: PageFilter, who: Map<String, Set<String>>? = onPhoto) =
        filterPage(page, filter, who, names, own = "a")

    private fun FilteredPage.ids() = items?.map { it.id }

    @Test fun withoutAChoiceThePageIsItsOwnList() {
        val all = filter(PageFilter())
        assertSame(page, all.items)
        assertEquals(listOf(PageFace("b", "Bo", 3), PageFace("c", "Mila", 2)), all.faces)
        assertTrue(all.mixed)
    }

    @Test fun eachFaceMoreLeavesThePhotosWithAllOfThem() {
        val bo = PageFilter().toggled("b")
        assertEquals(listOf(1L, 2L, 3L), filter(bo).ids())
        assertEquals(listOf(1L), filter(bo.toggled("c")).ids())
        assertEquals(PageFilter(), bo.toggled("b"))
    }

    @Test fun kindsAndFacesNarrowTogether() {
        assertEquals(listOf(3L, 5L), filter(PageFilter(kind = SearchMediaKind.VIDEOS)).ids())
        assertEquals(listOf(1L, 2L), filter(PageFilter(setOf("b"), SearchMediaKind.PHOTOS)).ids())
    }

    @Test fun aFaceWithoutAPhotoInWhatIsLeftGoesAndAChosenOneStays() {
        assertEquals(listOf("b"), filter(PageFilter(kind = SearchMediaKind.VIDEOS)).faces.map { it.key })
        val none = filter(PageFilter(setOf("c"), SearchMediaKind.VIDEOS))
        assertEquals(emptyList<Long>(), none.ids())
        assertEquals("the way back stays", listOf(PageFace("c", "Mila", 0)), none.faces)
    }

    @Test fun theSamePhotosAreTheSameList() {
        val bo = PageFilter(setOf("b"))
        val before = filter(bo).items
        val more = onPhoto + ("content://atlas.test/2528/4" to setOf("a"))
        assertSame("the grid keeps its layout", before, filterPage(page, bo, more, names, "a", before).items)
        assertEquals(listOf(1L), filterPage(page, PageFilter(setOf("b", "c")), more, names, "a", before).ids())
    }

    @Test fun aTapDoesNotChangeTheOrderOfTheFaces() {
        assertEquals(listOf("b", "c"), filter(PageFilter(setOf("c"))).faces.map { it.key })
    }

    @Test fun beforeFacesAreKnownOnlyAFaceChoiceWaits() {
        assertNull(filter(PageFilter(setOf("b")), who = null).items)
        assertEquals(listOf(3L, 5L), filter(PageFilter(kind = SearchMediaKind.VIDEOS), who = null).ids())
        assertSame(page, filter(PageFilter(), who = null).items)
    }

    @Test fun somebodyWithoutANameIsNotInTheRow() {
        val stranger = onPhoto.mapValues { it.value + "nobody" }
        assertEquals(listOf("b", "c"), filterPage(page, PageFilter(), stranger, names, "a").faces.map { it.key })
    }

    @Test fun aLivingAlbumMeansWhatThePageShows() {
        val ada = LivingRulePerson("a", "Ada")
        fun rule(search: LocalSearchFacets, filter: PageFilter) =
            search.narrowedBy(filter)?.let { livingRuleFromSearch(it, names::get, ada) }
        val both = checkNotNull(rule(LocalSearchFacets(), PageFilter(setOf("b"), SearchMediaKind.VIDEOS)))
        assertEquals(listOf("a", "b"), both.people.map { it.key })
        assertEquals(SearchPeopleMode.TOGETHER, both.peopleMode)
        assertEquals(SearchMediaKind.VIDEOS, both.mediaKind)
        assertNull("Bo or Mila, and somebody else, is no single rule", LocalSearchFacets(
            nativePersonKeys = setOf("b", "c"), peopleMode = SearchPeopleMode.EITHER).narrowedBy(PageFilter(setOf("d"))))
        assertNull("photos among the videos", LocalSearchFacets(kind = SearchMediaKind.PHOTOS)
            .narrowedBy(PageFilter(kind = SearchMediaKind.VIDEOS)))
    }

    @Test fun closingTheSearchLeavesTheChoicesOfThePage() {
        val search = ScopedSearchState("beach").apply { filter = PageFilter(setOf("b")) }
        search.clear()
        assertEquals(PageFilter(setOf("b")), search.filter)
        assertEquals("the faces of the page do not open the search field", false, search.active)
    }
}
