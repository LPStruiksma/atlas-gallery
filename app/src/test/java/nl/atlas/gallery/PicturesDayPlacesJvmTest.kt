package nl.atlas.gallery

import android.Manifest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.text.TextLayoutResult
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.TimeZone
import nl.atlas.gallery.featureplaces.DayPlaces
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePicture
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog

/**
 * EDITORIAL-1 (#2569) in the real MainActivity, over stock photos whose files say where they were taken:
 * a day on Santorini, a day in Paris and Versailles, a day at home in Utrecht and one in Paris.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PicturesDayPlacesJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val pictures = TestRule { base, description -> FakeMediaLibrary(library("LongName" in description.methodName), startStop = null)
        .apply(base, description) }
    private val zone = TimeZone.getDefault()
    private val locale = Locale.getDefault()

    private val settings = TestRule { base, description ->
        object : Statement() {
            override fun evaluate() {
                startPicturesAt("MEDIUM")
                if ("Dark" in description.methodName) RuntimeEnvironment.setQualifiers("+night")
                if ("LargeText" in description.methodName) RuntimeEnvironment.setFontScale(2f)
                if ("WithoutPermission" in description.methodName) mayReadPlaces(false)
                TimeZone.setDefault(TimeZone.getTimeZone(PicturesByDayJvmTest.ZONE))
                Locale.setDefault(Locale.UK)
                val wait = dayHeroesWaitMillis
                dayHeroesWaitMillis = 0L
                DayPlaces.forget()
                try { base.evaluate() } finally {
                    DayPlaces.forget()
                    dayHeroesWaitMillis = wait
                    TimeZone.setDefault(zone)
                    Locale.setDefault(locale)
                }
            }
        }
    }

    @get:Rule val chain: RuleChain = RuleChain.outerRule(pictures).around(settings).around(compose)

    @Test fun aTripIsNamedAndADayAtHomeIsNot() = days("places")
    @Test fun aTripIsNamedDark() = days("places-dark")

    private fun days(name: String) {
        waitFor("the island") { "Sunday, Santorini" in lines() }
        screenshot("day-$name")
        assertEquals("Sunday 14 June$YEAR, Santorini, 23 photos and 1 video", spoken().first())
        show("Saturday, \u00cele-de-France")
        show("Wednesday")
        show("Sunday, Paris")
        screenshot("day-$name-further")
        // The next start has the names before the first frame, and keeps them.
        DayPlaces.forget()
        compose.activityRule.scenario.recreate()
        waitFor("the names again") { "Sunday, Paris" in lines() || "Sunday, Santorini" in lines() }
    }

    @Test fun aNameGoesWithTheDayThePhotosWereTaken() {
        waitFor("the island") { "Sunday, Santorini" in lines() }
        compose.onNodeWithTag("atlas-photos-sort").performClick()
        waitFor("the orders") { compose.onAllNodes(hasText("Date modified")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText("Date modified")).performClick()
        waitFor("the days on which they changed") { lines().isNotEmpty() && lines().none { "," in it } }
        assertEquals("the names are kept for the other order", "Santorini",
            DayPlaces.forApp(RuntimeEnvironment.getApplication()).table?.of(LocalDate.of(2026, 6, 14).toEpochDay()))
    }

    @Test fun aLongNameLargeTextStaysOnItsLine() {
        waitFor("the long name") { lines().any { it.startsWith("Sunday, Castellammare") } }
        screenshot("day-places-font200")
        val line = compose.onAllNodes(hasAnyAncestor(LEDE) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text),
            useUnmergedTree = true).fetchSemanticsNodes().single { "Castellammare" in text(it) && it.boundsInRoot.height > 0f }
        val layout = mutableListOf<TextLayoutResult>()
        line.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layout)
        assertEquals(1, layout.single().lineCount)
        assertTrue("nothing is cut from below", layout.single().multiParagraph.height <= line.size.height + 1f)
    }

    @Test fun theDaysWithoutPermissionHaveNoNamesUntilItIsGiven() {
        waitFor("the days") { "Sunday" in lines() }
        frames(200)
        assertTrue("no name: ${lines()}", lines().none { "," in it })
        assertEquals("Sunday 14 June$YEAR, 23 photos and 1 video", spoken().first())
        screenshot("day-places-no-permission")
        mayReadPlaces(true)
        comeBack()
        waitFor("the island") { "Sunday, Santorini" in lines() }
        mayReadPlaces(false)
        comeBack()
        waitFor("no name any more") { "Sunday" in lines() && lines().none { "," in it } }
    }

    private fun mayReadPlaces(yes: Boolean) = shadowOf(RuntimeEnvironment.getApplication()).run {
        if (yes) grantPermissions(Manifest.permission.ACCESS_MEDIA_LOCATION)
        else denyPermissions(Manifest.permission.ACCESS_MEDIA_LOCATION)
    }

    private fun comeBack() = compose.activityRule.scenario.run {
        moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
    }

    /** Scrolls on to the day that says [line]. */
    private fun show(line: String) {
        var index = 0
        waitFor(line) {
            (line in lines()).also { if (!it) compose.onNodeWithTag(PicturesByDayJvmTest.ROWS).performScrollToIndex(++index) }
        }
    }

    private fun text(node: androidx.compose.ui.semantics.SemanticsNode) = node.config[SemanticsProperties.Text].joinToString("")

    private fun lines(): List<String> = compose.onAllNodes(hasAnyAncestor(LEDE) and
        SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes()
        .filter { it.boundsInRoot.height > 0f }.map(::text)

    private fun spoken(): List<String> = compose.onAllNodes(LEDE).fetchSemanticsNodes().sortedBy { it.boundsInRoot.top }
        .map { it.config[SemanticsProperties.ContentDescription].joinToString("") }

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

    private fun waitFor(what: String, millis: Long = 60_000L, reached: () -> Boolean) {
        val until = System.nanoTime() + millis * 1_000_000L
        compose.waitForIdle()
        while (!reached()) {
            if (System.nanoTime() > until) throw AssertionError("not reached in $millis ms: $what; ${lines()} " +
                ShadowLog.getLogsForTag("AtlasDayPlaces").orEmpty().joinToString("\n") { it.msg + (it.throwable ?: "") })
            frames(5)
        }
    }

    private companion object {
        val LEDE = PicturesByDayJvmTest.LEDE
        val YEAR = PicturesByDayJvmTest.YEAR

        fun library(longName: Boolean): List<FakePicture> {
            val folder = Files.createTempDirectory("day-places").toFile()
            val parts = listOf(
                "2026-06-14" to if (longName) listOf(40.7000 to 14.4800) else listOf(36.4618 to 25.3753, 36.4166 to 25.4321),
                "2026-06-13" to listOf(48.8584 to 2.2945, 48.8049 to 2.1204),
                "2026-06-10" to listOf(52.0907 to 5.1214),
                "2026-05-31" to listOf(48.8606 to 2.3376))
            val photos = PicturesByDayJvmTest.library().filter { photo -> parts.any { it.first in photo.name } }
                .mapIndexed { index, photo ->
                    if (photo.isVideo) return@mapIndexed photo
                    val (latitude, longitude) = parts.first { it.first in photo.name }.second.let { it[index % it.size] }
                    val file = folder.resolve(photo.name)
                    file.writeBytes(photo.file!!())
                    val bytes = PlaceSearchInTheAppJvmTest.takenAt(file, latitude, longitude).readBytes()
                    photo.copy(file = { bytes })
                }
            // A photo from Utrecht on most days of the spring.
            val home = PlaceSearchInTheAppJvmTest.photo(folder.resolve("home.jpg"), 52.0907, 5.1214).readBytes()
            return photos + (1L..32L).map { n ->
                FakePicture("IMG_home_$n.jpg", "DCIM/Camera/", LocalDate.of(2026, 5, 28).minusDays(n).atTime(9, 0)
                    .atZone(ZoneId.of(PicturesByDayJvmTest.ZONE)).toInstant().toEpochMilli(), file = { home })
            }
        }
    }
}
