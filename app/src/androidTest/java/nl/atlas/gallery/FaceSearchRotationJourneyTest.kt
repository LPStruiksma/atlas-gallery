package nl.atlas.gallery

import android.app.UiAutomation
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featuresearch.face.FaceSearchState
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.runner.RunWith

/**
 * ROT-1b (#1944): real face results on invented faces, turned to landscape and back in the
 * real MainActivity. The same results stay, and the rest of the #1935 journey still holds:
 * the person's album, Back to the results, Back to the photo the search started from.
 */
@RunWith(AndroidJUnit4::class)
class FaceSearchRotationJourneyTest : FaceOriginSecondBack1935Journey(dark = false, fontScale = 1f) {
    override val savesEvidence: Boolean get() = false

    @After fun unfreezeRotation() {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.setRotation(UiAutomation.ROTATION_FREEZE_0)
        automation.setRotation(UiAutomation.ROTATION_UNFREEZE)
    }

    override fun atFaceResults() {
        val before = resultUris()
        assertTrue("the search found the invented person", before.isNotEmpty())
        for (landscape in listOf(true, false)) {
            rotateTo(landscape)
            shown("face results, landscape=$landscape", hasTestTag("atlas-face-results-grid"))
            assertEquals("the same results, landscape=$landscape", before, resultUris())
        }
    }

    private fun resultUris(): List<String> {
        var uris = emptyList<String>()
        compose.activityRule.scenario.onActivity { activity ->
            val state = ViewModelProvider(activity)[GalleryViewModel::class.java]
                .rotation.results?.face?.state?.value
            uris = (state as? FaceSearchState.Results)?.records?.map { it.uri }
                ?: error("face search holds no results: $state")
        }
        return uris
    }

    private fun activityIdentity(): Int {
        var identity = 0
        compose.activityRule.scenario.onActivity { identity = System.identityHashCode(it) }
        return identity
    }

    /** Real rotation: MainActivity has no configChanges, so Android recreates it. */
    private fun rotateTo(landscape: Boolean) {
        val before = activityIdentity()
        InstrumentationRegistry.getInstrumentation().uiAutomation.setRotation(
            if (landscape) UiAutomation.ROTATION_FREEZE_90 else UiAutomation.ROTATION_FREEZE_0)
        compose.awaitThat("recreated after rotation", 30_000L) {
            compose.activityRule.scenario.state == Lifecycle.State.RESUMED && activityIdentity() != before
        }
        compose.awaitThat("landscape=$landscape layout", 30_000L) {
            val root = compose.onAllNodes(isRoot()).fetchSemanticsNodes()
                .maxByOrNull { it.boundsInRoot.width * it.boundsInRoot.height }?.boundsInRoot
            root != null && (root.width > root.height) == landscape
        }
        compose.awaitWindowSettled()
        compose.waitForIdle()
    }
}
