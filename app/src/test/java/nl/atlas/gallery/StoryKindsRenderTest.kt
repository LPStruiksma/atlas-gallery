package nl.atlas.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.time.LocalDate
import java.time.ZoneId
import nl.atlas.gallery.featuredesign.LocalAtlasScaffoldBottomPadding
import nl.atlas.gallery.featurestories.AtlasStoriesScreen
import nl.atlas.gallery.featurestories.StoryDeck
import nl.atlas.gallery.featurestories.StoryKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * STORY-1 (#2531): the Stories page of an invented library of six years, from the photo list to
 * the tiles. The pictures are the licence-clean stock copies of [SortScreensRule].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class StoryKindsRenderTest {
    private val compose = createComposeRule()
    private val screen = SortScreensRule(compose)
    @get:Rule val chain: RuleChain = RuleChain.outerRule(screen).around(compose)

    private val zone = ZoneId.of("Europe/Amsterdam")
    private val today = LocalDate.of(2026, 12, 31)
    private val tokens = StoryPlanTokens("grant", "revision")
    private var deck by mutableStateOf<StoryDeck?>(null)

    private fun plan(records: List<MediaRecord>, places: Map<Long, Pair<Double, Double>>) = planStoryDeck(records, tokens,
        today.atTime(20, 0).atZone(zone).toInstant().toEpochMilli(), zone, { places[it.id] })

    @Test fun light() = renders(dark = false, fontScale = 1f)
    @Test fun dark() = renders(dark = true, fontScale = 1f)
    @Test fun lightLargeFont() = renders(dark = false, fontScale = 2f)

    /** #792: on its side the photo of the first story stands beside its title. */
    @Test @Config(qualifiers = "w832dp-h384dp-land-450dpi")
    fun onItsSide() {
        val (records, places) = storyLibraryOfSixYears(zone)
        deck = plan(records, places)
        screen.show { AboveABar { AtlasStoriesScreen(deck, "grant", "revision", onBack = {}, onOpenMedia = {}) } }
        compose.waitUntil(10_000L) { screen.has("atlas-stories-grid") }
        shot("landscape")
    }

    /** What the app's scaffold does for this page: room for the bar, and the bar over it. */
    @Composable
    private fun AboveABar(page: @Composable () -> Unit) = Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalAtlasScaffoldBottomPadding provides 96.dp) {
            Box(Modifier.fillMaxSize().padding(bottom = 96.dp)) { page() }
        }
        Box(Modifier.align(Alignment.BottomCenter).padding(top = 8.dp, bottom = 28.dp).height(60.dp).width(320.dp)
            .background(MaterialTheme.colorScheme.primaryContainer, CircleShape).testTag("bar"))
    }

    private fun renders(dark: Boolean, fontScale: Float) {
        val look = (if (dark) "dark" else "light") + if (fontScale == 2f) "-font200" else ""
        RuntimeEnvironment.setFontScale(fontScale)
        screen.dark = dark
        val (records, places) = storyLibraryOfSixYears(zone)
        deck = plan(records, places)
        val kinds = deck!!.cards.map { it.kind }
        assertTrue("$kinds", kinds.toSet().containsAll(setOf(StoryKind.THIS_WEEK, StoryKind.SEASON, StoryKind.YEAR,
            StoryKind.BIG_DAY, StoryKind.PLACE, StoryKind.TIME_OF_DAY, StoryKind.VIDEOS, StoryKind.TRIP, StoryKind.LAST_MONTH)))
        screen.show { AboveABar { AtlasStoriesScreen(deck, "grant", "revision", onBack = {}, onOpenMedia = {}) } }
        compose.waitUntil(10_000L) { screen.has("atlas-story-year") }
        shot("many-$look")
        compose.onNodeWithTag("atlas-stories-grid").performScrollToIndex(2)
        shot("more-$look")
        // #792: the page draws on under the bar, and its end stands clear of it.
        compose.onNodeWithTag("atlas-stories-grid").performScrollToIndex(3)
        val end = compose.onNodeWithTag("atlas-stories-grid").fetchSemanticsNode().children.maxOf { it.boundsInRoot.bottom }
        val bar = compose.onNodeWithTag("bar").fetchSemanticsNode().boundsInRoot.top
        assertTrue("the last row ends at $end, the bar begins at $bar", end <= bar - with(compose.density) { 15.dp.toPx() })
        shot("end-$look")
        // A small library shows what it has, and nothing is filled up.
        compose.runOnIdle { deck = plan(records.filter { it.name.startsWith("IMG_202506") }, emptyMap()) }
        compose.waitForIdle()
        assertEquals(1, deck!!.cards.size)
        assertTrue(compose.onAllNodes(hasTestTag("atlas-story-big_day")).fetchSemanticsNodes().size == 1)
        shot("few-$look")
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun shot(name: String) {
        compose.waitForIdle()
        val file = JVM_SCREENSHOT_DIR.resolve("story-kinds-$name.png")
        check(!file.exists() || file.delete()) { "cannot delete previous output ${file.absolutePath}" }
        captureScreenRoboImage(file.path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue("$file", file.length() > 0)
    }
}

/** Every third day a few photos near home, one very full day in June, four days away in August. */
internal fun storyLibraryOfSixYears(zone: ZoneId): Pair<List<MediaRecord>, Map<Long, Pair<Double, Double>>> {
    val records = ArrayList<MediaRecord>()
    val places = HashMap<Long, Pair<Double, Double>>()
    fun add(day: LocalDate, hour: Int, minute: Int, place: Pair<Double, Double>, video: Boolean = false) {
        val id = records.size + 1L + (day.year - 2021) * 5 // another stock picture for the same day in another year
        val at = day.atTime(hour, 0).plusMinutes(minute.toLong())
        records += MediaRecord(id = id, uri = "content://media/external_primary/${if (video) "video" else "images"}/media/$id",
            name = "IMG_" + day.toString().replace("-", "") + "_$id.jpg", relativePath = "DCIM/Camera/", sizeBytes = 1_000L,
            takenAtMillis = at.atZone(zone).toInstant().toEpochMilli(), isVideo = video, dateSource = MediaDateSource.TAKEN)
        places[id] = place
    }
    for (year in 2021..2026) {
        repeat(121) { n ->
            val day = LocalDate.of(year, 1, 1).plusDays(n * 3L + year % 3)
            repeat(1 + n % 3) { add(day, if (n % 11 == 0) 5 else 11, it * 20 + 7, 52.0 to 5.0, video = n % 9 == 0) }
        }
        repeat(32) { add(LocalDate.of(year, 6, 14 - year % 4), 11, it * 19, 52.1 to 5.1) }
        repeat(4) { day -> repeat(6) { add(LocalDate.of(year, 8, 1 + year % 5 + day), 10, it * 40, 43.0 + day * 0.1 to 6.0) } }
    }
    return records to places
}
