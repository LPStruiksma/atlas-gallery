package nl.atlas.gallery

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt
import nl.atlas.gallery.featureface.FaceQuality
import nl.atlas.gallery.featuregrid.DayHeroes
import nl.atlas.gallery.featurepersistence.IndexedFaceBox
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePeople
import nl.atlas.gallery.testkit.FakePeople.FakeFace
import nl.atlas.gallery.testkit.startPicturesAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog

/**
 * EDITORIAL-1 (#2028): the best photo opens a big day from the next start of the app, with its
 * faces in view. The real MainActivity and People's own store; the faces are said, not found.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PicturesBestPhotoJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val library = PicturesByDayJvmTest.library()
    private val pictures = FakeMediaLibrary(library, startStop = null)
    private val people = FakePeople()
    private val zone = TimeZone.getDefault()
    private val locale = Locale.getDefault()

    private val settings = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                startPicturesAt("MEDIUM")
                TimeZone.setDefault(TimeZone.getTimeZone(PicturesByDayJvmTest.ZONE))
                Locale.setDefault(Locale.UK)
                val wait = dayHeroesWaitMillis
                dayHeroesWaitMillis = 0L
                try { base.evaluate() } finally {
                    dayHeroesWaitMillis = wait
                    TimeZone.setDefault(zone)
                    Locale.setDefault(locale)
                }
            }
        }
    }

    @get:Rule val chain: RuleChain = RuleChain.outerRule(pictures).around(settings).around(people).around(compose)

    @Test fun theBestPictureOfSomebodyOpensTheDayNextTime() {
        waitFor("the day rows") { tile(2) != null }
        waitFor("People follows") { people.follows(library.size) }
        // Somebody by the lake, near the top of the photo; and a less good picture earlier that day.
        people.scanPhotos(mapOf(
            DAAN_AT_THE_LAKE to listOf(FakeFace(0, IndexedFaceBox(.45f, .12f, .53f, .24f), FaceQuality(.9f, belowSizeFloor = false))),
            2L to listOf(FakeFace(1, IndexedFaceBox(.4f, .4f, .5f, .5f), FaceQuality(.6f, belowSizeFloor = false)))))
        // The first run may have chosen before the scan; every run chooses anew.
        nextStart()
        val heroes = DayHeroes.forApp(RuntimeEnvironment.getApplication())
        waitFor("a choice") { heroes.chosen }
        nextStart()
        waitFor("the best photo is large") { (tile(DAAN_AT_THE_LAKE)?.second ?: 0f) > 600f }
        assertTrue("the first landscape photo stands among the others", (tile(2)?.second ?: 0f) < 600f)
        val photo = compose.onNode(hasTestTag("atlas-ratio-media-$DAAN_AT_THE_LAKE-photo"),
            useUnmergedTree = true).fetchSemanticsNode()
        val image = photo.children.first { it.config.getOrNull(SemanticsProperties.ContentDescription) != null }
        assertEquals("the whole width at its own shape", (photo.size.width * 467f / 700).roundToInt(), image.size.height)
        // Main faces .078 to .258 of the height: their middle is above the middle of the frame, so the photo's top shows.
        assertEquals(photo.positionInRoot.y, image.positionInRoot.y, 1f)
        screenshot("day-best-photo")
    }

    /** What a new start of the app reads and shows. */
    private fun nextStart() {
        DayHeroes.forget()
        compose.activityRule.scenario.recreate()
        waitFor("the day rows") { tile(1) != null }
    }

    /** Where a photo stands and how wide it is; null while it is not on screen. */
    private fun tile(id: Long): Pair<Float, Float>? = compose.onAllNodes(
        hasTestTag("atlas-ratio-media-$id-photo"), useUnmergedTree = true)
        .fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.takeIf { it.height > 0f }?.let { it.top to it.width }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun screenshot(name: String) {
        frames(60)
        Thread.sleep(300)
        frames(60)
        compose.onAllNodes(isRoot()).onFirst().captureRoboImage(JVM_SCREENSHOT_DIR.resolve("$name.png").path,
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
    }

    private fun frames(count: Int) = repeat(count) {
        compose.mainClock.advanceTimeByFrame()
        Thread.sleep(2)
        compose.waitForIdle()
    }

    private fun waitFor(what: String, millis: Long = 30_000L, reached: () -> Boolean) {
        val until = System.nanoTime() + millis * 1_000_000L
        compose.waitForIdle()
        while (!reached()) {
            if (System.nanoTime() > until) throw AssertionError("not reached in $millis ms: $what; " +
                listOf("AtlasDayHeroes", "ATLAS_FACE").flatMap { ShadowLog.getLogsForTag(it).orEmpty() }.joinToString("\n") { it.msg + (it.throwable ?: "") })
            frames(5)
        }
    }

    private companion object { const val DAAN_AT_THE_LAKE = 4L }
}
