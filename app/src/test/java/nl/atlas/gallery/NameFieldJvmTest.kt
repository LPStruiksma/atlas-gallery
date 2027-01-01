package nl.atlas.gallery

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextRange
import nl.atlas.gallery.featurealbums.AlbumPickerScreen
import nl.atlas.gallery.featurecollections.AlbumNameCheck
import nl.atlas.gallery.featurecollections.NameSheet
import nl.atlas.gallery.featurecollections.NewAlbumKind
import nl.atlas.gallery.featurecollections.NewAlbumSheetContent
import nl.atlas.gallery.featuredesign.AtlasGalleryTheme
import nl.atlas.gallery.featureeditor.ui.FiltersPanel
import nl.atlas.gallery.featureeditor.ui.FiltersPanelActions
import nl.atlas.gallery.featureeditor.ui.FiltersPanelUi
import nl.atlas.gallery.featureeditor.ui.ReferenceStep
import nl.atlas.gallery.featureface.NativeFaceObservationId
import nl.atlas.gallery.featurepeople.cluster.ClusterPolicy
import nl.atlas.gallery.featurepeople.cluster.FaceClusterState
import nl.atlas.gallery.featurepeople.cluster.FaceClusterer
import nl.atlas.gallery.featurepeople.cluster.FaceEmbedding
import nl.atlas.gallery.featurepeople.cluster.PersonKey
import nl.atlas.gallery.featurepeopleui.NativePersonAlbum
import nl.atlas.gallery.featurepeopleui.PeopleClusterReviewState
import nl.atlas.gallery.featurepeopleui.PeopleReviewAction
import nl.atlas.gallery.featurepeopleui.UnknownFacesReviewScreen
import nl.atlas.gallery.featurepeopleui.reviewPeopleCluster
import nl.atlas.gallery.testkit.OpenWindows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * NAME-FIELD (#1647): every name field that opens with a name has it selected, so typing replaces
 * it; the keyboard's Done saves once; an unchanged name closes without a write.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = JVM_SCREENSHOT_QUALIFIERS)
class NameFieldJvmTest {
    private val saved = mutableListOf<String>()
    private var closed = 0
    private val picked = mutableListOf<String>()

    private fun open(content: @Composable () -> Unit, check: OpenWindows.() -> Unit) =
        OpenWindows { AtlasGalleryTheme(dark = false) { content() } }.use(check)

    /** Opens selected and focused; the first letters replace the old name; Done saves that once. */
    private fun OpenWindows.replaces(tag: String, old: String, typed: String = "Zoë 🐱") {
        assertEquals(old, text(tag))
        assertEquals("the whole old name is selected", TextRange(0, old.length), selection(tag))
        assertTrue("the keyboard can type at once", focused(tag))
        type(tag, typed)
        assertEquals("typing replaces the old name", typed, text(tag))
        assertEquals("the caret stands behind it", TextRange(typed.length), selection(tag))
        done(tag)
        assertEquals("Done saves once", listOf(typed), saved)
    }

    // ---- A person -----------------------------------------------------------

    /** In the headline of a person page, or in the dialog of the Same person? question. */
    @Composable
    private fun PersonName(
        initial: String, original: String = initial, question: Boolean = false,
        people: List<NativePersonAlbum> = emptyList()
    ) = if (question) PersonNameDialog(initial = initial, suggestions = { people }, suggestionPortrait = {},
        onDismiss = { closed++ }, onSave = { saved += it }, sourcePreview = { _ -> }, originalName = original)
    else PersonNamePage(remember { PersonNameDraft(initial) }, face = {}, suggestions = { people }, portrait = {},
        onDismiss = { closed++ }, onSave = { saved += it }, onPick = { picked += it.name })

    @Test fun aPersonsNameIsReplacedByTyping() = open({ PersonName("Åda van der Example 🐱") }) {
        replaces(PERSON, "Åda van der Example 🐱")
    }

    @Test fun theSamePersonQuestionsNameIsReplacedByTyping() = open({ PersonName("Ada", question = true) }) {
        replaces(PERSON, "Ada")
    }

    @Test fun anUnchangedNameClosesWithoutAWrite() {
        for (question in listOf(false, true)) {
            closed = 0
            open({ PersonName("Ada", question = question) }) {
                done(PERSON)
                assertEquals("Done closes (question=$question)", 1, closed)
                click(SAVE)
                assertEquals("Save closes (question=$question)", 2, closed)
                assertEquals(emptyList<String>(), saved)
            }
        }
    }

    /** Back from the merge question the user's own words are there, and stay when they type on. */
    @Test fun aNameStillBeingTypedKeepsItsCaretAtTheEnd() =
        open({ PersonName("Ad", original = "Bea", question = true) }) {
            assertEquals(TextRange(2), selection(PERSON))
            type(PERSON, "a")
            assertEquals("Ada", text(PERSON))
            done(PERSON)
            assertEquals(listOf("Ada"), saved)
        }

    @Test fun doneAndSaveTogetherWriteOnce() = open({ PersonName("Ada") }) {
        type(PERSON, "Bea")
        done(PERSON, settled = false)
        click(SAVE)
        assertEquals(listOf("Bea"), saved)
    }

    /** The question's dialog stays open when its save is refused; a corrected name goes out again. */
    @Test fun aRefusedNameCanBeCorrectedAndSavedAgain() = open({ PersonName("Ada", question = true) }) {
        type(PERSON, "Taken")
        done(PERSON)
        type(PERSON, " too")
        done(PERSON)
        assertEquals(listOf("Taken", "Taken too"), saved)
    }

    /** Two people may carry one name from an old import: picking the other still offers the merge. */
    @Test fun pickingSomeoneWithTheSameNameIsNotAnUnchangedName() {
        val twin = NativePersonAlbum(PersonKey("synthetic-twin"), "Ada", emptyList(), emptyList())
        open({ PersonName("Ada", people = listOf(twin)) }) {
            type(PERSON, "Ad")
            click("atlas-person-name-suggestion")
            assertEquals(listOf("Ada"), picked)
            assertEquals(0, closed)
        }
    }

    /** A rotation closes this dialog; the next one opens like the first. */
    @Test fun theDialogOpenedAgainAfterARotationHasTheWholeNameSelected() {
        val page: @Composable () -> Unit = {
            AtlasGalleryTheme(dark = false) {
                var open by remember { mutableStateOf(false) }
                TextButton({ open = true }, Modifier.testTag("open")) { Text("Edit name") }
                if (open) PersonName("Wilhelmina")
            }
        }
        OpenWindows(page).use {
            it.click("open")
            it.select(PERSON, TextRange(3))
            it.recreate(page)
            assertNull(it.find(PERSON))
            it.click("open")
            assertEquals(TextRange(0, 10), it.selection(PERSON))
        }
    }

    @Test fun aCaretTheUserPlacedStays() = open({ PersonName("Existing") }) {
        select(PERSON, TextRange(3))
        type(PERSON, "-")
        assertEquals("Exi-sting", text(PERSON))
        assertEquals(TextRange(4), selection(PERSON))
        settle()
        assertEquals("nothing selects again", TextRange(4), selection(PERSON))
    }

    @Test fun anEmptyNameOpensEmpty() = open({ PersonName("") }) {
        assertEquals("", text(PERSON))
        assertEquals(TextRange.Zero, selection(PERSON))
        done(PERSON)
        assertEquals("nothing to save", emptyList<String>(), saved)
        assertEquals(0, closed)
    }

    @Test fun aNameThatIsTooLongIsRefusedWithoutLosingWhatIsThere() = open({ PersonName("") }) {
        type(PERSON, "x".repeat(80))
        type(PERSON, "y")
        assertEquals("x".repeat(80), text(PERSON))
        done(PERSON)
        assertEquals(listOf("x".repeat(80)), saved)
    }

    /** "Who is this?" on an unnamed group: Done is Create person; a name that exists asks first. */
    @Test fun doneCreatesThePersonOfAnUnnamedGroup() {
        val sent = mutableListOf<PeopleReviewAction>()
        val review = oneNamedOneNot()
        open({
            UnknownFacesReviewScreen(queue = null, currentPermissionEpoch = "synthetic-grant",
                currentSourceGeneration = "synthetic-index", liveReviewStateAtAction = { null },
                reviewBackendReady = true, onDecide = {}, onClose = {}, clusterReview = review,
                liveClusterReviewAtAction = { review }, onClusterReviewCommand = { sent += it.action })
        }) {
            done(GROUP)
            type(GROUP, "bea")
            done(GROUP)
            assertEquals("Bea exists: that is a question, not a new person", emptyList<PeopleReviewAction>(), sent)
            select(GROUP, TextRange(0, 3))
            type(GROUP, "Cleo ")
            done(GROUP)
            assertEquals(listOf("Cleo"), sent.map { (it as PeopleReviewAction.NameCluster).name })
        }
    }

    /** Back from "See all faces" only closes it; "Who is this?" also puts the cursor in the name. */
    @Test fun whoIsThisOnTheFacesPageGoesToTheNameField() {
        val review = oneNamedOneNot()
        open({
            UnknownFacesReviewScreen(queue = null, currentPermissionEpoch = "synthetic-grant",
                currentSourceGeneration = "synthetic-index", liveReviewStateAtAction = { null },
                reviewBackendReady = true, onDecide = {}, onClose = {}, clusterReview = review,
                liveClusterReviewAtAction = { review }, onClusterReviewCommand = {})
        }) {
            clickText("See all faces")
            click("atlas-all-faces-back")
            assertNull(find("atlas-all-faces-page"))
            assertFalse(focused(GROUP))
            clickText("See all faces")
            click("atlas-all-faces-name")
            assertNull(find("atlas-all-faces-page"))
            assertTrue(focused(GROUP))
            type(GROUP, "Cleo")
            assertEquals("Cleo", text(GROUP))
        }
    }

    /** A scan batch or a new photo makes the group anew while someone types: cursor and keyboard stay. */
    @Test fun aGroupThatIsMadeAnewKeepsTheCursor() {
        var review by mutableStateOf(oneNamedOneNot())
        open({
            UnknownFacesReviewScreen(queue = null, currentPermissionEpoch = review.permissionEpoch,
                currentSourceGeneration = "synthetic-index", liveReviewStateAtAction = { null },
                reviewBackendReady = true, onDecide = {}, onClose = {}, clusterReview = review,
                liveClusterReviewAtAction = { review }, onClusterReviewCommand = {},
                photoAccess = "synthetic-access")
        }) {
            click(GROUP)
            type(GROUP, "Clo")
            select(GROUP, TextRange(2))
            assertTrue(focused(GROUP))
            review = review.copy()
            settle()
            assertTrue("after a scan batch", focused(GROUP))
            // The next catalogue; and a face that sorts first gives the group another id.
            review = review.copy(permissionEpoch = "synthetic-next", clusters = FaceClusterer.update(review.clusters,
                add = listOf(FaceEmbedding(NativeFaceObservationId("0".repeat(32)), "synthetic-v1", floatArrayOf(0f, 1f)))))
            settle()
            assertTrue("after a new photo", focused(GROUP))
            assertEquals(TextRange(2), selection(GROUP))
            type(GROUP, "e")
            assertEquals("Cleo", text(GROUP))
        }
    }

    private fun oneNamedOneNot(): PeopleClusterReviewState {
        val (named, unnamed) = listOf(1, 2).map { NativeFaceObservationId(it.toString().padStart(32, '0')) }
        val state = PeopleClusterReviewState("synthetic-grant", "synthetic-index", FaceClusterer.update(
            FaceClusterState.empty("synthetic-v1", 2, ClusterPolicy.SFACE_CONSERVATIVE),
            add = listOf(FaceEmbedding(named, "synthetic-v1", floatArrayOf(1f, 0f)),
                FaceEmbedding(unnamed, "synthetic-v1", floatArrayOf(0f, 1f)))))
        val group = state.clusters.unknownClusters.single { named in it.members }
        return checkNotNull(reviewPeopleCluster(state,
            PeopleReviewAction.NameCluster(group.id, PersonKey("synthetic-bea"), "Bea")))
    }

    // ---- Albums and folders ---------------------------------------------------

    @Composable
    private fun Rename(initial: String, check: (String) -> AlbumNameCheck = { AlbumNameCheck.Ok }) = NameSheet(
        title = "Rename", initial = initial, confirmLabel = "Save", placeholder = "Folder name",
        check = check, onConfirm = { saved += it }, onDismiss = { closed++ })

    @Test fun anAlbumsNameIsReplacedByTyping() = open({ Rename("Summer 2025") }) {
        replaces(ALBUM, "Summer 2025")
    }

    /** A folder's check calls its own name "nothing to save": Save is dimmed and Done closes. */
    @Test fun anUnchangedFolderNameClosesOnDone() =
        open({ Rename("Trips") { if (it.trim() in listOf("", "Trips")) AlbumNameCheck.Blank else AlbumNameCheck.Ok } }) {
            done(ALBUM)
            assertEquals(1, closed)
            type(ALBUM, " ")
            done(ALBUM)
            assertEquals("a blank name does nothing", 1, closed)
            assertEquals(emptyList<String>(), saved)
        }

    /** The folder rename keeps the sheet when Android's permission is refused: Save works again. */
    @Test fun aSheetThatStaysOpenCanSaveTheSameNameAgain() = open({ Rename("Trips") }) {
        type(ALBUM, "Travel")
        click("atlas-album-name-confirm")
        click("atlas-album-name-confirm")
        assertEquals(listOf("Travel", "Travel"), saved)
    }

    @Test fun aRotationKeepsTheDraftAndItsCaret() {
        val sheet: @Composable () -> Unit = { AtlasGalleryTheme(dark = false) { Column { NewAlbum("Trips") } } }
        OpenWindows(sheet).use {
            it.type(ALBUM, "Travel")
            it.select(ALBUM, TextRange(2))
            it.recreate(sheet)
            assertEquals("Travel", it.text(ALBUM))
            assertEquals("not selected again", TextRange(2), it.selection(ALBUM))
        }
    }

    @Composable
    private fun NewAlbum(initial: String) = NewAlbumSheetContent(emptyList(), { saved += it }, { saved += it },
        { closed++ }, initial, NewAlbumKind.LIVING, livingOnly = true)

    @Test fun aSuggestedLivingAlbumNameIsReplacedByTyping() = open({ NewAlbum("Ada · Beach · Photos") }) {
        replaces(ALBUM, "Ada · Beach · Photos")
    }

    private val picker: @Composable () -> Unit = {
        AlbumPickerScreen(title = "Move to folder", albums = emptyList(), onPick = {}, onCreate = { saved += it },
            nameProblem = { if (it == "Taken") "There is a folder with this name" else null }, onClose = {})
    }

    /** What the picker starts is a copy or a move: Done and Create together start one. */
    @Test fun doneAndCreateTogetherMakeOneFolder() = open(picker) {
        click("atlas-album-picker-create")
        type(ALBUM, "Trips")
        done(ALBUM, settled = false)
        click("atlas-album-name-confirm")
        assertEquals(listOf("Trips"), saved)
    }

    @Test fun leavingTheNewFolderSheetCreatesNothing() = open(picker) {
        click("atlas-album-picker-create")
        type(ALBUM, "Trips")
        nodes().first { it.config.getOrNull(SemanticsActions.Dismiss) != null }
            .config[SemanticsActions.Dismiss].action!!.invoke()
        settle()
        assertNull("the sheet is gone", find(ALBUM))
        assertNotNull("the folders are still there", find("atlas-album-picker-create"))
        assertEquals(emptyList<String>(), saved)
    }

    @Test fun doneCreatesANewFolderFromThePicker() = open(picker) {
        click("atlas-album-picker-create")
        assertEquals(TextRange.Zero, selection(ALBUM))
        type(ALBUM, "Taken")
        done(ALBUM)
        assertEquals("a refused name is not created", emptyList<String>(), saved)
        type(ALBUM, " too")
        done(ALBUM)
        assertEquals(listOf("Taken too"), saved)
    }

    // ---- Files and filters ------------------------------------------------------

    @Composable
    private fun FileName(current: String) {
        var base by remember { mutableStateOf(fileRenameStem(current)) }
        FileRenameDialog(current, base, { base = it }, busy = false, error = null,
            onSave = { saved += base }, onClose = { closed++ })
    }

    @Test fun aFilesNameIsReplacedByTypingButNotItsExtension() = open({ FileName("IMG_0001.jpg") }) {
        assertNull("the name it opens with is no mistake", find("atlas-file-rename-error"))
        assertFalse(enabled("atlas-file-rename-save"))
        replaces(FILE, "IMG_0001", typed = "Harbour")
    }

    @Test fun anUnchangedOrRefusedFileNameIsNotSaved() = open({ FileName("IMG_0001.jpg") }) {
        type(FILE, ".hidden")
        done(FILE)
        assertEquals("a refused name stays on screen", 0, closed)
        assertNotNull("and says why", find("atlas-file-rename-error"))
        assertFalse(enabled("atlas-file-rename-save"))
        select(FILE, TextRange(0, 7))
        type(FILE, "IMG_0001")
        done(FILE)
        assertEquals(1, closed)
        assertEquals(emptyList<String>(), saved)
    }

    /** A space before the extension is part of the name; Done without a change leaves it alone. */
    @Test fun anUnchangedFileNameWithASpaceAtItsEndIsNotRenamed() = open({ FileName("photo .jpg") }) {
        assertFalse(enabled("atlas-file-rename-save"))
        done(FILE)
        assertEquals(1, closed)
        assertEquals(emptyList<String>(), saved)
    }

    @Test fun aSuggestedFilterNameIsReplacedByTyping() = open({
        FiltersPanel(FiltersPanelUi(emptyList(), reference = ReferenceStep.Naming(ByteArray(0), "My filter 1")),
            object : FiltersPanelActions {
                override fun saveName(name: String) { saved += name }
            })
    }) { replaces("atlas-filters-name-field", "My filter 1") }

    // ---- "Add name" in a photo's Details ------------------------------------------

    @Test fun doneSavesTheNameInDetailsOnce() = open({
        PhotoPersonNameDialog(onDismiss = { closed++ }) { saved += it; true }
    }) {
        val field = "atlas-details-name-field"
        done(field)
        assertEquals("nothing typed, nothing saved", emptyList<String>(), saved)
        type(field, "  Cleo ")
        done(field, settled = false)
        click("atlas-details-name-done")
        assertEquals(listOf("Cleo"), saved)
    }

    private companion object {
        const val PERSON = "atlas-person-name-field"
        const val SAVE = "atlas-person-name-save"
        const val GROUP = "atlas-group-name"
        const val ALBUM = "atlas-album-name-field"
        const val FILE = "atlas-file-rename-input"
    }
}
