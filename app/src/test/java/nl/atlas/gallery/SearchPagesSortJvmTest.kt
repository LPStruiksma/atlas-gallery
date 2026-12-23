package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * SORT-1S (#177) in the real MainActivity: the whole-library search, and a search inside an album
 * or a person; the folder, day and album pages that open from a photo's Details; and a person from
 * an imported list. Each sorts like Pictures, keeps its own choice, and opens its photos in the
 * order it shows.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class SearchPagesSortJvmTest : SortedPagesDriver() {
    // ---------------------------------------------------------------- the whole library

    @Test fun theLibrarySearchOpensOnRelevanceAndSortsLikePictures() {
        openSearch()
        type("beach")
        awaitGrid("the beaches, newest first", newest(BEACHES))
        assertLine("Relevance")

        pick("size")
        awaitGrid("largest first", largest(BEACHES))
        assertLine("Size, largest first")
        flip()
        awaitGrid("smallest first", largest(BEACHES).asReversed())
        pick("file_name")
        awaitGrid("A to Z", names(BEACHES))

        // The viewer pages through the results as they stand, and the turned phone shows them so.
        val third = names(BEACHES)[2]
        openPhoto(third)
        assertEquals("the viewer's order", names(BEACHES), model.rotation.viewer?.items?.map { it.id.toInt() })
        rotate()
        waitFor("the photo after the rotation") { exists(hasTestTag("atlas-viewer")) }
        assertEquals(names(BEACHES), model.rotation.viewer?.items?.map { it.id.toInt() })
        back()
        awaitGrid("the results behind it", names(BEACHES))
        assertLine("File name, A to Z")
        assertEquals("Pictures keeps its own", null, prefs.getString("pictures.key", null))
    }

    @Test fun anotherSearchOpensOnRelevanceAgainAndANarrowedOneKeepsItsOrder() {
        openSearch()
        type("beach")
        pick("size")
        awaitGrid("largest first", largest(BEACHES))

        compose.onNodeWithTag(FIELD).performTextClearance()
        type("cliff")
        awaitGrid("other words are another search", newest(CLIFFS))
        assertLine("Relevance")

        pick("size")
        awaitGrid("largest first", largest(CLIFFS))
        photosOnly()
        awaitGrid("a filter leaves the order", largest(CLIFFS))
        assertLine("Size, largest first")
    }

    /** Pictures in A to Z order: exact matches used to follow it, as if the search had ranked them so. */
    @Test fun relevanceDoesNotFollowPicturesOwnOrder() {
        waitFor("Pictures") { ids().isNotEmpty() }
        aToZ()
        awaitGrid("Pictures, A to Z", names((1..60).toList()))
        openSearch()
        type("beach")
        awaitGrid("newest first", newest(BEACHES))
        assertLine("Relevance")
    }

    @Test fun theLibrarySearchKeepsItsPlaceBehindAPhotoAndOverARotation() {
        openSearch()
        type("png")
        val all = (1..60).toList()
        pick("size")
        awaitGrid("largest first", largest(all))
        compose.onNodeWithTag("atlas-feature-grid").performScrollToIndex(36)
        waitFor("further down") { ids().first() < 60 - 20 }
        val place = ids()

        openPhoto(place[1])
        back()
        waitFor("the results again") { ids().isNotEmpty() && !exists(hasTestTag("atlas-viewer")) }
        assertEquals("Back from a photo", place, ids())
        rotate()
        waitFor("the results after the rotation") { ids().isNotEmpty() }
        frames(40)
        assertEquals("a turned phone", place, ids())
        assertLine("Size, largest first")

        // Another order starts at its top, and so does another search.
        aToZ()
        awaitGrid("A to Z from its top", names(all))
        compose.onNodeWithTag("atlas-feature-grid").performScrollToIndex(36)
        waitFor("further down") { ids().first() != names(all).first() }
        compose.onNodeWithTag(FIELD).performTextClearance()
        type("beach")
        awaitGrid("from its top", newest(BEACHES))
    }

    /** The line has its place as long as there is a search: a word without photos moves nothing. */
    @Test fun nothingAboveTheResultsMovesWhileAWordFindsNothing() {
        openSearch()
        type("beach")
        awaitGrid("the beaches", newest(BEACHES))
        val line = compose.onNodeWithTag("atlas-photos-sort").fetchSemanticsNode().boundsInRoot
        for (letter in "zz") {
            compose.onNodeWithTag(FIELD).performTextInput(letter.toString())
            repeat(20) {
                frames(1)
                assertEquals("the order line at '$letter'", line,
                    compose.onNodeWithTag("atlas-photos-sort").fetchSemanticsNode().boundsInRoot)
            }
        }
        waitFor("no results") { ids().isEmpty() && exists(hasText("No results", substring = true)) }
    }

    /** The line took the last of the height there, and the photos shrank to a row of dots. */
    @Test fun aPhoneOnItsSideWithLargeTextStillShowsARowOfPhotos() {
        look(font = 2f, landscape = true)
        openSearch()
        type("beach")
        awaitGrid("the beaches", newest(BEACHES))
        assertAWholePhoto(newest(BEACHES).first())
        compose.onNodeWithTag(FIELD).performTextClearance()
        type("Vera")
        waitFor("Vera is offered") { exists(hasTestTag("atlas-search-person-77")) }
        compose.onNodeWithTag("atlas-search-person-77").performSemanticsAction(SemanticsActions.OnClick)
        awaitGrid("Vera", newest(VERA))
        assertAWholePhoto(newest(VERA).first())
    }

    private fun assertAWholePhoto(id: Int) {
        val photo = compose.onNode(tile(id), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val dp = compose.activity.resources.displayMetrics.density
        assertTrue("a photo of ${photo.width / dp} dp", photo.width >= 48 * dp)
        assertTrue("${photo.height / dp} of its ${photo.width / dp} dp in sight", photo.height >= photo.width - 1f)
    }

    // ---------------------------------------------------------------- an album

    @Test fun anAlbumKeepsAnOrderOfItsOwnAndASearchInsideItStandsInIt() {
        val harbour = (1..45).toList()
        openAlbum(HARBOUR)
        awaitGrid("as in Pictures", newest(harbour))
        assertLine("Date taken, newest first")
        pick("size")
        awaitGrid("largest first", largest(harbour))

        searchHere("beach")
        val found = harbour.filter { it in BEACHES }
        awaitGrid("the beaches in it, largest first", largest(found))
        aToZ()
        awaitGrid("the beaches in it, A to Z", names(found))
        openPhoto(names(found)[1])
        assertEquals("the viewer's order", names(found), model.rotation.viewer?.items?.map { it.id.toInt() })
        rotate()
        back()
        awaitGrid("the search behind it", names(found))
        assertLine("File name, A to Z")

        // Pictures and the other album are as they were; this one is as it was left.
        compose.onNodeWithTag("atlas-nav-photos").performClick()
        awaitGrid("Pictures, newest first", newest((1..60).toList()))
        assertLine("Date taken, newest first")
        openAlbum(HILLS)
        awaitGrid("another album", newest((46..60).toList()))
        openAlbum(HARBOUR)
        awaitGrid("A to Z, from its top", names(harbour))
        assertLine("File name, A to Z")
    }

    @Test fun anAlbumFollowsPicturesUntilItHasAnOrderOfItsOwn() {
        val hills = (46..60).toList()
        waitFor("Pictures") { ids().isNotEmpty() }
        pick("random")
        val seed = 12345L
        awaitGrid("Pictures, shuffled", shuffled((1..60).toList(), seed))
        openAlbum(HILLS)
        awaitGrid("the album in the same shuffle", shuffled(hills, seed))
        flip() // reshuffles
        awaitGrid("a shuffle of its own", shuffled(hills, seed + 1))
        compose.onNodeWithTag("atlas-nav-photos").performClick()
        awaitGrid("Pictures still in its own", shuffled((1..60).toList(), seed))
        pick("size")
        awaitGrid("Pictures by size", largest((1..60).toList()))
        openAlbum(HILLS)
        awaitGrid("the album keeps its shuffle", shuffled(hills, seed + 1))
        openAlbum(HARBOUR)
        awaitGrid("an album without one follows", largest((1..45).toList()))
    }

    // ---------------------------------------------------------------- pages opened from Details

    @Test fun theFolderFromDetailsIsTheSameAlbumWithTheSameOrder() {
        val harbour = (1..45).toList()
        openAlbum(HARBOUR)
        openPhoto(newest(harbour)[1])
        openFromDetails("atlas-details-open-folder", "atlas-details-folder-album")
        awaitGrid("newest first", newest(harbour), FOLDER_PAGE)
        pick("size", FOLDER_PAGE)
        awaitGrid("largest first", largest(harbour), FOLDER_PAGE)

        openPhoto(largest(harbour)[3], FOLDER_PAGE)
        waitFor("the photo above the folder") { exists(hasTestTag("atlas-details-layer-photo")) }
        rotate()
        waitFor("the photo after the rotation") { exists(hasTestTag("atlas-details-layer-photo")) }
        back()
        awaitGrid("the folder behind it", largest(harbour), FOLDER_PAGE)
        back() // the folder
        waitFor("Details") { !exists(hasTestTag("atlas-details-folder-album")) }
        back() // Details
        back() // the photo
        waitFor("the album") { !exists(hasTestTag("atlas-viewer")) && ids().isNotEmpty() }
        compose.onNodeWithTag("atlas-timeline-grid").performScrollToIndex(0)
        awaitGrid("the album under it moved along", largest(harbour))
        assertLine("Size, largest first")
    }

    @Test fun aDaySortsAndEveryDayKeepsThatOrder() {
        waitFor("Pictures") { ids().isNotEmpty() }
        val first = newest((1..60).toList()).first()
        val sameDay = (1..60).filter { day(it) == day(first) }
        openPhoto(first)
        openFromDetails("atlas-details-open-day", "atlas-details-layer-day")
        awaitGrid("the day, newest first", newest(sameDay), DAY)
        aToZ(DAY)
        awaitGrid("the day, A to Z", names(sameDay), DAY)
        openPhoto(names(sameDay)[2], DAY)
        waitFor("the photo above the day") { exists(hasTestTag("atlas-details-layer-photo")) }
        back()
        awaitGrid("the day behind it", names(sameDay), DAY)
        back(); back(); back()
        waitFor("Pictures") { !exists(hasTestTag("atlas-viewer")) && ids().isNotEmpty() }

        val other = (1..60).first { day(it) != day(first) && it in newest((1..60).toList()).take(40) }
        compose.onNodeWithTag("atlas-timeline-grid").performScrollToNode(hasTestTag("atlas-timeline-media-$other"))
        openPhoto(other)
        openFromDetails("atlas-details-open-day", "atlas-details-layer-day")
        awaitGrid("another day, A to Z too", names((1..60).filter { day(it) == day(other) }), DAY)
    }

    /** It showed its photos as they were added, and its own page in Pictures' order. */
    @Test fun anAlbumFromDetailsStandsInTheOrderOfItsOwnPage() {
        waitFor("Pictures") { ids().isNotEmpty() }
        val chosen = listOf(9, 3, 30, 12, 50, 21)
        makeAlbum("Summer", chosen)
        val photo = newest((1..60).toList()).first { it in chosen }
        compose.onNodeWithTag("atlas-timeline-grid").performScrollToNode(hasTestTag("atlas-timeline-media-$photo"))
        openPhoto(photo)
        openFromDetails("atlas-details-in-album-name", "atlas-details-list-album")
        awaitGrid("newest first", newest(chosen), LIST)
        pick("size", LIST)
        awaitGrid("largest first", largest(chosen), LIST)
    }

    // ---------------------------------------------------------------- people

    @Test fun aPersonFromAnImportedListSortsAndSoDoesASearchOnTheirPage() {
        openSearch()
        type("Vera")
        waitFor("Vera is offered") { exists(hasTestTag("atlas-search-person-77")) }
        compose.onNodeWithTag("atlas-search-person-77").performClick()
        awaitGrid("Vera, newest first", newest(VERA))
        assertLine("Date taken, newest first")
        pick("size")
        awaitGrid("Vera, largest first", largest(VERA))
        searchHere("beach")
        val found = VERA.filter { it in BEACHES }
        awaitGrid("her beaches, largest first", largest(found))
        openPhoto(largest(found)[1])
        assertEquals("the viewer's order", largest(found), model.rotation.viewer?.items?.map { it.id.toInt() })
        back()
        awaitGrid("her beaches behind it", largest(found))
        assertLine("Size, largest first")
    }

    @Test fun aSearchOnANamedPersonsPageStandsInThatPagesOrder() {
        waitFor("Pictures") { ids().isNotEmpty() }
        waitFor("People follows the library") { people.ready }
        val hers = newest((1..60).toList()).take(20)
        people.name("Ada", (0 until 20).toSet())
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        waitFor("Ada in Collections") { exists(hasText("Ada", substring = true)) }
        openCollection("people", hasTestTag("atlas-people-home"))
        val ada = hasTestTag("atlas-native-person-album")
        waitFor("Ada") { exists(ada) }
        compose.onNode(ada).performClick()
        awaitGrid("Ada, newest first", hers)
        pick("size")
        awaitGrid("Ada, largest first", largest(hers))
        searchHere("beach")
        val found = hers.filter { it in BEACHES }
        awaitGrid("her beaches, largest first", largest(found))
        openPhoto(largest(found)[1])
        assertEquals("the viewer's order", largest(found), model.rotation.viewer?.items?.map { it.id.toInt() })
        back()
        awaitGrid("her beaches behind it", largest(found))
        rotate()
        awaitGrid("a turned phone", largest(found))
        assertLine("Size, largest first")
    }
}
