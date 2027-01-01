package nl.atlas.gallery

import android.os.Looper
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import nl.atlas.gallery.testkit.ChangingMediaLibrary
import nl.atlas.gallery.testkit.ChangingPicture
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * #603: the real MainActivity opens on the library it kept. That library arrives with its photos in
 * Pictures' order already, worked out while the page was being made; the page does not ask for it again.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class KeptLibraryOpensJvmTest {
    private val pictures = List(300) { step ->
        ChangingPicture(step + 1L, "IMG_${step + 1}.png", "DCIM/Camera/", 1_790_000_000_000L - step * 900_000L)
    }
    private val library = ChangingMediaLibrary(pictures)
    private val compose = createEmptyComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(library).around(compose)

    @Test fun theKeptLibraryArrivesWithItsPhotosInOrder() {
        compose.mainClock.autoAdvance = false
        // The first visit reads the library and keeps it.
        ActivityScenario.launch(MainActivity::class.java).use {
            framesUntil("the photos of the first visit") { photo() }
            framesUntil("the library to be kept") { kept() }
        }
        // The next one has only what was kept: Android does not answer yet.
        val answer = CountDownLatch(1)
        library.pictures = object : AbstractList<ChangingPicture>() {
            override val size: Int get() { answer.await(); return pictures.size }
            override fun get(index: Int) = pictures[index]
        }
        val steps = Collections.synchronizedList(ArrayList<String>())
        trace(StartupPhaseTrace(1, 0L, System::nanoTime) { line ->
            Regex("phase=published |stage=sort .*rows=300 ").find(line)?.let { steps += it.value.substringBefore(" ") }
        })
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                framesUntil("the photos of the kept library") { photo() }
            }
        } finally {
            trace(null)
            answer.countDown()
        }
        assertEquals(listOf("stage=sort", "phase=published"), steps)
    }

    private fun trace(to: StartupPhaseTrace?) = Class.forName("nl.atlas.gallery.StartupPhaseTraceKt")
        .getDeclaredField("startupTrace").apply { isAccessible = true }.set(null, to)

    private fun kept() =
        File(RuntimeEnvironment.getApplication().noBackupFilesDir, GALLERY_INVENTORY_CACHE_FILE).isFile

    private fun framesUntil(what: String, reached: () -> Boolean) {
        val until = System.nanoTime() + 60_000_000_000L
        while (!reached()) {
            check(System.nanoTime() < until) { "not reached: $what" }
            compose.mainClock.advanceTimeByFrame()
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(2)
        }
    }

    private fun photo() = compose.onAllNodes(SemanticsMatcher("a photo of the grid") { node ->
        node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-timeline-media-")
    }, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
}
