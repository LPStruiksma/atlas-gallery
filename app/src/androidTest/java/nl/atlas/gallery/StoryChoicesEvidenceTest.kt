package nl.atlas.gallery

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import nl.atlas.gallery.featurestories.AtlasStoriesScreen
import nl.atlas.gallery.featurestories.StoryCard
import nl.atlas.gallery.featurestories.StoryChoice
import nl.atlas.gallery.featurestories.StoryChoiceRow
import nl.atlas.gallery.featurestories.StoryChoices
import nl.atlas.gallery.featurestories.StoryChoicesOnPage
import nl.atlas.gallery.featurestories.StoryDeck
import nl.atlas.gallery.featurestories.StoryKind
import nl.atlas.gallery.featurestories.StoryMedia
import nl.atlas.gallery.featurestories.label
import nl.atlas.gallery.featurestories.storyChoicesFor
import nl.atlas.gallery.testkit.StockPhotosRule
import nl.atlas.gallery.testkit.advanceVirtualTime
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** STORY-4 (#2555): what can be left out of Stories, the message and the list. Invented people; the pictures are stock photos. */
@RunWith(AndroidJUnit4::class)
class StoryChoicesEvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(StockPhotosRule()).around(compose)

    private val names = mapOf("ada" to "Ada", "ben" to "Ben")
    private var left by mutableStateOf(StoryChoices())
    private var fontScale by mutableStateOf(1f)

    @Test fun light() = leavesOut("light", dark = false)
    @Test fun dark() = leavesOut("dark", dark = true)

    private fun leavesOut(mode: String, dark: Boolean) {
        compose.setContent {
            AtlasEvidenceHarness(dark = dark) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    AtlasStoriesScreen(deck(left), "grant", "revision", onBack = {}, onOpenMedia = {})
                }
            }
        }
        compose.awaitThat("the stories", 15_000L) { compose.exists(hasTestTag("atlas-story-pair")) }
        menu()
        evidence("menu", mode)
        compose.tap(hasTestTag("atlas-story-choice-row") and hasText("Ben"))
        compose.awaitThat("the message") { compose.exists(hasTestTag("atlas-story-choice-undo")) }
        evidence("undo", mode)
        compose.advanceVirtualTime(12_000L)
        compose.awaitThat("the message has gone") { !compose.exists(hasTestTag("atlas-story-choice-undo")) }
        compose.runOnIdle {
            left = left + StoryChoice.Day(LocalDate.of(2024, 5, 4)) + StoryChoice.Kind(StoryKind.TIME_OF_DAY) +
                StoryChoice.Story("theme:dogs", "Dogs")
        }
        compose.onNodeWithTag("atlas-stories-grid").performScrollToNode(hasTestTag("atlas-stories-left-out"))
        evidence("line", mode)
        compose.tap(hasTestTag("atlas-stories-left-out"))
        compose.awaitThat("the list") { compose.exists(hasTestTag("atlas-story-left-out-sheet")) }
        evidence("list", mode)
        fontScale = 2f
        evidence("list-200", mode)
        compose.tap(hasTestTag("atlas-story-left-out-close"))
        compose.awaitThat("the page") { !compose.exists(hasTestTag("atlas-story-left-out-sheet")) }
        compose.runOnIdle { left = StoryChoices() }
        compose.onNodeWithTag("atlas-stories-grid").performScrollToNode(hasTestTag("atlas-story-pair"))
        menu()
        evidence("menu-200", mode)
    }

    private fun menu() {
        compose.onAllNodes(hasTestTag("atlas-story-pair")).onFirst().performTouchInput { longClick() }
        compose.awaitThat("what can be left out") { compose.exists(hasTestTag("atlas-story-choice-sheet")) }
    }

    private fun evidence(state: String, mode: String) {
        compose.waitForIdle()
        compose.awaitScreenStill("story choices $state")
        saveUiEvidence("story-choices-2555-$state-$mode.png")
    }

    private fun deck(now: StoryChoices) =
        StoryDeck("grant", "revision", stories.filter { now.allows(it, about(it)) }, choices = object : StoryChoicesOnPage {
            override val leftOut = now.all.asReversed().map(::row)
            override fun offered(card: StoryCard, shown: StoryMedia?) = storyChoicesFor(card, about(card), null).map(::row)
            override suspend fun leaveOut(choice: StoryChoice): Boolean { left = left + choice; return true }
            override suspend fun bringBack(choice: StoryChoice): Boolean { left = left - choice; return true }
        })

    private fun row(choice: StoryChoice) = StoryChoiceRow(choice, choice.label(names::get)!!)
    private fun about(card: StoryCard) = names.filterValues { it in card.title.split(' ') }.keys

    private val stories = run {
        var next = 0
        fun card(kind: StoryKind, title: String, line: String, year: Int) = StoryCard("$kind:$title", title, line, kind,
            List(5) { StoryMedia("content://media/external_primary/images/media/${++next}", (year - 1970) * 31_556_952_000L + next * 1_000L) })
        listOf(
            card(StoryKind.PAIR, "Ada and Ben", "2020 to 2026", 2022),
            card(StoryKind.PERSON_YEARS, "Ada", "2018 to 2026", 2026),
            card(StoryKind.TRIP, "2 – 9 May 2024", "8 days, 5 stops, 212 photos", 2024),
            card(StoryKind.YEAR, "2026", "January to December", 2026),
            card(StoryKind.PERSON_YEARS, "Ben", "2019 to 2026", 2025),
            card(StoryKind.PLACE, "The same place again", "5 visits, 2019 to 2025", 2021),
            card(StoryKind.VIDEOS, "Videos from 2024", "18 videos", 2024),
            card(StoryKind.BIG_DAY, "Saturday 14 June", "2025, 61 photos", 2025))
    }
}
