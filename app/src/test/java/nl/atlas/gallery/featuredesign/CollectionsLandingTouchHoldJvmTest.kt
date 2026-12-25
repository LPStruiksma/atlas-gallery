package nl.atlas.gallery.featuredesign

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #2153 on the JVM, invented rows only: a library refresh that lands while a
 * finger is down on Collections must not move the category under that finger.
 * The new rows show once the finger lifts, and the tap still opens what was
 * under it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS)
class CollectionsLandingTouchHoldJvmTest {
    @get:Rule val compose = createComposeRule()

    private var members by mutableStateOf(emptyList<CollectionLandingMember>())
    private var load by mutableStateOf(CollectionLoad.LOADING)
    private val opened = mutableListOf<String>()

    private fun member(i: Int) = CollectionLandingMember(
        name = "Synthetic member $i", kindLabel = "Album", countLabel = "$i photos",
        latestDateLabel = null, photos = emptyList(), onOpen = { opened += "member $i" })

    private fun show() = compose.setContent {
        MaterialTheme {
            CollectionsLanding(
                members = members, access = CollectionAccess.FULL, load = load,
                listState = rememberLazyListState(),
                onCategory = { opened += it.name },
                onSettings = {}, onPhotoDna = {}, onHideAlbums = {}, onRetry = {}
            ) { _, modifier -> Box(modifier) }
        }
    }

    private fun peopleTop() = compose.onNodeWithTag("atlas-collections-category-people")
        .fetchSemanticsNode().positionInRoot.y

    @Test fun refreshDuringAPressWaitsForTheFingerToLift() {
        show()
        compose.waitForIdle()
        val before = peopleTop()
        val people = compose.onNodeWithTag("atlas-collections-category-people")
        people.performTouchInput { down(center) }
        compose.runOnIdle {
            members = (1..3).map(::member)
            load = CollectionLoad.READY
        }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        assertEquals("the category moved under the finger", before, peopleTop(), 0.5f)
        compose.onNodeWithText("Synthetic member 1").assertDoesNotExist()

        people.performTouchInput { up() }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(listOf("PEOPLE"), opened) }
        compose.onNodeWithText("Synthetic member 1").assertExists()
        assertTrue("the refreshed rows show after the finger lifts", peopleTop() > before)
    }

    @Test fun withoutAPressTheRefreshShowsAtOnce() {
        show()
        compose.waitForIdle()
        val before = peopleTop()
        compose.runOnIdle {
            members = listOf(member(1))
            load = CollectionLoad.READY
        }
        compose.waitForIdle()
        compose.onNodeWithText("Synthetic member 1").assertExists()
        assertTrue(peopleTop() > before)
    }
}
