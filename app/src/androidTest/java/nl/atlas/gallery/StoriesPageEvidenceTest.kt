package nl.atlas.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featuredesign.AtlasDestination
import nl.atlas.gallery.featuredesign.AtlasGalleryNavigation
import nl.atlas.gallery.featuredesign.LocalAtlasScaffoldBottomPadding
import nl.atlas.gallery.featurestories.AtlasStoriesScreen
import nl.atlas.gallery.featurestories.StoryCard
import nl.atlas.gallery.featurestories.StoryDeck
import nl.atlas.gallery.featurestories.StoryKind
import nl.atlas.gallery.featurestories.StoryMedia
import nl.atlas.gallery.testkit.StockPhotosRule
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** BRAND-V08 (#792): the Stories page with the app's own bar over it. Invented stories, stock photos. */
@RunWith(AndroidJUnit4::class)
class StoriesPageEvidenceTest : StoriesPageEvidence(landscape = false) {
    @Test fun light() = page("light", dark = false)
    @Test fun dark() = page("dark", dark = true)

    private fun page(mode: String, dark: Boolean) {
        show(dark)
        evidence("first", mode)
        grid().performScrollToIndex(2)
        val row = compose.onNodeWithTag("atlas-stories-row-places").fetchSemanticsNode().children
            .firstNotNullOf { it.config.getOrNull(SemanticsActions.ScrollToIndex) }
        compose.runOnUiThread { row.action!!(1) }
        evidence("rows", mode)
        grid().performScrollToIndex(5)
        compose.waitForIdle()
        val end = compose.onNodeWithTag("atlas-stories-row-own").fetchSemanticsNode().let { it.positionInRoot.y + it.size.height }
        val bar = compose.onNodeWithTag("atlas-nav-pill").fetchSemanticsNode().boundsInRoot.top
        assertTrue("the last row ends at $end, the bar begins at $bar", end <= bar - 15 * compose.density.density)
        evidence("end", mode)
        grid().performScrollToIndex(0)
        fontScale = 2f
        evidence("first-200", mode)
        grid().performScrollToIndex(1)
        evidence("rows-200", mode)
        fontScale = 1f
        grid().performScrollToIndex(0)
        compose.tap(hasTestTag("atlas-photos-sort"))
        compose.awaitThat("the orders") { compose.exists(hasTestTag("atlas-media-sort-date_created")) }
        compose.tap(hasTestTag("atlas-media-sort-date_created"))
        compose.awaitThat("one list") { !compose.exists(hasTestTag("atlas-stories-row-people")) &&
            !compose.exists(hasTestTag("atlas-photos-sort-menu")) }
        evidence("by-date", mode)
        compose.tap(hasTestTag("atlas-photos-sort"))
        compose.awaitThat("the orders again") { compose.exists(hasTestTag("atlas-media-sort-suggested")) }
        compose.tap(hasTestTag("atlas-media-sort-suggested"))
        compose.awaitThat("the rows again") { compose.exists(hasTestTag("atlas-stories-row-people")) &&
            !compose.exists(hasTestTag("atlas-photos-sort-menu")) }
        compose.runOnIdle { deck = StoryDeck("grant", "revision", stories.take(3)) }
        evidence("few", mode)
    }
}

/** The same page on its side: the photo of the first story with its title beside it. */
@RunWith(AndroidJUnit4::class)
class StoriesPageLandscapeEvidenceTest : StoriesPageEvidence(landscape = true) {
    @Test fun light() {
        show(dark = false)
        evidence("landscape", "light")
    }
}

abstract class StoriesPageEvidence(landscape: Boolean) {
    protected val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule(landscape)).around(StockPhotosRule()).around(compose)

    protected var fontScale by mutableStateOf(1f)
    protected var deck by mutableStateOf(StoryDeck("grant", "revision", stories))
    private var bar by mutableIntStateOf(0)

    protected fun grid() = compose.onNodeWithTag("atlas-stories-grid")

    /** As in the app: the page has room for the bar, and the bar lies over it. */
    protected fun show(dark: Boolean) {
        compose.setContent {
            AtlasEvidenceHarness(edgeToEdge = true, dark = dark) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    Box(Modifier.fillMaxSize().statusBarsPadding()) {
                        val room = with(LocalDensity.current) { bar.toDp() }
                        CompositionLocalProvider(LocalAtlasScaffoldBottomPadding provides room) {
                            Box(Modifier.fillMaxSize().padding(bottom = room)) {
                                AtlasStoriesScreen(deck, "grant", "revision", onBack = {}, onOpenMedia = {})
                            }
                        }
                        AtlasGalleryNavigation(AtlasDestination.ALBUMS, onSelect = {},
                            Modifier.align(Alignment.BottomCenter).onSizeChanged { bar = it.height })
                    }
                }
            }
        }
        compose.awaitThat("the page", 15_000L) { compose.exists(hasTestTag("atlas-stories-grid")) }
    }

    protected fun evidence(state: String, mode: String) {
        compose.waitForIdle()
        compose.awaitScreenStill("stories page $state")
        saveUiEvidence("stories-page-792-$state-$mode.png")
    }

    protected companion object {
        private var next = 0
        private fun card(kind: StoryKind, title: String, line: String, year: Int) = StoryCard("$kind:$title", title, line, kind,
            List(5) { StoryMedia("content://media/external_primary/images/media/${++next}", (year - 1970) * 31_556_952_000L + next * 1_000L) })

        val stories = listOf(
            card(StoryKind.THIS_WEEK, "Years ago this week", "2019 to 2025", 2025),
            card(StoryKind.PERSON_YEARS, "Ada", "2018 to 2026", 2026),
            card(StoryKind.TRIP, "2 – 9 May 2024", "8 days, 5 stops, 212 photos", 2024),
            card(StoryKind.YEAR, "2026", "January to December", 2026),
            card(StoryKind.THEME, "Dogs", "2021 to 2026", 2023),
            card(StoryKind.PAIR, "Ada and Ben", "2020 to 2026", 2022),
            card(StoryKind.PLACE, "The same place again", "5 visits, 2019 to 2025", 2021),
            card(StoryKind.SEASON, "Earlier winters", "2019 to 2025", 2020),
            card(StoryKind.SOMEBODY_NEW, "Noor’s first photos", "September to December 2026", 2026),
            card(StoryKind.VIDEOS, "Videos from 2024", "18 videos", 2024),
            card(StoryKind.TRIP, "11 – 14 October 2025", "4 days, 3 stops, 96 photos", 2025),
            card(StoryKind.BIG_DAY, "Saturday 14 June", "2025, 61 photos", 2025),
            card(StoryKind.MANUAL, "Our garden", "24 photos", 2023),
            card(StoryKind.MANUAL, "Coffee places", "31 photos", 2022))
    }
}
