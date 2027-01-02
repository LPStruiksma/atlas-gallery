package nl.atlas.gallery

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import java.util.concurrent.CountDownLatch
import nl.atlas.gallery.testkit.AppDriver
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePeople
import nl.atlas.gallery.testkit.FakePicture
import nl.atlas.gallery.testkit.InventedScenes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #2266: a described search ("beach at sunset") on the Search tab, in an album, in Pictures and on a person's
 * page, through a rotation, another photo access and Back, in the real MainActivity.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class DescribedSearchJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    /** Newest first, ids from 1: odd ones in Harbour, even ones in Hills. Ada is on 1, 2, 3 and 4. */
    private val library = FakeMediaLibrary(List(12) { picture("IMG_2266_$it.png", it) })
    private val people = FakePeople()
    private val scenes = InventedScenes(RANKING)
    private val app = AppDriver(compose)

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(people).around(scenes).around(compose)

    private fun picture(name: String, step: Int) = FakePicture(name,
        "Pictures/${if (step % 2 == 0) HARBOUR else "ATLAS-Hills"}/", 1_790_000_000_000L - step * 1_000L,
        COLORS[step % COLORS.size])

    private fun ready() {
        app.waitFor("Pictures") { app.photos().size == 12 }
        app.waitFor("People follows the library") { people.ready }
    }

    // The four places that can be searched like this; each leaves its field ready for words.

    private fun openSearchTab(): String {
        ready()
        app.tap("atlas-nav-search")
        app.tap("atlas-search-scope-library")
        app.waitFor("the search field") { app.exists(LIBRARY_FIELD) }
        return LIBRARY_FIELD
    }

    private fun openPictures(): String {
        ready()
        app.tap("atlas-nav-search")
        app.waitFor("the bar") { app.exists(PAGE_FIELD) }
        return PAGE_FIELD
    }

    private fun openHarbour(): String {
        ready()
        app.openCollection("albums", "atlas-album-card")
        val folder = hasTestTag("atlas-album-card") and hasText(HARBOUR, substring = true)
        app.waitFor("the folder") { app.exists(folder) }
        compose.onNode(folder).performClick()
        app.awaitPhotos("Harbour", HARBOUR_IDS)
        app.tap("atlas-search-expand")
        app.waitFor("its field") { app.exists(PAGE_FIELD) }
        return PAGE_FIELD
    }

    private fun openAda(): String {
        ready()
        people.name("Ada", ADA.mapTo(HashSet()) { it.toInt() - 1 })
        app.openCollection("people", "atlas-people-home")
        app.tap("atlas-native-person-album")
        // Its header is replaced when the photos arrive, and a field opened just before goes with it.
        app.awaitPhotos("Ada's photos", ADA)
        app.tap("atlas-search-expand")
        app.waitFor("its field") { app.exists(PAGE_FIELD) }
        return PAGE_FIELD
    }

    private fun ask(field: String, words: String) {
        app.node(field).performTextInput(words)
        app.node(field).performImeAction()
    }

    private fun describe(field: String, found: List<Long>) {
        ask(field, WORDS)
        app.awaitPhotos("the scenes, best first", found)
    }

    private fun says(text: String) = app.exists(hasText(text, substring = true))

    // A rotation

    /** Before, the words came back without their scenes, and the page said that nothing was found. */
    @Test fun theSearchTabFindsItsScenesAgainAfterARotationWithTheSelectionAmongThem() {
        describe(openSearchTab(), RANKING)
        app.holdPhoto(RANKING[0])
        app.awaitSelection("1 selected")
        app.tapPhoto(RANKING[2])
        app.awaitSelection("2 selected")
        app.recreate()
        app.waitFor("the same photos, two of them chosen") {
            assertFalse("nothing is found, which is not true", says("No results"))
            app.photos() == RANKING && app.chosen() == setOf(RANKING[0], RANKING[2])
        }
        app.awaitSelection("2 selected")
        app.back()
        app.awaitSelection(null)
        app.node(LIBRARY_FIELD).assertTextContains(WORDS)
    }

    /** What the words match by themselves is there first; it may not pass for the whole list. */
    @Test fun aSelectionOfWordsAndScenesIsKeptWhole() {
        val both = HARBOUR_IDS + RANKING.filter { it !in HARBOUR_IDS }
        ask(openSearchTab(), "Harbour")
        app.awaitPhotos("the album's photos, then the scenes", both)
        app.holdPhoto(both.first())
        app.awaitSelection("1 selected")
        app.tapPhoto(both.last())
        app.awaitSelection("2 selected")
        // A slow phone: the words' own photos are found long before the scenes.
        val answer = CountDownLatch(1)
        scenes.held = answer
        app.recreate()
        app.frames(60)
        answer.countDown()
        app.awaitPhotos("the same", both)
        app.awaitSelection("2 selected")
        assertEquals(setOf(both.first(), both.last()), app.chosen())
    }

    /** A page that comes back looks for its scenes again; that is no reason to offer the language file again. */
    private fun notNowHoldsThroughARotation(open: () -> String) {
        scenes.languageFile = false
        ask(open(), "IMG_2266")
        // Short, over the photo the words did find (#2643).
        app.waitFor("the offer") { app.exists(OFFER) }
        compose.onNode(hasText("Not now")).performClick()
        app.waitFor("the offer is gone") { !app.exists(OFFER) && !app.exists(WHOLE_OFFER) }
        app.recreate()
        app.waitFor("the results") { app.photos().isNotEmpty() }
        app.frames(60)
        assertFalse("it was said once", app.exists(OFFER) || app.exists(WHOLE_OFFER))
    }

    @Test fun notNowHoldsOnTheSearchTab() = notNowHoldsThroughARotation(::openSearchTab)
    @Test fun notNowHoldsInAnAlbum() = notNowHoldsThroughARotation(::openHarbour)
    @Test fun notNowHoldsOnAPersonsPage() = notNowHoldsThroughARotation(::openAda)

    @Test fun aPhotoOpenedOnTheSearchTabAndTurnedLeadsBackToItsScenes() {
        describe(openSearchTab(), RANKING)
        app.tapPhoto(RANKING[3])
        app.waitFor("the photo") { app.exists("atlas-viewer") }
        app.recreate()
        app.waitFor("the photo, turned") { app.exists("atlas-viewer") }
        app.back()
        app.waitFor("the scenes") {
            assertFalse("nothing is found, which is not true", says("No results"))
            !app.exists("atlas-viewer") && app.photos() == RANKING
        }
    }

    /** Only the Search key looks for scenes; a page that comes back does so for the words the key took. */
    @Test fun wordsThatAreOnlyTypedLookForNoScenesAfterARotation() {
        val field = openSearchTab()
        describe(field, RANKING)
        app.node(field).performTextClearance()
        app.node(field).performTextInput("Harbour")
        app.awaitPhotos("what the new words match", HARBOUR_IDS)
        app.recreate()
        app.awaitPhotos("the same", HARBOUR_IDS)
        assertEquals("never asked for the words that were only typed", setOf(WORDS), scenes.asked.toSet())
        app.node(field).performImeAction()
        app.awaitPhotos("and with their scenes", HARBOUR_IDS + RANKING.filter { it !in HARBOUR_IDS })
    }

    // Another photo access

    private fun anotherAccessClearsItAndSaysSo(field: String) {
        app.leaveAndReturn { library.access(images = false, videos = false, selected = true) }
        app.waitFor("why the search is gone") { says(ENDED) }
        assertFalse("the old words", app.exists(hasTestTag(field) and hasText(WORDS)) ||
            app.exists(hasTestTag(field) and hasText("Harbour")))
        assertFalse(says("scene match"))
    }

    @Test fun theWordsOfAnAlbum() = openHarbour().let { ask(it, "IMG_2266"); anotherAccessClearsItAndSaysSo(it) }
    @Test fun theScenesOfAnAlbum() = openHarbour().let { describe(it, HARBOUR_BEST); anotherAccessClearsItAndSaysSo(it) }
    @Test fun theWordsOfPictures() = openPictures().let { ask(it, "Harbour"); anotherAccessClearsItAndSaysSo(it) }
    @Test fun theScenesOfPictures() = openPictures().let { describe(it, RANKING); anotherAccessClearsItAndSaysSo(it) }
    @Test fun theWordsOfAPersonsPage() = openAda().let { ask(it, "Harbour"); anotherAccessClearsItAndSaysSo(it) }
    @Test fun theScenesOfAPersonsPage() = openAda().let { describe(it, ADA_BEST); anotherAccessClearsItAndSaysSo(it) }

    @Test fun aPageWithoutASearchSaysNothingOfOne() {
        openHarbour()
        app.leaveAndReturn { library.access(images = false, videos = false, selected = true) }
        app.waitFor("People follows the other access") { people.ready }
        repeat(60) { app.frames(1); assertFalse(says(ENDED)) }
    }

    // Back while "Not right?" marks photos

    private fun mark(photo: Long?) {
        app.tap("atlas-scene-feedback")
        app.waitFor("Atlas asks first, once") {
            app.exists("atlas-scene-feedback-consent") || app.exists("atlas-scene-mark-wrong") }
        if (app.exists("atlas-scene-feedback-consent")) compose.onNode(hasText("Turn on")).performClick()
        app.tap("atlas-scene-mark-wrong")
        app.waitFor("marking") { app.exists("atlas-scene-marking") }
        if (photo == null) return
        app.tapPhoto(photo)
        app.waitFor("the mark") { app.chosen() == setOf(photo) }
    }

    /** Before, Back closed the whole search, on the Search tab even the tab, and the marks were lost. */
    private fun backEndsTheMarkingOnly(field: String, found: List<Long>) {
        describe(field, found)
        mark(found.last())
        app.back()
        app.waitFor("the mark is noted, as by Done") { says("Noted 1 photo that didn\u2019t fit") }
        fun stillTheSearch() {
            assertFalse(app.exists("atlas-scene-marking"))
            assertEquals("the search is still there", found, app.photos())
            assertEquals(emptySet<Long>(), app.chosen())
            app.node(field).assertTextContains(WORDS)
        }
        stillTheSearch()
        compose.onNode(hasText("OK")).performClick()
        mark(null)
        app.back()
        app.waitFor("nothing marked, nothing noted") { !app.exists("atlas-scene-marking") }
        assertFalse(app.exists("atlas-scene-feedback-done"))
        stillTheSearch()
    }

    @Test fun backWhileMarkingOnTheSearchTab() = backEndsTheMarkingOnly(openSearchTab(), RANKING)
    @Test fun backWhileMarkingInAnAlbum() = backEndsTheMarkingOnly(openHarbour(), HARBOUR_BEST)
    @Test fun backWhileMarkingInPictures() = backEndsTheMarkingOnly(openPictures(), RANKING)
    @Test fun backWhileMarkingOnAPersonsPage() = backEndsTheMarkingOnly(openAda(), ADA_BEST)

    private companion object {
        const val WORDS = "beach at sunset"
        const val ENDED = "Photo access changed, so your search was cleared."
        const val HARBOUR = "ATLAS-Harbour"
        const val PAGE_FIELD = "atlas-scoped-search-field"
        const val LIBRARY_FIELD = "atlas-search-field"
        const val OFFER = "atlas-scene-language-offer"
        const val WHOLE_OFFER = "atlas-scene-language-file"
        /** What the whole library looks like the description, best first. */
        val RANKING = listOf(4L, 9L, 2L, 1L, 7L, 12L, 5L)
        val HARBOUR_IDS = listOf(1L, 3L, 5L, 7L, 9L, 11L)
        val HARBOUR_BEST = RANKING.filter { it in HARBOUR_IDS }
        val ADA = listOf(1L, 2L, 3L, 4L)
        val ADA_BEST = RANKING.filter { it in ADA }
        val COLORS = listOf(0xFF2F7F86, 0xFFB5533C, 0xFFE0A84B, 0xFF4F6D3A, 0xFF6B5B95, 0xFF88B0C9, 0xFF9C6B4E)
            .map { it.toInt() }
    }
}
