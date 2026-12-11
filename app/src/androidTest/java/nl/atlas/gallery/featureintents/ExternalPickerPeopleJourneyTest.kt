package nl.atlas.gallery.featureintents

import android.app.Activity
import android.content.ContentUris
import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * #1477 PICK-PEOPLE: a browser upload (GET_CONTENT) opens Atlas; the user finds a
 * person by name on the People tab, opens them and chooses one of their photos.
 * People are synthetic (installed through [PickerPeople.replaceForTest]) over two
 * generated PNGs: "Ada Lovelace" holds only the second, "Grace" only the first.
 */
@RunWith(Parameterized::class)
class ExternalPickerPeopleJourneyTest(private val dark: Boolean) {
    companion object {
        @JvmStatic @Parameterized.Parameters(name = "dark={0}")
        fun themes(): List<Array<Any>> = listOf(arrayOf(false), arrayOf(true))
    }

    private val compose = createEmptyComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule()).around(S24DisplayRule())
        .around(DisplayPrefsRule(dark = dark)).around(compose)
    private val media = PickerMedia()
    private val theme get() = if (dark) "dark" else "light"

    private fun synthetic(people: List<PickerPerson>?, available: Boolean = true) = PickerPeople(
        people = people,
        available = available,
        mediaUris = { key ->
            when (key) {
                "ada" -> setOf(volumeUri(media.second))
                "grace" -> setOf(volumeUri(media.first))
                else -> null
            }
        },
        avatar = { person, modifier ->
            Box(modifier, contentAlignment = Alignment.Center) {
                Text(person.name.take(1), style = MaterialTheme.typography.titleMedium)
            }
        }
    )

    /** The picker offers the `external_primary` URI of a row the test inserted through `external`. */
    private fun volumeUri(uri: android.net.Uri) =
        "content://media/external_primary/images/media/${ContentUris.parseId(uri)}"

    @Before fun setUp() = media.create()
    @After fun tearDown() {
        PickerPeople.replaceForTest = null
        media.delete()
    }

    @Test fun findAPersonByNameAndChooseTheirPhoto() {
        PickerPeople.replaceForTest = synthetic(listOf(
            PickerPerson("ada", "Ada Lovelace"), PickerPerson("grace", "Grace")))
        val scenario = media.launch(Intent.ACTION_GET_CONTENT, "image/*", multiple = false)
        compose.awaitPicker("Choose a photo")
        compose.tap(hasTestTag(ExternalPickerPeopleTags.TAB))
        compose.onNodeWithTag(ExternalPickerPeopleTags.TAB).assertIsSelected()
        compose.awaitThat("both people listed") {
            compose.exists(hasTestTag(ExternalPickerPeopleTags.row("ada"))) &&
                compose.exists(hasTestTag(ExternalPickerPeopleTags.row("grace")))
        }
        compose.capture("picker-1477-people-$theme")

        compose.typeText(hasTestTag("atlas-scoped-search-field"), "ada")
        compose.awaitThat("only Ada left") {
            compose.exists(hasTestTag(ExternalPickerPeopleTags.row("ada"))) &&
                !compose.exists(hasTestTag(ExternalPickerPeopleTags.row("grace")))
        }
        compose.capture("picker-1477-people-search-$theme")

        compose.tap(hasTestTag(ExternalPickerPeopleTags.row("ada")))
        compose.awaitThat("Ada's photos") { compose.exists(hasTestTag(ExternalPickerPeopleTags.PERSON_TITLE)) }
        compose.onNodeWithTag(ExternalPickerPeopleTags.PERSON_TITLE).assertTextEquals("Ada Lovelace")
        compose.tapTile(media.second)
        assertFalse("Grace's photo must not be in Ada's grid",
            compose.exists(hasTestTag(media.tileTag(media.first))))
        compose.onNodeWithTag(ExternalPickerTags.DONE).assertTextEquals("Done")
        compose.capture("picker-1477-person-chosen-$theme")

        // Back returns to the list with the search kept; the choice survives.
        compose.tap(hasTestTag(ExternalPickerPeopleTags.PERSON_BACK))
        compose.awaitThat("the people list again") { compose.exists(hasTestTag(ExternalPickerPeopleTags.row("ada"))) }

        // Tap completion is asynchronous. ActivityScenario.result itself waits 45 s with
        // no picker screen/device diagnostics, so first observe the actual lifecycle outcome.
        compose.tap(hasTestTag(ExternalPickerTags.DONE))
        compose.awaitThat("People picker Done to finish the activity ($theme)", timeoutMs = 30_000L) {
            !media.anyMainActivityAlive()
        }
        val result = scenario.result
        assertEquals(Activity.RESULT_OK, result.resultCode)
        assertSameItem(media.second, result.resultData!!.data)
    }

    @Test fun noPeopleYetExplainsWhereTheyComeFrom() {
        PickerPeople.replaceForTest = synthetic(emptyList(), available = false)
        val scenario = media.launch(Intent.ACTION_GET_CONTENT, "image/*", multiple = false)
        compose.awaitPicker("Choose a photo")
        compose.tap(hasTestTag(ExternalPickerPeopleTags.TAB))
        compose.awaitThat("the no-people state") { compose.exists(hasTestTag(ExternalPickerPeopleTags.EMPTY)) }
        compose.capture("picker-1477-people-empty-$theme")
        compose.tap(hasTestTag(ExternalPickerTags.CANCEL))
        assertEquals(Activity.RESULT_CANCELED, scenario.result.resultCode)
    }
}
