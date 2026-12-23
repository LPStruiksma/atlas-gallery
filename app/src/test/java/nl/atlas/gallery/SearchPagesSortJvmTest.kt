package nl.atlas.gallery

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import nl.atlas.gallery.featurecollections.AlbumActions
import nl.atlas.gallery.featureorganization.SelectionResultMessages
import nl.atlas.gallery.featuresearch.SearchMediaKind
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePeople
import nl.atlas.gallery.testkit.FakePicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * SORT-1S (#177) in the real MainActivity: the whole-library search, and a search inside an album
 * or a person; the folder, day and album pages that open from a photo's Details; and a person from
 * an imported list. Each sorts like Pictures, keeps its own choice, and opens its photos in the
 * order it shows. Sixty invented pictures whose date, name and size orders all differ.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class SearchPagesSortJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val people = FakePeople()

    /** Vera comes from an imported list, on the first twelve pictures. */
    private val importedList = object : ExternalResource() {
        override fun before() {
            PeopleRepository(RuntimeEnvironment.getApplication()).use { store ->
                store.replaceFromV4Export("person_id,person_name,image_path,face_id,confidence\n" +
                    VERA.joinToString("\n") { "77,Vera,/storage/emulated/0/Pictures/$HARBOUR/${name(it)},$it,0.9" })
            }
        }
    }

    @get:Rule val chain: RuleChain = RuleChain.outerRule(FakeMediaLibrary((1..60).map { n ->
        FakePicture(name(n), "Pictures/${if (n <= 45) HARBOUR else HILLS}/", NOW - days(n) * 3_600_000L)
    })).around(people).around(importedList).around(compose)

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
        val rows = model.publishedInventory.value.items.associateBy { it.id.toInt() }
        AlbumActions(model.collections, CoroutineScope(Dispatchers.Main), SelectionResultMessages())
            .create("Summer", { chosen.map(rows::getValue) })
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
    }

    // ---------------------------------------------------------------- hands and eyes

    private val model get() = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
    private val prefs get() = RuntimeEnvironment.getApplication()
        .getSharedPreferences(MEDIA_SORT_PREFS, Context.MODE_PRIVATE)

    private fun openSearch() {
        waitFor("the slab") { exists(hasTestTag("atlas-nav-search")) && ids().isNotEmpty() }
        compose.onNodeWithTag("atlas-nav-search").performClick()
        waitFor("the search bar") { exists(hasTestTag("atlas-search-scope-library")) }
        compose.onNodeWithTag("atlas-search-scope-library").performClick()
        waitFor("the Search tab") { exists(hasTestTag(FIELD)) }
    }

    private fun type(words: String) = compose.onNodeWithTag(FIELD).performTextInput(words)

    private fun photosOnly() {
        compose.onNodeWithTag("atlas-search-kind-PHOTOS").performClick()
        waitFor("photos only") { model.rotation.searchSession?.facets?.kind == SearchMediaKind.PHOTOS }
    }

    private fun searchHere(words: String) {
        compose.onNodeWithTag("atlas-search-expand").performClick()
        waitFor("the page's search field") { exists(hasTestTag(PAGE_FIELD)) }
        compose.onNodeWithTag(PAGE_FIELD).performTextInput(words)
    }

    private fun openCollection(category: String, landed: SemanticsMatcher) {
        waitFor("the slab") { exists(hasTestTag("atlas-nav-albums")) }
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        waitFor("Collections") { exists(hasTestTag("atlas-collections-landing")) }
        val card = hasTestTag("atlas-collections-category-$category")
        compose.onNodeWithTag("atlas-collections-list").performScrollToNode(card)
        compose.onNodeWithTag("atlas-collections-list").performTouchInput { swipeUp() } // from under the slab
        compose.waitForIdle()
        compose.onNode(card).performClick()
        waitFor(category) { exists(landed) }
    }

    private fun openAlbum(folder: String) {
        openCollection("albums", hasTestTag("atlas-album-card"))
        val card = hasTestTag("atlas-album-card") and hasText(folder, substring = true)
        waitFor("the card of $folder") { exists(card) }
        compose.onNode(card).performClick()
        waitFor(folder) { exists(hasTestTag("atlas-header-title") and hasText(folder)) && ids().isNotEmpty() }
    }

    private fun openFromDetails(link: String, page: String) {
        compose.onNodeWithTag("atlas-viewer-details-open").performClick()
        waitFor("Details with $link") { exists(hasTestTag(link)) }
        compose.onNodeWithTag(link).performScrollTo().performClick()
        waitFor(page) { exists(hasTestTag(page)) }
    }

    private fun openPhoto(id: Int, page: SemanticsMatcher? = null) {
        compose.onNode(tile(id).on(page), useUnmergedTree = true).performTouchInput { click() }
        waitFor("photo $id") { exists(hasTestTag("atlas-viewer")) }
    }

    private fun pick(key: String, page: SemanticsMatcher? = null) {
        waitFor("the order line") { exists(hasTestTag("atlas-photos-sort").on(page)) }
        compose.onNode(hasTestTag("atlas-photos-sort").on(page)).performClick()
        waitFor("the order menu") { exists(hasTestTag("atlas-media-sort-$key")) }
        compose.onNodeWithTag("atlas-media-sort-$key").performClick()
        waitFor("the menu to close") { !exists(hasTestTag("atlas-photos-sort-menu")) }
    }

    private fun flip(page: SemanticsMatcher? = null) {
        compose.onNode(hasTestTag("atlas-photos-sort-direction").on(page)).performClick()
    }

    /** Another key keeps the direction, as in Pictures: newest first becomes Z to A. */
    private fun aToZ(page: SemanticsMatcher? = null) { pick("file_name", page); flip(page) }

    private fun assertLine(text: String) {
        val said = compose.onNodeWithTag("atlas-photos-sort").fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription].single()
        assertEquals("Sort: $text", said)
    }

    /** Waits until the grid shows [expected] from its first photo on, and stays so. */
    private fun awaitGrid(what: String, expected: List<Int>, page: SemanticsMatcher? = null) {
        var steady = 0
        waitFor("$what: ${expected.take(12)}…", { "shown ${ids(page)}" }) {
            val shown = ids(page)
            steady = if (shown.size >= minOf(6, expected.size) && shown == expected.take(shown.size)) steady + 1 else 0
            steady >= 5
        }
    }

    /** The photos in the grid on screen, in reading order. */
    private fun ids(page: SemanticsMatcher? = null): List<Int> =
        compose.onAllNodes(TILE.on(page), useUnmergedTree = true).fetchSemanticsNodes()
            .sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
            .map { TAG.matchEntire(it.config[SemanticsProperties.TestTag])!!.groupValues[1].toInt() }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        frames(5)
    }

    private fun rotate() {
        val before = model
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
        assertTrue("the ViewModel outlives the Activity", before === model)
    }

    private fun frames(count: Int) = repeat(count) {
        compose.mainClock.advanceTimeByFrame()
        Thread.sleep(2)
        compose.waitForIdle()
    }

    /** The app reads and sorts on its own threads: real time passes between two looks. */
    private fun waitFor(what: String, more: () -> String = { "" }, reached: () -> Boolean) {
        val until = System.nanoTime() + 30_000_000_000L
        compose.waitForIdle()
        while (!reached()) {
            if (System.nanoTime() > until) throw AssertionError("not reached: $what; ${more()}; on screen:\n" +
                compose.onAllNodes(isRoot()).printToString(Int.MAX_VALUE))
            frames(1)
        }
    }

    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private companion object {
        const val HARBOUR = "ATLAS-Harbour"
        const val HILLS = "ATLAS-Hills"
        const val FIELD = "atlas-search-field"
        const val PAGE_FIELD = "atlas-scoped-search-field"
        /** Noon UTC, so that the hours below fall on whole days in every order. */
        const val NOW = 1_790_000_000_000L - 1_790_000_000_000L % 86_400_000L + 43_200_000L
        val BEACHES = (1..60).filter { it % 2 == 1 }
        val CLIFFS = (1..60).filter { it % 2 == 0 }
        val VERA = (1..12).toList()

        // Three orders that have nothing to do with each other. The fake library's sizes grow with the id.
        fun days(n: Int) = n * 7L % 61L
        fun name(n: Int) = (if (n % 2 == 1) "beach" else "cliff") + "_%02d.png".format(n * 11 % 61)
        fun day(n: Int) = java.time.Instant.ofEpochMilli(NOW - days(n) * 3_600_000L)
            .atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        fun newest(of: List<Int>) = of.sortedBy(::days)
        fun largest(of: List<Int>) = of.sortedDescending()
        fun names(of: List<Int>) = of.sortedBy(::name)
        fun shuffled(of: List<Int>, seed: Long) = sortMedia(of.map { n ->
            MediaRecord(id = n.toLong(), uri = "content://media/external/images/media/$n", name = name(n),
                relativePath = "", sizeBytes = 1L, takenAtMillis = 1L, isVideo = false)
        }, MediaSort(MediaSortKey.RANDOM, SortDirection.DESCENDING), seed).map { it.id.toInt() }

        val TAG = Regex("atlas-(?:timeline|grid|ratio)-media-(\\d+)(?:-photo)?")
        val TILE = SemanticsMatcher("a photo") { node ->
            TAG.matches(node.config.getOrNull(SemanticsProperties.TestTag).orEmpty())
        }
        fun tile(id: Int) = SemanticsMatcher("photo $id") { node ->
            TAG.matchEntire(node.config.getOrNull(SemanticsProperties.TestTag).orEmpty())?.groupValues?.get(1) == "$id"
        }
        fun SemanticsMatcher.on(page: SemanticsMatcher?) = if (page == null) this else this and hasAnyAncestor(page)
        val FOLDER_PAGE = hasTestTag("atlas-details-folder-album")
        val DAY = hasTestTag("atlas-details-layer-day")
        val LIST = hasTestTag("atlas-details-list-album")
    }
}
