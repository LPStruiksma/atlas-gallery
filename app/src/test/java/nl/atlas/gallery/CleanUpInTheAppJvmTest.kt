package nl.atlas.gallery

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import java.io.ByteArrayOutputStream
import java.time.ZoneId
import java.time.ZonedDateTime
import nl.atlas.gallery.testkit.AppDriver
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePicture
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

/** ONE-7 (#1222) in the real MainActivity: five ways in from Clean up, and Back is always one step. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class CleanUpInTheAppJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val harbour = "Pictures/ATLAS-Harbour/"
    private val hills = "Pictures/ATLAS-Hills/"
    private fun day(month: Int, day: Int) =
        ZonedDateTime.of(2026, month, day, 12, 0, 0, 0, ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun png(color: Int): ByteArray = ByteArrayOutputStream().also { out ->
        Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
            .compress(Bitmap.CompressFormat.PNG, 100, out)
    }.toByteArray()
    private fun copy(name: String, folder: String, at: Long) = png(Color.RED).let { bytes ->
        FakePicture(name, folder, at, sizeBytes = bytes.size.toLong(), file = { bytes })
    }

    // 1 to 3 are one file three times; 4 to 8 are larger and all different.
    private val library = FakeMediaLibrary(listOf(
        copy("copy_a.png", harbour, day(11, 3)), copy("copy_b.png", harbour, day(11, 2)),
        copy("copy_c.png", hills, day(10, 1))) +
        List(5) { FakePicture("IMG_1222_$it.png", hills, day(9, 10 + it), 0xFF202020.toInt() + it * 40, sizeBytes = 900_000L + it) })
    private val app = AppDriver(compose)

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(compose)

    private fun press(list: String, row: String) {
        app.waitFor(list) { app.exists(list) }
        app.node(list).performScrollToNode(hasTestTag(row))
        app.node(row).performSemanticsAction(SemanticsActions.OnClick)
    }
    private fun openCleanUp() {
        app.waitFor("Pictures") { app.photos().isNotEmpty() }
        app.tap("atlas-nav-albums")
        press("atlas-collections-list", "atlas-collections-clean-up")
        cleanUp()
    }
    private fun cleanUp() = app.waitFor("Clean up") { app.exists("atlas-clean-up") }
    private fun tool(name: String) = press("atlas-clean-up-list", "atlas-clean-up-$name")
    private fun line(name: String): String? {
        val row = hasTestTag("atlas-clean-up-$name")
        app.node("atlas-clean-up-list").performScrollToNode(row)
        return compose.onNode(row).fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }.getOrNull(1)
    }
    private fun title() = compose.onAllNodes(hasTestTag("atlas-header-title")).fetchSemanticsNodes()
        .singleOrNull()?.config?.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }
    private fun collectionsLit() = app.exists(hasTestTag("atlas-nav-albums") and isSelected())

    @Test fun theFirstLookWaitsForTheButtonAndThenSaysWhatThereIsToGain() {
        openCleanUp()
        assertEquals("Not checked yet", line("exact"))
        assertTrue(app.exists("atlas-clean-up-start"))
        app.frame("one7-app-clean-up")
        app.tap("atlas-clean-up-start")
        app.waitFor("the copies") { line("exact")?.startsWith("2 extra copies, up to ") == true }
        assertFalse(app.exists("atlas-clean-up-start"))

        tool("exact")
        app.waitFor("Exact copies") { app.exists("photo-dna-exact-group") }
        assertEquals("Exact copies", compose.onNode(hasTestTag("atlas-header-title")).fetchSemanticsNode()
            .config[SemanticsProperties.Text].joinToString("") { it.text })
        assertFalse("only the copies", app.exists(hasText("Similar photos", substring = true)))
        // A copy is selected, looked at and still selected.
        val second = compose.onAllNodes(hasTestTag("photo-dna-stage"))[1]
        second.performSemanticsAction(SemanticsActions.OnClick)
        app.waitFor("one selected") { app.exists(hasTestTag("photo-dna-final-review") and isEnabled()) }
        app.frame("one7-app-copies")
        compose.onAllNodes(hasTestTag("atlas-photo-dna-thumb")).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        app.waitFor("the viewer") { app.exists("atlas-viewer") }
        app.back()
        app.waitFor("Exact copies again") { app.exists("photo-dna-exact-group") && !app.exists("atlas-viewer") }
        assertTrue("still selected", app.exists(hasTestTag("photo-dna-final-review") and isEnabled()))

        // The same three one at a time; Back is the page they came from.
        app.node("photo-dna-declutter-group").performSemanticsAction(SemanticsActions.OnClick)
        app.waitFor("the three copies") { app.exists(hasTestTag("atlas-declutter-progress") and hasText("Reviewed 0 of 3")) }
        app.back()
        app.waitFor("Exact copies after the deck") { app.exists("photo-dna-exact-group") }
        app.back()
        cleanUp()
        tool("similar")
        app.waitFor("Similar photos") { app.exists(hasTestTag("atlas-header-title") and hasText("Similar photos")) }
        assertFalse("only the pairs", app.exists("photo-dna-exact-group"))
        app.back()
        cleanUp()
        app.back()
        app.waitFor("Collections") { app.exists("atlas-collections-landing") }
    }

    /** What was selected on the page is gone with it, however it was left. */
    @Test fun aSelectedCopyIsNotSelectedAnymoreOnALaterVisit() {
        openCleanUp()
        app.waitFor("the copies") {
            // After an earlier look it starts by itself, without the button.
            if (app.exists("atlas-clean-up-start")) app.node("atlas-clean-up-start").performSemanticsAction(SemanticsActions.OnClick)
            line("exact")?.startsWith("2 extra copies, up to ") == true
        }
        val ways = listOf<Pair<String, () -> Unit>>(
            "Collections in the bar" to { app.tap("atlas-nav-albums") },
            "Pictures in the bar" to {
                app.tap("atlas-nav-photos")
                app.waitFor("Pictures") { app.photos().isNotEmpty() }
                app.tap("atlas-nav-albums")
            },
            "Back" to { app.back(); cleanUp(); app.back() })
        for ((way, leave) in ways) {
            tool("exact")
            app.waitFor("Exact copies") { app.exists("photo-dna-exact-group") }
            assertFalse("nothing selected before $way", app.exists(hasTestTag("photo-dna-final-review") and isEnabled()))
            compose.onAllNodes(hasTestTag("photo-dna-stage"))[1].performSemanticsAction(SemanticsActions.OnClick)
            app.waitFor("one selected") { app.exists(hasTestTag("photo-dna-final-review") and isEnabled()) }
            leave()
            press("atlas-collections-list", "atlas-collections-clean-up")
            cleanUp()
        }
        tool("exact")
        app.waitFor("Exact copies") { app.exists("photo-dna-exact-group") }
        assertFalse("nothing selected after Back", app.exists(hasTestTag("photo-dna-final-review") and isEnabled()))
    }

    @Test fun largestFilesAreAListOfTheirOwnAndBackIsCleanUp() {
        openCleanUp()
        app.waitFor("the total") { line("largest") != null }
        tool("largest")
        app.awaitPhotos("the largest first", listOf(8L, 7L, 6L, 5L, 4L, 1L, 2L, 3L))
        assertTrue("${title()}", title().orEmpty().startsWith("Largest files"))
        assertTrue(collectionsLit())
        app.recreate()
        app.awaitPhotos("the same on a turned phone", listOf(8L, 7L, 6L, 5L, 4L, 1L, 2L, 3L))
        app.back()
        cleanUp()
        assertFalse("no Storage in between", app.exists("atlas-insights-screen"))
        app.back()
        app.waitFor("Collections") { app.exists("atlas-collections-landing") }
    }

    @Test fun storageAndAListOfItsRowAreTwoSteps() {
        openCleanUp()
        tool("storage")
        app.waitFor("its rows") { app.exists("atlas-insights-row") }
        assertEquals("Storage", title())
        compose.onAllNodes(hasTestTag("atlas-insights-row")).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        app.awaitPhotos("Hills, the largest folder", listOf(8L, 7L, 6L, 5L, 4L, 3L))
        app.back()
        app.waitFor("Storage again") { app.exists("atlas-insights-screen") }
        app.back()
        cleanUp()
        assertFalse(app.exists("atlas-insights-screen"))
    }

    private fun choose(source: String) {
        tool("one-by-one")
        val row = hasTestTag("atlas-clean-up-source") and hasText(source)
        app.waitFor("the albums and months") { app.exists("atlas-clean-up-source") }
        app.node("atlas-clean-up-sources-list").performScrollToNode(row)
        compose.onNode(row).performSemanticsAction(SemanticsActions.OnClick)
    }

    @Test fun anAlbumOrAMonthIsGoneThroughPhotoByPhoto() {
        openCleanUp()
        choose("ATLAS-Harbour")
        app.waitFor("its two photos") { app.exists(hasTestTag("atlas-declutter-progress") and hasText("Reviewed 0 of 2")) }
        assertFalse(app.exists("atlas-clean-up-sources"))
        app.node("atlas-declutter-keep").performClick()
        app.waitFor("one kept") { app.exists(hasTestTag("atlas-declutter-progress") and hasText("Reviewed 1 of 2")) }
        app.back()
        cleanUp()
        assertFalse("the choice was made", app.exists("atlas-clean-up-sources"))
        choose("September 2026")
        app.waitFor("its five photos") { app.exists(hasTestTag("atlas-declutter-progress") and hasText("Reviewed 0 of 5")) }
        app.back()
        cleanUp()
    }

    @Test fun aPhotoThatComesInIsCountedOnTheOpenPage() {
        openCleanUp()
        app.waitFor("the total") { line("largest")?.startsWith("8 files") == true }
        library.add(FakePicture("IMG_1222_new.png", harbour, day(12, 1), sizeBytes = 2_000_000L))
        app.waitFor("the new total") { line("largest")?.startsWith("9 files") == true }
    }
}
