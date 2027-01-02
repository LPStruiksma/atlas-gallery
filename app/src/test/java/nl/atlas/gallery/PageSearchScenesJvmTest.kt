package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.ViewModelProvider
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * FIND-1 (#180): "beach at sunset" in an album's or Pictures' own search, in the real MainActivity.
 * Before it such words found nothing there; only the Search tab and a person's page knew scenes.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PageSearchScenesJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    /** Newest first, all of one day, ids from 1: odd ones in Harbour, even ones in Hills. */
    private val library = FakeMediaLibrary(List(12) { picture("IMG_180_$it.png", it) })
    private val people = FakePeople()
    private val scenes = InventedScenes(RANKING)
    private val app = AppDriver(compose)

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(people).around(scenes).around(compose)

    private fun picture(name: String, step: Int, folder: String = if (step % 2 == 0) HARBOUR else HILLS) =
        FakePicture(name, "Pictures/$folder/", 1_790_000_000_000L - step * 1_000L, COLORS[step % COLORS.size])

    private fun openHarbour() {
        app.waitFor("Pictures") { app.photos().size == 12 }
        app.waitFor("People follows the library") { people.ready }
        app.openCollection("albums", "atlas-album-card")
        val folder = hasTestTag("atlas-album-card") and hasText(HARBOUR, substring = true)
        app.waitFor("the folder") { app.exists(folder) }
        compose.onNode(folder).performClick()
        app.awaitPhotos("Harbour", HARBOUR_IDS)
        app.tap("atlas-search-expand")
        app.waitFor("its field") { app.exists(FIELD) }
    }

    private fun describe(words: String = WORDS) {
        app.node(FIELD).performTextInput(words)
        app.node(FIELD).performImeAction()
    }

    private fun says(text: String) = app.exists(hasText(text, substring = true))
    private fun dateHeaders() = app.exists(SemanticsMatcher("a date header") { node ->
        node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-timeline-header-") })
    private fun chooseOrder(key: String) {
        app.tap("atlas-photos-sort")
        app.tap("atlas-media-sort-$key")
    }

    @Test fun anAlbumShowsItsOwnScenesInTheLibrarysRanking() {
        openHarbour()
        app.node(FIELD).performTextInput(WORDS)
        app.waitFor("the words themselves match nothing") { app.photos().isEmpty() }
        assertTrue("typing asks no scene search", scenes.asked.isEmpty())
        app.node(FIELD).performImeAction()
        app.awaitPhotos("Harbour's own, best first", HARBOUR_BEST)
        assertEquals(listOf(WORDS), scenes.asked.toList())
        assertTrue(says("${HARBOUR_BEST.size} scene matches, best first"))
        assertFalse("best first is no date order", dateHeaders())
        app.framesInEveryLook("find1-180-album") { app.awaitPhotos("the same", HARBOUR_BEST) }
        app.node(FIELD).performTextClearance()
        app.awaitPhotos("the album as it was", HARBOUR_IDS)
        assertTrue(dateHeaders())
        assertFalse(says("scene match"))
    }

    @Test fun anotherOrderIsOneTapAway() {
        openHarbour()
        describe()
        app.awaitPhotos("best first", HARBOUR_BEST)
        app.waitFor("the order line under the field") { app.exists(hasContentDescription("Sort: Relevance")) }
        app.tap("atlas-photos-sort")
        app.waitFor("the choice") { app.exists("atlas-media-sort-relevance") }
        app.frame("find1-180-order-menu-light")
        app.tap("atlas-media-sort-date_created")
        app.awaitPhotos("the same photos, newest first", HARBOUR_BEST.sorted())
        assertTrue("by day again", dateHeaders())
        assertTrue(says("${HARBOUR_BEST.size} scene matches") && !says("best first"))
        app.frame("find1-180-album-date-light")
        app.tap("atlas-photos-sort-direction")
        app.awaitPhotos("oldest first", HARBOUR_BEST.sortedDescending())
        chooseOrder("relevance")
        app.awaitPhotos("best first again", HARBOUR_BEST)
        assertEquals("the order is no new search", 1, scenes.asked.toSet().size)
        app.node(FIELD).performTextClearance()
        app.awaitPhotos("the album in its own order, which a search never changes", HARBOUR_IDS)
    }

    @Test fun theWordsOwnMatchesComeFirst() {
        library.add(picture("$WORDS.png", 20, HARBOUR))
        app.waitFor("the new photo") { app.photos().size == 13 }
        app.waitFor("People follows it") { people.ready }
        app.openCollection("albums", "atlas-album-card")
        val folder = hasTestTag("atlas-album-card") and hasText(HARBOUR, substring = true)
        app.waitFor("the folder") { app.exists(folder) }
        compose.onNode(folder).performClick()
        app.awaitPhotos("Harbour", HARBOUR_IDS + 13L)
        app.tap("atlas-search-expand")
        app.waitFor("its field") { app.exists(FIELD) }
        app.node(FIELD).performTextInput(WORDS)
        app.awaitPhotos("the photo with that name", listOf(13L))
        app.node(FIELD).performImeAction()
        // Once the scenes are asked for, the name's match never leaves the screen.
        app.waitFor("name first, then the scenes") {
            assertTrue(13L in app.photos())
            app.photos() == listOf(13L) + HARBOUR_BEST
        }
    }

    /** Every worker thread is busy, so whatever the page works out takes many frames: none of them is without the photo. */
    @Test fun theWordsOwnMatchStaysWhileTheScenesArePutBesideIt() {
        library.add(picture("$WORDS.png", 20, HARBOUR))
        app.waitFor("the new photo") { app.photos().size == 13 }
        app.waitFor("People follows it") { people.ready }
        app.openCollection("albums", "atlas-album-card")
        val folder = hasTestTag("atlas-album-card") and hasText(HARBOUR, substring = true)
        app.waitFor("the folder") { app.exists(folder) }
        compose.onNode(folder).performClick()
        app.awaitPhotos("Harbour", HARBOUR_IDS + 13L)
        app.tap("atlas-search-expand")
        app.waitFor("its field") { app.exists(FIELD) }
        app.node(FIELD).performTextInput(WORDS)
        app.awaitPhotos("the photo with that name", listOf(13L))
        val busy = AtomicBoolean(true)
        // Each holds its thread for a moment and then queues again behind the page's own work.
        repeat(2 * Runtime.getRuntime().availableProcessors()) {
            CoroutineScope(Dispatchers.Default).launch { while (busy.get()) { Thread.sleep(20); yield() } }
        }
        try {
            app.node(FIELD).performImeAction()
            val seen = LinkedHashSet<List<Long>>()
            app.waitFor("name first, then the scenes") {
                app.photos().also { seen += it } == listOf(13L) + HARBOUR_BEST
            }
            assertEquals("what the page showed on the way", listOf(listOf(13L), listOf(13L) + HARBOUR_BEST), seen.toList())
        } finally {
            busy.set(false)
        }
    }

    @Test fun picturesFindsScenesFromItsBar() {
        app.waitFor("Pictures") { app.photos().size == 12 }
        app.waitFor("People follows the library") { people.ready }
        app.tap("atlas-nav-search")
        app.waitFor("the bar") { app.exists(FIELD) }
        describe()
        app.awaitPhotos("the whole library's ranking", RANKING)
        assertFalse("no line that says nothing matches", app.exists("atlas-bottom-search-no-results"))
        app.framesInEveryLook("find1-180-pictures") { app.awaitPhotos("the same", RANKING) }
    }

    @Test fun aPhotoARotationAndANewPhotoKeepTheScenes() {
        openHarbour()
        describe()
        app.awaitPhotos("best first", HARBOUR_BEST)
        app.tapPhoto(HARBOUR_BEST[1])
        app.waitFor("the photo opens") { app.exists("atlas-viewer") }
        app.back()
        app.awaitPhotos("back on the scenes", HARBOUR_BEST)
        app.recreate()
        app.awaitPhotos("after a rotation", HARBOUR_BEST)
        library.add(picture("IMG_180_new.png", 0))
        app.waitFor("People follows the new photo") {
            assertTrue("the scenes never leave the screen", app.photos().isNotEmpty())
            people.ready
        }
        repeat(40) { app.frames(1); assertEquals(HARBOUR_BEST, app.photos()) }
    }

    /** The order picked for these scenes (#177) stays through all that, and the viewer pages in it. */
    @Test fun aPhotoARotationAndAChangedLibraryKeepThePickedOrder() {
        openHarbour()
        describe()
        app.awaitPhotos("best first", HARBOUR_BEST)
        chooseOrder("size")
        val largest = HARBOUR_BEST.sortedDescending()
        app.awaitPhotos("largest first", largest)
        app.tapPhoto(largest[1])
        app.waitFor("the photo opens") { app.exists("atlas-viewer") }
        assertEquals("the viewer's order", largest, viewer())
        app.back()
        app.awaitPhotos("back on the scenes", largest)
        app.recreate()
        app.awaitPhotos("after a rotation", largest)
        library.trash(largest[0])
        app.waitFor("the trashed photo leaves, the others stay") {
            assertTrue("the scenes never leave the screen", app.photos().containsAll(largest.drop(1)))
            app.photos() == largest.drop(1)
        }
        app.waitFor("People follows it") { people.ready }
        repeat(40) { app.frames(1); assertEquals(largest.drop(1), app.photos()) }
        assertTrue(app.exists(hasContentDescription("Sort: Size, largest first")))
    }

    private fun viewer(): List<Long>? {
        lateinit var vm: GalleryViewModel
        compose.runOnUiThread { vm = ViewModelProvider(compose.activity)[GalleryViewModel::class.java] }
        return vm.rotation.viewer?.items?.map { it.id }
    }

    @Test fun anotherPhotoAccessTakesTheScenesAway() {
        openHarbour()
        describe()
        app.awaitPhotos("best first", HARBOUR_BEST)
        app.leaveAndReturn { library.access(images = false, videos = false, selected = true) }
        app.waitFor("the scenes are gone") { !says("scene match") }
        repeat(40) { app.frames(1); assertFalse("no scene of the old access", says("scene match")) }
    }

    @Test fun theLanguageFileIsAskedForOnThePage() {
        scenes.languageFile = false
        openHarbour()
        describe()
        app.waitFor("the card") { app.exists("atlas-scene-language-file") }
        assertFalse("nothing is certain yet", says("No results for"))
        app.framesInEveryLook("find1-180-language-file") {
            app.waitFor("the card") { app.exists("atlas-scene-language-file") }
        }
        compose.onNode(hasText("Not now")).performClick()
        app.waitFor("only the words count now") { says("No results for \u201C$WORDS\u201D") }
        assertFalse(app.exists("atlas-scene-language-file"))
        app.frame("find1-180-no-results-light")
    }

    /** #2643: the photos that were found stand whole above the open search bar. */
    @Test fun whatPicturesFoundStandsAboveTheSearchBar() {
        scenes.languageFile = false
        app.waitFor("Pictures") { app.photos().size == 12 }
        app.waitFor("People follows the library") { people.ready }
        app.tap("atlas-nav-search")
        app.waitFor("its field") { app.exists(FIELD) }
        describe("IMG_180")
        app.waitFor("the short offer") { app.exists(OFFER) && !app.exists("atlas-scene-language-file") }
        app.waitFor("the matches") { app.photos().isNotEmpty() }
        app.framesInEveryLook("find1-2643-pictures-offer") { app.waitFor("the offer") { app.exists(OFFER) } }
        val bar = compose.onNodeWithTag("atlas-bottom-search-frame", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val photo = app.photo(app.photos().first()).getUnclippedBoundsInRoot()
        assertTrue("the first row ends at ${photo.bottom}, the bar starts at ${bar.top}", photo.bottom <= bar.top)
    }

    /** The offer leaves room for what the words found: it is short until "More". */
    @Test fun theOfferOfTheLanguageFileDoesNotPushTheMatchesOffThePage() {
        scenes.languageFile = false
        openHarbour()
        describe("IMG_180")
        app.waitFor("the short offer") { app.exists(OFFER) && !app.exists("atlas-scene-language-file") }
        assertAMatchIsInView("upright")
        for ((look, change) in listOf<Pair<String, () -> Unit>>(
            "font200" to { RuntimeEnvironment.setFontScale(2f) },
            "land" to { RuntimeEnvironment.setFontScale(1f); RuntimeEnvironment.setQualifiers("+land") }
        )) {
            app.recreate(change)
            app.waitFor("$look: the short offer") { app.exists(OFFER) && !app.exists("atlas-scene-language-file") }
            app.waitFor("$look: the matches") { app.photos().isNotEmpty() }
            app.frame("find1-180-language-offer-$look")
            assertAMatchIsInView(look)
        }
        val (scope, faces) = listOf("atlas-search-scope-screen", "atlas-bottom-search-faces")
            .map { app.node(it).getUnclippedBoundsInRoot() }
        assertEquals("on its side the page has one row of chips", scope.top to scope.bottom, faces.top to faces.bottom)
        assertFalse("nothing is downloaded without its size and source in view", app.exists(hasText("Download")))
        compose.onNode(hasContentDescription("More about search by what\u2019s in your photos")).performClick()
        app.waitFor("the whole offer") { app.exists(hasText("Download")) && !app.exists(OFFER) }
        assertTrue(says("It downloads from Google and stays on this phone"))
        compose.onNode(hasText("Not now")).performScrollTo().performClick()
        app.waitFor("the matches alone") { !app.exists("atlas-scene-language-file") && !app.exists(OFFER) }
    }

    /** At least half of a match lies on the page, clear of the floating bar. */
    private fun assertAMatchIsInView(where: String) {
        val bar = compose.onNodeWithTag("atlas-nav-pill", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val page = compose.onAllNodes(isRoot()).onFirst().getUnclippedBoundsInRoot()
        val tile = app.photo(app.photos().first()).getUnclippedBoundsInRoot()
        // On its side the bar lies beside the first photo, not over it.
        val floor = if (tile.right <= bar.left) page.bottom else bar.top
        assertTrue("$where: the first match starts at ${tile.top} and the page ends at $floor",
            tile.top + (tile.bottom - tile.top) / 2 <= floor)
    }

    /** On its side at 200% text the card is taller than the page: its buttons can be reached. */
    @Test fun aCardOnASmallPageScrolls() {
        scenes.languageFile = false
        openHarbour()
        describe()
        app.waitFor("the card") { app.exists("atlas-scene-language-file") }
        app.recreate { RuntimeEnvironment.setQualifiers("+land"); RuntimeEnvironment.setFontScale(2f) }
        app.waitFor("the card") { app.exists("atlas-scene-language-file") }
        app.frame("find1-180-language-file-land-font200")
        assertTheButtonsClearTheBar("on its side")
        app.frame("find1-180-language-file-land-font200-end")
        app.recreate { RuntimeEnvironment.setQualifiers("+port") }
        app.waitFor("the card") { app.exists("atlas-scene-language-file") }
        assertTheButtonsClearTheBar("upright")
        app.frame("find1-180-language-file-font200-end")
        compose.onNode(hasText("Not now")).performClick()
        app.waitFor("only the words count now") { !app.exists("atlas-scene-language-file") }
    }

    /** A swipe up on the card brings its buttons above the floating bar, where a thumb can reach them. */
    private fun assertTheButtonsClearTheBar(where: String) {
        // From above the bar, more than once: the card can be taller than the window.
        repeat(3) {
            compose.onAllNodes(isRoot()).onFirst().performTouchInput { swipeUp(startY = height * 0.5f, endY = 0f) }
            compose.waitForIdle()
        }
        val bar = compose.onNodeWithTag("atlas-nav-pill", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val button = compose.onNode(hasText("Not now")).getUnclippedBoundsInRoot()
        assertTrue("$where: the button ends at ${button.bottom}, the bar starts at ${bar.top}",
            button.bottom <= bar.top)
    }

    @Test fun aFailureShowsItsOwnReasonAndAnotherTryWorks() {
        scenes.failure = IllegalStateException("Synthetic text tower: tensor 7 is missing")
        openHarbour()
        describe()
        app.waitFor("the reason") {
            says("java.lang.IllegalStateException: Synthetic text tower: tensor 7 is missing") }
        app.frame("find1-180-failure-light")
        scenes.failure = null
        compose.onNode(hasText("Try again")).performClick()
        app.awaitPhotos("the scenes", HARBOUR_BEST)
    }

    /** "Not right?" marks photos on the page itself; nothing opens or gets selected meanwhile. */
    @Test fun aWrongPhotoIsMarkedInTheAlbum() {
        openHarbour()
        describe()
        app.awaitPhotos("best first", HARBOUR_BEST)
        app.tap("atlas-scene-feedback")
        app.waitFor("Atlas asks first") { app.exists("atlas-scene-feedback-consent") }
        compose.onNode(hasText("Turn on")).performClick()
        app.waitFor("the choices") { app.exists("atlas-scene-mark-wrong") }
        app.tap("atlas-scene-mark-wrong")
        app.waitFor("marking") { app.exists("atlas-scene-marking") }
        app.tapPhoto(HARBOUR_BEST.last())
        app.waitFor("the mark") { app.chosen() == setOf(HARBOUR_BEST.last()) }
        assertEquals("a mark is no selection", null, app.selectionTitle())
        app.frame("find1-180-marking-light")
        compose.onNode(hasText("Done")).performClick()
        app.waitFor("noted") { says("Noted 1 photo that didn\u2019t fit") }
        assertTrue(app.chosen().isEmpty())
    }

    @Test fun aSelectionIsMadeAmongTheScenes() {
        openHarbour()
        describe()
        app.awaitPhotos("best first", HARBOUR_BEST)
        app.holdPhoto(HARBOUR_BEST[2])
        app.awaitSelection("1 selected")
        assertEquals(setOf(HARBOUR_BEST[2]), app.chosen())
        app.back()
        app.awaitPhotos("the scenes again", HARBOUR_BEST)
    }

    private companion object {
        const val WORDS = "beach at sunset"
        const val HARBOUR = "ATLAS-Harbour"
        const val HILLS = "ATLAS-Hills"
        const val FIELD = "atlas-scoped-search-field"
        const val OFFER = "atlas-scene-language-offer"
        /** What the whole library looks like the description, best first. */
        val RANKING = listOf(4L, 9L, 2L, 1L, 7L, 12L, 5L)
        val HARBOUR_IDS = listOf(1L, 3L, 5L, 7L, 9L, 11L)
        val HARBOUR_BEST = RANKING.filter { it in HARBOUR_IDS }
        val COLORS = listOf(0xFF2F7F86, 0xFFB5533C, 0xFFE0A84B, 0xFF4F6D3A, 0xFF6B5B95, 0xFF88B0C9, 0xFF9C6B4E)
            .map { it.toInt() }
    }
}
