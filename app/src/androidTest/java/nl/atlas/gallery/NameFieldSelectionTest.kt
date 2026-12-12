package nl.atlas.gallery

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import nl.atlas.gallery.testkit.tap
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.atlas.gallery.featuredesign.rememberSelectedNameText
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.typeText
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NameFieldSelectionTest {
    private val compose = createComposeRule()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(KeyboardRule(TestKeyboard.None))
        .around(compose)

    @Test fun populatedNameInitiallySelectsEntireValue() {
        var seen: TextFieldValue? = null
        compose.setContent {
            val (field, _) = rememberSelectedNameText("Åda 🐱")
            seen = field
        }
        compose.runOnIdle {
            assertEquals("Åda 🐱", seen!!.text)
            assertEquals(TextRange(0, "Åda 🐱".length), seen!!.selection)
        }
    }

    @Test fun userSelectionRemainsAfterRecomposition() {
        var current: TextFieldValue? = null
        var edit: ((TextFieldValue) -> Unit)? = null
        compose.setContent {
            val (field, change) = rememberSelectedNameText("Existing")
            current = field
            edit = change
        }
        compose.runOnIdle { edit!!(TextFieldValue("Existing", selection = TextRange(3))) }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(TextRange(3), current!!.selection)
            assertEquals("Existing", current!!.text)
        }
    }

    @Test fun emptyNameHasCollapsedZeroSelection() {
        var seen: TextFieldValue? = null
        compose.setContent { seen = rememberSelectedNameText("").first }
        compose.runOnIdle { assertEquals(TextRange.Zero, seen!!.selection) }
    }

    @Test fun changingEditorTargetSelectsTheNewName() {
        var initial by androidx.compose.runtime.mutableStateOf("First")
        var seen: TextFieldValue? = null
        var edit: ((TextFieldValue) -> Unit)? = null
        compose.setContent {
            val (field, update) = rememberSelectedNameText(initial)
            seen = field
            edit = update
        }
        compose.runOnIdle { edit!!(TextFieldValue("Edited", selection = TextRange(2))) }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals("Edited", seen!!.text)
            assertEquals(TextRange(2), seen!!.selection)
            initial = "Second"
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals("Second", seen!!.text)
            assertEquals(TextRange(0, "Second".length), seen!!.selection)
        }
    }
    @Test fun albumFieldParentEchoPreservesTypedValue() {
        var parent by androidx.compose.runtime.mutableStateOf("Old album")
        var parentEchoCount = 0
        compose.setContent {
            nl.atlas.gallery.featurecollections.AlbumNameField(
                value = parent,
                onValueChange = { parentEchoCount++; parent = it },
                check = nl.atlas.gallery.featurecollections.AlbumNameCheck.Ok,
                confirmLabel = "Save",
                onConfirm = {}
            )
        }
        compose.typeText(hasTestTag("atlas-album-name-field"), "New album")
        compose.runOnIdle {
            assertEquals("New album", parent)
            assertEquals(1, parentEchoCount)
        }
    }

    @Test fun headerSearchClearResetsVisibleFieldAndQuery() {
        var query by androidx.compose.runtime.mutableStateOf("Ada")
        compose.setContent {
            nl.atlas.gallery.featuresearch.AtlasHeaderSearchBar(
                query = query,
                onQueryChange = { query = it },
                onSubmit = {},
                onClose = {}
            )
        }
        compose.tap(hasTestTag("atlas-search-clear"))
        compose.runOnIdle { assertEquals("", query) }
        // BasicTextField can merge the Search placeholder into its text semantics;
        // assert the editable field is cleared after the parent query resets.
        compose.onNodeWithTag("atlas-scoped-search-field")
            .assertTextContains("", substring = false)
    }

    @Test fun richPersonNameSelectionAndUnchangedDismiss() {
        var dismissed = 0
        var saved = 0
        compose.setContent {
            PersonNameDialog(
                initial = "Åda 🐱",
                suggestions = { emptyList() },
                suggestionPortrait = {},
                onDismiss = { dismissed++ },
                onSave = { saved++ },
                sourcePreview = { _ -> }
            )
        }
        compose.tap(hasTestTag("atlas-person-name-save"))
        compose.runOnIdle {
            assertEquals(1, dismissed)
            assertEquals(0, saved)
        }
    }

    @Test fun richPersonDoneSubmitsOnlyOnce() {
        var saved = 0
        var name: String? = null
        compose.setContent {
            PersonNameDialog(
                initial = "Åda 🐱",
                suggestions = { emptyList() },
                suggestionPortrait = {},
                onDismiss = {},
                onSave = { saved++; name = it },
                sourcePreview = { _ -> }
            )
        }
        compose.typeText(hasTestTag("atlas-person-name-field"), "Bea")
        compose.onNodeWithTag("atlas-person-name-field").performImeAction()
        compose.onNodeWithTag("atlas-person-name-field").performImeAction()
        compose.runOnIdle {
            assertEquals(1, saved)
            assertEquals("Bea", name)
        }
    }

    @Test fun richPersonFailedSaveAllowsCorrectedSubmission() {
        var error by androidx.compose.runtime.mutableStateOf<String?>(null)
        val attempts = mutableListOf<String>()
        compose.setContent {
            PersonNameDialog(
                initial = "Ada",
                suggestions = { emptyList() },
                suggestionPortrait = {},
                onDismiss = {},
                onSave = { value ->
                    attempts += value
                    if (value == "Rejected") error = "Couldn’t save name. Try again."
                },
                sourcePreview = { _ -> },
                error = error,
                onRetry = { value ->
                    attempts += value
                    error = null
                }
            )
        }
        compose.typeText(hasTestTag("atlas-person-name-field"), "Rejected")
        compose.tap(hasTestTag("atlas-person-name-save"))
        compose.runOnIdle { assertEquals(listOf("Rejected"), attempts) }
        compose.waitForIdle()
        compose.onNodeWithTag("atlas-person-name-field").performTextClearance()
        compose.typeText(hasTestTag("atlas-person-name-field"), "Corrected")
        compose.runOnIdle { error = null }
        compose.tap(hasTestTag("atlas-person-name-save"))
        compose.runOnIdle { assertEquals(listOf("Rejected", "Corrected"), attempts) }
    }

    @Test fun personUnchangedSaveDismissesWithoutWrite() {
        var dismissed = 0
        var saved = 0
        compose.setContent {
            nl.atlas.gallery.PersonNameDialog(
                initial = "Ada",
                suggestions = { emptyList() },
                suggestionPortrait = {},
                onDismiss = { dismissed++ },
                onSave = { saved++ }
            )
        }
        compose.tap(hasTestTag("atlas-person-name-save"))
        compose.runOnIdle {
            assertEquals(1, dismissed)
            assertEquals(0, saved)
        }
    }
    @Test fun personDoneSavesEditedNameOnlyOnce() {
        var saved = 0
        var savedName: String? = null
        compose.setContent {
            nl.atlas.gallery.PersonNameDialog(
                initial = "Ada",
                suggestions = { emptyList() },
                suggestionPortrait = {},
                onDismiss = {},
                onSave = { saved++; savedName = it }
            )
        }
        compose.typeText(hasTestTag("atlas-person-name-field"), "Bea")
        compose.onNodeWithTag("atlas-person-name-field").performImeAction()
        compose.runOnIdle {
            assertEquals(1, saved)
            assertEquals("Bea", savedName)
        }
    }

    @Test fun scopedSearchCapsOverlongPasteInBothModelAndVisibleField() {
        var query by androidx.compose.runtime.mutableStateOf("")
        compose.setContent {
            nl.atlas.gallery.featuresearch.AtlasSearch(
                query = query,
                onQueryChange = { query = it },
                persistentInline = true,
                headerBar = false,
                showScopeChips = false
            )
        }
        compose.typeText(hasTestTag("atlas-scoped-search-field"), "x".repeat(300))
        val expected = nl.atlas.gallery.featuresearch.boundSearchQueryInput("x".repeat(300))
        compose.runOnIdle { assertEquals(expected, query) }
        compose.onNodeWithTag("atlas-scoped-search-field").assertTextEquals(expected)
    }

    @Test fun headerSearchDoneSubmitsExistingQueryWithoutChangingText() {
        var query by androidx.compose.runtime.mutableStateOf("Ada")
        var submitted = 0
        compose.setContent {
            nl.atlas.gallery.featuresearch.AtlasHeaderSearchBar(
                query = query,
                onQueryChange = { query = it },
                onSubmit = { submitted++ },
                onClose = {}
            )
        }
        compose.onNodeWithTag("atlas-scoped-search-field").performImeAction()
        compose.runOnIdle {
            assertEquals(1, submitted)
            assertEquals("Ada", query)
        }
    }

    @Test fun nameSheetRejectThenEditAllowsSecondSubmissionOnce() {
        val attempts = mutableListOf<String>()
        compose.setContent {
            nl.atlas.gallery.featurecollections.NameSheet(
                title = "Rename folder",
                initial = "Trips",
                confirmLabel = "Save",
                placeholder = "Folder name",
                check = { nl.atlas.gallery.featurecollections.AlbumNameCheck.Ok },
                // Simulate a destination collision: the caller refuses the first
                // request and deliberately leaves the sheet open for correction.
                onConfirm = { attempts += it },
                onDismiss = {}
            )
        }
        compose.typeText(hasTestTag("atlas-album-name-field"), "Taken")
        compose.tap(hasTestTag("atlas-album-name-confirm"))
        compose.tap(hasTestTag("atlas-album-name-confirm"))
        compose.runOnIdle { assertEquals(listOf("Taken"), attempts) }

        compose.onNodeWithTag("atlas-album-name-field").performTextClearance()
        compose.typeText(hasTestTag("atlas-album-name-field"), "Available")
        compose.tap(hasTestTag("atlas-album-name-confirm"))
        compose.tap(hasTestTag("atlas-album-name-confirm"))
        compose.runOnIdle { assertEquals(listOf("Taken", "Available"), attempts) }
    }

    @Test fun albumDoneConfirmsOnce() {
        var parent by androidx.compose.runtime.mutableStateOf("Old album")
        var confirmed = 0
        compose.setContent {
            nl.atlas.gallery.featurecollections.AlbumNameField(
                value = parent,
                onValueChange = { parent = it },
                check = nl.atlas.gallery.featurecollections.AlbumNameCheck.Ok,
                confirmLabel = "Save",
                onConfirm = { confirmed++ }
            )
        }
        compose.onNodeWithTag("atlas-album-name-field").performImeAction()
        compose.runOnIdle {
            assertEquals(1, confirmed)
            assertEquals("Old album", parent)
        }
    }

}
