package nl.atlas.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.cluster.ClusterPolicy
import nl.atlas.gallery.featurepeople.cluster.FaceClusterState
import nl.atlas.gallery.featurepeople.cluster.FaceClusterer
import nl.atlas.gallery.featurepeople.cluster.FaceEmbedding
import nl.atlas.gallery.featurepeopleui.KeptNewFaces
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.UnknownFacesReviewScreen
import nl.atlas.gallery.testkit.OpenWindows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ONE-14A (#1898): New faces keeps what was typed, the open Faces page with its face, the ticks of
 * "Some faces are different" and the place in the list when the phone turns; under another choice
 * of photos, or once the group is gone, nothing of it comes back.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class NewFacesKeptJvmTest {
    private var review by mutableStateOf(groups(1), neverEqualPolicy())
    private var access by mutableStateOf("photos-1")

    /** As the route has it: [kept] comes from [keptWhileThePhoneTurns]. */
    private val page: @Composable () -> Unit = { Page(keptWhileThePhoneTurns()) }

    @Composable
    private fun Page(kept: KeptNewFaces) = UnknownFacesReviewScreen(queue = null,
        currentPermissionEpoch = review.permissionEpoch, currentSourceGeneration = "synthetic-index",
        liveReviewStateAtAction = { null }, reviewBackendReady = true, onDecide = {}, onClose = {},
        clusterReview = review, liveClusterReviewAtAction = { review }, onClusterReviewCommand = {},
        photoAccess = access, keptReview = kept)

    private fun open(check: OpenWindows.() -> Unit) = OpenWindows(page).use(check)

    @Test fun aTypedNameStays() = open {
        type(NAME, "Cleo")
        recreate(page)
        assertEquals("Cleo", text(NAME))
    }

    @Test fun theOpenFacesPageStaysAtItsFace() = open {
        clickText("See all faces")
        click("atlas-all-faces-tile-2")
        assertTrue(shows("Face 3 of $FACES"))
        recreate(page)
        assertNotNull(find("atlas-all-faces-page"))
        assertTrue("the face that was chosen", shows("Face 3 of $FACES"))
        click("atlas-all-faces-back")
        recreate(page)
        assertNull("closed stays closed", find("atlas-all-faces-page"))
    }

    @Test fun theTickedFacesStay() = open {
        clickText("Some faces are different")
        click("$GROUP-face-2")
        recreate(page)
        assertEquals(ToggleableState.On, ticked(2))
        assertEquals(ToggleableState.Off, ticked(1))
        assertTrue(shows("1 selected"))
    }

    /** Ticks are for exactly the groups they were made in: new groups from People start without any. */
    @Test fun ticksDoNotGoToNewGroups() = open {
        clickText("Some faces are different")
        click("$GROUP-face-2")
        review = review.copy()
        recreate(page)
        assertNull(find("$GROUP-face-2"))
        assertTrue(shows("Some faces are different"))
    }

    @Test fun thePlaceInTheListStays() = open {
        review = groups(6)
        settle()
        scroll(LIST, 900f)
        val before = top()
        assertTrue("$before", before > 800f)
        recreate(page)
        assertEquals(before, top(), 1f)
    }

    /**
     * The place that stays can have "Who is this?" half under the faces, which stand still at the
     * top. Typing brings the question down with its field, not the field alone.
     */
    @Test fun theQuestionComesIntoViewWithItsField() = open {
        review = groups(6)
        settle()
        // The page's own header folds away first; then the faces stand still and the question goes under them.
        repeat(40) { if (place("Who is this?").top > place("See all faces").bottom - 40f) scroll(LIST, 20f) }
        assertTrue("half under the faces", place("Who is this?").top < place("See all faces").bottom)
        recreate(page)
        fun field() = nodes().first { it.config.getOrNull(SemanticsProperties.TestTag) == NAME }
        field().config[SemanticsActions.RequestFocus].action!!.invoke()
        settle(2_000)
        assertEquals(true, field().config.getOrNull(SemanticsProperties.Focused))
        assertTrue("${place("Who is this?")} below ${place("See all faces")}",
            place("Who is this?").top >= place("See all faces").bottom)
    }

    @Test fun nothingComesBackUnderAnotherChoiceOfPhotos() = open {
        type(NAME, "Cleo")
        clickText("Some faces are different")
        click("$GROUP-face-2")
        clickText("See all faces")
        access = "photos-2"
        recreate(page)
        assertNull(find("atlas-all-faces-page"))
        assertEquals("", text(NAME))
        assertNull(find("$GROUP-face-2"))
    }

    @Test fun aGroupThatIsGoneDoesNotOpenAgain() = open {
        clickText("See all faces")
        assertNotNull(find("atlas-all-faces-page"))
        review = groups(1, from = 50)
        recreate(page)
        assertNull(find("atlas-all-faces-page"))
        assertEquals("", text(NAME))
    }

    /** Leaving New faces, with the phone upright all the time, is the end of it. */
    @Test fun whoLeavesThePageStartsAnew() {
        var shown by mutableStateOf(true)
        OpenWindows { if (shown) page() }.use {
            it.type(NAME, "Cleo")
            shown = false
            it.settle()
            shown = true
            it.settle()
            assertEquals("", it.text(NAME))
            assertFalse(it.focused(NAME))
        }
    }

    private fun OpenWindows.shows(words: String) =
        nodes().any { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == words } == true }

    /** Where the topmost of these words stands. */
    private fun OpenWindows.place(words: String) = nodes().filter { node ->
        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == words } == true }
        .map { it.boundsInRoot }.minBy { it.top }

    private fun OpenWindows.ticked(face: Int) =
        node("$GROUP-face-$face").config.getOrNull(SemanticsProperties.ToggleableState)

    private fun OpenWindows.top(): Float =
        checkNotNull(node(LIST).config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)).value()

    private companion object {
        const val NAME = "atlas-group-name"
        const val GROUP = "atlas-group-1-destination"
        const val LIST = "atlas-unknown-face-review-screen"
        const val FACES = 4

        /** [count] groups of [FACES] faces, each group a direction of its own. */
        fun groups(count: Int, from: Int = 0) = PeopleClusterReviewState("synthetic-grant", "synthetic-index",
            FaceClusterer.update(FaceClusterState.empty("synthetic-v1", 8, ClusterPolicy.SFACE_CONSERVATIVE),
                add = (0 until count).flatMap { group -> (1..FACES).map { face ->
                    FaceEmbedding(NativeFaceObservationId((from + group * 10 + face).toString().padStart(32, '0')),
                        "synthetic-v1", FloatArray(8) { if (it == group) 1f else 0f })
                } }))
    }
}
