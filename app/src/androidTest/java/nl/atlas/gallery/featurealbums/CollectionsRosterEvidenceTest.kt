package nl.atlas.gallery.featurealbums

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import nl.atlas.gallery.MediaRecord
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.AtlasEvidenceHarness
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.awaitStatusBarIconInk
import nl.atlas.gallery.featurepeopleui.PeopleHomeScreen
import nl.atlas.gallery.featurepeopleui.PeopleHomeUiState
import nl.atlas.gallery.featurepeopleui.PeopleProfileUi
import nl.atlas.gallery.featurepeopleui.PeopleSortChoice
import nl.atlas.gallery.featurepeopleui.PeopleSortKey
import nl.atlas.gallery.saveUiEvidence
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.typeText
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.DisplayPrefsRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** Existing People category screen, with a 500-member synthetic metadata roster. */
@RunWith(AndroidJUnit4::class)
class CollectionsRosterEvidenceTest : CollectionsRosterEvidenceJourney(false, 1f, "light")

@RunWith(AndroidJUnit4::class)
class CollectionsRosterDarkEvidenceTest : CollectionsRosterEvidenceJourney(true, 1f, "dark")

@RunWith(AndroidJUnit4::class)
class CollectionsRosterLargeFontEvidenceTest : CollectionsRosterEvidenceJourney(false, 2f, "large-font")

abstract class CollectionsRosterEvidenceJourney(
    private val dark: Boolean, private val fontScale: Float, private val mode: String
) {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule())
        .around(S24DisplayRule()).around(DisplayPrefsRule(dark, fontScale)).around(compose)

    @Test fun countRecentAndScopedSearchKeepPhotoFirstRowsLazy() {
        // Real-shaped dates (2025, one day apart) so rows show a plausible date, not 1970.
        val day = 86_400_000L
        val base = 1_748_779_200_000L // 2025-06-01 12:00 UTC
        val profiles = (1L..500L).map { id ->
            PeopleProfileUi(id, "Synthetic member $id", id.toInt(), id.toInt(),
                firstAppearanceMs = base - 500L * day,
                mostRecentAppearanceMs = base - id * day)
        }
        // Up to four synthetic photos per person, mixed portrait/landscape, so the
        // evidence shows the photo strip instead of "No photo previews".
        val shapes = listOf(3000 to 4000, 4000 to 3000, 3000 to 3000, 4000 to 3000)
        val photoRows = profiles.associate { profile ->
            profile.personId to (0 until 4).map { n ->
                val (w, h) = shapes[n]
                MediaRecord(id = profile.personId * 10 + n,
                    uri = "content://synthetic/roster/${profile.personId}/$n",
                    name = "IMG_SYNTH_${profile.personId}_$n.jpg", relativePath = "DCIM/Camera/",
                    sizeBytes = 1_000_000L, takenAtMillis = base - profile.personId * day - n * 3_600_000L,
                    isVideo = false, widthPixels = w, heightPixels = h)
            }
        }
        val swatches = listOf(Color(0xFF5B7DB1), Color(0xFFB98A5E), Color(0xFF6E9C76), Color(0xFF9A6FA8))
        val sort = mutableStateOf(PeopleSortChoice(PeopleSortKey.MEDIA_COUNT, true))
        val opened = mutableListOf<Long>()
        compose.setContent {
            AtlasEvidenceHarness(dark = dark) {
                PeopleHomeScreen(
                    state = PeopleHomeUiState(profiles = profiles),
                    onOpenProfile = { opened += it },
                    sortChoice = sort.value, onSortChoice = { sort.value = it },
                    importedPhotoRows = photoRows,
                    photoPreview = { photo, modifier ->
                        Box(modifier.background(swatches[(photo.id % 10).toInt() % swatches.size]))
                    }
                )
            }
        }
        compose.onNodeWithTag("atlas-people-profile-500").assertExists()
        assertLazyPeopleRows()
        capture("l5f-roster-count-$mode.png")

        compose.tap(hasTestTag("atlas-people-sort-open"))
        compose.tap(hasTestTag("atlas-people-sort-MOST_RECENT-desc"))
        compose.runOnIdle {
            assertEquals(PeopleSortChoice(PeopleSortKey.MOST_RECENT, true), sort.value)
        }
        // The lazy list may keep its old keyed first row across a sort.
        // Return to index zero to assert the first result of the new order.
        compose.onNodeWithTag("atlas-people-home")
            .performScrollToIndex(0)
        compose.onNodeWithTag("atlas-people-profile-1").assertExists()
        capture("l5f-roster-recent-$mode.png")

        compose.tap(hasTestTag("atlas-search-expand"))
        compose.typeText(hasTestTag("atlas-scoped-search-field"),
            "Synthetic member 487", KeyboardAfter.Hidden)
        compose.onNodeWithTag("atlas-people-profile-487").assertExists()
        compose.onNodeWithTag("atlas-people-profile-1").assertDoesNotExist()
        capture("l5f-roster-search-$mode.png")
        compose.tap(hasTestTag("atlas-people-profile-487"))
        compose.runOnIdle {
            assertEquals(listOf(487L), opened)
        }
        assertLazyPeopleRows()
        compose.tap(hasTestTag("atlas-search-close"))
        compose.tap(hasTestTag("atlas-search-expand"))
        compose.typeText(hasTestTag("atlas-scoped-search-field"),
            "nonexistent synthetic member", KeyboardAfter.Hidden)
        compose.onNodeWithTag("atlas-people-no-match").assertExists()
        capture("l5f-roster-empty-$mode.png")
    }

    // The host no longer invokes a round-portrait painter for named People;
    // assert that the actual lazy photo-first row semantics never compose all
    // 500 profile entries at once, even during scoped search.
    private fun assertLazyPeopleRows() {
        val visible = compose.onAllNodes(SemanticsMatcher("visible People rows") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag)
                ?.startsWith("atlas-people-profile-") == true
        }).fetchSemanticsNodes().size
        assertTrue("All 500 People rows were composed", visible in 1 until 500)
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        compose.awaitStatusBarIconInk(dark = dark)
        compose.awaitScreenStill(name)
        saveUiEvidence(name)
    }
}
