package nl.atlas.gallery

import android.graphics.BitmapFactory
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import java.util.TimeZone
import nl.atlas.gallery.featuregrid.LARGER_TILES_ACTION
import nl.atlas.gallery.testkit.FakeMediaLibrary
import nl.atlas.gallery.testkit.FakePicture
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

/**
 * EDITORIAL-1 (#2028): Pictures by day in the real MainActivity, with stock photos (Lorem Picsum,
 * Unsplash licence) at their real shapes. The headline is the month on screen, each day opens with its
 * lede, and a big day with one large photo.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PicturesByDayJvmTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val pictures = FakeMediaLibrary(library(), startStop = null)
    private val zone = TimeZone.getDefault()
    private val locale = Locale.getDefault()

    private val settings = TestRule { base, description ->
        object : Statement() {
            override fun evaluate() {
                val name = description.methodName
                Regex("at([A-Z]+)").find(name)?.let { nl.atlas.gallery.testkit.startPicturesAt(it.groupValues[1]) }
                if ("Dark" in name) RuntimeEnvironment.setQualifiers("+night")
                if ("LargeText" in name) RuntimeEnvironment.setFontScale(2f)
                if ("OnItsSide" in name) RuntimeEnvironment.setQualifiers("+land")
                TimeZone.setDefault(TimeZone.getTimeZone(ZONE))
                Locale.setDefault(Locale.UK)
                try { base.evaluate() } finally {
                    TimeZone.setDefault(zone)
                    Locale.setDefault(locale)
                }
            }
        }
    }

    @get:Rule val chain: RuleChain = RuleChain.outerRule(pictures).around(settings).around(compose)

    @Test fun rows_atMEDIUM() = opens("medium-light")
    @Test fun rowsDark_atMEDIUM() = opens("medium-dark")
    @Test fun rowsLargeText_atMEDIUM() = opens("medium-font200")
    @Test fun largeRows_atLARGE() = opens("large-light")
    @Test fun largeRowsDark_atLARGE() = opens("large-dark")
    @Test fun largeRowsLargeText_atLARGE() = opens("large-font200")

    private fun opens(name: String) {
        waitFor("the day rows") { tiles().size >= 3 }
        assertEquals("the month on screen", listOf("June", "2026", "31 photos and 1 video"), headline())
        assertEquals("Sunday 14 June$YEAR, 23 photos and 1 video", ledes().first().first)
        val page = bounds(ROWS)
        val hero = compose.onNodeWithTag("atlas-ratio-media-2-photo", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals("the first landscape photo is as wide as the page", page.width - 2 * 16 * 3, hero.width, 2f)
        assertEquals((if (name.startsWith("large")) 228 else 180) * 3f, hero.height, 2f)
        assertTrue("${ledes().first()} above $hero", ledes().first().second.bottom <= hero.top + 1f)
        assertTrue("the others stand below it: ${tiles()}", tiles().filterKeys { it != "atlas-ratio-media-2-photo" }
            .values.all { it.top >= hero.bottom })
        // The words; the number's font is higher than its line, and drawn whole.
        val cut = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) and hasAnyAncestor(LEDE),
            useUnmergedTree = true).fetchSemanticsNodes().filter { node ->
            node.config[SemanticsProperties.Text].any { text -> text.any(Char::isLetter) }
        }.mapNotNull { node ->
            val layout = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layout)
            layout.single().run { "${node.config[SemanticsProperties.Text]} needs ${multiParagraph.height} of ${node.size.height}, $lineCount lines"
                .takeIf { multiParagraph.height > node.size.height + 1f || isLineEllipsized(lineCount - 1) } }
        }
        assertTrue("every lede fits: $cut", cut.isEmpty())
        screenshot("day-$name")
    }

    @Test fun onePhotoARow_atORIGINAL() {
        waitFor("the photos") { tiles().isNotEmpty() }
        screenshot("day-original-light")
    }

    @Test fun rowsOnItsSide_atMEDIUM() {
        waitFor("the day rows") { tiles().size >= 3 }
        screenshot("day-medium-landscape")
    }

    @Test fun theBarNamesTheMonthThatScrollsBy_atMEDIUM() {
        waitFor("the day rows") { tiles().size >= 3 }
        var index = 0
        while (ledes().none { "31 May" in it.first && it.second.height > 0f }) {
            compose.onNodeWithTag(ROWS).performScrollToIndex(++index)
            frames(20)
        }
        assertTrue("the first day of May names it: ${texts()}", texts().any { it == "May$YEAR \u00b7 6 photos" })
        screenshot("day-month-change")
        // On until May's first photo is the first one on screen.
        while ("May 2026" !in texts()) {
            compose.onNodeWithTag(ROWS).performScrollToIndex(++index)
            frames(20)
        }
        screenshot("day-bar-may")
        assertTrue("no June day is in view any more: ${ledes()}", ledes().none { "June" in it.first && it.second.top > BAR })
        compose.onNodeWithTag(ROWS).performScrollToIndex(0)
        frames(60)
        assertEquals(listOf("June", "2026", "31 photos and 1 video"), headline())
    }

    @Test fun choosing_atMEDIUM() {
        waitFor("the day rows") { tiles().size >= 3 }
        compose.onNodeWithTag("atlas-ratio-media-2-photo", useUnmergedTree = true).performTouchInput { longClick() }
        waitFor("one chosen") { selected() == 1 }
        screenshot("day-selecting")
        compose.onAllNodes(LEDE, useUnmergedTree = true).onFirst().performClick()
        waitFor("the whole day chosen") { selected() == tiles().size && selected() > 1 }
        screenshot("day-selecting-day")
    }

    @Test fun theViewerGoesOnAsThePageReads_atMEDIUM() {
        waitFor("the day rows") { tiles().size >= 3 }
        val large = DAYS.first().second[1]
        compose.onNodeWithTag("atlas-ratio-media-2-photo", useUnmergedTree = true).performClick()
        waitFor("the large photo") { opened() == large }
        assertEquals("the large photo is the first", 1, place())
        // Under the large photo stand the others, in the order they were taken; after the first comes the third.
        val day = DAYS.first().second
        listOf(day[0], day[2], day[3]).forEachIndexed { turned, next ->
            compose.onNodeWithTag("atlas-main-pager").performScrollToIndex(turned + 1)
            waitFor("$next after $turned") { opened() == next }
        }
        compose.onNodeWithTag("atlas-main-pager").performScrollToIndex(1)
        waitFor("back to ${day[0]}") { opened() == day[0] }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        waitFor("the day rows again") { !exists(hasTestTag("atlas-viewer")) && tiles().size >= 3 }
        frames(60)
        assertEquals("the page did not move", "Sunday 14 June$YEAR, 23 photos and 1 video", ledes().first().first)
    }

    private fun place(): Int = compose.onNodeWithTag("atlas-photo-counter").fetchSemanticsNode()
        .config[SemanticsProperties.Text].joinToString("").takeWhile(Char::isDigit).toInt()

    /** The name of the photo that fills the screen. */
    private fun opened(): String? = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription),
        useUnmergedTree = true).fetchSemanticsNodes()
        .filter { it.boundsInRoot.left < 200f && it.boundsInRoot.right > 800f }
        .firstNotNullOfOrNull { node ->
            Regex("Photo viewer: IMG_[0-9-]{10}-(.*)\\.jpg").find(node.config[SemanticsProperties.ContentDescription].joinToString(""))
                ?.groupValues?.get(1)
        }

    @Test fun anAlbumKeepsItsTitleAndItsDaysNameTheMonth_atMEDIUM() {
        waitFor("the tabs") { exists(hasTestTag("atlas-nav-albums")) }
        compose.onNodeWithTag("atlas-nav-albums").performClick()
        waitFor("Collections") { exists(hasTestTag("atlas-collections-landing")) }
        val category = hasTestTag("atlas-collections-category-albums")
        compose.onNodeWithTag("atlas-collections-list").performScrollToNode(category)
        compose.onNode(category).performClick()
        val card = hasTestTag("atlas-album-card") and hasText(FOLDER, substring = true)
        waitFor("the folder's card") { exists(card) }
        compose.onNode(card).performClick()
        waitFor("the open folder") { exists(hasTestTag("atlas-header-back")) && exists(hasTestTag(SQUARES)) }
        val action = compose.onNodeWithTag(SQUARES).fetchSemanticsNode()
            .config[SemanticsActions.CustomActions].first { it.label == LARGER_TILES_ACTION }
        compose.runOnUiThread { assertTrue(action.action()) }
        waitFor("the folder's rows") { exists(hasTestTag(ROWS)) && tiles().isNotEmpty() }
        compose.onNodeWithTag(ROWS).performScrollToIndex(0)
        screenshot("day-album")
        assertTrue("the page keeps the folder's name: ${texts()}", FOLDER in texts())
        assertTrue("${texts()}", "June$YEAR \u00b7 23 photos and 1 video" in texts())
    }

    private fun headline() = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) and
        hasAnyAncestor(hasTestTag("atlas-scrolling-header")), useUnmergedTree = true).fetchSemanticsNodes()
        .map { it.config[SemanticsProperties.Text].joinToString("") }.take(3)

    /** Every text on screen, from top to bottom and left to right. */
    private fun texts(): List<String> = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text),
        useUnmergedTree = true).fetchSemanticsNodes().filter { it.layoutInfo.isPlaced && it.boundsInRoot.height > 0f }
        .map { it.config[SemanticsProperties.Text].joinToString("") }

    private fun ledes(): List<Pair<String, Rect>> = compose.onAllNodes(LEDE, useUnmergedTree = true).fetchSemanticsNodes()
        .map { node ->
            fun said(at: androidx.compose.ui.semantics.SemanticsNode): String? =
                at.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString("")
                    ?: at.children.firstNotNullOfOrNull(::said)
            said(node).orEmpty() to node.boundsInRoot
        }.sortedBy { it.second.top }

    private fun tiles(): Map<String, Rect> = compose.onAllNodes(TILE, useUnmergedTree = true).fetchSemanticsNodes()
        .associate { it.config[SemanticsProperties.TestTag] to it.boundsInRoot }.filterValues { it.height > 0f }

    private fun selected() = compose.onAllNodes(TILE, useUnmergedTree = true).fetchSemanticsNodes()
        .count { it.config.getOrNull(SemanticsProperties.Selected) == true }

    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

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
            if (System.nanoTime() > until) throw AssertionError("not reached in $millis ms: $what; ${texts()}")
            frames(5)
        }
    }

    internal companion object {
        const val ZONE = "Europe/Amsterdam"
        const val FOLDER = "Camera"
        const val BAR = 64 * 3f
        const val ROWS = "atlas-ratio-gallery"
        const val SQUARES = "atlas-timeline-grid"
        /** A lede says the year of any other year than this one. */
        val YEAR = if (LocalDate.now(ZoneId.of(ZONE)).year == 2026) "" else " 2026"
        val LEDE = hasTestTag("atlas-day-heading")
        val TILE = SemanticsMatcher("media tile") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-ratio-media-")
        }
        val PHOTOS = File("../docs/design/pinch-all-preflight/photos")

        /** Newest first: a big day by the sea, two small days, and the end of the month before. */
        val DAYS = listOf(
            "2026-06-14" to listOf("lotte", "s-cliff", "santorini", "daan-lake", "s-coast", "joris", "s-bay", "p77", "s-steps",
                "s-sand", "pim", "s-fjord", "p1060", "s-valley", "eva", "s-falls", "p431", "s-hills", "s-river", "mumdad",
                "garda", "p42", "p63", "ravi"),
            "2026-06-13" to listOf("mila-sun", "sanne", "fien", "p103", "mila"),
            "2026-06-10" to listOf("p365", "p225", "p292"),
            "2026-05-31" to listOf("bo", "noor", "p82", "p106", "daan", "p95"),
            "2026-05-24" to listOf("p1080", "p1084", "p160"),
            "2026-05-17" to listOf("garda", "s-valley", "s-river", "s-hills", "pim", "s-falls", "s-fjord", "s-bay"),
            "2026-05-02" to listOf("p42", "p431", "p1060", "p63", "p365", "p225"))

        fun library() = DAYS.flatMap { (date, names) ->
            names.mapIndexed { i, name ->
                val bytes = File(PHOTOS, "$name.jpg").readBytes()
                val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
                FakePicture("IMG_$date-$name.jpg", "DCIM/$FOLDER/",
                    LocalDateTime.parse("${date}T18:40").minusMinutes(i * 11L).atZone(ZoneId.of(ZONE)).toInstant().toEpochMilli(),
                    isVideo = name == "eva", file = { bytes }, width = size.outWidth, height = size.outHeight)
            }
        }
    }
}
