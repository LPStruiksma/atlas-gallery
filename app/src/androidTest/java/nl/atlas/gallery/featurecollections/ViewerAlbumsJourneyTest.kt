package nl.atlas.gallery.featurecollections

import android.util.Log
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.atlas.gallery.LargeSelectionSteps
import nl.atlas.gallery.MainActivity
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.featurealbums.HiddenAlbums
import nl.atlas.gallery.openViewerDetails
import nl.atlas.gallery.saveUiEvidence
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
import nl.atlas.gallery.testkit.assertFullyVisible
import nl.atlas.gallery.testkit.awaitCatalogueAtRest
import nl.atlas.gallery.testkit.awaitThat
import nl.atlas.gallery.testkit.awaitWindowSettled
import nl.atlas.gallery.testkit.exists
import nl.atlas.gallery.testkit.tap
import nl.atlas.gallery.testkit.typeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * ORG-2 (#1568) from the viewer, in the real Activity on three invented PNGs:
 * open a photo, More → Add to album → New album; again into the same album
 * ("Already in", no Undo); then into a second album. Details shows "In albums"
 * with both names; a name opens that album above the viewer with only its
 * member, and Back returns to the same photo's Details. After every step the
 * MediaStore row count and total bytes are exactly as before.
 * Light and dark at 100 %, and dark at 200 % for the renders.
 */
abstract class ViewerAlbumsJourney(private val dark: Boolean, private val fontScale: Float) {
    private val fixtures = AlbumFixtures()
    private val compose = createAndroidComposeRule<MainActivity>()
    private val suffix = "${if (dark) "dark" else "light"}-${(fontScale * 100).toInt()}"

    @get:Rule val chain: RuleChain =
        RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed)).around(DisplayPrefsRule(dark, fontScale))
            .around(S24DisplayRule()).around(fixtures).around(compose)

    @Test fun addFromTheViewerThenSeeAndOpenItInDetails() {
        val ids = fixtures.ids
        val storage = fixtures.storage()
        Log.i(TAG, "theme=$suffix storage-before rows=${storage.first} bytes=${storage.second}")
        shown("Photos", hasTestTag("atlas-nav-photos"))
        shown("last fixture", hasTestTag("atlas-timeline-media-${ids[2]}"))
        compose.onNodeWithTag("atlas-timeline-grid").performScrollToNode(hasTestTag("atlas-timeline-media-${ids[0]}"))
        compose.onNodeWithTag("atlas-timeline-media-${ids[0]}").performClick()
        compose.openViewerDetails()

        // 1. Add to album is a named action in the sheet (#142): two taps to an album.
        openAddSheet()
        compose.waitForIdle()
        compose.onNodeWithTag("atlas-add-sheet-new-album").performClick()
        compose.typeText(hasTestTag("atlas-album-name-field"), FIRST, KeyboardAfter.Shown)
        compose.onNodeWithTag("atlas-album-name-confirm").performClick()
        shown("added line", hasTestTag("atlas-selection-result-text") and hasText("Added 1 to $FIRST"))
        shown("Undo", hasTestTag("atlas-album-undo"))
        assertTrue("the viewer stays open on the same photo", compose.exists(hasTestTag("atlas-viewer")))
        compose.waitForIdle()
        saveUiEvidence("org2v-1568-added-$suffix.png")
        assertStorage(storage, "after add")

        // 2. The same album again changes nothing and says so, without Undo.
        openAddSheet(capture = false)
        compose.onNodeWithTag("atlas-add-sheet-album").performClick()
        shown("already line", hasTestTag("atlas-selection-result-text") and hasText("Already in $FIRST"))
        assertStorage(storage, "after add again")

        // 3. A second album: the photo is now in two lists, still one file.
        openAddSheet(capture = false)
        // #1966: under the albums, the two rows that do touch the file.
        val sheet = compose.onNode(hasScrollToNodeAction() and hasAnyAncestor(hasTestTag("atlas-add-to-album-sheet")))
        sheet.performScrollToNode(hasTestTag("atlas-add-sheet-copy-to-folder"))
        for (way in listOf("move", "copy")) compose.onNodeWithTag("atlas-add-sheet-$way-to-folder")
            .assertFullyVisible().assertHeightIsAtLeast(56.dp)
        compose.waitForIdle()
        saveUiEvidence("viewer-folders-1966-sheet-$suffix.png")
        sheet.performScrollToNode(hasTestTag("atlas-add-sheet-new-album"))
        compose.onNodeWithTag("atlas-add-sheet-new-album").performClick()
        compose.typeText(hasTestTag("atlas-album-name-field"), SECOND, KeyboardAfter.Shown)
        compose.onNodeWithTag("atlas-album-name-confirm").performClick()
        shown("second added line", hasTestTag("atlas-selection-result-text") and hasText("Added 1 to $SECOND"))
        assertStorage(storage, "after second album")

        // 4. Details: one "In albums" row with both names, most recently used first.
        compose.openViewerDetails()
        shown("In albums", hasTestTag("atlas-details-in-albums"))
        compose.onNodeWithTag("atlas-details-in-albums").performScrollTo().assertIsDisplayed()
        val names = compose.onAllNodesWithTag("atlas-details-in-album-name", useUnmergedTree = true)
            .fetchSemanticsNodes().map { node ->
                node.config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString("") { it.text }
            }
        assertEquals(listOf(SECOND, FIRST), names)
        compose.onAllNodesWithTag("atlas-details-open-in-album")[1]
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        compose.waitForIdle()
        saveUiEvidence("org2v-1568-details-in-albums-$suffix.png")

        // 5. A name opens that album above the viewer: only its member.
        compose.onAllNodesWithTag("atlas-details-open-in-album")[1].performClick()
        shown("album layer", hasTestTag("atlas-details-list-album"))
        val inAlbum = hasAnyAncestor(hasTestTag("atlas-details-list-album"))
        shown("album title", hasText(FIRST) and inAlbum)
        shown("member", hasTestTag("atlas-grid-media-${ids[0]}-photo") and inAlbum)
        assertTrue("a photo not in the album is not shown",
            !compose.exists(hasTestTag("atlas-grid-media-${ids[1]}-photo") and inAlbum))
        compose.waitForIdle()
        saveUiEvidence("org2v-1568-album-layer-$suffix.png")

        // 6. Back returns to the same Details; the next one leaves the viewer.
        back()
        gone("album layer", hasTestTag("atlas-details-list-album"))
        shown("Details after Back", hasTestTag("atlas-details-in-albums"))
        assertTrue("the original viewer is still open", compose.exists(hasTestTag("atlas-viewer")))
        back()
        gone("viewer", hasTestTag("atlas-viewer"))
        assertStorage(storage, "at the end")
    }

    private fun openAddSheet(capture: Boolean = true) {
        shown("Add to album", hasTestTag("atlas-viewer-add-to-album"))
        compose.onNodeWithTag("atlas-viewer-add-to-album").performScrollTo()
        if (capture) {
            compose.waitForIdle()
            saveUiEvidence("org2v-1568-viewer-more-$suffix.png")
        }
        compose.onNodeWithTag("atlas-viewer-add-to-album").performClick()
        shown("Add sheet", hasTestTag("atlas-add-to-album-sheet"))
        shown("New album row", hasTestTag("atlas-add-sheet-new-album"))
        if (capture) {
            compose.waitForIdle()
            saveUiEvidence("org2v-1568-viewer-add-sheet-$suffix.png")
        }
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun shown(what: String, matcher: SemanticsMatcher) {
        compose.awaitThat(what, 60_000L) {
            compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun gone(what: String, matcher: SemanticsMatcher) {
        compose.awaitThat("$what gone", 30_000L) {
            compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun assertStorage(before: Pair<Int, Long>, step: String) {
        val now = fixtures.storage()
        Log.i(TAG, "theme=$suffix storage-$step rows=${now.first} bytes=${now.second}")
        assertEquals("MediaStore rows and bytes unchanged $step", before, now)
    }

    private companion object {
        const val TAG = "ATLAS_COLLECTIONS"
        const val FIRST = "Honeymoon"
        const val SECOND = "Best of 2026"
    }
}

@RunWith(AndroidJUnit4::class)
class ViewerAlbumsJourneyLightTest : ViewerAlbumsJourney(dark = false, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class ViewerAlbumsJourneyDarkTest : ViewerAlbumsJourney(dark = true, fontScale = 1f)

@RunWith(AndroidJUnit4::class)
class ViewerAlbumsJourneyDark200Test : ViewerAlbumsJourney(dark = true, fontScale = 2f)

/**
 * ALBUM-M1e (#1966) with Android's own question, in the real Activity on invented PNGs: the second
 * of three photos in a folder, open in the viewer. Back in the folder picker and Deny change
 * nothing; a copy makes a second file and stays on the photo; a move puts exactly that file in the
 * other folder and shows the next photo. Files are read from MediaStore itself.
 */
@RunWith(AndroidJUnit4::class)
class ViewerFoldersJourneyTest {
    private val fixtures = AlbumFixtures(otherFolder = OTHER)
    private val compose = createAndroidComposeRule<MainActivity>()
    private val steps = LargeSelectionSteps(compose)
    private val otherFolder = hasTestTag("atlas-album-card") and hasText(OTHER_TITLE) and
        hasAnyAncestor(hasTestTag("atlas-album-picker"))

    @get:Rule val chain: RuleChain =
        RuleChain.outerRule(KeyboardRule(TestKeyboard.Fixed)).around(DisplayPrefsRule(dark = false))
            .around(S24DisplayRule()).around(fixtures).around(compose)

    @Test fun theOpenPhotoIsCopiedAndMovedToAFolder() {
        val ids = fixtures.ids
        val names = fixtures.names
        val here = mapOf(ids[0] to names[0], ids[1] to names[1], ids[2] to names[2])
        val there = mapOf(ids[3] to names[3])
        fun assertFiles(step: String, inFolder: Map<Long, String>, inOther: Collection<String>) {
            assertEquals("$step: the folder", inFolder, fixtures.filesIn(AlbumFixtures.PATH))
            assertEquals("$step: the other folder", inOther.sorted(), fixtures.filesIn(OTHER).values.sorted())
        }
        steps.openFolder("ATLAS-ORG2-Fixture")
        compose.awaitCatalogueAtRest()
        compose.tap(hasTestTag("atlas-timeline-media-${ids[1]}"))
        assertOn(names[1], "2 of 3")

        // 1. Back in the picker closes only the picker.
        openPicker("move", "Move to folder")
        compose.waitForIdle()
        saveUiEvidence("viewer-folders-1966-picker-light-100.png")
        back()
        compose.awaitThat("the picker is closed") { !compose.exists(hasTestTag("atlas-album-picker")) }
        assertOn(names[1], "2 of 3")
        assertFiles("picker closed", here, there.values)

        // 2. Deny in Android's own question.
        openPicker("move", "Move to folder")
        compose.tap(otherFolder)
        steps.answerConsent(allow = false)
        compose.awaitWindowSettled()
        steps.awaitResult("Move canceled · your photos are unchanged")
        assertOn(names[1], "2 of 3")
        assertFiles("refused", here, there.values)

        // 3. A copy: a second file, and still the same photo. The first copy ever asks about the location.
        HiddenAlbums.preferences(InstrumentationRegistry.getInstrumentation().targetContext)
            .edit().remove("mediaLocationAsked").commit()
        openPicker("copy", "Copy to folder")
        compose.tap(otherFolder)
        steps.shown(hasTestTag("atlas-copy-location-not-now"))
        compose.tap(hasTestTag("atlas-copy-location-not-now"))
        steps.awaitResult("Copied 1 item to $OTHER_TITLE")
        assertOn(names[1], "2 of 3")
        assertFiles("copied", here, there.values + names[1])

        // 4. A move out of the folder: exactly that file, and the next photo is shown.
        compose.awaitCatalogueAtRest()
        openPicker("move", "Move to folder")
        compose.tap(otherFolder)
        steps.answerConsent(allow = true) { ids[1] in fixtures.filesIn(OTHER) }
        compose.awaitWindowSettled()
        steps.awaitResult("Moved 1 item to $OTHER_TITLE")
        assertOn(names[2], "2 of 2")
        compose.waitForIdle()
        saveUiEvidence("viewer-folders-1966-after-move-light-100.png")
        // The copy already had its name there, so the moved file got the next free one.
        val nextFree = names[1].replace(".png", "(1).png")
        assertFiles("moved", here - ids[1], there.values + names[1] + nextFree)
        assertEquals("the same file, not a new one", nextFree, fixtures.filesIn(OTHER)[ids[1]])

        // 5. The grid has nothing selected.
        back()
        compose.awaitThat("the folder page") { !compose.exists(hasTestTag("atlas-viewer")) }
        steps.shown(hasTestTag("atlas-timeline-media-${ids[2]}"))
        assertTrue("no selection", !compose.exists(hasTestTag("atlas-selection-count")))
    }

    /** For the length of a double tap after the picker closes, the viewer takes no tap. */
    private fun awaitTaps() = compose.awaitThat("the viewer takes taps") {
        !compose.exists(hasTestTag("atlas-viewer-late-tap"))
    }

    private fun openPicker(way: String, title: String) {
        awaitTaps()
        steps.shown(hasTestTag("atlas-viewer-add-to-album"))
        compose.onNodeWithTag("atlas-viewer-add-to-album").performScrollTo()
        compose.tap(hasTestTag("atlas-viewer-add-to-album"))
        val row = hasTestTag("atlas-add-sheet-$way-to-folder")
        steps.shown(row)
        compose.tap(row)
        steps.shown(hasTestTag("atlas-header-title") and hasText(title))
        steps.shown(otherFolder)
    }

    /** The viewer shows this file, at this place in its list. */
    private fun assertOn(name: String, place: String) {
        awaitTaps()
        compose.openViewerDetails()
        compose.awaitThat("$name as $place", 60_000L) {
            compose.exists(hasTestTag("atlas-photo-counter") and hasText(place)) &&
                compose.exists(hasTestTag("atlas-details-value-Name") and hasText(name), useUnmergedTree = true)
        }
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private companion object {
        const val OTHER_TITLE = "ATLAS-ORG2-Other"
        const val OTHER = "Pictures/$OTHER_TITLE/"
    }
}
