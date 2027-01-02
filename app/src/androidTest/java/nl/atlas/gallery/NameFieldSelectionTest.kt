package nl.atlas.gallery

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.text.TextRange
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featurecollections.AlbumNameCheck
import nl.atlas.gallery.featurecollections.NameSheet
import nl.atlas.gallery.featurecollections.NewAlbumKind
import nl.atlas.gallery.featurecollections.NewAlbumSheetContent
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureeditor.ui.FiltersPanel
import nl.atlas.gallery.featureeditor.ui.FiltersPanelActions
import nl.atlas.gallery.featureeditor.ui.FiltersPanelUi
import nl.atlas.gallery.featureeditor.ui.ReferenceStep
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.awaitKeyboardShown
import nl.atlas.gallery.testkit.awaitScreenStill
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.typeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * NAME-FIELD (#1647) on Android: a field that opens with a name has all of it selected and the
 * keyboard up, typing replaces it and Done saves once. Every rule and edge of it is in
 * NameFieldJvmTest; the file rename is in FileRenameDetailsJourney, Same person? in
 * Hub3QueueNamingJourneyTest. Synthetic names only.
 */
@RunWith(AndroidJUnit4::class)
class NameFieldSelectionTest : NameFieldSelectionJourney(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class NameFieldSelectionDark200Test : NameFieldSelectionJourney(dark = true, fontScale = 2f)

abstract class NameFieldSelectionJourney(private val dark: Boolean, fontScale: Float) {
    private val compose = createComposeRule()
    private val look = if (dark) "dark200" else "light"

    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed))
        .around(S24DisplayRule()).around(DisplayPrefsRule(dark, fontScale)).around(compose)

    private val saved = mutableListOf<String>()

    private class Field(
        val name: String, val tag: String, val old: String,
        val content: @Composable (save: (String) -> Unit) -> Unit
    )

    private val fields = listOf(
        Field("person", "atlas-person-name-field", "Wilhelmina-Alexandra van der Synthetic-Example") { save ->
            PersonNamePage(remember { PersonNameDraft("Wilhelmina-Alexandra van der Synthetic-Example") }, face = {},
                suggestions = { emptyList() }, portrait = {}, onDismiss = {}, onSave = save, onPick = {})
        },
        Field("album", "atlas-album-name-field", "Summer 2025") { save ->
            NameSheet(title = "Rename album", initial = "Summer 2025", confirmLabel = "Save",
                placeholder = "Album name", check = { AlbumNameCheck.Ok }, onConfirm = save, onDismiss = {})
        },
        Field("living", "atlas-album-name-field", "Ada · Beach · Photos") { save ->
            NewAlbumSheetContent(emptyList(), save, save, {}, "Ada · Beach · Photos", NewAlbumKind.LIVING,
                livingOnly = true)
        },
        Field("filter", "atlas-filters-name-field", "My filter 1") { save ->
            FiltersPanel(FiltersPanelUi(emptyList(), reference = ReferenceStep.Naming(ByteArray(0), "My filter 1")),
                object : FiltersPanelActions {
                    override fun saveName(name: String) = save(name)
                })
        }
    )

    @Test fun aNameOpensSelectedWithTheKeyboardUpAndDoneSavesTheNewOneOnce() {
        var shown by mutableIntStateOf(0)
        compose.setContent {
            AtlasGalleryTheme(dark = dark) {
                Surface(Modifier.fillMaxSize()) {
                    key(shown) { fields[shown].content { saved += it } }
                }
            }
        }
        fields.forEachIndexed { index, field ->
            compose.runOnIdle { saved.clear(); shown = index }
            val input = hasTestTag(field.tag)
            compose.awaitThat("${field.name}: the field is focused") { compose.exists(input and isFocused()) }
            assertTrue("${field.name}: the keyboard is up", compose.awaitKeyboardShown() > 0)
            assertEquals("${field.name}: the whole old name is selected",
                field.old to TextRange(0, field.old.length), shownText(field.tag))
            compose.awaitScreenStill("name-field-1647-${field.name}-$look")
            saveUiEvidence("name-field-1647-${field.name}-$look.png")

            compose.typeText(input, "Zoë", KeyboardAfter.Shown)
            assertEquals("${field.name}: typing replaces it", "Zoë" to TextRange(3), shownText(field.tag))
            compose.onNodeWithTag(field.tag).performImeAction()
            compose.awaitThat("${field.name}: Done saves") { saved.isNotEmpty() }
            compose.runOnIdle { assertEquals("${field.name}: once", listOf("Zoë"), saved) }
        }
    }

    private fun shownText(tag: String): Pair<String, TextRange> {
        val config = compose.onNodeWithTag(tag).fetchSemanticsNode().config
        return checkNotNull(config.getOrNull(SemanticsProperties.EditableText)).text to
            checkNotNull(config.getOrNull(SemanticsProperties.TextSelectionRange))
    }
}
