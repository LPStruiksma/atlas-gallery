package nl.atlas.gallery

import android.Manifest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToString
import androidx.lifecycle.Lifecycle
import nl.atlas.gallery.featurealbums.AlbumBucketKey
import nl.atlas.gallery.featurealbums.HiddenAlbums
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePeople
import nl.atlas.gallery.testkit.FakePicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * FIND-2 (#181) in the real MainActivity: a search by face started on each screen
 * finds only that screen's photos, and Back leads step by step to the screen as it
 * was. Ada's faces and the engine's ranking are real; no face model runs, so the
 * search starts from her name and not from a photo.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class SearchInsideInTheAppJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    /** Newest first: 0, 1 and 2 in Harbour, 3 and 4 in Hills. Ada is on 0, 1 and 3. */
    private val library = FakeMediaLibrary(List(5) { picture(it, if (it < 3) HARBOUR else HILLS) })
    private val people = FakePeople()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(people).around(compose)

    private fun picture(step: Int, folder: String) =
        FakePicture("IMG_181_$step.png", "Pictures/$folder/", 1_790_000_000_000L - step * 1_000L)

    @Test fun inAnAlbumOnlyTheAlbumsPhotosAreFoundAndBackGoesStepByStep() {
        nameAda()
        openHarbour()
        compose.onNodeWithTag("atlas-search-expand").performClick()
        startWithFaces()
        waitFor("the album is named with its photos") { exists(hasText("$HARBOUR, 3 photos")) }
        assertEquals("the album's own photos to choose from", 3, count("atlas-search-inside-photo-"))
        compose.onNodeWithTag(FIND).assertIsNotEnabled()
        compose.onNodeWithTag(ADA).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(FIND).assertIsEnabled().performClick()
        waitFor("Ada's two photos in Harbour, not the one in Hills") { found() == setOf(0, 1) }

        // The album's own order holds exactly the same photos.
        assertEquals("best first, called as on every results page", "Sort: Relevance", order())
        pickOrder("page")
        waitFor("the album's order") { order() == "Sort: Album order" }
        assertEquals(setOf(0, 1), found())

        compose.onNodeWithTag("atlas-search-inside-result-0").performClick()
        waitFor("the photo") { exists(hasTestTag("atlas-viewer")) }
        back()
        waitFor("back on the results, in the order chosen") {
            !exists(hasTestTag("atlas-viewer")) && found() == setOf(0, 1) && order() == "Sort: Album order"
        }
        back()
        waitFor("back on the choice") { exists(hasTestTag(FIND)) }
        compose.onNodeWithTag(ADA).assertIsSelected()
        back()
        waitFor("back in the album") { !searching() && tiles().size == 3 }
    }

    @Test fun theBarAndItsChipsStayAndArePartOfTheSearch() {
        nameAda()
        compose.onNodeWithTag("atlas-nav-search").performClick()
        waitFor("the bar") { exists(hasTestTag(BAR)) }
        compose.onNodeWithTag(FIELD).performTextInput(HILLS)
        val offered = hasContentDescription("Album $HILLS, add as filter")
        waitFor("the album offered") { exists(offered) }
        compose.onNode(offered).performClick()
        waitFor("only Hills") { tiles().size == 2 }
        startWithFaces()
        waitFor("the chip is part of the place") {
            exists(hasText("Pictures with", substring = true) and hasText("2 photos", substring = true))
        }
        findAda()
        waitFor("the one photo in Hills") { found() == setOf(3) }
        back()
        waitFor("the choice") { exists(hasTestTag(FIND)) }
        back()
        waitFor("Pictures with its bar and chip") { !searching() && exists(hasTestTag(BAR)) && tiles().size == 2 }
        assertTrue(exists(hasContentDescription("Album $HILLS, remove filter")))
    }

    @Test fun anEmptyBarComesBackTooAndAClosedOneStaysClosed() {
        nameAda()
        compose.onNodeWithTag("atlas-nav-search").performClick()
        waitFor("the bar") { exists(hasTestTag(BAR)) }
        startWithFaces()
        waitFor("all pictures") { exists(hasText("Pictures, 5 photos")) }
        findAda()
        waitFor("everywhere") { found() == setOf(0, 1, 3) }
        back()
        waitFor("the choice") { exists(hasTestTag(FIND)) }
        back()
        waitFor("the bar as it was") { !searching() && exists(hasTestTag(BAR)) }
        assertEquals(5, tiles().size)
        back()
        waitFor("the bar closes") { !exists(hasTestTag(BAR)) }
        openHarbour()
        assertFalse("it does not follow to another page", exists(hasTestTag(BAR)))
    }

    @Test fun thePeopleListAndAPersonsPageSearchTheirOwnPhotos() {
        nameAda()
        open("people", hasTestTag("atlas-people-home"))
        waitFor("Ada") { exists(hasTestTag("atlas-native-person-album")) }
        compose.onNodeWithTag("atlas-search-expand").performClick()
        startWithFaces()
        waitFor("the people's photos") { exists(hasText("These people, 3 photos")) }
        findAda()
        waitFor("her three photos") { found() == setOf(0, 1, 3) }
        back()
        waitFor("the choice") { exists(hasTestTag(FIND)) }
        back()
        waitFor("the People list") { !searching() && exists(hasTestTag("atlas-native-person-album")) }

        compose.onNodeWithTag("atlas-native-person-album").performClick()
        // Its header is replaced when the photos arrive, and a field opened just before goes with it.
        waitFor("her page") {
            exists(hasTestTag("atlas-search-expand")) && exists(hasTestTag("atlas-person-page")) && tiles().size == 3
        }
        compose.onNodeWithTag("atlas-search-expand").performClick()
        startWithFaces()
        waitFor("her photos") { exists(hasText("Ada’s photos, 3 photos")) }
        findAda()
        waitFor("her three photos again") { found() == setOf(0, 1, 3) }
    }

    @Test fun theAlbumsListSearchesTheAlbumsItsWordsLeave() {
        nameAda()
        open("albums", hasTestTag("atlas-album-card"))
        compose.onNodeWithTag("atlas-search-expand").performClick()
        waitFor("the field") { exists(hasTestTag(FIELD)) }
        compose.onNodeWithTag(FIELD).performTextInput("hills")
        waitFor("one album") {
            compose.onAllNodes(hasTestTag("atlas-album-card")).fetchSemanticsNodes().size == 1
        }
        startWithFaces()
        waitFor("its photos") { exists(hasText("These albums with “hills”, 2 photos")) }
        findAda()
        waitFor("the one photo in Hills") { found() == setOf(3) }
        back()
        waitFor("the choice") { exists(hasTestTag(FIND)) }
        back()
        waitFor("the albums with the words") {
            !searching() && compose.onAllNodes(hasTestTag("atlas-album-card")).fetchSemanticsNodes().size == 1
        }
    }

    /** The People list counts no photos of an album hidden from Pictures, so a search inside it finds none. */
    @Test fun thePeopleListLeavesOutHiddenAlbumsAsItsOwnSearchDoes() {
        HiddenAlbums.write(HiddenAlbums.preferences(compose.activity),
            setOf(AlbumBucketKey("external_primary", "Pictures/$HILLS/")))
        compose.activityRule.scenario.recreate()
        waitFor("Pictures without Hills") { tiles().size == 3 }
        waitFor("People follows the library") { people.ready }
        people.name("Ada", setOf(0, 1, 3))
        open("people", hasTestTag("atlas-people-home"))
        waitFor("Ada") { exists(hasTestTag("atlas-native-person-album")) }
        compose.onNodeWithTag("atlas-search-expand").performClick()
        startWithFaces()
        waitFor("her photos outside Hills") { exists(hasText("These people, 2 photos")) }
        findAda()
        waitFor("not the one in Hills") { found() == setOf(0, 1) }
    }

    /** The library is the same one: only her page can tell that a match is not one of her photos any more. */
    @Test fun aPhotoTakenOutOfAPersonLeavesTheSearchInTheirPhotos() {
        nameAda()
        openAda()
        compose.onNodeWithTag("atlas-search-expand").performClick()
        startWithFaces()
        waitFor("her photos") { exists(hasText("Ada’s photos, 3 photos")) }
        findAda()
        waitFor("her three photos") { found() == setOf(0, 1, 3) }
        val read = compose.onNodeWithTag("atlas-search-inside-result-0").fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription]
        assertEquals("a screen reader says the file name once: $read", 1, read.size)

        people.takeOut(1)
        waitFor("only what is still hers") { found().also { assertTrue("never cleared", it.isNotEmpty()) } == setOf(0, 3) }
        back()
        waitFor("nor is it offered to choose from") { exists(hasText("Ada’s photos, 2 photos")) }
    }

    /** Her page keeps its photos while People still follows a new one. That is not her new list. */
    @Test fun aPhotoOfAPersonThatPeopleHadNotReadYetJoinsTheChoice() {
        nameAda()
        openAda()
        val before = people.epoch
        people.hold()
        library.add(picture(9, HARBOUR))
        waitFor("People begins on the new photo") { people.reached }
        compose.onNodeWithTag("atlas-search-expand").performClick()
        waitFor("the entries") { exists(hasTestTag("atlas-bottom-search-faces")) }
        compose.onNodeWithTag("atlas-bottom-search-faces").performClick()
        waitFor("the search in her photos") { searching() }
        frames(20)
        people.follow()
        waitFor("People follows") { people.epoch != before && people.ready }
        people.scan(setOf(0))
        waitFor("and the new one") { exists(hasText("Ada’s photos, 4 photos")) }
        findAda()
        waitFor("which is found too") { found() == setOf(0, 1, 3, 9) }
    }

    @Test fun tryAgainInTheChoiceAsksPeopleAgain() {
        nameAda()
        openHarbour()
        compose.onNodeWithTag("atlas-search-expand").performClick()
        waitFor("the entries") { exists(hasTestTag("atlas-bottom-search-faces")) }
        people.answers = false
        compose.onNodeWithTag("atlas-bottom-search-faces").performClick()
        val again = hasTestTag("atlas-search-inside-act-again")
        waitFor("People does not answer") { exists(again) }
        compose.onNode(again).performClick()
        frames(20)
        assertTrue("still no answer, and still the search", exists(again))
        people.answers = true
        compose.onNode(again).performClick()
        waitFor("the choice") { exists(hasTestTag(FIND)) && exists(hasText("$HARBOUR, 3 photos")) }
    }

    /**
     * The library is sorted again after a rotation. Five photos are sorted before a frame can show
     * it, so that this is "not read yet" and not "no photos" is shown in [SearchInsideTest].
     */
    @Test fun aRotationOfTheAlbumsListKeepsItsPhotosAndTheWayBack() {
        nameAda()
        open("albums", hasTestTag("atlas-album-card"))
        compose.onNodeWithTag("atlas-search-expand").performClick()
        startWithFaces()
        waitFor("the albums' photos") { exists(hasText("These albums, 5 photos")) }
        compose.activityRule.scenario.recreate()
        waitFor("the same photos") { exists(hasText("These albums, 5 photos")) }
        findAda()
        waitFor("her three photos") { found() == setOf(0, 1, 3) }
        back()
        waitFor("the choice") { exists(hasTestTag(FIND)) }
        back()
        waitFor("the Albums list") { !searching() && exists(hasTestTag("atlas-album-card")) }
    }

    /** #2266: a photo that was hidden leaves the results it was opened from, and nothing else changes. */
    @Test fun hidingAPhotoOpenedFromTheResultsTakesOnlyThatPhotoOutOfThem() {
        nameAda()
        openHarbour()
        compose.onNodeWithTag("atlas-search-expand").performClick()
        startWithFaces()
        findAda()
        waitFor("Ada's photos in Harbour") { found() == setOf(0, 1) }
        compose.onNodeWithTag("atlas-search-inside-result-0").performClick()
        waitFor("the photo") { exists(hasTestTag("atlas-viewer-more")) }
        compose.onNodeWithTag("atlas-viewer-more").performClick()
        waitFor("its menu") { exists(hasTestTag("atlas-viewer-hide")) }
        compose.onNodeWithTag("atlas-viewer-hide").performClick()
        waitFor("it is hidden") { exists(hasTestTag("atlas-hidden-result-undo")) }
        if (exists(hasTestTag("atlas-viewer"))) back()
        waitFor("the results without it") { !exists(hasTestTag("atlas-viewer")) && found().size == 1 }
        compose.onNodeWithTag("atlas-hidden-result-undo").performClick()
        waitFor("and with it again") { found() == setOf(0, 1) }
        back()
        waitFor("the choice") { exists(hasTestTag(FIND)) }
        back()
        waitFor("the album") { !searching() && tiles().size == 3 }
        // Its search field may still be open: that is a step of its own.
        if (exists(hasTestTag(FIELD)) || exists(hasTestTag(BAR))) back()
        frames(5)
        back()
        waitFor("one Back further is the Albums list") { exists(hasTestTag("atlas-album-card")) && tiles().isEmpty() }
    }

    /** #2266: as a search of the whole library, whose results also stay when a photo comes in. */
    @Test fun aNewPhotoLeavesTheResultsAsTheyAreAndTheNextSearchFindsIt() {
        nameAda()
        openHarbour()
        compose.onNodeWithTag("atlas-search-expand").performClick()
        startWithFaces()
        findAda()
        waitFor("Ada's photos in Harbour") { found() == setOf(0, 1) }
        pickOrder("page")
        val before = people.epoch
        library.add(picture(9, HARBOUR))
        waitFor("People follows the new photo") {
            assertEquals("the results stay", setOf(0, 1), found())
            people.epoch != before && people.ready
        }
        people.scan(setOf(0))
        frames(20)
        assertEquals("in the order that was picked", "Sort: Album order", order())
        assertEquals(setOf(0, 1), found())
        back()
        waitFor("the choice, Ada still picked, with the new photo") {
            exists(hasTestTag(FIND)) && exists(hasText("$HARBOUR, 4 photos"))
        }
        compose.onNodeWithTag(ADA).assertIsSelected()
        compose.onNodeWithTag(FIND).performClick()
        waitFor("the same question, with the new photo of her") { found() == setOf(0, 1, 9) }
        assertEquals("another search opens on Relevance", "Sort: Relevance", order())
    }

    /** #1187: "All" is all of these results, not all of the album, and Back ends the selection first. */
    @Test fun theResultsCanBeSelected() {
        nameAda()
        openHarbour()
        compose.onNodeWithTag("atlas-search-expand").performClick()
        startWithFaces()
        findAda()
        waitFor("Ada's photos in Harbour") { found() == setOf(0, 1) }
        compose.onNodeWithTag("atlas-search-inside-result-1").performTouchInput { longClick() }
        waitFor("one selected") { exists(hasTestTag("atlas-selection-count") and hasText("1 selected")) }
        assertFalse("no other order meanwhile", exists(hasTestTag("atlas-photos-sort")))
        compose.onNodeWithTag("atlas-selection-all").performClick()
        waitFor("both results, not the third photo of the album") {
            exists(hasTestTag("atlas-selection-count") and hasText("2 selected"))
        }
        library.trash(2)
        waitFor("a photo that left is not selected any more") {
            found() == setOf(0) && exists(hasTestTag("atlas-selection-count") and hasText("1 selected"))
        }
        back()
        waitFor("the results") { !exists(hasTestTag("atlas-selection-count")) && order() == "Sort: Relevance" }
        assertEquals(setOf(0), found())
        back()
        waitFor("the choice") { exists(hasTestTag(FIND)) }
    }

    @Test fun aRotationKeepsTheResultsAndTheWayBack() {
        nameAda()
        openHarbour()
        compose.onNodeWithTag("atlas-search-expand").performClick()
        startWithFaces()
        findAda()
        waitFor("Ada's photos in Harbour") { found() == setOf(0, 1) }
        compose.activityRule.scenario.recreate()
        waitFor("the same results") { found() == setOf(0, 1) }
        back()
        waitFor("the choice, Ada still picked") { exists(hasTestTag(FIND)) }
        compose.onNodeWithTag(ADA).assertIsSelected()
        waitFor("the album's photos") { exists(hasText("$HARBOUR, 3 photos")) }
        back()
        waitFor("the album") { !searching() && tiles().size == 3 }
    }

    @Test fun withoutPhotoAccessNothingOfTheSearchIsLeft() {
        nameAda()
        openHarbour()
        compose.onNodeWithTag("atlas-search-expand").performClick()
        startWithFaces()
        findAda()
        waitFor("Ada's photos in Harbour") { found() == setOf(0, 1) }
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        waitFor("the search is closed") { !searching() }
        assertEquals(emptySet<Int>(), found())
        assertEquals(0, count("atlas-search-inside-photo-"))
    }

    @Test fun aPictureSearchThatIsOffSaysSoAndKeepsThePicture() {
        nameAda()
        openHarbour()
        compose.onNodeWithTag("atlas-search-expand").performClick()
        waitFor("the entries") { exists(hasTestTag("atlas-bottom-search-picture")) }
        compose.onNodeWithTag("atlas-bottom-search-picture").performClick()
        waitFor("the page") { exists(hasText("Search with a picture")) && exists(hasText("$HARBOUR, 3 photos")) }
        compose.onNodeWithTag(FIND).assertIsNotEnabled()
        compose.onNodeWithTag("atlas-search-inside-photo-1").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(FIND).performClick()
        waitFor("the answer") { exists(hasTestTag("atlas-search-inside-index-off")) }
        assertTrue(exists(hasText("The visual search index is off, or has not read this library yet")))
        assertTrue("the picture stays", exists(hasTestTag("atlas-search-inside-question")))
        assertTrue(exists(hasTestTag("atlas-search-inside-act-settings")))
        compose.onNodeWithTag("atlas-search-inside-change").performClick()
        waitFor("the choice") { exists(hasTestTag(FIND)) }
        compose.onNodeWithTag("atlas-search-inside-photo-1").assertIsSelected()
    }

    private fun startWithFaces() {
        waitFor("the entries") { exists(hasTestTag("atlas-bottom-search-faces")) }
        compose.onNodeWithTag("atlas-bottom-search-faces").performClick()
        waitFor("the choice") { exists(hasTestTag(FIND)) && exists(hasTestTag(ADA)) }
    }

    private fun findAda() {
        // After a rotation the names come a moment after the photos.
        waitFor("Ada among the people") { exists(hasTestTag(ADA)) }
        compose.onNodeWithTag(ADA).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(FIND).performClick()
    }

    private fun pickOrder(key: String) {
        compose.onNodeWithTag("atlas-photos-sort").performClick()
        waitFor("the orders") { exists(hasTestTag("atlas-media-sort-$key")) }
        compose.onNodeWithTag("atlas-media-sort-$key").performClick()
        waitFor("the menu to close") { !exists(hasTestTag("atlas-media-sort-$key")) }
    }

    private fun openHarbour() {
        open("albums", hasTestTag("atlas-album-card"))
        val folder = hasTestTag("atlas-album-card") and hasText(HARBOUR, substring = true)
        waitFor("the folder's card") { exists(folder) }
        compose.onNode(folder).performClick()
        waitFor("the folder") { tiles().size == 3 }
    }

    private fun openAda() {
        open("people", hasTestTag("atlas-people-home"))
        waitFor("Ada") { exists(hasTestTag("atlas-native-person-album")) }
        compose.onNodeWithTag("atlas-native-person-album").performClick()
        // Its header is replaced when the photos arrive, and a field opened just before goes with it.
        waitFor("her page") {
            exists(hasTestTag("atlas-search-expand")) && exists(hasTestTag("atlas-person-page")) && tiles().size == 3
        }
    }

    private fun nameAda() {
        waitFor("Pictures") { tiles().size == 5 }
        waitFor("People follows the library") { people.ready }
        people.name("Ada", setOf(0, 1, 3))
    }

    private fun open(category: String, landed: SemanticsMatcher) {
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        waitFor("Collections") { exists(hasTestTag("atlas-collections-landing")) }
        val card = hasTestTag("atlas-collections-category-$category")
        compose.onNodeWithTag("atlas-collections-list").performScrollToNode(card)
        compose.onNode(card).performClick()
        waitFor(category) { exists(landed) }
    }

    private fun back() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    private fun frames(count: Int) = repeat(count) {
        compose.mainClock.advanceTimeByFrame()
        Thread.sleep(2)
        compose.waitForIdle()
    }

    /** The app reads and sorts on its own threads: real time passes between two looks. */
    private fun waitFor(what: String, millis: Long = 30_000L, reached: () -> Boolean) {
        val until = System.nanoTime() + millis * 1_000_000L
        compose.waitForIdle()
        while (!reached()) {
            if (System.nanoTime() > until) throw AssertionError("not reached in $millis ms: $what; on screen:\n" +
                compose.onAllNodes(isRoot()).printToString(Int.MAX_VALUE))
            frames(1)
        }
    }

    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private fun searching() = exists(hasTestTag("atlas-search-inside")) || exists(hasTestTag("atlas-search-inside-results"))

    private fun tags() = compose.onAllNodes(SemanticsMatcher("tagged") {
        it.config.getOrNull(SemanticsProperties.TestTag) != null
    }, useUnmergedTree = true).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }

    private fun tiles() = tags().filter { it.startsWith("atlas-timeline-media-") }

    private fun count(prefix: String) = tags().count { it.startsWith(prefix) }

    /** The numbers in the names of the photos on the results page. */
    private fun found(): Set<Int> = compose.onAllNodes(hasContentDescription("Result ", substring = true))
        .fetchSemanticsNodes().mapTo(HashSet()) { node ->
            node.config[SemanticsProperties.ContentDescription].joinToString()
                .substringAfter("IMG_181_").substringBefore(".png").toInt()
        }

    private fun order(): String? = compose.onAllNodes(hasTestTag("atlas-photos-sort")).fetchSemanticsNodes()
        .singleOrNull()?.config?.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()

    private companion object {
        const val HARBOUR = "ATLAS-Harbour"
        const val HILLS = "ATLAS-Hills"
        const val FIELD = "atlas-scoped-search-field"
        const val BAR = "atlas-bottom-search"
        const val FIND = "atlas-search-inside-find"
        const val ADA = "atlas-search-inside-person-0"
    }
}
