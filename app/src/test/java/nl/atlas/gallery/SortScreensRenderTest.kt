package nl.atlas.gallery

import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import nl.atlas.gallery.SortScreensRule.Companion.NOW
import nl.atlas.gallery.SortScreensRule.Companion.photo
import nl.atlas.gallery.SortScreensRule.Companion.ranked
import nl.atlas.gallery.SortScreensRule.Companion.stock
import nl.atlas.gallery.featurealbums.HiddenMediaScreen
import nl.atlas.gallery.featureface.search.FaceMatchTier
import nl.atlas.gallery.featuresearch.LocalSearchFacets
import nl.atlas.gallery.featuresearch.ResultsFilter
import nl.atlas.gallery.featuresearch.SearchDateWindow
import nl.atlas.gallery.featuresearch.face.AskedFace
import nl.atlas.gallery.featuresearch.face.FaceSearchHit
import nl.atlas.gallery.featuresearch.face.FaceSearchResultsScreen
import nl.atlas.gallery.featuresearch.face.FaceSearchState
import nl.atlas.gallery.featuresearch.visual.similarResultsSort
import nl.atlas.gallery.featurestories.AtlasStoriesScreen
import nl.atlas.gallery.featurestories.StoryCard
import nl.atlas.gallery.featurestories.StoryDeck
import nl.atlas.gallery.featurestories.StoryKind
import nl.atlas.gallery.featurestories.StoryMedia
import nl.atlas.gallery.featurevisual.search.VisualHit
import nl.atlas.gallery.featurevisual.search.VisualMatchBand
import nl.atlas.gallery.featurevisual.search.VisualQueryResult
import nl.atlas.gallery.featurevisual.search.VisualQueryStatus
import nl.atlas.gallery.featurevisual.search.VisualSearchResultsScreen
import nl.atlas.gallery.featurevisual.search.VisualSearchUiState
import nl.atlas.gallery.featurevisual.store.VisualMedia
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
 * SORT-1R (#177): JVM renders of the four sorted screens, each as it opens, with its order menu
 * open and in another order, in light, dark and both at 200% font. The photos are the
 * licence-clean stock copies of [SortScreensRule]; names, dates, scores and stories are invented.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class SortScreensRenderTest {
    private val compose = createComposeRule()
    private val screen = SortScreensRule(compose)
    @get:Rule val chain: RuleChain = RuleChain.outerRule(screen).around(compose)

    private var page by mutableStateOf("")

    @Test fun light() = renders(dark = false, fontScale = 1f)
    @Test fun dark() = renders(dark = true, fontScale = 1f)
    @Test fun lightLargeFont() = renders(dark = false, fontScale = 2f)
    @Test fun darkLargeFont() = renders(dark = true, fontScale = 2f)

    /** On its side at 200% text, where the rows around the photos cost the most height. */
    @Test @Config(qualifiers = "w832dp-h384dp-land-450dpi")
    fun faceResultsKeepRoomForPhotosOnTheirSide() {
        RuntimeEnvironment.setFontScale(2f)
        screen.show { FaceResults() }
        compose.waitUntil(10_000L) { screen.has("atlas-face-result-0") }
        shot("face-landscape-font200")
        val grid = compose.onNodeWithTag("atlas-face-results-grid").fetchSemanticsNode().size.height
        assertTrue("$grid px for the photos: less than one row", grid >= with(compose.density) { 104.dp.toPx() })
    }

    private fun renders(dark: Boolean, fontScale: Float) {
        val look = (if (dark) "dark" else "light") + if (fontScale == 2f) "-font200" else ""
        // The menu is its own window: its font scale comes from the configuration.
        RuntimeEnvironment.setFontScale(fontScale)
        screen.dark = dark
        screen.show {
            when (page) {
                "face" -> FaceResults()
                "filtered" -> FaceResults(remember { ResultsFilter().apply {
                    facets = LocalSearchFacets(dateWindow = SearchDateWindow((NOW - 9 * 86_400L) * 1_000L, NOW * 1_000L))
                } })
                "similar" -> FindSimilar()
                "stories" -> Stories()
                "hidden" -> Hidden()
            }
        }
        for ((name, other) in listOf("face" to "date_created", "similar" to "size",
            "stories" to "file_name", "hidden" to "size")) {
            compose.runOnIdle { page = name }
            compose.waitUntil(10_000L) { screen.has("atlas-photos-sort") }
            shot("$name-opens-$look")
            if (name == "similar") breaksBetweenWords(look, "atlas-visual-search-strong-header")
            screen.openMenu()
            shot("$name-menu-$look")
            screen.choose(other)
            repeat(5) { Thread.sleep(50); compose.waitForIdle() } // the order is worked out off Main
            shot("$name-sorted-$look")
            // In another order there are no groups: a very similar photo says so itself.
            if (name == "similar") breaksBetweenWords(look, (0..17).map { "atlas-visual-hit-$it-strong" }.first { tag ->
                compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() })
        }
        // Behind a photo or a rotation the search is folded: its icon says that a filter is on.
        compose.runOnIdle { page = "filtered" }
        compose.waitUntil(10_000L) { screen.has("atlas-face-result-0") }
        shot("face-filtered-$look")
    }

    /** At 200% text "Related" broke into "Relate" and "d" and hid most of the photo. */
    private fun breaksBetweenWords(look: String, tag: String) {
        val found = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag(tag, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(found) }
        val text = found.single()
        val words = text.layoutInput.text.text
        assertEquals("$look: $words is not cut off", words.length, text.getLineEnd(text.lineCount - 1, visibleEnd = true))
        for (line in 0 until text.lineCount - 1)
            assertEquals("$look: line $line of $words ends between two words", ' ', words[text.getLineEnd(line) - 1])
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun shot(name: String) {
        compose.waitForIdle()
        val file = JVM_SCREENSHOT_DIR.resolve("sort-177-$name.png")
        check(!file.exists() || file.delete()) { "cannot delete previous output ${file.absolutePath}" }
        captureScreenRoboImage(file.path, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        assertTrue("$file", file.length() > 0)
    }

    @Composable private fun FaceResults(filter: ResultsFilter = remember { ResultsFilter() }) {
        val hits = (ranked(1..8).map { it to FaceMatchTier.SAME_PERSON } +
            ranked(9..16).map { it to FaceMatchTier.PROBABLE }).mapIndexed { rank, (id, tier) ->
            FaceSearchHit(photo(id), tier, 0.9f - rank * 0.01f, emptyList())
        }
        FaceSearchResultsScreen(FaceSearchState.Results("epoch-1", hits, null, null, truncated = false),
            onOpen = { _, _ -> }, onOpenAlbum = { _, _ -> }, onOpenPeople = {}, onBack = {},
            onSearchWholeLibrary = {}, filter = filter, asked = AskedFace(photo(1), null))
    }

    @Composable private fun FindSimilar() {
        val hits = remember { ranked(1..18).mapIndexed { rank, n ->
            val score = 0.94f - rank * 0.01f
            photo(n) to VisualHit(media = VisualMedia("m%02d".format(n), "r1", if (n == 6) 4_000L else null),
                semantic = score, score = score,
                band = if (rank < 7) VisualMatchBand.STRONG else VisualMatchBand.RELATED)
        } }
        val result = VisualQueryResult.empty(VisualQueryStatus.OK).copy(hits = hits.map { it.second })
        val sort = rememberGridSort(similarResultsSort, "one search")
        val gridState = rememberLazyGridState()
        val order = sort.order(hits, toTop = { gridState.requestScrollToItem(0) }) { it.first }
        VisualSearchResultsScreen(VisualSearchUiState.Results(result), poseEnabled = false, onPoseToggle = {},
            onOpen = {}, onBack = {}, sort = sort, hits = order?.items?.map { it.second },
            gridState = gridState, onSearchQueryChange = {}, asked = photo(1),
            recordOf = { media -> hits.firstOrNull { it.second.media == media }?.first },
            thumbnail = { media -> stock(media.key.drop(1).toLong()).asImageBitmap() })
    }

    @Composable private fun Stories() {
        fun story(kind: StoryKind, title: String, caption: String, vararg photos: Int) = StoryCard(title, title,
            caption, kind, photos.map { StoryMedia(photo(it).uri, photo(it).takenAtMillis) })
        val cards = listOf(story(StoryKind.ON_THIS_DAY, "On this day", "Through the years", 11, 30, 31),
            story(StoryKind.LAST_MONTH, "November", "Recently", 13, 2, 3, 4),
            story(StoryKind.MANUAL, "Weekend by the sea", "Your collection", 12, 14),
            story(StoryKind.MANUAL, "Birthday", "Your collection", 5, 6),
            story(StoryKind.MANUAL, "A walk in the hills", "Your collection", 16, 17, 18, 19),
            story(StoryKind.MANUAL, "Garden", "Your collection", 9, 10))
        AtlasStoriesScreen(StoryDeck("grant", "revision", cards), "grant", "revision",
            onBack = {}, onOpenMedia = {})
    }

    @Composable private fun Hidden() {
        val items = (1..24).map { photo(it) }
        HiddenMediaScreen(items, onOpen = {}, onUnhide = { _, _ -> }, onClose = {}, onOpenIn = { _, _ -> },
            tileRenderer = { record, modifier -> MediaPreview(record, modifier, ContentScale.Crop, 256) })
    }
}
