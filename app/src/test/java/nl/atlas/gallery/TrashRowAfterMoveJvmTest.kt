package nl.atlas.gallery

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import nl.atlas.gallery.featuredesign.AtlasDestination
import nl.atlas.gallery.featuredesign.AtlasGalleryNavigation
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featuredesign.CollectionAccess
import nl.atlas.gallery.featuredesign.CollectionLandingMember
import nl.atlas.gallery.featuredesign.CollectionLoad
import nl.atlas.gallery.featuredesign.CollectionsLanding
import nl.atlas.gallery.featuredesign.LocalAtlasBottomChrome
import nl.atlas.gallery.featureorganization.HiddenUndoMessages
import nl.atlas.gallery.featureorganization.HiddenUndoSnackbarHost
import nl.atlas.gallery.featureorganization.ResultsGiveWayToTheirRows
import nl.atlas.gallery.featureorganization.SelectionResultAction
import nl.atlas.gallery.featureorganization.SelectionResultMessages
import nl.atlas.gallery.featureorganization.SelectionResultSnackbarHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #2198 on the JVM at the emulator's size (1080 x 2340 px, 450 dpi): right after a move to
 * Trash the result card lay on the Trash row and took the first tap. The real landing, card
 * and nav pill, with synthetic albums. A pointer tap, so whatever lies on top gets it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w384dp-h832dp-450dpi")
class TrashRowAfterMoveJvmTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val messages = SelectionResultMessages()
    private val hidden = HiddenUndoMessages()
    private var openedHidden = 0
    private var onCollections by mutableStateOf(false)
    private var givesWay by mutableStateOf(true)
    private var opened = 0

    private fun show() = compose.setContent {
        AtlasGalleryTheme {
            Scaffold(
                snackbarHost = {
                    Column {
                        SelectionResultSnackbarHost(messages)
                        HiddenUndoSnackbarHost(hidden)
                    }
                },
                bottomBar = { AtlasGalleryNavigation(AtlasDestination.ALBUMS, {}) }
            ) { insets ->
                CompositionLocalProvider(LocalAtlasBottomChrome provides insets.calculateBottomPadding()) {
                    Box(Modifier.fillMaxSize().padding(top = insets.calculateTopPadding())) {
                        if (onCollections) {
                            if (givesWay) ResultsGiveWayToTheirRows(messages, hidden)
                            CollectionsLanding(
                                members = List(2) {
                                    CollectionLandingMember("Synthetic album $it", "5 items",
                                        "Dec 22, 2026", emptyList()) {}
                                },
                                access = CollectionAccess.FULL, load = CollectionLoad.READY,
                                listState = rememberLazyListState(),
                                onCategory = {}, onSettings = {}, onPhotoDna = {},
                                onRetry = {}, hiddenCount = 1, onOpenHidden = { openedHidden++ },
                                onOpenTrash = { opened++ }
                            ) { _, _ -> }
                        }
                    }
                }
            }
        }
    }

    private fun movedToTrash() = compose.runOnIdle {
        messages.show("Moved selected items to Android Trash", movedToTrash = true,
            action = SelectionResultAction("Undo", "atlas-trash-undo") {})
    }

    private fun bounds(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
    private fun card() = compose.onAllNodesWithTag("atlas-selection-result")

    /** The cause, kept as a test: without the fix the card covers the row's centre and eats the tap. */
    @Test fun aCardLeftOnTheTrashRowTakesTheTap() {
        givesWay = false
        onCollections = true
        show()
        movedToTrash()
        val row = bounds("atlas-collections-trash-row")
        assertTrue("card ${bounds("atlas-selection-result")} row $row",
            bounds("atlas-selection-result").contains(row.center))
        compose.onNodeWithTag("atlas-collections-trash-row").performClick()
        compose.runOnIdle { assertEquals(0, opened) }
    }

    @Test fun firstTapOnTrashAfterAMoveOpensTrash() {
        show()
        movedToTrash()
        card().assertCountEquals(1) // Undo stays on offer on the page of the move
        compose.runOnIdle { onCollections = true }
        card().assertCountEquals(0)
        compose.onNodeWithTag("atlas-collections-trash-row").performClick()
        compose.runOnIdle { assertEquals(1, opened) }
    }

    @Test fun firstTapOnHiddenAfterHidingOpensHidden() {
        show()
        compose.runOnIdle { hidden.show("1 item hidden", hidItems = true) {} }
        compose.onAllNodesWithTag("atlas-hidden-result").assertCountEquals(1)
        compose.runOnIdle { onCollections = true }
        compose.onAllNodesWithTag("atlas-hidden-result").assertCountEquals(0)
        // Hidden is the last row; the page is brought to its end first, as a hand would.
        compose.onNodeWithTag("atlas-collections-list").performScrollToNode(hasTestTag("atlas-albums-hidden-row"))
            .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 2_000f) }
        compose.onNodeWithTag("atlas-albums-hidden-row").performClick()
        compose.runOnIdle { assertEquals(1, openedHidden) }
    }

    @Test fun aResultThatArrivesOnCollectionsAlsoGivesWay() {
        onCollections = true
        show()
        movedToTrash()
        card().assertCountEquals(0)
    }

    @Test fun otherResultsKeepTheirTimeOnCollections() {
        onCollections = true
        show()
        compose.runOnIdle { messages.show("Copied 2 items") }
        card().assertCountEquals(1)
        compose.runOnIdle { hidden.show("1 item unhidden") {} }
        compose.onAllNodesWithTag("atlas-hidden-result").assertCountEquals(1)
    }
}
