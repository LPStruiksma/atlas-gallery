package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ONE-3 (#1212) in the real MainActivity: ⋮ holds what you can do with what is on screen, Select
 * first, and never a place. Settings is the gear of Collections. Search and a person's page have
 * their own tests (SearchSelectionJvmTest, PersonYearsInTheAppJvmTest). Synthetic pictures only.
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class MenusInTheAppJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val library = FakeMediaLibrary(List(24) {
        FakePicture("IMG_1212_$it.png", "Pictures/ATLAS-Harbour/", 1_790_000_000_000L - it * 20_000_000L,
            COLORS[it % COLORS.size], favourite = it % 2 == 0)
    })
    private val app = AppDriver(compose)

    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(compose)

    @Test fun selectIsAllThatTheMenuOfPicturesHolds() {
        pictures()
        app.tap("atlas-header-more")
        assertEquals(listOf("Select"), offered())
        app.tap("atlas-photos-select")
        app.awaitSelection("Select items")
        assertEquals(emptySet<Long>(), app.chosen())
        app.tapPhoto(2)
        app.awaitSelection("1 selected")
        assertEquals(setOf(2L), app.chosen())
        app.back()
        app.awaitSelection(null)
        assertTrue("still in Pictures", app.photos().isNotEmpty())
    }

    @Test fun aPageOfCollectionsSelectsTheSameWay() {
        pictures()
        favourites()
        app.tap("atlas-header-more")
        assertEquals(listOf("Select"), offered())
        app.tap("atlas-photos-select")
        app.awaitSelection("Select items")
        app.tap("atlas-selection-all")
        app.awaitSelection("12 selected")
        app.back()
        app.awaitSelection(null)
        assertTrue("still on its page", app.exists(hasTestTag("atlas-header-title") and hasText("Favourites")))
    }

    @Test fun settingsIsTheGearOfCollectionsOnly() {
        pictures()
        app.tap("atlas-nav-albums")
        app.waitFor("Collections") { app.exists("atlas-collections-landing") }
        assertFalse(app.exists("atlas-header-more"))
        app.tap("atlas-collections-settings")
        app.waitFor("Settings") { app.exists("atlas-settings-screen") }
        assertFalse(app.exists("atlas-header-more"))
        app.back()
        app.waitFor("Collections") { app.exists("atlas-collections-landing") }
    }

    // ---- Pictures for the reviewer ---------------------------------------------

    @Test fun picturesLight() = frames("light", "+notnight", 1f)
    @Test fun picturesDark() = frames("dark", "+night", 1f)
    @Test fun picturesAt200Percent() = frames("font200", "+notnight", 2f)

    private fun frames(look: String, night: String, font: Float) {
        app.recreate {
            RuntimeEnvironment.setQualifiers(night)
            RuntimeEnvironment.setFontScale(font)
        }
        pictures()
        app.tap("atlas-header-more")
        frame("one3-menu-pictures-$look")
        app.tap("atlas-photos-select")
        app.awaitSelection("Select items")
        frame("one3-selecting-pictures-$look")
        app.back()
        app.awaitSelection(null)
        app.tap("atlas-nav-search")
        app.tap("atlas-search-scope-library")
        app.node("atlas-search-field").performTextInput("Harbour")
        app.node("atlas-search-field").performImeAction()
        app.waitFor("the results") { app.photos().isNotEmpty() }
        app.tap("atlas-search-overflow")
        frame("one3-menu-search-$look")
        app.tap("atlas-search-select")
        app.awaitSelection("Select items")
        frame("one3-selecting-search-$look")
    }

    // ---- Steps -----------------------------------------------------------------

    private fun pictures() {
        app.waitFor("Pictures") { app.photos().isNotEmpty() }
    }

    private fun favourites() {
        app.tap("atlas-nav-albums")
        app.waitFor("Collections") { app.exists("atlas-collections-landing") }
        val row = hasTestTag("atlas-collections-favourites")
        app.node("atlas-collections-list").performScrollToNode(row)
        compose.onNode(row).performSemanticsAction(SemanticsActions.OnClick)
        app.waitFor("Favourites") {
            app.exists(hasTestTag("atlas-header-title") and hasText("Favourites")) && app.photos().isNotEmpty()
        }
    }

    /** What the open menu says, from top to bottom. */
    private fun offered(): List<String> {
        app.waitFor("the menu") { rows().isNotEmpty() }
        return rows()
    }

    /** The menu is the last window; its rows are all that can be tapped there. */
    private fun rows(): List<String> = compose.onAllNodes(SemanticsMatcher("a row of the menu") { node ->
        SemanticsActions.OnClick in node.config && SemanticsProperties.Text in node.config
    }).fetchSemanticsNodes().filter { it.root != mainRoot() }.sortedBy { it.positionInRoot.y }
        .map { node -> node.config[SemanticsProperties.Text].joinToString(" ") { it.text } }

    private fun mainRoot() = compose.onAllNodes(isRoot()).fetchSemanticsNodes().first().root

    private fun frame(name: String) {
        app.frames(20)
        val file = File(JVM_SCREENSHOT_DIR, "$name.png")
        check(!file.exists() || file.delete()) { "cannot delete previous output ${file.absolutePath}" }
        val roots = compose.onAllNodes(isRoot())
        roots[roots.fetchSemanticsNodes().lastIndex]
            .captureRoboImage(file, RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue(name, file.length() > 0)
    }

    private companion object {
        val COLORS = intArrayOf(0xFF2F6F8F.toInt(), 0xFFD9A441.toInt(), 0xFF7A4E8C.toInt(), 0xFF4F8A5B.toInt())
    }
}
