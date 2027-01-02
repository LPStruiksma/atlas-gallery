package nl.atlas.gallery.featurestories

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import nl.atlas.gallery.JVM_SCREENSHOT_QUALIFIERS
import nl.atlas.gallery.SortScreensRule
import nl.atlas.gallery.featuresearch.ScopedSearchState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private var next = 0
private fun card(kind: StoryKind, title: String = "$kind ${next + 1}", photos: Int = 3) = StoryCard(title, title, "2019 to 2025", kind,
    List(photos) { StoryMedia("content://media/external_primary/images/media/${++next}", 1_700_000_000_000L + next * 86_400_000L) })

/** BRAND-V08 (#792): which story stands where. */
class StoriesPageLayoutTest {
    @Test fun theFirstStoryIsLargeAndARowStandsWhereItsBestStoryStands() {
        val cards = listOf(card(StoryKind.THIS_WEEK, "week"), card(StoryKind.TRIP, "trip"), card(StoryKind.PAIR, "pair"),
            card(StoryKind.YEAR, "year"), card(StoryKind.PLACE, "place"), card(StoryKind.PERSON_YEARS, "years"),
            card(StoryKind.THEME, "dogs"), card(StoryKind.MANUAL, "own 1"), card(StoryKind.MANUAL, "own 2"))
        val page = storiesPageLayout(cards)
        assertEquals("week", page.first.title)
        assertEquals(listOf("Trips and places: trip, place", "People: pair, years", "Days and years: year", "Themes: dogs",
            "Your stories: own 1, own 2"), page.rows.map { row -> row.kind.heading + ": " + row.stories.joinToString { it.title } })
    }

    @Test fun ownStoriesAreTheLastRowAlsoWhenOneOfThemIsKeptHigh() {
        val page = storiesPageLayout(listOf(card(StoryKind.YEAR), card(StoryKind.MANUAL)) + List(5) { card(StoryKind.TRIP) })
        assertEquals(listOf(StoriesRowKind.PLACES, StoriesRowKind.OWN), page.rows.map { it.kind })
    }

    @Test fun fewerThanSixStoriesHaveNoHeadings() {
        val five = List(5) { card(StoryKind.TRIP) }
        assertTrue(storiesPageLayout(five).rows.isEmpty())
        assertEquals(five.drop(1), storiesPageLayout(five).others)
        assertEquals(1, storiesPageLayout(five + card(StoryKind.TRIP)).rows.size)
        assertTrue(storiesPageLayout(five.take(1)).others.isEmpty())
    }

    @Test fun everyKindOfStoryHasOneRow() {
        for (kind in StoryKind.entries) assertEquals("$kind", 1, StoriesRowKind.entries.count { kind in it.kinds })
    }

    @Test fun whatIsNewComesAfterTheStoriesThatWereThere() {
        val (a, b, c, d) = List(4) { card(StoryKind.TRIP) }
        assertEquals(listOf(b, a, d, c), inKeptOrder(listOf(d, a, c, b), listOf(b.key, "gone", a.key)))
        assertEquals(listOf(d, a), inKeptOrder(listOf(d, a), emptyList()))
    }
}

/** BRAND-V08 (#792): the page under a finger, behind a story, after a turn, and to a voice. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class StoriesPageTest {
    private val compose = createComposeRule()
    private val screen = SortScreensRule(compose)
    @get:Rule val chain: RuleChain = RuleChain.outerRule(screen).around(compose)

    private val days = listOf("week", "june", "winter", "month", "year").map { card(StoryKind.THIS_WEEK, it) }
    private val trips = (1..12).map { card(StoryKind.TRIP, "trip $it") }
    private val people = (1..9).map { card(StoryKind.PAIR, "pair $it") }
    private val themes = (1..4).map { card(StoryKind.THEME, "theme $it") }
    private val all = days + trips + people + themes
    private var deck by mutableStateOf<StoryDeck?>(null)
    private val search = ScopedSearchState()

    private fun show(cards: List<StoryCard> = all) {
        stories(cards)
        screen.show {
            Box(Modifier.fillMaxSize()) {
                AtlasStoriesScreen(deck, "grant", "revision", onBack = {}, onOpenMedia = {}, search = search)
            }
        }
        compose.waitUntil(10_000L) { screen.has("atlas-stories-grid") }
    }

    private fun stories(cards: List<StoryCard>?) { deck = cards?.let { StoryDeck("grant", "revision", it) } }

    @Test fun onlyAPlanWithoutStoriesSaysThatThereAreNone() {
        screen.show { AtlasStoriesScreen(deck, "grant", "revision", onBack = {}, onOpenMedia = {}) }
        compose.waitUntil(10_000L) { screen.has("atlas-stories-planning") }
        assertFalse(screen.has("atlas-stories-empty"))
        stories(emptyList())
        compose.waitUntil(10_000L) { screen.has("atlas-stories-empty") }
        assertFalse(screen.has("atlas-stories-planning"))
    }

    /** The titles of the stories on screen, by row: what is large, then each row from the left. */
    private fun seen(): List<String> = compose.onAllNodes(isStory).fetchSemanticsNodes(false)
        .sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x })).map { words(it).first() }

    private val isStory = androidx.compose.ui.test.SemanticsMatcher("a story") {
        it.config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith("atlas-story-")
    }
    private fun words(node: SemanticsNode) = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    private fun moveRow(name: String, tiles: Int) {
        val row = compose.onNodeWithTag("atlas-stories-row-$name").fetchSemanticsNode()
        val list = checkNotNull(row.children.firstOrNull { it.config.getOrNull(SemanticsActions.ScrollToIndex) != null })
        compose.runOnUiThread { list.config[SemanticsActions.ScrollToIndex].action!!(tiles) }
        compose.waitForIdle()
    }

    /** Down to the trips, and in them to the fifth. */
    private fun moved(): List<String> {
        compose.onNodeWithTag("atlas-stories-grid").performScrollToIndex(2)
        moveRow("places", 4)
        return seen().also { assertTrue("$it", "trip 5" in it && "trip 1" !in it) }
    }

    @Test fun onlyTheTilesNearTheScreenAreBuilt() {
        show()
        val there = seen()
        assertEquals("week", there.first())
        assertTrue("$there", there.size in 3..12)
        assertEquals("the row is cut by the edge", listOf("june", "winter", "month"), there.drop(1).take(3))
    }

    @Test fun backFromAStoryFindsThePageAndTheRowWhereTheyWere() {
        show()
        val before = moved()
        compose.onNode(hasText("trip 5")).performClick()
        compose.waitUntil(10_000L) { screen.has("atlas-story-pause") }
        assertFalse(screen.has("atlas-stories-grid"))
        compose.onNodeWithTag("atlas-story-close").performClick()
        compose.waitUntil(10_000L) { screen.has("atlas-stories-grid") }
        assertEquals(before, seen())
    }

    @Test fun aTurnKeepsThePlaceAlsoWhenTheStoriesAboutPeopleComeLater() {
        val mixed = days.take(1) + people + trips + days.drop(1) + themes
        show(mixed)
        val before = moved()
        val found = deck
        compose.runOnIdle { deck = null }
        screen.rotate()
        compose.waitForIdle()
        compose.runOnIdle { stories(mixed - people.toSet()) } // the library's own stories are there first
        compose.waitForIdle()
        assertFalse("not in parts", screen.has("atlas-stories-grid"))
        compose.runOnIdle { deck = found }
        compose.waitUntil(10_000L) { screen.has("atlas-stories-grid") }
        assertEquals(before, seen())
    }

    @Test fun storiesThatDoNotComeBackAreNotWaitedForForever() {
        show()
        moved()
        compose.runOnIdle { deck = null }
        compose.waitForIdle()
        compose.runOnIdle { stories(all - people.toSet()) }
        compose.waitUntil(10_000L) { screen.has("atlas-stories-grid") }
        assertTrue("${seen()}", "trip 5" in seen())
    }

    @Test fun theOrderNeverChangesUnderAFingerAndIsNewWhenNothingWasTouched() {
        show()
        val sorted = listOf(themes.last()) + all.dropLast(1)
        compose.runOnIdle { stories(sorted) }
        compose.waitForIdle()
        assertEquals("nobody touched it yet", "theme 4", seen().first())
        val before = moved()
        compose.runOnIdle { stories(listOf(card(StoryKind.BIRTHDAY, "today")) + all) }
        compose.waitForIdle()
        assertEquals(before, seen())
        compose.onNodeWithTag("atlas-stories-grid").performScrollToIndex(0)
        assertEquals("theme 4", seen().first())
        compose.onNodeWithTag("atlas-stories-grid").performScrollToIndex(3)
        moveRow("people", 9)
        assertTrue("the new one closes its row: ${seen()}", "today" in seen())
        // One story that goes does not take the page with it.
        compose.runOnIdle { stories(all - people.last()) }
        compose.waitForIdle()
        assertTrue(screen.has("atlas-stories-grid"))
    }

    @Test fun aSearchHasAListOfItsOwnAndClosingItBringsThePageBack() {
        show()
        val before = moved()
        compose.runOnIdle { search.query = "pair" }
        compose.waitUntil(10_000L) { seen().firstOrNull() == "pair 1" }
        val (first, second) = compose.onAllNodes(isStory).fetchSemanticsNodes().take(2)
        assertEquals("two columns", first.positionInRoot.y, second.positionInRoot.y)
        assertFalse(screen.has("atlas-stories-row-people"))
        compose.runOnIdle { search.query = "" }
        compose.waitUntil(10_000L) { screen.has("atlas-stories-row-places") }
        assertEquals(before, seen())
    }

    @Test fun anotherOrderIsOneListAndSuggestedStartsOverAtTheTop() {
        show()
        moved()
        screen.pick("file_name")
        compose.waitUntil(10_000L) { !screen.has("atlas-stories-row-places") }
        screen.pick("suggested")
        compose.waitUntil(10_000L) { screen.has("atlas-stories-row-days") }
        assertEquals(listOf("week", "june"), seen().take(2))
    }

    @Test fun aVoiceHearsOneStopForAStoryAndTheHeadings() {
        show(listOf(card(StoryKind.PERSON_YEARS, "Ada", photos = 42), card(StoryKind.TRIP, "one", photos = 1).copy(missingCount = 3)) + trips)
        val stop = compose.onAllNodes(isStory).fetchSemanticsNodes().associate { words(it).first() to words(it) }
        assertEquals(listOf("Ada", "2019 to 2025", "42 moments"), stop["Ada"])
        assertEquals(listOf("one", "2019 to 2025", "1 moment", "3 items unavailable"), stop["one"])
        assertEquals(listOf("Trips and places"), compose.onAllNodes(isHeading()).fetchSemanticsNodes().flatMap(::words)
            .filter { it != "Stories" })
        val dp = compose.density.density
        compose.onAllNodes(isStory).fetchSemanticsNodes().forEach {
            assertTrue("${words(it)} ${it.size}", it.size.width >= 48 * dp && it.size.height >= 48 * dp)
        }
    }
}
