package nl.atlas.gallery

import android.graphics.BitmapFactory
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.SuccessResult
import java.time.LocalDate
import java.time.ZoneId
import nl.atlas.gallery.featurestories.AtlasStoriesScreen
import nl.atlas.gallery.featurestories.StoryDeck
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** STORY-1 (#2531): the Stories page of an invented library of six years; the pictures are stock photos. */
@RunWith(AndroidJUnit4::class)
class StoryKindsEvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(compose)

    private val zone = ZoneId.of("Europe/Amsterdam")
    private val today = LocalDate.of(2026, 12, 31)
    private var fontScale by mutableStateOf(1f)
    private var deck by mutableStateOf<StoryDeck?>(null)

    @OptIn(DelicateCoilApi::class)
    @Before fun stockPhotos() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val assets = instrumentation.context.assets
        val names = requireNotNull(assets.list("trip-route")).filter { it.endsWith(".jpg") }.sorted()
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(instrumentation.targetContext).components {
            add(Interceptor { chain ->
                val id = chain.request.data.toString().substringAfterLast('/').toInt()
                val photo = assets.open("trip-route/" + names[id % names.size]).use(BitmapFactory::decodeStream)
                SuccessResult(photo.asImage(), chain.request, DataSource.MEMORY)
            })
        }.build())
    }

    @OptIn(DelicateCoilApi::class)
    @After fun ownPhotos() = SingletonImageLoader.reset()

    @Test fun light() = page("light", dark = false)
    @Test fun dark() = page("dark", dark = true)

    private fun page(mode: String, dark: Boolean) {
        val (records, places) = library()
        deck = plan(records, places)
        compose.setContent {
            AtlasEvidenceHarness(dark = dark) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    AtlasStoriesScreen(deck, "grant", "revision", onBack = {}, onOpenMedia = {})
                }
            }
        }
        await("atlas-story-year")
        evidence("many", mode)
        compose.onNodeWithTag("atlas-stories-grid").performScrollToIndex(6)
        evidence("more", mode)
        compose.onNodeWithTag("atlas-stories-grid").performScrollToIndex(0)
        fontScale = 2f
        evidence("many-200", mode)
        fontScale = 1f
        compose.runOnIdle { deck = plan(records.filter { it.name.startsWith("IMG_202506") }, emptyMap()) }
        await("atlas-story-big_day")
        evidence("few", mode)
    }

    private fun plan(records: List<MediaRecord>, places: Map<Long, Pair<Double, Double>>) = planStoryDeck(records,
        StoryPlanTokens("grant", "revision"), today.atTime(20, 0).atZone(zone).toInstant().toEpochMilli(), zone, { places[it.id] })

    private fun await(tag: String) = compose.awaitThat("node $tag", 15_000L) {
        compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun evidence(state: String, mode: String) {
        compose.waitForIdle()
        compose.awaitScreenStill("stories $state")
        saveUiEvidence("story-kinds-2531-$state-$mode.png")
    }

    /** Every third day a few photos near home, one very full day in June, four days away in August. */
    private fun library(): Pair<List<MediaRecord>, Map<Long, Pair<Double, Double>>> {
        val records = ArrayList<MediaRecord>()
        val places = HashMap<Long, Pair<Double, Double>>()
        fun add(day: LocalDate, hour: Int, minute: Int, place: Pair<Double, Double>, video: Boolean = false) {
            val id = records.size + 1L + (day.year - 2021) * 5
            records += MediaRecord(id = id, uri = "content://media/external_primary/${if (video) "video" else "images"}/media/$id",
                name = "IMG_" + day.toString().replace("-", "") + "_$id.jpg", relativePath = "DCIM/Camera/", sizeBytes = 1_000L,
                takenAtMillis = day.atTime(hour, 0).plusMinutes(minute.toLong()).atZone(zone).toInstant().toEpochMilli(),
                isVideo = video, dateSource = MediaDateSource.TAKEN)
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
}
