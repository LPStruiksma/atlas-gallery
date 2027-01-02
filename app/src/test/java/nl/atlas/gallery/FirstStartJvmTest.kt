package nl.atlas.gallery

import android.os.Looper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ActivityScenario
import nl.atlas.gallery.testkit.ChangingMediaLibrary
import nl.atlas.gallery.testkit.ChangingPicture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #2385: the real MainActivity opens with access to all photos and no kept library. It says that it
 * loads, from the first frame on, and that it could not load only when a read has failed.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class FirstStartJvmTest {
    private val pictures = List(12) { step ->
        ChangingPicture(step + 1L, "IMG_${step + 1}.png", "Pictures/ATLAS-First/", 1_790_000_000_000L - step * 1_000L)
    }
    private val library = ChangingMediaLibrary(pictures)
    private val compose = createEmptyComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(compose)

    @Test fun theFirstFrameSaysThatItLoads() = firstStart {
        val seen = framesUntil("the photos") { shown(PHOTO) }
        assertEquals("the first frame", LOADING, seen.first())
        assertTrue("nothing failed, and yet: ${seen.distinct()}", FAILED !in seen)
    }

    @Test fun aFirstReadThatFailsSaysSoAndRetryLoadsThePhotos() {
        library.pictures = object : AbstractList<ChangingPicture>() {
            override val size: Int get() = throw IllegalStateException("synthetic: the library cannot be read")
            override fun get(index: Int): ChangingPicture = throw IllegalStateException("synthetic: the library cannot be read")
        }
        firstStart {
            val seen = framesUntil("the failure") { shown(hasText("Try again")) }
            assertEquals("the first frame", LOADING, seen.first())
            assertEquals("the last frame", FAILED, seen.last())
            library.pictures = pictures
            compose.onNode(hasText("Try again")).performSemanticsAction(SemanticsActions.OnClick)
            framesUntil("the photos") { shown(PHOTO) }
        }
    }

    private fun firstStart(look: () -> Unit) {
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(MainActivity::class.java).use { look() }
    }

    /** What each frame says, from the one on screen now to the one in which [reached] holds. */
    private fun framesUntil(what: String, reached: () -> Boolean): List<String> {
        val until = System.nanoTime() + 60_000_000_000L
        val seen = arrayListOf(state())
        while (!reached()) {
            check(System.nanoTime() < until) { "not reached: $what; seen ${seen.distinct()}" }
            compose.mainClock.advanceTimeByFrame()
            shadowOf(Looper.getMainLooper()).idle()
            seen += state()
            Thread.sleep(2)
        }
        return seen
    }

    private fun state() = when {
        shown(hasText("Couldn't load your photos.")) -> FAILED
        shown(hasTestTag("atlas-first-scan")) -> LOADING
        else -> "something else: " + texts()
    }

    /** The first words on the screen, so a red run says which page was there instead. */
    private fun texts() = compose.onAllNodes(SemanticsMatcher("text") { SemanticsProperties.Text in it.config },
        useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false).take(4)
        .joinToString { node -> node.config[SemanticsProperties.Text].joinToString { it.text } }

    private fun shown(what: SemanticsMatcher) = compose.onAllNodes(what, useUnmergedTree = true)
        .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    private companion object {
        const val LOADING = "loading"
        const val FAILED = "couldn't load"
        val PHOTO = SemanticsMatcher("a photo of the grid") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-timeline-media-")
        }
    }
}
