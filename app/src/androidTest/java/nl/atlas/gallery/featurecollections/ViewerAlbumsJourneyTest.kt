package nl.atlas.gallery.featurecollections

import android.util.Log
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyAncestor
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
import nl.atlas.gallery.MainActivity
import nl.atlas.gallery.S24DisplayRule
import nl.atlas.gallery.saveUiEvidence
import nl.atlas.gallery.testkit.DisplayPrefsRule
import nl.atlas.gallery.testkit.KeyboardAfter
import nl.atlas.gallery.testkit.KeyboardRule
import nl.atlas.gallery.testkit.TestKeyboard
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
        shown("viewer", hasTestTag("atlas-viewer-details-open"))

        // 1. More holds Add to album first: More, Add to album, album = three taps.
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
        compose.onNodeWithTag("atlas-add-sheet-new-album").performClick()
        compose.typeText(hasTestTag("atlas-album-name-field"), SECOND, KeyboardAfter.Shown)
        compose.onNodeWithTag("atlas-album-name-confirm").performClick()
        shown("second added line", hasTestTag("atlas-selection-result-text") and hasText("Added 1 to $SECOND"))
        assertStorage(storage, "after second album")

        // 4. Details: one "In albums" row with both names, most recently used first.
        compose.onNodeWithTag("atlas-viewer-details-open").performClick()
        shown("Details", hasTestTag("atlas-viewer-details"))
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

        // 6. Back returns to the same Details, then to the viewer.
        back()
        gone("album layer", hasTestTag("atlas-details-list-album"))
        shown("Details after Back", hasTestTag("atlas-details-in-albums"))
        back()
        gone("Details", hasTestTag("atlas-viewer-details"))
        assertTrue("the original viewer is still open", compose.exists(hasTestTag("atlas-viewer")))
        assertStorage(storage, "at the end")
    }

    private fun openAddSheet(capture: Boolean = true) {
        shown("More", hasTestTag("atlas-viewer-more"))
        compose.onNodeWithTag("atlas-viewer-more").performClick()
        shown("Add to album row", hasTestTag("atlas-viewer-add-to-album"))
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
