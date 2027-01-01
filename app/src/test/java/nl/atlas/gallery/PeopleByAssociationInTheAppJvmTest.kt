package nl.atlas.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.unit.Density
import nl.atlas.gallery.featuredesign.AtlasViewSheetContent
import nl.atlas.gallery.featuredesign.TileDensityControl
import nl.atlas.gallery.featuredesign.tileDensitySection
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeople.groups.PersonGroupState
import nl.atlas.gallery.featurepeople.groups.PersonGroups
import nl.atlas.gallery.featurepeopleui.PEOPLE_TILE_HINTS
import nl.atlas.gallery.featurepeopleui.PEOPLE_TILE_LABELS
import nl.atlas.gallery.featurepeopleui.PeopleGroupChoice
import nl.atlas.gallery.featurepeopleui.PeopleHomePerson
import nl.atlas.gallery.featurepeopleui.PeopleHomeScreen
import nl.atlas.gallery.featurepeopleui.PeopleHomeSummary
import nl.atlas.gallery.featurepeopleui.PeopleHomeUiState
import nl.atlas.gallery.featurepeopleui.peopleShownSection
import nl.atlas.gallery.featuresearch.SearchPeople
import nl.atlas.gallery.featuresearch.SearchPerson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** GROUPS-1C (#2519) in the real MainActivity: People narrowed to one association, and what stays of that. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
internal class PeopleByAssociationInTheAppJvmTest : PersonYearsDriver() {
    private fun give(name: String, groups: PersonGroups) {
        val person = people.review().names.entries.single { it.value == name }.key
        people.host.setPersonGroups(person, people.groupsFile().read().members[person.value] ?: PersonGroups(), groups)
    }

    @Test fun thePeopleOfOneAssociationThroughAPageAndATurn() {
        openPeople()
        click("atlas-people-view")
        waitFor("the sheet") { exists("atlas-view-people-0") }
        assertFalse("nothing to choose from yet", exists("atlas-people-show-everyone"))
        click("one2-view-close")
        give("Mila", PersonGroups("Daughter", setOf("Family")))
        settle()
        click("atlas-people-view")
        waitFor("the association") { exists("atlas-people-show-group:label:family") }
        click("atlas-people-show-group:label:family")
        waitFor("only her") { exists(person("Mila")) && !exists(person("Daan")) }
        assertTrue(exists(hasText("Family")))
        openPerson("Mila")
        systemBack()
        waitFor("the same list") { exists(person("Mila")) }
        assertFalse(exists(person("Daan")))
        turnThePhone()
        waitFor("still only her") { exists(person("Mila")) && exists("atlas-search-group-chip") }
        assertFalse(exists(person("Daan")))
        // He joins while the list stands there.
        give("Daan", PersonGroups(null, setOf("family")))
        waitFor("both") { exists(person("Daan")) }
        click("atlas-search-group-remove")
        waitFor("no chip") { !exists("atlas-search-group-chip") }
        assertEquals(true, exists(person("Mila")) && exists(person("Daan")))
    }
}

/** What it looks like, in light and dark and at twice the letter size. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class PeopleByAssociationScreenshotTest {
    private val names = listOf("Mila Jansen", "Daan de Vries", "Sanne", "Joris Bakker", "Noor", "Ravi", "Eva")
    private val roster = PeopleHomeSummary("synthetic", "1", names.mapIndexed { i, name ->
        PersonKey("p$i") to PeopleHomePerson(name, 5, "%064x".format(i + 1), mediaCount = 1240 - i * 97)
    }.toMap())
    private val words = SearchPeople(names.mapIndexed { i, name -> SearchPerson("p$i", name) }, PersonGroupState(mapOf(
        "p0" to PersonGroups("Daughter", setOf("Family")), "p1" to PersonGroups("Son", setOf("Family", "Rowing Club")),
        "p2" to PersonGroups("Sister", setOf("Family")), "p3" to PersonGroups(null, setOf("University")),
        "p5" to PersonGroups("Friend", setOf("University", "Rowing Club")))))

    @Test fun records() {
        val shots = listOf(1f, 2f).flatMap { scale ->
            val pct = (scale * 100).toInt()
            val control = TileDensityControl("people", PEOPLE_TILE_LABELS, 1)
            listOf(jvmScreenshot("people-2519-family-$pct") { Letters(scale) {
                PeopleHomeScreen(PeopleHomeUiState(), onOpenProfile = {}, currentPermissionEpoch = "synthetic",
                    nativePeopleReview = roster, nativePeopleSourceGeneration = "1", tileDensity = control,
                    nativePhotoRows = names.indices.associate { PersonKey("p$it") to still(it) },
                    photoPreview = { photo, m -> Still(photo.id, m) },
                    nativePortrait = { Still(it.localHex.takeLast(2).toLong(16) * 10, Modifier.fillMaxSize()) },
                    peopleWords = words, group = PeopleGroupChoice("group:label:family"))
            } }, jvmScreenshot("people-2519-view-sheet-$pct") { Letters(scale) {
                Box(Modifier.fillMaxSize()) {
                    AtlasViewSheetContent(listOf(tileDensitySection(control, PEOPLE_TILE_HINTS) {},
                        peopleShownSection(words.associations, "group:label:family") {}), {})
                }
            } })
        }
        shots.forEach { assertTrue(it.light.exists() && it.dark.exists()) }
    }

    @Composable
    private fun Letters(scale: Float, content: @Composable () -> Unit) =
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) { content() }

    @Composable
    private fun Still(seed: Long, modifier: Modifier) =
        Box(modifier.fillMaxSize().background(Color.hsv(seed * 37f % 360f, 0.35f, 0.75f)))

    private fun still(person: Int) = listOf(MediaRecord((person + 1) * 10L, "content://synthetic/$person", "Synthetic still",
        "DCIM/ATLAS-SYNTHETIC/", 1L, 0L, false, widthPixels = 1600, heightPixels = 1200))
}
