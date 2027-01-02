package nl.atlas.gallery

import android.app.Activity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.ViewModelProvider
import nl.atlas.gallery.featuresearch.visual.FindSimilarSession
import nl.atlas.gallery.testkit.AppDriver
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePeople
import nl.atlas.gallery.testkit.FakePicture
import nl.atlas.gallery.testkit.InventedVisualIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A very large selection (LIMIT-1 #1196) in a list of results (SELECT-2 #1187), in the real
 * MainActivity: the matches of a picture inside an album, on a page over the rest of the app. Two
 * questions of Android, its progress in between, and what is left to do stay with those results.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class LargeBatchOnResultsJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    /** Newest first, ids from 1. All but the first look like the first. */
    private val library = FakeMediaLibrary(List(SIZE) {
        FakePicture("IMG_1196_$it.png", "Pictures/$HARBOUR/", 1_790_000_000_000L - it * 1_000L)
    })
    private val people = FakePeople()
    private val app = AppDriver(compose)

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(people).around(compose)

    /** The matches of photo 1 in Harbour, all chosen. */
    private fun chooseAll(look: AppDriver.Look = AppDriver.Look.LIGHT) {
        app.waitFor("Pictures") { app.photos().isNotEmpty() }
        app.waitFor("People follows the library") { people.ready }
        compose.runOnUiThread {
            val vm = ViewModelProvider(compose.activity)[GalleryViewModel::class.java]
            val kept = checkNotNull(vm.rotation.results)
            vm.rotation.results = RetainedSearch(kept.host, kept.facePort, kept.face, FindSimilarSession(
                InventedVisualIndex(kept.facePort, vm.publishedInventory.value.items, (2L..SIZE).toList()),
                vm::searchRows, library = vm::searchedLibrary))
        }
        app.recreate()
        app.openCollection("albums", "atlas-album-card")
        val folder = hasTestTag("atlas-album-card") and hasText(HARBOUR, substring = true)
        app.waitFor("the folder") { app.exists(folder) }
        compose.onNode(folder).performClick()
        app.waitFor("its photos") { app.photos().isNotEmpty() }
        app.tap("atlas-search-expand")
        app.tap("atlas-bottom-search-picture")
        app.tap("atlas-search-inside-photo-0")
        app.tap("atlas-search-inside-find")
        app.waitFor("the matches") { app.exists("${RESULT}0") }
        app.recreate(look::apply)
        app.awaitStill(GRID)
        app.waitFor("the first of them") { app.exists("${RESULT}0") }
        app.hold(app.node("${RESULT}0"))
        app.awaitSelection("1 selected")
        app.tap("atlas-selection-all")
        app.awaitSelection("${batch(SIZE - 1)} selected")
    }

    private fun chooseAllButThree() {
        chooseAll()
        for (tile in 0..2) app.node("$RESULT$tile").performClick()
        app.awaitSelection("${batch(CHOSEN)} selected")
    }

    private fun batch(count: Int) = "%,d".format(java.util.Locale.getDefault(), count)

    @Test fun theTrashOpensFromTheMatchesAndBackReturnsToThem() {
        chooseAllButThree()
        app.tap("atlas-selection-trash")
        app.waitFor("Android's first question") { library.requests.size == 1 }
        library.allow()
        app.answerDialog(Activity.RESULT_OK)
        app.waitFor("Android's second question") { library.requests.size == 2 }
        app.waitFor("how far it is, on this page") { app.exists("atlas-batch-panel") && app.exists(GRID) }
        app.frame("select-1187-batch-inside-light")
        library.allow()
        app.answerDialog(Activity.RESULT_OK)
        app.awaitSelection(null)
        app.waitFor("the three that were not chosen") { app.tiles(RESULT).size == 3 }
        app.tap("atlas-batch-open-trash")
        app.waitFor("the trash") { app.exists("atlas-trash") }
        app.back()
        app.waitFor("the trash closes") { !app.exists("atlas-trash") }
        app.back()
        app.waitFor("the matches again") { app.tiles(RESULT).size == 3 }
    }

    /** Above 500 photos the phone's turn does not keep the choice itself; the batch gives its rest back. */
    @Test fun whatIsLeftToDoIsChosenAgainAfterARotation() {
        chooseAllButThree()
        app.tap("atlas-selection-trash")
        app.waitFor("Android's first question") { library.requests.size == 1 }
        app.recreate()
        app.awaitStill(GRID)
        // Android moved two of them and no others, and the second question is answered with No.
        library.trash(*library.requests.single().ids.take(2).toLongArray())
        app.answerDialog(Activity.RESULT_OK)
        app.waitFor("Android's second question") { library.requests.size == 2 }
        app.answerDialog(Activity.RESULT_CANCELED)
        app.awaitSelection("${batch(CHOSEN - 2)} selected")
        assertEquals("the three stay out of it", 3, app.tiles(RESULT).size - app.chosen(RESULT).size)
        assertTrue("still the matches", app.exists(GRID))
    }

    /** Large text makes the pill higher, and the line about Share stands above it: the page makes room for both. */
    @Test fun theLastMatchesScrollClearOfWhatStandsAtTheBottom() {
        chooseAll(AppDriver.Look.FONT200)
        app.waitFor("why Share waits") { app.exists("atlas-selection-share-limit") }
        app.node(GRID).performScrollToIndex(SIZE - 1)
        app.node(GRID).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 10_000f) }
        app.awaitStill(GRID)
        app.frame("select-1187-last-row-inside-font200")
        val last = app.node("$RESULT${SIZE - 2}").fetchSemanticsNode().boundsInRoot
        val line = app.node("atlas-selection-share-limit").fetchSemanticsNode().boundsInRoot
        assertTrue("the last match ends at ${last.bottom}, the line starts at ${line.top}", last.bottom <= line.top)
    }

    private companion object {
        const val SIZE = 2_050
        /** All matches but three: more than Android is asked for at once, and than Undo can bring back. */
        const val CHOSEN = SIZE - 4
        const val HARBOUR = "ATLAS-Harbour"
        const val RESULT = "atlas-search-inside-result-"
        const val GRID = "atlas-search-inside-grid"
    }
}
