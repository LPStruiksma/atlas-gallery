package nl.atlas.gallery

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.featurepeople.groups.PersonGroups
import nl.atlas.gallery.featureplaces.PhotoLocationIndex
import nl.atlas.gallery.featureplaces.PhotoLocationRead
import nl.atlas.gallery.featureplaces.PlaceAtlas
import nl.atlas.gallery.featureplaces.SameSpotCoordinate
import nl.atlas.gallery.featureplaces.SameSpotService
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.awaitKeyboardShown
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.keyboardInsetPx
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

/**
 * PLACE-SEARCH (#2553), end to end in the real MainActivity on the S24+ display: "my family in Paris" on
 * the real keyboard, a place while it is typed, and the same in the bar of Pictures. The people and photos
 * are those of [PersonYearsSetup]: drawn heads, invented names. Where each was "taken" is given here, not
 * read from its file: the permission for that would stay with every test after this one
 * (PlaceSearchInTheAppJvmTest reads it from files).
 */
@RunWith(AndroidJUnit4::class)
class PlaceSearchLightEvidenceTest : PlaceSearchEvidence(dark = false)

@RunWith(AndroidJUnit4::class)
class PlaceSearchDarkEvidenceTest : PlaceSearchEvidence(dark = true)

abstract class PlaceSearchEvidence(dark: Boolean) : PersonYearsSetup(dark, "2553-place-search") {
    @After fun forgetPlaces() = LibraryPlaces.replaceForTest(null)

    private fun trips() {
        val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets
        val spots = SameSpotService({ record ->
            val at = Regex("ATLAS_YEARS586_(\\d+)").find(record.name)?.groupValues?.get(1)?.toInt()
            val (lat, lon) = when (at) {
                in 12..15 -> 53.0550 to 4.7970
                in 16..19, 21, 22 -> 48.8584 to 2.2945
                null -> return@SameSpotService PhotoLocationRead.NoLocation
                else -> 52.0907 to 5.1214
            }
            PhotoLocationRead.Located(SameSpotCoordinate.of(lat, lon)!!)
        }, PhotoLocationIndex(null), hasAccess = { true })
        LibraryPlaces.replaceForTest(LibraryPlaces(spots, { true }) { assets.open(PlaceAtlas.ASSET) })
    }

    @Test fun theFamilyInParis() {
        trips()
        // The screen was drawn before the test began: it takes the invented trips as it is built again.
        compose.activityRule.scenario.recreate()
        seedPeople()
        give("Mila", PersonGroups("Daughter", setOf("Family")))
        give("Daan", PersonGroups("Son", setOf("Family", "Rowing club")))
        compose.tap(hasTestTag("atlas-nav-search"))
        // The bar opens with the keyboard, which lifts it: only then does it stand still.
        compose.awaitKeyboardShown()
        compose.tap(hasTestTag("atlas-search-scope-library"))
        shows("atlas-search-start-place")
        evidence("start")

        compose.typeText(hasTestTag(FIELD), "my family in par", KeyboardAfter.Shown)
        shows("atlas-search-place-suggestion")
        shows("atlas-search-group-suggestion")
        evidence("typing")

        compose.onNodeWithTag(FIELD).performTextClearance()
        compose.typeText(hasTestTag(FIELD), "my family in Paris", KeyboardAfter.Shown)
        compose.onNodeWithTag(FIELD).performImeAction()
        shows("atlas-search-group-chip")
        shows(hasTestTag(CHIP) and hasAnyDescendant(hasText("Paris")))
        // Search puts the keyboard away: the answer and the bar at the bottom are free.
        compose.awaitThat("the keyboard is away", WAIT_MS) { compose.keyboardInsetPx() == 0 }
        evidence("chips")

        // The same place in the bar of Pictures.
        compose.tap(hasTestTag("atlas-nav-photos"))
        compose.tap(hasTestTag("atlas-nav-search"))
        compose.typeText(hasTestTag("atlas-scoped-search-field"), "tex", KeyboardAfter.Shown)
        shows("atlas-scoped-place-suggestion")
        evidence("in-pictures")
    }

    private fun shows(tag: String) = shows(hasTestTag(tag))
    private fun shows(what: SemanticsMatcher) = compose.awaitThat("${what.description} is there", WAIT_MS) {
        compose.exists(what, useUnmergedTree = true)
    }

    private companion object {
        const val FIELD = "atlas-search-field"
        const val CHIP = "atlas-search-place-chip"
    }
}
