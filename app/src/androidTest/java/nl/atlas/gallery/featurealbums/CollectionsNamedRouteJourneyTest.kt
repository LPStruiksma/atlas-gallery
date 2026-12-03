package nl.atlas.gallery.featurealbums

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.MainActivity
import nl.atlas.gallery.PeopleRepository
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.SyntheticHeaderFixtures
import nl.atlas.gallery.awaitStatusBarIconInk
import nl.atlas.gallery.saveUiEvidence
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.waitForNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class CollectionsNamedLightJourneyTest : CollectionsNamedRouteJourney(false, 1f, "light")

@RunWith(AndroidJUnit4::class)
class CollectionsNamedDarkJourneyTest : CollectionsNamedRouteJourney(true, 1f, "dark")

@RunWith(AndroidJUnit4::class)
class CollectionsNamedLargeFontJourneyTest : CollectionsNamedRouteJourney(true, 2f, "font200-dark")

@RunWith(AndroidJUnit4::class)
class CollectionsNamedAnchorJourneyTest : CollectionsNamedRouteJourney(false, 1f, "landscape", true)

/** Actual MainActivity, imported fictional names and disposable MediaStore fixtures only.
 * Seed two confirmed rows before launch; remove only our face IDs after Activity teardown.
 * The row, projection, actual route and Back handler are production code.
 */
abstract class CollectionsNamedRouteJourney(
    private val dark: Boolean, private val fontScale: Float, private val mode: String,
    private val shortViewport: Boolean = false
) {
    private val target = InstrumentationRegistry.getInstrumentation().targetContext
    private var seeded = false
    private val fixtureNames = listOf("Synthetic L5F Alice", "Synthetic L5F Bea")
    private val folders = listOf("ATLAS-L5F-person-A", "ATLAS-L5F-person-B")
    private val faceIds = listOf(915136501L, 915136502L)
    private fun filename(step: Int) = "IMG_2026010${3 - step}_120000.png"
    private val fixtures = SyntheticHeaderFixtures(
        sizes = listOf(120 to 90, 90 to 120),
        folderOf = { folders[it - 1] },
        nameOf = { step, _ -> filename(step) },
        beforeLaunch = { context ->
            val csv = buildString {
                appendLine("person_id,person_name,image_path,face_id,confidence")
                for (i in fixtureNames.indices) {
                    appendLine("${faceIds[i]},${fixtureNames[i]},/storage/emulated/0/Pictures/${folders[i]}/${filename(i + 1)},${faceIds[i]},1.0")
                }
            }
            PeopleRepository(context).use { repository ->
                val inserted = repository.mergeFromV4Export(csv)
                seeded = inserted == faceIds.size
                assertEquals("Fixture names must be new", faceIds.size, inserted)
            }
        }
    )
    private val cleanup = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                try { base.evaluate() }
                finally {
                    if (seeded) PeopleRepository(target).use { repository ->
                        for (i in faceIds.indices) {
                            repository.writableDatabase.delete("assignments",
                                "face_id=? AND person_id=? AND person_name=?",
                                arrayOf(faceIds[i].toString(), faceIds[i].toString(), fixtureNames[i]))
                        }
                    }
                }
            }
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule(landscape = shortViewport))
        .around(DisplayPrefsRule(dark, fontScale)).around(cleanup).around(fixtures).around(compose)

    @Test fun directPersonAndNamedRoutesReturnToCollections() {
        compose.waitForNode(hasTestTag("atlas-nav-albums"))
        compose.tap(hasTestTag("atlas-nav-albums")) {
            compose.exists(hasTestTag("atlas-collections-landing"))
        }
        // Wait for authorized membership, not merely an imported name with no photos.
        val first = member(fixtureNames[0], "Person · 1 photo")
        compose.waitForNode(first)
        val person = member(fixtureNames[1], "Person · 1 photo")
        val list = compose.onNodeWithTag("atlas-collections-list")
        if (shortViewport) list.performScrollToIndex(1)
        list.performScrollToNode(person)
        compose.onNode(person).assertHasClickAction()
        val before = scrollValue()
        if (shortViewport) assertTrue("Expected a nonzero person anchor, got $before", before > 0f)
        capture("person-row")
        compose.tap(person) {
            compose.exists(hasTestTag("atlas-person-album-count")) &&
                compose.exists(hasTestTag("atlas-header-title") and hasText(fixtureNames[1]))
        }
        compose.onNodeWithTag("atlas-person-album-count")
            .assertTextContains("1 linked photos and videos")
        capture("person-detail")
        backToLanding()
        awaitAnchor(before, "person Back")
        compose.onNode(person).assertHasClickAction()
        capture("person-restored")
        if (shortViewport) {
            compose.activityRule.scenario.recreate()
            compose.awaitWindowSettled()
            compose.waitForNode(hasTestTag("atlas-collections-landing"))
            awaitAnchor(before, "Activity recreation after person Back")
            compose.onNode(person).assertHasClickAction()
            return
        }

        // Every named fixture row must have merged accessible text and one action.
        for (name in fixtureNames) {
            val row = member(name, "Person · 1 photo")
            list.performScrollToNode(row)
            compose.onNode(row).assertHasClickAction()
        }
        for (name in folders) {
            val row = member(name, "Album · 1 item")
            list.performScrollToNode(row)
            compose.onNode(row).assertHasClickAction()
        }
        val album = member(folders[1], "Album · 1 item")
        list.performScrollToNode(album)
        revealAboveFloatingNav(album)
        capture("album-row")
        assertAboveFloatingNav(album)
        compose.tap(album) {
            compose.exists(hasTestTag("atlas-header-title") and hasText(folders[1]))
        }
        capture("album-detail")
        backToLanding()

        category("albums", "Albums", hasTestTag("atlas-album-grid"))
        category("people", "People and pets", hasTestTag("atlas-people-home"))
        category("stories", "Stories",
            hasTestTag("atlas-stories-grid") or hasTestTag("atlas-stories-empty"))
    }

    // Collections intentionally draws under the floating pill, with bottom content
    // padding to let users scroll the last rows clear. performScrollToNode only
    // knows the lazy viewport, not the overlaid pill (especially at 200% font).
    // Move the row into the unobscured region before capturing and physically tapping.
    private fun revealAboveFloatingNav(row: SemanticsMatcher) {
        val list = compose.onNodeWithTag("atlas-collections-list")
        val bounds = compose.onNode(row).fetchSemanticsNode().boundsInRoot
        val pillTop = compose.onNodeWithTag("atlas-nav-pill").fetchSemanticsNode().boundsInRoot.top
        if (bounds.bottom > pillTop) {
            val delta = bounds.bottom - pillTop + 1f
            list.performSemanticsAction(SemanticsActions.ScrollBy) { scroll -> scroll(0f, delta) }
            compose.awaitThat("named row clear of floating navigation") {
                compose.exists(row) && compose.onNode(row).fetchSemanticsNode().boundsInRoot.bottom <=
                    compose.onNodeWithTag("atlas-nav-pill").fetchSemanticsNode().boundsInRoot.top
            }
        }
        assertAboveFloatingNav(row)
    }

    private fun assertAboveFloatingNav(row: SemanticsMatcher) {
        val bounds = compose.onNode(row).fetchSemanticsNode().boundsInRoot
        val pill = compose.onNodeWithTag("atlas-nav-pill").fetchSemanticsNode().boundsInRoot
        assertTrue("Named row $bounds is obscured by floating navigation $pill", bounds.bottom <= pill.top)
    }

    private fun member(name: String, count: String) = hasText(name) and
        hasText(count, substring = true)

    private fun category(tag: String, name: String, destination: SemanticsMatcher) {
        val row = hasTestTag("atlas-collections-category-$tag")
        compose.onNodeWithTag("atlas-collections-list").performScrollToNode(row)
        compose.onNode(row).assertHasClickAction().assertTextContains(name)
        compose.tap(row) { compose.exists(destination) }
        capture("category-$tag")
        backToLanding()
    }

    private fun backToLanding() {
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForNode(hasTestTag("atlas-collections-landing"))
    }

    private fun scrollValue(): Float = compose.onNodeWithTag("atlas-collections-list")
        .fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    private fun awaitAnchor(expected: Float, stage: String) {
        compose.awaitThat("Collections anchor $expected after $stage") {
            compose.exists(hasTestTag("atlas-collections-list")) &&
                abs(scrollValue() - expected) < 0.02f
        }
    }

    private fun capture(state: String) {
        val name = "l5f-host-$state-$mode"
        compose.waitForIdle()
        compose.awaitStatusBarIconInk(dark)
        compose.awaitScreenStill(name)
        saveUiEvidence("$name.png")
    }
}
