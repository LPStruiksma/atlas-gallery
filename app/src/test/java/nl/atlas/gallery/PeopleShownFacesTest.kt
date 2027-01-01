package nl.atlas.gallery

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import nl.atlas.gallery.LookAlikeLibrary.Companion.CLEAR

/**
 * #170: the small samples of a group show its clear faces, on the real host and store. Two invented
 * people who look alike: 24 photos of the one, 16 of the other, of which only a few are clear.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PeopleShownFacesTest {
    @get:Rule val compose = createComposeRule()

    private val library = LookAlikeLibrary()
    private val store get() = library.store
    private val host get() = library.host
    private val epoch get() = library.epoch
    private val cut get() = library.cut
    private fun library() = library.publish()
    private fun groups() = library.groups()
    private fun photo(face: NativeFaceObservationId) = library.photo(face)
    private fun keys(photo: Long) = library.keys(photo)
    private var shown by mutableStateOf(true)

    @After fun cleanup() {
        shown = false
        compose.waitForIdle()
        library.close()
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun samePersonShowsTheClearFacesOfBothSides() {
        library()
        compose.setContent {
            AtlasGalleryTheme(dark = true) {
                if (shown) SamePersonQueueRoute(host, PeopleHomeSummary(epoch, "synthetic", emptyMap(), emptyList())) {}
            }
        }
        compose.waitUntil("three faces of each side", 20_000) {
            compose.waitForIdle()
            compose.onAllNodes(hasTestTag("atlas-person-face"), useUnmergedTree = true).fetchSemanticsNodes().size == 6
        }
        val file = File(JVM_SCREENSHOT_DIR, "170-same-person-clear-faces-dark.png")
        captureScreenRoboImage(file.path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue(file.path, file.length() > 0)
        // No other face was read, so none was on screen before these.
        assertEquals(6, cut.toSet().size)
        assertTrue(cut.toString(), CLEAR.containsAll(cut))
        // The name dialog shows the same ones.
        compose.onNode(hasTestTag("atlas-same-queue-other-name")).performClick()
        compose.waitUntil("two faces in the dialog", 20_000) {
            compose.waitForIdle()
            compose.onAllNodes(hasTestTag("atlas-same-queue-name-source")).fetchSemanticsNodes().size == 2
        }
        assertTrue(cut.toString(), CLEAR.containsAll(cut))
    }

    @Test fun oneGroupKeepsItsFaceAndNeverShowsAHiddenPhoto() {
        library()
        val anchor = groups().first().id.anchor
        val first = host.shownFaces.group(epoch, anchor)
        assertTrue(photo(first) in CLEAR)
        assertEquals(first, host.shownFaces.group(epoch, anchor))
        assertEquals(first, host.shownFaces.groupReady(anchor))

        host.setHiddenMedia(keys(photo(first)), "one hidden")
        val next = host.shownFaces.group(epoch, anchor)
        assertNotEquals(first, next)
        assertTrue(photo(next) in CLEAR)
        // Which photos are hidden is not known yet: only the face People home itself vouches for.
        host.setHiddenMedia(null, "not read")
        assertEquals(anchor, host.shownFaces.group(epoch, anchor))
    }

    @Test fun aFaceThatIsNoFaceIsNotShown() {
        library()
        val group = groups().first()
        val first = host.shownFaces.group(epoch, group.id.anchor)
        assertTrue(store.reviewObservation(epoch, first.localHex, "NOT_A_FACE"))
        host.shownFaces.clear()
        assertNotEquals(first, host.shownFaces.group(epoch, group.id.anchor))
        // It is still one of the faces of the group, at the end.
        val all = host.shownFaces.all(epoch, group.members)
        assertEquals(group.members.toSet(), all.toSet())
        assertEquals(group.members.size, all.size)
        assertEquals(first, all.last())
        // The clear ones lead, and a hidden photo waits behind the others.
        assertTrue(photo(all.first()) in CLEAR)
        host.setHiddenMedia(keys(photo(all.first())), "one hidden")
        assertEquals(all.first(), host.shownFaces.all(epoch, group.members).dropLast(1).last())
    }

    @Test fun withoutTheCurrentCatalogueTheOrderStays() {
        library()
        val group = groups().first()
        assertEquals(group.members, host.shownFaces.all("another-epoch", group.members))
        assertEquals(4, host.shownFaces.choose("another-epoch", group.members, 4).distinct().size)
        // An answer about another catalogue is not kept.
        assertEquals(null, host.shownFaces.ready(group.members, 4))
        assertNotNull(host.shownFaces.choose(epoch, group.members, 4))
        assertNotNull(host.shownFaces.ready(group.members, 4))
    }
}
