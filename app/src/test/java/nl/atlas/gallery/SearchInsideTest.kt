package nl.atlas.gallery

import kotlinx.coroutines.runBlocking
import nl.atlas.gallery.featurealbums.AlbumMediaFilter
import nl.atlas.gallery.featurealbums.AlbumSummary
import nl.atlas.gallery.featurecollections.AlbumEntry
import nl.atlas.gallery.featurecollections.AtlasCollection
import nl.atlas.gallery.featurecollections.CollectionKind
import nl.atlas.gallery.featurecollections.CollectionsSnapshot
import nl.atlas.gallery.featurecollections.LedgerCounts
import nl.atlas.gallery.featureface.search.FaceMatchTier
import nl.atlas.gallery.featurepeopleui.PersonPageTarget
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.NamedRoster
import nl.atlas.gallery.featuresearch.ScopedNamedPeople
import nl.atlas.gallery.featuresearch.ScopedSearchState
import nl.atlas.gallery.featuresearch.SearchAlbumLocation
import nl.atlas.gallery.featuresearch.SearchPerson
import nl.atlas.gallery.featuresearch.face.FaceSearchHit
import nl.atlas.gallery.featuresearch.face.FaceSearchState
import nl.atlas.gallery.featuresearch.visual.FindSimilarProblem
import nl.atlas.gallery.featuresearch.visual.FindSimilarReference
import nl.atlas.gallery.featuresearch.visual.FindSimilarState
import nl.atlas.gallery.featuresearch.visual.SimilarHit
import nl.atlas.gallery.featurevisual.search.VisualHit
import nl.atlas.gallery.featurevisual.search.VisualMatchBand
import nl.atlas.gallery.featurevisual.search.VisualQueryResult
import nl.atlas.gallery.featurevisual.search.VisualQueryStatus
import nl.atlas.gallery.featurevisual.store.VisualMedia
import nl.atlas.gallery.testkit.FakePeople
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** FIND-2 (#181): which photos each screen holds, which results it shows, and the pages without results. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
internal class SearchInsideTest {
    @get:Rule val people = FakePeople()

    private fun item(id: Long, folder: String, video: Boolean = false, volume: String = "external") = MediaRecord(id,
        "content://media/$volume/${if (video) "video" else "images"}/media/$id", "p$id.${if (video) "mp4" else "jpg"}",
        folder, 42L, 1_700_000_000_000L - id * 86_400_000L, video, volumeName = volume)

    private val harbour = listOf(item(1, HARBOUR), item(2, HARBOUR, video = true), item(3, HARBOUR))
    private val hills = listOf(item(4, HILLS), item(5, HILLS))
    private val card = item(6, HARBOUR, volume = "1a2b-3c4d")
    private val library = harbour + hills + card
    private val mila = PersonEntry(7L, "Mila", setOf(harbour[2].absolutePath))
    private val adas = setOf(harbour[0].uri, hills[1].uri)

    private fun sources(
        photos: List<MediaRecord>? = library,
        /** What Pictures shows of them. */
        pictures: List<MediaRecord>? = photos,
        named: ScopedNamedPeople = ScopedNamedPeople(listOf(SearchPerson("ada", "Ada")), { adas }),
        albums: List<AlbumEntry>? = emptyList()
    ) = SearchInsideSources(photos, pictures, listOf(mila), named, "epoch|1", "1", people.host, albums)

    private fun SearchInside.photos(from: SearchInsideSources = sources()): List<Long>? =
        runBlocking { checkNotNull(again)(from) }?.map { it.id }

    private fun folder(path: String, title: String, volume: String = "external") =
        AlbumSummary(path, title, 1, 1, 0, null, false, 0L, volume)

    private fun album(title: String, vararg members: MediaRecord) = AlbumEntry(
        AtlasCollection(1, "uid-$title", CollectionKind.LIST, title, 1, 1), members.toList(), members.map { -1L }, 0)

    @Test fun theAlbumsListHoldsExactlyTheAlbumsItShows() {
        val everything = listOf(folder(HARBOUR, "Harbour"), folder(HILLS, "Hills"))
        assertEquals("the same folder on a card is another album", listOf(1L, 2L, 3L, 4L, 5L),
            searchInsideAlbums(everything, "", AlbumMediaFilter.ALL).photos())
        val typed = searchInsideAlbums(listOf(folder(HILLS, "Hills")), "hil", AlbumMediaFilter.ALL)
        assertEquals("the folders the words leave", listOf(4L, 5L), typed.photos())
        assertEquals("these albums with “hil”", typed.place.phrase)
        val lists = sources(albums = listOf(album("Hill walks", harbour[0]), album("Boats", harbour[2])))
        assertEquals("and the Atlas albums they leave, each photo once and in Pictures' order", listOf(1L, 4L, 5L),
            typed.photos(lists))
        assertEquals("the page's own filter", listOf(2L),
            searchInsideAlbums(everything, "", AlbumMediaFilter.VIDEOS).photos())
    }

    @Test fun thePeopleListHoldsThePhotosOfThePeopleItShows() {
        assertEquals("Ada's and Mila's", listOf(1L, 3L, 5L), searchInsidePeople("", LocalSearchFacets()).photos())
        assertEquals("words choose among the people", listOf(3L), searchInsidePeople("mil", LocalSearchFacets()).photos())
        val inHarbour = LocalSearchFacets(albumLocations = setOf(SearchAlbumLocation("external", HARBOUR)))
        assertEquals("a chip narrows the photos too", listOf(1L), searchInsidePeople("ada", inHarbour).photos())
        assertEquals("nobody", emptyList<Long>(), searchInsidePeople("zzz", LocalSearchFacets()).photos())
        assertEquals("not the ones in an album hidden from Pictures, as in the list itself", listOf(1L, 3L),
            searchInsidePeople("", LocalSearchFacets()).photos(sources(pictures = harbour)))
    }

    /** #1920: every library change takes the names away for a moment. That is no answer yet. */
    @Test fun namesThatCannotBeReadYetAreNotNobody() {
        val pending = sources(named = ScopedNamedPeople(emptyList(), { null }, roster = NamedRoster.PENDING))
        assertNull(searchInsidePeople("", LocalSearchFacets()).photos(pending))
    }

    /** After a rotation or a library change the app sorts first. That is no answer either. */
    @Test fun aLibraryOrAlbumThatIsStillBeingReadIsNotAnEmptyOne() {
        val albums = searchInsideAlbums(listOf(folder(HILLS, "Hills")), "", AlbumMediaFilter.ALL)
        assertNull("the library is being sorted", albums.photos(sources(photos = null)))
        assertNull("its Atlas albums are of the library before", albums.photos(sources(albums = null)))
        assertNull(searchInsidePeople("", LocalSearchFacets()).photos(sources(pictures = null)))
        val hers = searchInsidePerson(PersonPageTarget.Named(PersonKey("ada")), "Ada", "", LocalSearchFacets(),
            MediaSort.default, 0L, harbour)
        assertNull("her page", hers.photos(sources(photos = null)))
        assertEquals("a library without photos is an answer", emptyList<Long>(), albums.photos(sources(emptyList())))

        val published = Any()
        val lists = listOf(album("Boats", harbour[2]))
        fun read(of: Any) = CollectionsSnapshot(of, 1L, emptyList(), emptyMap(),
            LedgerCounts(0, 0, 0, 0), 1L, 6)
        assertSame(lists, albumsOf(read(published), published, lists))
        assertNull(albumsOf(read(Any()), published, lists))
        assertSame("nobody ever made an album", lists, albumsOf(null, published, lists))
    }

    @Test fun thePlaceSaysWhatNarrowsIt() {
        val search = ScopedSearchState()
        assertEquals("Harbour", searchInsideGrid("Harbour", true, false, "route", search).place.phrase)
        search.query = " beach "
        val album = searchInsideGrid("Harbour", true, false, "route", search)
        assertEquals("Harbour with “beach”", album.place.phrase)
        assertEquals("Album order", album.place.orderName)
        assertEquals("Mila’s photos", searchInsideGrid("Mila", false, true, "route", ScopedSearchState()).place.phrase)
        val nameless = searchInsidePerson(PersonPageTarget.Named(PersonKey("x")), null, "", LocalSearchFacets(),
            MediaSort.default, 0L, null)
        assertEquals("these photos", nameless.place.phrase)
        assertEquals("the page's own Photos or Videos filter too", "Harbour with “beach” and only videos",
            searchInsideGrid("Harbour", true, false, "route", search, AlbumMediaFilter.VIDEOS).place.phrase)
        assertEquals("these albums with only photos",
            searchInsideAlbums(emptyList(), "", AlbumMediaFilter.PHOTOS).place.phrase)
    }

    /** #2098: a person's page can also show scenes. They stay in the place after a change of the library. */
    @Test fun theScenesAPageShowsStayPartOfItAsLongAsTheyAreTheirs() {
        val (one, two, three) = harbour
        assertEquals("below the words' own, in the scenes' order", listOf(3L, 5L, 2L),
            withScenes(listOf(three), harbour + hills, listOf(hills[1], two)).map { it.id })
        assertEquals("not a photo that is no longer theirs, and none twice", listOf(2L, 1L),
            withScenes(listOf(two), harbour, listOf(hills[1], two, one)).map { it.id })
    }

    private fun face(record: MediaRecord, at: Int, tier: FaceMatchTier, frameMs: Long? = null) =
        FaceSearchHit(record, tier, 0.9f, emptyList(), frameMs, at)

    private fun results() = FaceSearchState.Results("e", listOf(
        face(harbour[2], 2, FaceMatchTier.SAME_PERSON), face(harbour[1], 1, FaceMatchTier.SAME_PERSON, 9_000L),
        face(harbour[0], 0, FaceMatchTier.PROBABLE)), null, null, false)

    private fun here(photos: List<MediaRecord>) = SearchInsidePhotos.Here(photos, photos.filter { !it.isVideo })

    /** #2266: the session follows the library; who is on a photo and what an album holds only the page knows. */
    @Test fun theResultsAreThoseThePageStillHoldsBestFirst() {
        val state = results()
        val all = checkNotNull(searchInsideTiles(state, here(harbour)))
        assertEquals(listOf(3L, 2L, 1L), all.map { it.record.id })
        assertEquals("each with its place on the page", listOf(2, 1, 0), all.map { it.at })
        assertEquals("a video starts at its best moment", mapOf(harbour[1].uri to 9_000L),
            SearchInsideShown(all, ranked = true).startPositions)
        val left = checkNotNull(searchInsideTiles(state, here(harbour.drop(1) + hills)))
        assertEquals("not the one that left the page, and nothing new", listOf(3L, 2L), left.map { it.record.id })
        assertEquals("and back at its place with Undo", all.map { it.record },
            checkNotNull(searchInsideTiles(state, here(harbour))).map { it.record })
        assertNull("no results is not an empty list of them", searchInsideTiles(FaceSearchState.Searching, here(harbour)))
    }

    /** #177: the keys of every results page, and the page's own order, under its own name. */
    @Test fun theOrderLineOffersRelevanceAndThePagesOwnOrderFirst() {
        val sort = SearchInside(SearchInsidePlace("Harbour", "Album order"), route = "route").faceSort
        assertEquals(listOf("Relevance", "Album order"), sort.options.take(2).map { it.label })
        assertEquals("then Pictures' keys", standardMediaSortOptions, sort.options.drop(2))
        assertEquals("a search opens on Relevance", RELEVANCE, sort.default.key)
    }

    @Test fun groupsStandOnlyWhereTheOrderHasThem() {
        val tiles = checkNotNull(searchInsideTiles(results(), here(harbour)))
        val best = SearchInsideShown(tiles, ranked = true).sections(forFace = true)
        assertEquals(listOf("Same person" to 0, "Possible matches" to 2), best.map { it.heading to it.from })
        assertEquals(listOf<String?>(null),
            SearchInsideShown(tiles.sortedBy { it.at }, ranked = false).sections(true).map { it.heading })
        // An order by pose mixes the two.
        val mixed = SearchInsideShown(listOf(
            SearchInsideTile(harbour[0], false, null), SearchInsideTile(harbour[2], true, null)), ranked = true)
        assertEquals(listOf<String?>(null), mixed.sections(false).map { it.heading })
    }

    @Test fun aPickedPhotoReplacesAPickedPersonAndANewQuestionShowsItsOwnPicture() {
        val inside = SearchInside(SearchInsidePlace("Harbour", "Album order"), route = "route")
        inside.pick(SearchInsidePerson(PersonKey("ada"), "Ada", null))
        inside.pick(harbour[0])
        assertNull(inside.person)
        inside.faceIndex = 2
        inside.pick(harbour[2])
        assertEquals("another photo has other faces", -1, inside.faceIndex)
        inside.sourceLeft = true
        inside.ask(SearchInsideQuestion.Picture(FindSimilarReference(harbour[2])))
        assertFalse("the picture before it had left", inside.sourceLeft)
        inside.dropPhoto()
        assertNull("a photo that is gone is no question", inside.question)
    }

    private val place = SearchInsidePlace("Harbour", "Album order", "“beach”")

    @Test fun everyPageWithoutResultsKeepsTheReasonAndOffersAWayOn() {
        val why = "SQLiteDiskIOException: disk I/O error (code 1802)"
        val faces = listOf(FaceSearchState.NotIndexed, FaceSearchState.VersionMismatch, FaceSearchState.Revoked,
            FaceSearchState.Unavailable, FaceSearchState.Failed).map { checkNotNull(faceAnswer(it, why, place)) }
        val pictures = (FindSimilarProblem.entries.map { FindSimilarState.NotSearchable(it) } +
            listOf(FindSimilarState.VersionMismatch, FindSimilarState.Revoked, FindSimilarState.Failed))
            .map { checkNotNull(pictureAnswer(it, why, place)) }
        for (answer in faces + pictures) {
            assertEquals(answer.title, why, answer.reason)
            assertTrue(answer.title, answer.acts.isNotEmpty() && !answer.busy)
        }
        assertEquals("each has its own words", faces.size, faces.distinctBy { it.title }.size)
        val nothing = checkNotNull(faceAnswer(FaceSearchState.Empty("e"), null, place))
        assertEquals("No matches in Harbour with “beach”", nothing.title)
        assertEquals(listOf(SearchInsideAct.CHOOSE_FACE, SearchInsideAct.LIBRARY), nothing.acts)
        assertNull(faceAnswer(results(), null, place))
        assertEquals("No photos to search in Harbour with “beach”",
            screenAnswer(SearchInsidePhotos.Here(emptyList(), emptyList()), place)?.title)
    }

    /** After a change of photo access nothing from before it is drawn again. */
    @Test fun aChangeOfPhotoAccessHidesTheQuestionToo() {
        val cleared = checkNotNull(faceAnswer(FaceSearchState.Revoked, "why", place))
        assertEquals("These results were cleared", cleared.title)
        assertTrue(!cleared.showsQuestion && cleared.acts == listOf(SearchInsideAct.AGAIN))
    }

    private fun similar(copies: Int, cut: Boolean): FindSimilarState.Results {
        val hits = listOf(SimilarHit(harbour[0], null,
            VisualHit(VisualMedia("k", "r"), 0.9f, VisualMatchBand.STRONG), 0))
        val found = VisualQueryResult(VisualQueryStatus.OK, hits.map { it.hit }, copies, 9, cut, false)
        return FindSimilarState.Results("e", FindSimilarReference(harbour[2]), hits, found, found, false)
    }

    @Test fun whatIsLeftOutIsSaid() {
        assertEquals(emptyList<String>(), searchInsideNotes(similar(0, false)))
        assertEquals(listOf("1 copy of this picture is left out."), searchInsideNotes(similar(1, false)))
        assertEquals(listOf("3 copies of this picture are left out.", "Showing the best 1 matches."),
            searchInsideNotes(similar(3, true)))
        val a = results()
        assertEquals(emptyList<String>(), searchInsideNotes(a))
        assertEquals(listOf("Showing the best 3 matches."), searchInsideNotes(a.copy(truncated = true)))
    }

    @Test fun aPictureFromThePhoneIsNeverOneOfAScreensPhotos() {
        val phone = phonePicture("content://media/picker/0/synthetic/media/7")
        assertTrue(phone.fromPhonePicker)
        assertNull("the library is not asked for it", SearchInsideQuestion.Picture(FindSimilarReference(phone)).source)
        assertSame(harbour[0], SearchInsideQuestion.Picture(FindSimilarReference(harbour[0])).source)
    }

    private companion object {
        const val HARBOUR = "Pictures/Harbour/"
        const val HILLS = "Pictures/Hills/"
    }
}
