package nl.atlas.gallery

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import java.time.ZoneId
import nl.atlas.gallery.featurestories.AtlasStoriesScreen
import nl.atlas.gallery.featurestories.GroupStories
import nl.atlas.gallery.featurestories.PeopleStories
import nl.atlas.gallery.featurestories.StoryDeck
import nl.atlas.gallery.featurestories.StoryGroup
import nl.atlas.gallery.featurestories.StoryMedia
import nl.atlas.gallery.featurestories.StoryPerson
import nl.atlas.gallery.featurestories.arrangeStories
import nl.atlas.gallery.testkit.StockPhotosRule
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** STORY-5 (#2556): the family and groups of friends on the Stories page. Invented people and groups; the pictures are stock photos. */
@RunWith(AndroidJUnit4::class)
class GroupStoriesEvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(StockPhotosRule()).around(compose)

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
            compose.onAllNodes(hasTestTag("atlas-story-group"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        evidence("page", mode)
        fontScale = 2f
        evidence("page-200", mode)
    }

    private fun evidence(state: String, mode: String) {
        compose.waitForIdle()
        compose.awaitScreenStill("group stories $state")
        saveUiEvidence("group-stories-2556-$state-$mode.png")
    }

    /** A family on two days a year, two groups of friends on one, and one of them on their own. */
    private fun stories() = run {
        var next = 0
        fun day(date: LocalDate, count: Int) = List(count) { n ->
            StoryMedia("content://media/external_primary/images/media/${next++}",
                date.atTime(11, 0).plusMinutes(n * 20L).atZone(zone).toInstant().toEpochMilli())
        }
        val family = (2019..2025).flatMap { day(LocalDate.of(it, 12, 25), 3) + day(LocalDate.of(it, 7, 9), 2) }
        val rowing = (2020..2025).flatMap { day(LocalDate.of(it, 6, 12), 4) }
        val chess = (2021..2025).flatMap { day(LocalDate.of(it, 10, 3), 4) }
        val people = listOf("Mila", "Daan", "Lotte").map { StoryPerson(it, it, null, family) } +
            listOf("Sam", "Noor", "Alexandra-Louise").map { StoryPerson(it, it, null, rowing) } +
            listOf("Ada", "Ben", "Cleo").map { StoryPerson(it, it, null, chess) }
        fun group(word: String, vararg who: String) = StoryGroup(word, word, who.toSet())
        val groups = listOf(group("Family", "Mila", "Daan", "Lotte"), group("Rowing club", "Sam", "Noor", "Alexandra-Louise"),
            group("Friends from the Thursday evening chess club", "Ada", "Ben", "Cleo"))
        arrangeStories((GroupStories.find(groups, people, today, zone) +
            PeopleStories.find(people, today, zone, LocalDate.of(2015, 1, 1))).map { it.card }, today, zone)
    }
}
