package nl.atlas.gallery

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
import java.time.LocalDate
import java.time.ZoneId
import nl.atlas.gallery.featurestories.AtlasStoriesScreen
import nl.atlas.gallery.featurestories.PeopleStories
import nl.atlas.gallery.featurestories.StoryDeck
import nl.atlas.gallery.featurestories.StoryMedia
import nl.atlas.gallery.featurestories.StoryPerson
import nl.atlas.gallery.featurestories.arrangeStories
import nl.atlas.gallery.testkit.OwnImageLoaderRule
import nl.atlas.gallery.testkit.StockPhotosRule
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** STORY-2 (#2532): the stories about people on the Stories page. Invented people; the pictures are stock photos. */
@RunWith(AndroidJUnit4::class)
class PeopleStoriesEvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule())
        .around(OwnImageLoaderRule()).around(StockPhotosRule()).around(compose)

    private val zone = ZoneId.of("Europe/Amsterdam")
    private val today = LocalDate.of(2026, 5, 14)
    private var fontScale by mutableStateOf(1f)

    @Test fun light() = page("light", dark = false)
    @Test fun dark() = page("dark", dark = true)

    private fun page(mode: String, dark: Boolean) {
        val deck = StoryDeck("grant", "revision", stories())
        compose.setContent {
            AtlasEvidenceHarness(dark = dark) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    AtlasStoriesScreen(deck, "grant", "revision", onBack = {}, onOpenMedia = {})
                }
            }
        }
        compose.awaitThat("the stories", 15_000L) {
            compose.onAllNodes(hasTestTag("atlas-story-birthday"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        evidence("page", mode)
        fontScale = 2f
        evidence("page-200", mode)
        compose.onNodeWithTag("atlas-stories-grid").performScrollToIndex(2)
        evidence("more-200", mode)
    }

    private fun evidence(state: String, mode: String) {
        compose.waitForIdle()
        compose.awaitScreenStill("people stories $state")
        saveUiEvidence("people-stories-2532-$state-$mode.png")
    }

    /** Mila and Daan over seven years, five people at the end of each, somebody new since February, and a birthday today. */
    private fun stories() = run {
        var next = 0
        fun day(date: LocalDate, count: Int) = List(count) { n ->
            StoryMedia("content://media/external_primary/images/media/${next++}",
                date.atTime(11, 0).plusMinutes(n * 20L).atZone(zone).toInstant().toEpochMilli())
        }
        val two = (2019..2025).flatMap { year -> listOf(3, 7, 9).flatMap { day(LocalDate.of(year, it, 5), 2) } }
        val five = (2019..2025).flatMap { day(LocalDate.of(it, 12, 25), 3) }
        val birthdays = (2020..2025).flatMap { day(LocalDate.of(it, 5, 14), 4) }
        val recent = (0..5L).flatMap { day(LocalDate.of(2026, 2, 20).plusDays(it * 12), 2) }
        val people = listOf(
            StoryPerson("mila", "Mila", LocalDate.of(1990, 5, 14), two + five + birthdays),
            StoryPerson("daan", "Daan", null, two + five),
            StoryPerson("noor", "Noor", null, recent)
        ) + listOf("Sam", "Lotte", "Alexandra-Louise").map { StoryPerson(it, it, null, five) }
        arrangeStories(PeopleStories.find(people, today, zone, LocalDate.of(2015, 1, 1)).map { it.card }, today, zone)
    }
}
