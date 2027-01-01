package nl.atlas.gallery

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import java.time.ZoneId
import nl.atlas.gallery.featurestories.AtlasStoriesScreen
import nl.atlas.gallery.featurestories.StoryDeck
import nl.atlas.gallery.featurestories.StoryMedia
import nl.atlas.gallery.featurestories.ThemeStories
import nl.atlas.gallery.featurestories.arrangeStories
import nl.atlas.gallery.testkit.StockPhotosRule
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** STORY-3 (#2533): theme stories on the Stories page, on 31 December and in May. Invented photos; the pictures are stock photos. */
@RunWith(AndroidJUnit4::class)
class ThemeStoriesEvidenceTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(S24DisplayRule()).around(StockPhotosRule()).around(compose)

    private val zone = ZoneId.of("Europe/Amsterdam")
    private var fontScale by mutableStateOf(1f)
    private var deck by mutableStateOf<StoryDeck?>(null)

    @Test fun light() = page("light", dark = false)
    @Test fun dark() = page("dark", dark = true)

    private fun page(mode: String, dark: Boolean) {
        deck = StoryDeck("grant", "winter", stories(LocalDate.of(2026, 12, 31)))
        compose.setContent {
            AtlasEvidenceHarness(dark = dark) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    AtlasStoriesScreen(deck, "grant", deck?.catalogRevision, onBack = {}, onOpenMedia = {})
                }
            }
        }
        await("Fireworks")
        evidence("winter", mode)
        fontScale = 2f
        evidence("winter-200", mode)
        fontScale = 1f
        deck = StoryDeck("grant", "may", stories(LocalDate.of(2026, 5, 14)))
        await("Dogs")
        evidence("may", mode)
    }

    private fun await(title: String) = compose.awaitThat(title, 15_000L) {
        compose.onAllNodes(hasText(title), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun evidence(state: String, mode: String) {
        compose.waitForIdle()
        compose.awaitScreenStill("theme stories $state")
        saveUiEvidence("theme-stories-2533-$state-$mode.png")
    }

    /** Fireworks, snow and a decorated tree every winter, a dog in every month, and two years of sunsets. */
    private fun stories(today: LocalDate) = run {
        var next = 0
        fun day(date: LocalDate) = List(3) { n ->
            StoryMedia("content://media/external_primary/images/media/${next++}",
                date.atTime(11, 0).plusMinutes(n * 20L).atZone(zone).toInstant().toEpochMilli())
        }
        fun each(month: Int, day: Int) = (2020..2025).flatMap { day(LocalDate.of(it, month, day)) }
        arrangeStories(ThemeStories.find(mapOf("fireworks" to each(12, 31), "snow" to each(1, 18), "christmas" to each(12, 24),
            "dog" to (1..12).flatMap { each(it, 9) }, "sunset" to each(5, 20)), { 3 }, today, zone), today, zone)
    }
}
